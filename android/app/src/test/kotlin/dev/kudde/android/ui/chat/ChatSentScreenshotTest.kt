package dev.kudde.android.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kudde.android.R
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.chat.SentFixtures.archive
import dev.kudde.android.ui.chat.SentFixtures.clip
import dev.kudde.android.ui.chat.SentFixtures.files
import dev.kudde.android.ui.chat.SentFixtures.notes
import dev.kudde.android.ui.chat.SentFixtures.refused
import dev.kudde.android.ui.chat.SentFixtures.report
import dev.kudde.android.ui.chat.SentFixtures.second
import dev.kudde.android.ui.chat.SentFixtures.shot
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow

// sent-files 2.3: files the agent sent, in paper and graphite. Goldens:
// src/test/snapshots/chat-sent-<scene>-<theme>.png.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatSentScreenshotTest {
    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})

    private fun picture(w: Int, h: Int, from: Int, to: Int): ImageBitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), from, to, Shader.TileMode.CLAMP) })
        c.drawCircle(w * 0.7f, h * 0.35f, minOf(w, h) * 0.18f, Paint().apply { color = 0xCCFFFFFF.toInt(); isAntiAlias = true })
        return b.asImageBitmap()
    }

    private val shots = mapOf(
        sentKey(shot) to picture(1080, 2340, 0xFF1E6FD9.toInt(), 0xFF0B2A55.toInt()),
        sentKey(second) to picture(1200, 800, 0xFFD93A1E.toInt(), 0xFFF2B33D.toInt()),
    )
    private val source = object : ChatImageSource {
        override fun cached(key: String) = shots[key]
        override suspend fun load(key: String) = shots[key]
    }

    private fun poll(rows: List<ChatRow>) = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = "claude", title = "Upload retry", version = "2.1.331", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows,
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
    )

    private fun capture(scene: String, rows: List<ChatRow>, state: () -> ChatState = { ChatState() }) {
        for (dark in listOf(false, true)) {
            val s = state()
            captureRoboImage("src/test/snapshots/chat-sent-$scene-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) {
                    ChatScreen(header, actions, poll(rows), s, source, { 100_000L }, onTerminal = {}, onPick = {}, onSend = {}, animate = false)
                }
            }
        }
    }

    private val big = clip.copy(name = "walkthrough.mp4", size = 20_000_000uL, fileId = "id-walk", cacheKey = "s-website/id-walk")

    /** Rendered: the caption, two thumbnails, a tile, a tile halfway through its fetch, a Markdown row and a PDF row. */
    @Test
    fun rendered() = capture(
        "render",
        listOf(
            ChatRow("10:0", "user", "Show me the upload screen before and after.", "", emptyList(), emptyList()),
            files("40:0", "**Before** and after the fix, and the clip of the retry:", shot, second, clip, big),
            files("50:0", "The notes and the report:", notes, report),
        ),
    ) { ChatState().apply { files.set(big, SentState.Fetching(7_000_000, 20_000_000)) } }

    /** As attachments, and every row state: gone, changed, not delivered; the no-app notice with its Save. */
    @Test
    fun states() = capture(
        "states",
        listOf(
            files("40:0", "Attached:", shot, clip, display = "attach"),
            files("50:0", "", report, archive, refused),
        ),
    ) {
        ChatState().apply {
            files.set(report, SentState.Gone)
            files.set(archive, SentState.Changed)
            files.notice = SentNotice(R.string.sent_no_app, save = archive)
        }
    }

    @Test
    fun markdownView() {
        val text = "# Release notes\n\nThe upload now **retries three times** before it gives up.\n\n" +
            "- fixed the loop in `upload.rs`\n- added `retries_three_times`\n\n```\ncargo test -p upload\n```\n\n" +
            "| step | result |\n|---|---|\n| build | ok |\n| tests | 42 passed |\n"
        for (dark in listOf(false, true)) {
            captureRoboImage("src/test/snapshots/chat-sent-markdown-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) { SentMarkdownView("notes.md", text, onSave = {}, onBack = {}) }
            }
        }
    }

    @Test
    fun player() {
        for (dark in listOf(false, true)) {
            captureRoboImage("src/test/snapshots/chat-sent-player-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) { SentPlayer("clip.mp4", "/nonexistent/clip.mp4", onSave = {}, onClose = {}) }
            }
        }
    }

    @Test
    fun playerError() {
        for (dark in listOf(false, true)) {
            captureRoboImage("src/test/snapshots/chat-sent-player-error-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) {
                    SentPlayer("clip.mp4", "/nonexistent/clip.mp4", onSave = {}, onClose = {}, failed = mutableStateOf(true))
                }
            }
        }
    }
}
