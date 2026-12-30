package dev.kudde.android.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.keys.TextKey
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.terminal.TerminalSession
import androidx.compose.ui.graphics.toArgb
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.kuddeColors
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatAsk
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatOption
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatQuestion
import uniffi.kudde_mobile.ChatRow

// compose-shortcuts task 3.3: the row of text keys above the chat's message box
// (chat-view delta "Text keys show above the message box"), driven by touches
// on the screen and read from the semantics tree a screen reader is given.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatTextKeysTest {
    private val app = RuntimeEnvironment.getApplication()
    private val dp get() = app.resources.displayMetrics.density
    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val noImages = object : ChatImageSource {
        override fun cached(key: String) = null
        override suspend fun load(key: String) = null
    }
    private val rows = listOf(ChatRow("10:0", "said", "Done.", "", emptyList(), emptyList()))

    private fun poll(exited: Boolean = false, question: ChatQuestion? = null) = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = "claude", title = "Upload retry fix", version = "2.1.325", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = exited, canSend = !exited, cut = false, rows = rows,
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "", question = question,
    )

    private val threeBar = KeyBar.standard
        .saveText(null, "clear", "/clear", true)!!
        .saveText(null, "yes", "yes, go ahead", false)!!
        .saveText(null, "commit", "commit this", false)!!
    private val three = threeBar.texts

    private val twelve = listOf(
        "clear" to "/clear", "yes" to "yes, go ahead", "commit" to "commit this", "next" to "continue",
        "tests" to "run the tests", "compact" to "/compact", "review" to "review this", "diff" to "show the diff",
        "check" to "check the build", "docs" to "update the docs", "resume" to "continue where you left off",
        "status" to "give me a status update",
    ).mapIndexed { i, (label, text) -> TextKey(i + 1, label, text, enter = false) }

    private var controller: ActivityController<ComponentActivity>? = null
    private var sends = 0

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        idle()
    }

    /**
     * A few frames at least, then on until nothing is due (a change is collected
     * and composed, a scroll's animation ends), then a layout pass: Robolectric
     * runs none for content that only moved (ScreenProbe.settle).
     */
    private fun idle() {
        BoundedFrames.settle(minFrames = 3)
        controller?.get()?.let { a -> composeRoots(a.window.decorView).forEach { it.measureAndLayoutForTest() } }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun host(fontScale: Float = 1f, content: @Composable () -> Unit): ComponentActivity {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KuddeTheme(dark = true) { Box(Modifier.fillMaxSize()) { content() } }
            }
        }
        idle()
        return c.get()
    }

    /** The chat with [keys] in its row; a send goes through [ChatState.send] as the route's does. */
    private fun show(
        keys: List<TextKey>,
        state: ChatState = ChatState(),
        p: ChatPoll = poll(),
        fontScale: Float = 1f,
    ): ChatState {
        host(fontScale) {
            ChatScreen(
                header, actions, p, state, noImages, { 0L },
                onTerminal = {}, onPick = {},
                onSend = {
                    sends++
                    state.send(p.rows, p.status, now = 10_000)
                },
                animate = false, textKeys = keys,
            )
        }
        return state
    }

    private fun spoken(key: TextKey) = "${key.label}. Puts ${key.text} in the message"

    /** The row's keys as a screen reader lands on them, in order. */
    private fun keyNodes(): List<SemanticsNode> =
        semanticsNodes().filter { node -> node.descriptions().singleOrNull()?.endsWith(" in the message") == true }

    private fun keyNode(label: String): SemanticsNode {
        val node = keyNodes().singleOrNull { it.descriptions().single().startsWith("$label. Puts ") }
        assertNotNull("no key \"$label\" in the row", node)
        return node!!
    }

    private fun field(): SemanticsNode = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }

    private fun fieldText(): String = field().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun sendNode(): SemanticsNode = semanticsNodes().single { "Send" in it.descriptions() }

    /** A finger down and up on [node]'s middle, as a person taps. */
    private fun tap(activity: ComponentActivity, node: SemanticsNode) {
        val b = node.boundsInWindow
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, b.center.x, b.center.y, 0)
            activity.window.decorView.dispatchTouchEvent(e)
            e.recycle()
            idle()
        }
        idle()
    }

    // ---- What a tap does ----------------------------------------------------------------

    // Scenario "A command into an empty box".
    @Test
    fun aTapPutsTheTextInAnEmptyBoxReadyToSendAndSendsNothing() {
        val state = show(three)
        val activity = controller!!.get()
        tap(activity, keyNode("clear"))
        assertEquals("/clear", state.draft)
        assertEquals("/clear", fieldText())
        assertEquals("nothing was sent", 0, sends)
        assertTrue("nothing is pending", state.pending.isEmpty())
        val send = sendNode()
        assertTrue("the send button is ready", send.config.getOrNull(SemanticsActions.OnClick) != null &&
            send.config.getOrNull(SemanticsProperties.Disabled) == null)
    }

    // Scenario "Sending it": the draft goes as a typed one does.
    @Test
    fun theDraftFromAKeyIsSentAsATypedOne() {
        val state = show(three)
        tap(controller!!.get(), keyNode("clear"))
        assertTrue(sendNode().click())
        idle()
        assertEquals(1, sends)
        assertEquals("/clear", state.pending.single().text)
        assertEquals("", state.draft)
    }

    // Scenario "Added after typed words".
    @Test
    fun aTapAfterTypedWordsAddsTheTextAtTheEnd() {
        val state = ChatState().apply { draft = "Looks good," }
        show(three, state)
        tap(controller!!.get(), keyNode("commit"))
        assertEquals("Looks good, commit this", state.draft)
        assertEquals(0, sends)
    }

    // Scenario "While a send is refused".
    @Test
    fun whileASendIsRefusedATapStillAddsAndTheSendStaysRefused() {
        val state = ChatState()
        state.draft = "/usage"
        state.typed(state.send(rows, "idle", now = 0)!!.pending.id, now = 0)
        state.draft = "hi"
        state.send(rows, "idle", now = WAIT_MS)
        assertEquals(DIALOG_FIRST, state.refusal?.text)
        show(three, state)
        tap(controller!!.get(), keyNode("yes"))
        assertEquals("the tap sent nothing", 0, sends)
        assertEquals("hi yes, go ahead", state.draft)
        assertTrue("the refusal still shows", semanticsNodes().any { DIALOG_FIRST in it.texts() })
        assertTrue(sendNode().click())
        idle()
        assertEquals("the send is still refused", 1, state.pending.size)
        assertEquals("hi yes, go ahead", state.draft)
        assertEquals(DIALOG_FIRST, state.refusal?.text)
    }

    // "SHALL NOT open or close the keyboard": the message box keeps or lacks the focus as it did.
    @Test
    fun aTapLeavesTheKeyboardAsItWas() {
        val state = show(three)
        val activity = controller!!.get()
        val focused = { field().config.getOrNull(SemanticsProperties.Focused) == true }
        tap(activity, keyNode("clear"))
        assertFalse("a closed keyboard stays closed", focused())
        field().config[SemanticsActions.RequestFocus].action!!.invoke()
        idle()
        assertTrue(focused())
        tap(activity, keyNode("yes"))
        assertTrue("an open keyboard stays open", focused())
        assertEquals("/clear yes, go ahead", state.draft)
    }

    // "Taps SHALL never invoke the terminal text-key delivery call", nor the chat's send.
    @Test
    fun noTapReachesTheTerminalOrTheSend() {
        val view = FakeTerminalView()
        val session = TerminalSession(AgentKey("workstation", "t1")) { it.run() }
        session.attach(view)
        val before = view.calls.toList()
        val enters = listOf(TextKey(1, "clear", "/clear", true), TextKey(2, "go", "go", true))
        val state = show(enters)
        val activity = controller!!.get()
        tap(activity, keyNode("clear"))
        tap(activity, keyNode("go"))
        assertEquals("/clear go", state.draft)
        assertEquals("nothing reached the terminal", before, view.calls)
        assertEquals("nothing was sent", 0, sends)
        session.close()
    }

    // ---- When the row shows ---------------------------------------------------------------

    @Test
    fun theRowShowsTheKeysInOrderWithTheirLabels() {
        show(three)
        assertEquals(three.map(::spoken), keyNodes().map { it.descriptions().single() })
    }

    // Scenarios "No text keys" and "Switched off" (the switch gives no keys: ChatTextKeysSettingTest).
    @Test
    fun noKeysNoRow() {
        show(emptyList())
        assertEquals(emptyList<SemanticsNode>(), keyNodes())
    }

    // Scenario "An agent that has exited".
    @Test
    fun anExitedAgentHasNoRow() {
        show(three, p = poll(exited = true))
        assertTrue(semanticsNodes().any { EXITED in it.texts() })
        assertEquals(emptyList<SemanticsNode>(), keyNodes())
    }

    // A question card takes the message box's place: no box, no row.
    @Test
    fun aQuestionCardHasNoRow() {
        val ask = ChatAsk(
            text = "Which tests first?", header = "Tests", multi = false, answerable = true,
            options = listOf(ChatOption("Unit", "", null), ChatOption("End to end", "", null)),
        )
        val q = ChatQuestion(id = "toolu_01", readable = true, questions = listOf(ask), texts = emptyList(), step = 0u, review = false)
        show(three, p = poll(question = q))
        assertEquals(emptyList<SemanticsNode>(), keyNodes())
    }

    // Scenario "More keys than fit": one line, the rest reached by scrolling it sideways.
    @Test
    fun twelveKeysStayOnOneLineThatScrollsSideways() {
        show(twelve)
        val keys = keyNodes()
        assertEquals(twelve.map(::spoken), keys.map { it.descriptions().single() })
        val top = keys.first().positionInWindow.y
        for (k in keys) assertEquals("${k.descriptions()} is on another line", top, k.positionInWindow.y, 0.5f)
        val width = controller!!.get().window.decorView.width
        val last = keys.last()
        assertTrue("the last key is past the edge", last.positionInWindow.x + last.size.width > width)
        val keyBounds = keys.first().boundsInWindow
        val row = semanticsNodes().single {
            it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null &&
                it.boundsInWindow.top <= keyBounds.top + 0.5f && it.boundsInWindow.bottom >= keyBounds.bottom - 0.5f
        }
        val range = row.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue("the row scrolls", range.maxValue() > 0f)
        row.config[SemanticsActions.ScrollBy].action!!.invoke(100_000f, 0f)
        idle()
        val moved = keyNodes().last()
        assertTrue("scrolled, the last key is in view", moved.positionInWindow.x + moved.size.width <= width + 0.5f)
    }

    // Report 168 M1, render chat-text-keys: the row keeps fixed 12 dp side margins that its keys
    // scroll under, not through, before and after a sideways scroll.
    @Test
    fun twelveKeysScrollInsideFixed12dpMargins() {
        show(twelve)
        val width = controller!!.get().window.decorView.width
        fun assertInside(moment: String) {
            for (k in keyNodes()) {
                val b = k.boundsInWindow
                if (b.width <= 0f) continue
                assertTrue("$moment: ${k.descriptions()} shows at ${b.left / dp}..${b.right / dp} dp of ${width / dp}",
                    b.left >= 12 * dp - 0.5f && b.right <= width - 12 * dp + 0.5f)
            }
        }
        assertInside("unscrolled")
        val row = semanticsNodes().single { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
        row.config[SemanticsActions.ScrollBy].action!!.invoke(30 * dp, 0f)
        idle()
        assertInside("scrolled 30 dp")
        assertTrue("the first key is partly scrolled away", keyNodes().first().boundsInWindow.width < keyNodes().first().size.width - 0.5f)
    }

    // Report 168 M1, render chat-text-keys: the keys and the box sit on the chrome band.
    @Test
    fun theKeysAndTheBoxSitOnTheChromeBand() {
        show(three)
        val view = controller!!.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val keys = keyNodes().first().boundsInWindow
        val box = field().boundsInWindow
        val x = (6 * dp).toInt()
        val chrome = kuddeColors(ThemeName.Graphite).chrome.toArgb()
        val bg = kuddeColors(ThemeName.Graphite).bg.toArgb()
        fun hex(c: Int) = "#%08x".format(c)
        assertEquals("beside the keys", hex(chrome), hex(bitmap.getPixel(x, keys.center.y.toInt())))
        assertEquals("beside the box", hex(chrome), hex(bitmap.getPixel(x, box.center.y.toInt())))
        assertEquals("above the band, the chat", hex(bg), hex(bitmap.getPixel(x, (keys.top - 16 * dp).toInt())))
    }

    // "Each key SHALL be at least 48 dp high as a touch target."
    @Test
    fun eachKeyIsAtLeast48dpAsATarget() = assertTargets(1f)

    @Test
    fun eachKeyIsAtLeast48dpAsATargetAtTwiceTheFont() = assertTargets(2f)

    private fun assertTargets(fontScale: Float) {
        show(three + TextKey(9, "a", "a", false), fontScale = fontScale)
        val min = 48 * dp - 0.5f
        val keys = keyNodes()
        assertEquals(4, keys.size)
        for (k in keys) {
            assertTrue("${k.descriptions()} is ${k.size.height / dp} dp high at ${fontScale}x", k.size.height >= min)
            assertTrue("${k.descriptions()} is ${k.size.width / dp} dp wide at ${fontScale}x", k.size.width >= min)
        }
        for (i in keys.indices) for (j in i + 1 until keys.size) {
            val overlap = keys[i].boundsInWindow.intersect(keys[j].boundsInWindow)
            assertTrue("keys overlap", overlap.width <= 0.5f || overlap.height <= 0.5f)
        }
    }

    // ---- Through the route: the stored bar and the switch -------------------------------------

    // Scenario "A key changed on the Keys screen", and the switch turned off and on.
    @Test
    fun theRouteFollowsTheStoredKeysAndTheSwitch() {
        val kudde = app as KuddeApp
        kudde.keyBar.save(threeBar)
        val state = ChatState().apply { poll = poll() }
        val visit = ChatVisit(AgentKey("workstation", "t1"), null, state, ChatSwitch(true, null))
        host { ChatRoute(visit, kudde, header, actions, screenAttachment = standaloneWaitScreen, onTerminal = {}) }
        assertEquals(three.map(::spoken), keyNodes().map { it.descriptions().single() })
        kudde.keyBar.save(threeBar.saveText(1, "clr", "/clear", true)!!)
        idle()
        assertEquals("clr. Puts /clear in the message", keyNodes().first().descriptions().single())
        kudde.chatKeys.set(false)
        idle()
        assertEquals("switched off", emptyList<SemanticsNode>(), keyNodes())
        kudde.chatKeys.set(true)
        idle()
        assertEquals(3, keyNodes().size)
        tap(controller!!.get(), keyNodes().first())
        assertEquals("/clear", state.draft)
    }
}
