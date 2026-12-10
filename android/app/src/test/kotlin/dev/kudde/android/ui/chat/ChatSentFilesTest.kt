package dev.kudde.android.ui.chat

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.stateText
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.testing.windowRoots
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.chat.SentFixtures.archive
import dev.kudde.android.ui.chat.SentFixtures.clip
import dev.kudde.android.ui.chat.SentFixtures.file
import dev.kudde.android.ui.chat.SentFixtures.files
import dev.kudde.android.ui.chat.SentFixtures.notes
import dev.kudde.android.ui.chat.SentFixtures.page
import dev.kudde.android.ui.chat.SentFixtures.refused
import dev.kudde.android.ui.chat.SentFixtures.report
import dev.kudde.android.ui.chat.SentFixtures.second
import dev.kudde.android.ui.chat.SentFixtures.shot
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.theme.KuddeTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowVideoView
import uniffi.kudde_mobile.ChatFileFetch
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSentFile

// sent-files 2.3 (chat-view delta "Files the agent sends show in the chat",
// "A sent file is fetched from the machine when opened", "Videos and Markdown
// show in the app, other files open in another app", "Every sent file can be
// saved to the phone"): the rows, a tap per type in both displays, the player,
// the Markdown view, Save and "Open with", read from the merged semantics tree
// TalkBack is given. The bridge's fetch is a fake writing into the real cache
// folder; the save dialog is a registry that answers at once.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatSentFilesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cache get() = File(app.cacheDir, "sent-files")

    // --- the bridge's fetch ---
    private val fetched = mutableListOf<String>()
    private val answers = mutableMapOf<String, ChatFileFetch>()
    private val contents = mutableMapOf<String, ByteArray>()

    private fun ready(f: ChatSentFile): ChatFileFetch {
        val out = File(cache, "${f.cacheKey}/${f.name}")
        out.parentFile!!.mkdirs()
        out.writeBytes(contents[f.name] ?: "bytes of ${f.name}".toByteArray())
        return ChatFileFetch.Ready(out.path)
    }

    private val sent = SentFiles({ f, _ -> fetched += f.name; answers[f.name] ?: ready(f) }, io = Dispatchers.Unconfined)

    // --- the save dialog ---
    private val launched = mutableListOf<Intent>()
    private var picked: Uri? = null

    /** True: the dialog stays open (its answer is [held]) until [answer] gives it. */
    private var hold = false
    private var held: Pair<Int, Uri?>? = null
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += contract.createIntent(app, input)
            if (hold) held = requestCode to picked else dispatchResult(requestCode, picked)
        }
    }

    private fun answer() {
        val (code, uri) = held!!
        held = null
        registry.dispatchResult(code, uri)
        idle()
    }
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = registry
    }
    private var uris = 0

    /** A place the dialog gives back, and what is written there. */
    private fun pick(): ByteArrayOutputStream {
        val uri = Uri.parse("content://com.example.documents/document/${++uris}")
        val sink = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(uri, sink)
        picked = uri
        return sink
    }

    // --- thumbnails ---
    private val picture = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1E6FD9.toInt()) }.asImageBitmap()
    private val source = object : ChatImageSource {
        override fun cached(key: String) = if (key.startsWith(SENT_KEY)) picture else null
        override suspend fun load(key: String) = cached(key)
    }

    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private var controller: ActivityController<ComponentActivity>? = null
    private var showing by mutableStateOf(true)

    @Before
    fun clean() {
        cache.deleteRecursively()
        // Robolectric keeps these across tests: by default any app opens anything, and
        // FileProvider holds the first test's cache folder as its root (each test has its own).
        shadowOf(app).checkActivities(false)
        val roots = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (roots.get(null) as HashMap<*, *>).clear()
    }

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        idle()
    }

    private fun poll(vararg rows: ChatRow) = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = "claude", title = "Upload retry", version = "2.1.331", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows.toList(),
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
    )

    private fun show(vararg rows: ChatRow, files: SentFiles = sent, state: ChatState = ChatState(), images: ChatImageSource = source): ChatState {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        return draw(c.get(), rows.toList(), files, state, images)
    }

    private fun draw(activity: ComponentActivity, rows: List<ChatRow>, files: SentFiles, state: ChatState, images: ChatImageSource = source): ChatState {
        val p = poll(*rows.toTypedArray())
        state.poll = p
        activity.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                KuddeTheme(dark = true) {
                    Box(Modifier.fillMaxSize()) {
                        if (showing) {
                            ChatScreen(header, actions, p, state, images, { 0L }, onTerminal = {}, onPick = {}, onSend = {}, animate = false, sent = files)
                        }
                    }
                }
            }
        }
        idle()
        return state
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun all() = semanticsNodes()

    private fun nodes(text: String): List<SemanticsNode> = all().filter { text in it.descriptions() || text in it.texts() }

    private fun node(text: String): SemanticsNode {
        val n = nodes(text)
        assertTrue("nothing reads \"$text\": ${all().map { it.descriptions() + it.texts() }}", n.isNotEmpty())
        return n.last()
    }

    private fun tap(text: String) {
        assertTrue("\"$text\" cannot be tapped", node(text).click())
        idle()
    }

    /** Drawn on screen, in the reader's tree or the raw one. */
    private fun shows(text: String) = (semanticsNodes() + unmergedSemanticsNodes()).any { n ->
        n.descriptions().any { text in it } || n.texts().any { text in it } || n.stateText()?.contains(text) == true
    }

    private fun spoken(f: ChatSentFile) = "${fileLabel(f)}, sent by the agent"

    private fun videoView(): VideoView? {
        fun find(v: View): VideoView? = when (v) {
            is VideoView -> v
            is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        return windowRoots().firstNotNullOfOrNull(::find)
    }

    private fun started(): Intent? = shadowOf(app).nextStartedActivity

    // ---------------------------------------------------------------- rows

    @Test
    fun aScreenshotAndAClipInOneCall() {
        show(files("40:0", "**Before** and after", shot, clip))
        assertTrue("the caption, drawn as an answer", shows("Before and after"))
        assertTrue("the PNG as a thumbnail", nodes("Image").isNotEmpty())
        assertTrue(shows("clip.mp4, 4.8 MB"))
        assertNotNull("the tile is one stop", nodes(spoken(clip)).singleOrNull())
        assertFalse("no tool row", shows("SendUserFile"))
        assertTrue("nothing fetched for a tile until it is tapped", fetched.isEmpty())
    }

    @Test
    fun imagesSentAsAttachmentsAreRows() {
        show(files("40:0", "Screens", shot, second, display = "attach"))
        assertTrue(nodes("Image").isEmpty())
        assertTrue(shows("shot.png, 312 KB"))
        assertNotNull(nodes(spoken(shot)).singleOrNull())
        assertNotNull(nodes(spoken(second)).singleOrNull())
    }

    @Test
    fun anOlderLogWithoutDisplayShowsThumbnails() {
        show(files("40:0", "", shot, display = ""))
        assertEquals(1, nodes("Image").size)
    }

    @Test
    fun markdownAndOtherFilesAreRowsWithSave() {
        show(files("40:0", "", shot, clip, notes, report, page))
        for (f in listOf(notes, report, page)) {
            assertTrue(shows(fileLabel(f)))
            assertTrue("${f.name} is tappable", node(spoken(f)).clickable())
            assertNotNull("Save beside ${f.name}", nodes("Save ${f.name}").singleOrNull())
        }
        assertTrue("a thumbnail or tile has no Save beside it", nodes("Save shot.png").isEmpty() && nodes("Save clip.mp4").isEmpty())
    }

    @Test
    fun aFileNotDeliveredReadsSoHasNoSaveAndFetchesNothing() {
        show(files("40:0", "", refused))
        assertTrue(shows("Not delivered"))
        val row = node(spoken(refused))
        assertEquals("Not delivered", row.stateText())
        assertTrue("no Save", nodes("Save dump.zip").isEmpty())
        row.click()
        idle()
        assertTrue(fetched.isEmpty())
        assertNull(started())
    }

    @Test
    fun aGoneImageIsARowReadingItsText() {
        val state = ChatState()
        state.files.set(shot, SentState.Gone)
        show(files("40:0", "", shot), state = state)
        assertTrue(nodes("Image").isEmpty())
        assertEquals("No longer on the machine", node(spoken(shot)).stateText())
        assertTrue(shows("No longer on the machine"))
    }

    // ---------------------------------------------------------------- a tap per type

    @Test
    fun aTapOnAThumbnailOpensTheViewerWithSave() {
        val state = show(files("40:0", "", shot, second))
        // The last thumbnail read: the second image.
        tap("Image")
        assertEquals(Viewer("40:0", sentKey(second)), state.viewer)
        assertNotNull("Save at the top of the viewer", nodes("Save after.png").singleOrNull())
    }

    @Test
    fun aTapOnAnAttachedImageRowOpensTheViewer() {
        val state = show(files("40:0", "", shot, display = "attach"))
        tap(spoken(shot))
        assertEquals(Viewer("40:0", sentKey(shot)), state.viewer)
        assertNotNull(nodes("Save shot.png").lastOrNull())
    }

    @Test
    fun aTapOnAVideoPlaysItFullScreen() {
        val state = show(files("40:0", "", clip))
        tap(spoken(clip))
        assertEquals(listOf("clip.mp4"), fetched)
        val open = state.files.opened as? Opened.Player
        assertNotNull(open)
        assertEquals(File(cache, "${clip.cacheKey}/clip.mp4").path, shadowOf(videoView()!!).videoPath)
        assertNotNull("Save at the top of the player", nodes("Save clip.mp4").singleOrNull())
    }

    @Test
    fun aTapOnAnAttachedVideoPlaysItToo() {
        val state = show(files("40:0", "", clip, display = "attach"))
        tap(spoken(clip))
        assertTrue(state.files.opened is Opened.Player)
        assertNotNull(videoView())
    }

    @Test
    fun thePlayerSaysWhenAVideoCannotPlay() {
        show(files("40:0", "", clip))
        tap(spoken(clip))
        val player = videoView()!!
        shadowOf(player).onErrorListener.onError(null, 1, 0)
        idle()
        assertTrue(shows("This video cannot play here"))
    }

    @Test
    fun aTapOnMarkdownShowsItFullScreen() {
        contents["notes.md"] = "# Release notes\n\n- fixed the **upload**\n\n```\ncargo test\n```\n".toByteArray()
        val state = show(files("40:0", "", notes))
        tap(spoken(notes))
        assertTrue(state.files.opened is Opened.Markdown)
        assertTrue("titled with the file's name", all().any { "notes.md" in it.texts() && it.config.getOrNull(SemanticsProperties.Heading) != null })
        assertTrue(shows("Release notes"))
        assertTrue(shows("fixed the upload"))
        assertTrue(shows("cargo test"))
        assertNotNull("Save at the top", nodes("Save notes.md").lastOrNull())
    }

    @Test
    fun attachedMarkdownShowsInTheAppToo() {
        contents["notes.md"] = "Plain notes".toByteArray()
        val state = show(files("40:0", "", notes, display = "attach"))
        tap(spoken(notes))
        assertTrue(state.files.opened is Opened.Markdown)
        assertTrue(shows("Plain notes"))
    }

    @Test
    fun markdownIsReadAsUtf8WithReplacement() {
        contents["notes.md"] = byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xC3.toByte(), 0x28)
        show(files("40:0", "", notes))
        tap(spoken(notes))
        assertTrue(shows("caf�("))
    }

    @Test
    fun markdownOverOneMegabyteOpensWithAnotherApp() {
        val big = notes.copy(size = 2_000_000uL)
        val state = show(files("40:0", "", big))
        tap(spoken(big))
        assertNull(state.files.opened)
        val i = started()
        assertEquals(Intent.ACTION_VIEW, i?.action)
        assertEquals("text/markdown", i?.type)
    }

    @Test
    fun aPdfOpensInTheReader() {
        show(files("40:0", "", report))
        tap(spoken(report))
        val i = started()
        assertNotNull(i)
        assertEquals(Intent.ACTION_VIEW, i!!.action)
        assertEquals("application/pdf", i.type)
        assertEquals("content", i.data?.scheme)
        assertEquals("${app.packageName}.sentfiles", i.data?.authority)
        assertTrue("the reader may read it", i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertFalse(shows("No app on this phone opens this file"))
    }

    @Test
    fun anAttachedPdfOpensWithToo() {
        show(files("40:0", "", report, display = "attach"))
        tap(spoken(report))
        assertEquals("application/pdf", started()?.type)
    }

    @Test
    fun anHtmlFileOpensWithAnotherAppNotAPageOfItsOwn() {
        val state = show(files("40:0", "", page))
        tap(spoken(page))
        assertEquals("text/html", started()?.type)
        assertNull(state.files.opened)
    }

    @Test
    fun aZipNoAppOpensShowsTheNoticeWithSave() {
        shadowOf(app).checkActivities(true)
        show(files("40:0", "", archive))
        tap(spoken(archive))
        assertTrue(shows("No app on this phone opens this file"))
        val sink = pick()
        // The notice's Save is the last one read (the row's comes first).
        assertEquals(2, nodes("Save build.zip").size)
        tap("Save build.zip")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.single().action)
        assertEquals("application/zip", launched.single().type)
        assertEquals("build.zip", launched.single().getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("bytes of build.zip", sink.toString())
    }

    @Test
    fun aFailedFetchTriesAgainOnTheNextTap() {
        answers["report.pdf"] = ChatFileFetch.Failed
        show(files("40:0", "", report))
        tap(spoken(report))
        assertNull(started())
        assertNull("no text: a tap tries again", node(spoken(report)).stateText())
        answers.remove("report.pdf")
        tap(spoken(report))
        assertEquals(listOf("report.pdf", "report.pdf"), fetched)
        assertNotNull(started())
    }

    @Test
    fun aTapOnAFileGoneFromTheMachineReadsSo() {
        answers["report.pdf"] = ChatFileFetch.Gone
        show(files("40:0", "", report))
        tap(spoken(report))
        assertNull(started())
        assertEquals("No longer on the machine", node(spoken(report)).stateText())
    }

    @Test
    fun aTapOnAChangedVideoReadsSoAndPlaysNothing() {
        answers["clip.mp4"] = ChatFileFetch.Changed
        val state = show(files("40:0", "", clip))
        tap(spoken(clip))
        assertNull(state.files.opened)
        assertTrue(shows("Changed since it was sent"))
    }

    // ---------------------------------------------------------------- progress

    @Test
    fun aFetchShowsItsPiecesAndStopsWhenTheChatIsLeft() {
        val left = CountDownLatch(1)
        val asked = CountDownLatch(1)
        var goOn: Boolean? = null
        val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val slow = SentFiles({ f, p ->
            check(p.onPiece(7_000_000uL, 20_000_000uL))
            left.await(10, TimeUnit.SECONDS)
            goOn = p.onPiece(14_000_000uL, 20_000_000uL)
            asked.countDown()
            if (goOn == false) ChatFileFetch.Stopped else ready(f)
        }, io = io)
        val big = clip.copy(size = 20_000_000uL)
        try {
            val state = show(files("40:0", "", big), files = slow)
            tap(spoken(big))
            val deadline = System.currentTimeMillis() + 10_000
            while (state.files.of(big) !is SentState.Fetching || (state.files.of(big) as SentState.Fetching).done == 0L) {
                assertTrue("no piece arrived", System.currentTimeMillis() < deadline)
                Thread.sleep(10)
                idle()
            }
            idle()
            val bar = node(spoken(big)).config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            assertNotNull("the tile shows its pieces", bar)
            assertEquals(0.35f, bar!!.current, 0.01f)
            showing = false
            idle()
            left.countDown()
            assertTrue(asked.await(10, TimeUnit.SECONDS))
            assertEquals("leaving the chat stops the fetch", false, goOn)
            idle()
            assertNull(state.files.opened)
        } finally {
            left.countDown()
            io.close()
        }
    }

    // ---------------------------------------------------------------- Save

    @Test
    fun saveBesideARowWritesTheFile() {
        contents["report.pdf"] = "%PDF-1.7 report".toByteArray()
        show(files("40:0", "", report))
        val sink = pick()
        tap("Save report.pdf")
        val dialog = launched.single()
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, dialog.action)
        assertEquals("application/pdf", dialog.type)
        assertEquals("report.pdf", dialog.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("%PDF-1.7 report", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }

    @Test
    fun cancellingTheDialogShowsNothing() {
        show(files("40:0", "", report))
        picked = null
        tap("Save report.pdf")
        assertEquals(1, launched.size)
        assertFalse(shows("Saved to the phone"))
        assertFalse(shows("Could not save the file"))
    }

    @Test
    fun aFailedWriteSaysSo() {
        show(files("40:0", "", report))
        val uri = Uri.parse("content://com.example.documents/document/full")
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { throw UncheckedIOException(IOException("no space")) }
        picked = uri
        tap("Save report.pdf")
        assertTrue(shows("Could not save the file"))
        assertFalse(shows("Saved to the phone"))
    }

    @Test
    fun savingAFileGoneFromTheMachineShowsTheRowsTextAndWritesNothing() {
        answers["report.pdf"] = ChatFileFetch.Gone
        show(files("40:0", "", report))
        pick()
        tap("Save report.pdf")
        assertTrue("no dialog", launched.isEmpty())
        assertEquals("No longer on the machine", node(spoken(report)).stateText())
        assertFalse(shows("Saved to the phone"))
    }

    @Test
    fun savingAChangedFileShowsTheRowsTextAndWritesNothing() {
        answers["report.pdf"] = ChatFileFetch.Changed
        show(files("40:0", "", report))
        pick()
        tap("Save report.pdf")
        assertTrue(launched.isEmpty())
        assertEquals("Changed since it was sent", node(spoken(report)).stateText())
    }

    @Test
    fun saveFromTheViewer() {
        show(files("40:0", "", shot))
        tap("Image")
        val sink = pick()
        tap("Save shot.png")
        assertEquals("image/png", launched.single().type)
        assertEquals("shot.png", launched.single().getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("bytes of shot.png", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }

    @Test
    fun saveFromThePlayer() {
        show(files("40:0", "", clip))
        tap(spoken(clip))
        val sink = pick()
        tap("Save clip.mp4")
        assertEquals("video/mp4", launched.single().type)
        assertEquals("clip.mp4", launched.single().getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("bytes of clip.mp4", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }

    @Test
    fun saveFromTheMarkdownView() {
        show(files("40:0", "", notes))
        tap(spoken(notes))
        val sink = pick()
        tap("Save notes.md")
        assertEquals("text/markdown", launched.single().type)
        assertEquals("bytes of notes.md", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }

    @Test
    fun aFileWithoutAMediaTypeSavesAsOctetStream() {
        val apk = file("app.apk", "other", 9_000_000, mediaType = null)
        show(files("40:0", "", apk))
        pick()
        tap("Save app.apk")
        assertEquals("application/octet-stream", launched.single().type)
    }

    @Test
    fun theSaveButtonReadsSaveAndTheName() {
        show(files("40:0", "", report))
        val save = node("Save report.pdf")
        assertEquals(listOf("Save report.pdf"), save.descriptions())
        assertTrue(save.clickable())
    }

    @Test
    fun noAppForAFileIsNotACrash() {
        // ActivityNotFoundException is what Android throws: the notice catches exactly that.
        shadowOf(app).checkActivities(true)
        show(files("40:0", "", page))
        try {
            tap(spoken(page))
        } catch (e: ActivityNotFoundException) {
            throw AssertionError("not caught", e)
        }
        assertTrue(shows("No app on this phone opens this file"))
    }

    // ---------------------------------------------------------------- fix round 245

    /** A few frames: what a tap opened is laid out. */
    private fun frames() {
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16)) }
        windowRoots().flatMap(::composeRoots).forEach { it.measureAndLayoutForTest() }
    }

    /** A real finger's tap at [at] in the window, through its hit testing. */
    private fun touch(at: androidx.compose.ui.geometry.Offset) {
        val decor = controller!!.get().window.decorView
        val now = android.os.SystemClock.uptimeMillis()
        listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEachIndexed { i, action ->
            val e = android.view.MotionEvent.obtain(now, now + i * 50L, action, at.x, at.y, 0)
            try {
                decor.dispatchTouchEvent(e)
            } finally {
                e.recycle()
            }
            idle()
        }
    }

    @Test
    fun aRealTapOnARowsSaveReachesIt() {
        // The checks below mean something: without a player, this tap saves.
        show(files("40:0", "", clip), files("41:0", "", report))
        frames()
        pick()
        touch(node("Save report.pdf").boundsInWindow.center)
        assertEquals(listOf("report.pdf"), fetched)
    }

    @Test
    fun withThePlayerOpenATapOnTheChatBehindDoesNothing() {
        show(files("40:0", "", clip), files("41:0", "", report))
        frames()
        val save = node("Save report.pdf").boundsInWindow.center
        tap(spoken(clip))
        // A video that cannot play leaves no video view over the chat: only the player's own black.
        shadowOf(videoView()!!).onErrorListener.onError(null, 1, 0)
        idle()
        frames()
        pick()
        touch(save)
        assertEquals("only the video was fetched", listOf("clip.mp4"), fetched)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun withTheMarkdownViewOpenATapOnTheChatBehindDoesNothing() {
        show(files("40:0", "", notes), files("41:0", "", report))
        frames()
        val save = node("Save report.pdf").boundsInWindow.center
        tap(spoken(notes))
        frames()
        pick()
        touch(save)
        assertEquals(listOf("notes.md"), fetched)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun aRowKnownGoneHasNoSaveButAChangedOneKeepsIt() {
        val state = ChatState()
        state.files.set(report, SentState.Gone)
        state.files.set(archive, SentState.Changed)
        show(files("40:0", "", report, archive), state = state)
        assertEquals("No longer on the machine", node(spoken(report)).stateText())
        assertTrue("no Save beside a gone file", nodes("Save report.pdf").isEmpty())
        assertNotNull(nodes("Save build.zip").singleOrNull())
    }

    @Test
    fun aRowTurnsGoneOnSaveAndItsSaveGoes() {
        answers["report.pdf"] = ChatFileFetch.Gone
        show(files("40:0", "", report))
        tap("Save report.pdf")
        assertEquals("No longer on the machine", node(spoken(report)).stateText())
        assertTrue("its Save is gone (the notice has none)", nodes("Save report.pdf").isEmpty())
    }

    @Test
    fun thePlayersCloseIsAtTheStartAndSaveAtTheEnd() {
        show(files("40:0", "", clip))
        tap(spoken(clip))
        frames()
        val close = node("Close").boundsInRoot
        val save = node("Save clip.mp4").boundsInRoot
        assertTrue("close $close before save $save", close.right <= save.left)
        assertTrue("on one bar", kotlin.math.abs(close.center.y - save.center.y) < 4f)
    }

    @Test
    fun theViewersCloseIsAtTheStartAndSaveAtTheEnd() {
        show(files("40:0", "", shot))
        tap("Image")
        frames()
        val close = node("✕").boundsInRoot
        val save = node("Save shot.png").boundsInRoot
        assertTrue("close $close before save $save", close.right <= save.left)
    }

    @Test
    fun anImageWhoseThumbnailCannotBeHadIsARowWithSaveThatOpensTheViewer() {
        val failing = object : ChatImageSource {
            override fun cached(key: String): androidx.compose.ui.graphics.ImageBitmap? = null
            override suspend fun load(key: String): androidx.compose.ui.graphics.ImageBitmap? = null
        }
        val state = show(files("40:0", "", shot), images = failing)
        assertFalse("no dead box", shows("Image not available"))
        assertNull("no text: the file is there, its picture was not", node(spoken(shot)).stateText())
        assertNotNull("Save beside it", nodes("Save shot.png").singleOrNull())
        // A tap tries again, in the viewer.
        tap(spoken(shot))
        assertEquals(Viewer("40:0", sentKey(shot)), state.viewer)
    }

    @Test
    fun theViewersSaveIsTheShownRowsFile() {
        // Two sends of one path (no file id): the viewer saves its own row's.
        val first = file("shot.png", "image", 10, "image/png", id = "same")
        val again = first.copy(size = 20uL)
        val saved = mutableListOf<ULong?>()
        val track = SentFiles({ f, _ -> saved += f.size; ready(f) }, io = Dispatchers.Unconfined)
        val state = show(files("40:0", "", first), files("80:0", "", again), files = track)
        // The last thumbnail read is the later row's.
        tap("Image")
        assertEquals("80:0", state.viewer?.row)
        pick()
        saved.clear()
        tap("Save shot.png")
        assertEquals(listOf(20uL), saved)
    }

    @Test
    fun theLastSaveTappedIsTheOneTheDialogOpensFor() {
        val slow = CountDownLatch(1)
        val io = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val done = CountDownLatch(1)
        val two = SentFiles({ f, _ ->
            if (f.name == "report.pdf") {
                slow.await(10, TimeUnit.SECONDS)
                ready(f).also { done.countDown() }
            } else {
                ready(f)
            }
        }, io = io)
        try {
            show(files("40:0", "", report, archive), files = two)
            val sink = pick()
            tap("Save report.pdf")
            tap("Save build.zip")
            val deadline = System.currentTimeMillis() + 10_000
            while (launched.isEmpty()) {
                assertTrue("no dialog", System.currentTimeMillis() < deadline)
                Thread.sleep(10)
                idle()
            }
            assertEquals("build.zip", launched.single().getStringExtra(Intent.EXTRA_TITLE))
            slow.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))
            Thread.sleep(50)
            idle()
            assertEquals("the earlier Save opens no second dialog", 1, launched.size)
            assertEquals("bytes of build.zip", sink.toString())
        } finally {
            slow.countDown()
            io.close()
        }
    }

    @Test
    fun aSaveTappedWhileTheDialogIsOpenDoesNotTakeItsAnswer() {
        hold = true
        show(files("40:0", "", report, archive))
        val sink = pick()
        tap("Save report.pdf")
        assertEquals(1, launched.size)
        tap("Save build.zip")
        assertEquals("no second dialog over the first", 1, launched.size)
        answer()
        assertEquals("bytes of report.pdf", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }

    @Test
    fun theDialogsAnswerIsWrittenAfterTheAppWasRecreated() {
        hold = true
        show(files("40:0", "", report))
        val sink = pick()
        tap("Save report.pdf")
        assertEquals(1, launched.size)
        // Android recreates the activity while the dialog is open; the chat's
        // state is new (the process may have gone too).
        val c = controller!!.recreate()
        draw(c.get(), listOf(files("40:0", "", report)), sent, ChatState())
        answer()
        assertEquals("bytes of report.pdf", sink.toString())
        assertTrue(shows("Saved to the phone"))
    }
}
