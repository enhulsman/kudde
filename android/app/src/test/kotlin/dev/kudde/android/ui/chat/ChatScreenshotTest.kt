package dev.kudde.android.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kudde.android.testing.captureWithMenuWindow
import dev.kudde.android.ui.terminal.TitleBarFixtures
import dev.kudde.android.ui.terminal.TitleMap
import dev.kudde.android.ui.terminal.TitleBarMenuPanel
import dev.kudde.android.ui.terminal.TitleBarMenuState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.robolectric.RuntimeEnvironment
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatCall
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatImage
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatWindow
import uniffi.kudde_mobile.UsageNote

// The chat screen with an invented session, in paper and graphite (task 4.2).
// Goldens: src/test/snapshots/chat-<scene>-<theme>.png.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatScreenshotTest {
    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val now = 100_000L

    private fun call(name: String, title: String, failed: Boolean = false, done: Boolean = true, out: String = "ok", images: List<ChatImage> = emptyList(), input: String = title) =
        ChatCall(name, title, input, out, done, failed, images)

    private fun row(key: String, kind: String, text: String = "", images: List<ChatImage> = emptyList(), calls: List<ChatCall> = emptyList(), from: String = "") =
        ChatRow(key, kind, text, from, images, calls)

    /** A synthetic picture: a two-colour gradient with a light disc. */
    private fun picture(w: Int, h: Int, from: Int, to: Int): ImageBitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), from, to, Shader.TileMode.CLAMP) })
        c.drawCircle(w * 0.7f, h * 0.35f, minOf(w, h) * 0.18f, Paint().apply { color = 0xCCFFFFFF.toInt(); isAntiAlias = true })
        return b.asImageBitmap()
    }

    private val shots = mapOf(
        "log:s:100:0" to picture(1080, 2340, 0xFF1E6FD9.toInt(), 0xFF0B2A55.toInt()),
        "log:s:200:0" to picture(1200, 800, 0xFFD93A1E.toInt(), 0xFFF2B33D.toInt()),
        "log:s:300:0" to picture(900, 900, 0xFF2E9E6B.toInt(), 0xFF0E3B2A.toInt()),
    )
    private val source = object : ChatImageSource {
        override fun cached(key: String) = shots[key]
        override suspend fun load(key: String) = shots[key]
    }
    private fun img(key: String) = ChatImage(key, "image/png")

    private val calls = listOf(
        call("Bash", "Find the retry code", out = "12: retry(3)", input = "rg -n retry src/upload.rs"),
        call("Read", "Read src/upload.rs", out = "fn upload() {}", input = "{\"file_path\":\"src/upload.rs\"}"),
        call("Bash", "Run the upload tests", failed = true, out = "test upload::retries ... FAILED\n1 failed", input = "cargo test -p upload -- --nocapture"),
    )

    private val rows = listOf(
        row("10:0", "user", "The upload job gives up after one try. Fix the **retry** and add a test."),
        row("90:0", "said", "Looking at the job first."),
        row("140:0", "tools", calls = calls),
        row(
            "900:0", "said",
            "The retry ran **once** because the counter started at the limit:\n\n- fixed the loop in `upload.rs`\n- added `retries_three_times`\n\n" +
                "```\ncargo test upload\n```\n**Done:** the fix and its test\n**Next:** push when you say so",
        ),
        row("1400:0", "agent", "The docs say **three** retries; the limit is in `upload.toml`.", from = "Check the upload docs"),
        row("1600:0", "note", "Conversation compacted"),
    )

    private fun poll(
        rows: List<ChatRow> = this.rows,
        agent: String = "claude",
        status: String = "done",
        found: ChatFound = ChatFound.FOUND,
        health: ChatHealth = ChatHealth.Ok,
        problem: String = "",
        exited: Boolean = false,
        used: ULong? = 283_000u,
        window: ULong? = null,
        percent: UInt? = null,
        queued: List<String> = emptyList(),
    ) = ChatPoll(
        found = found, answered = true, agent = agent, title = "Upload retry fix", version = "2.1.325", status = status, health = health,
        problem = problem, exited = exited, canSend = !exited, cut = false, rows = rows,
        limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false,
        gaugeUsed = used, gaugeWindow = window, gaugePercent = percent, queued = queued, timings = "",
    )

    private fun capture(scene: String, poll: ChatPoll?, changes: (() -> Unit)? = null, state: () -> ChatState = { ChatState() }) {
        for (dark in listOf(false, true)) {
            val s = state()
            captureRoboImage("src/test/snapshots/chat-$scene-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) {
                    ChatScreen(header, actions, poll, s, source, { now }, onTerminal = {}, onPick = {}, onSend = {}, animate = false, onChanges = changes)
                }
            }
        }
    }

    /** A message typed [ago] ms before the shot, then followed as the poll has it. */
    private fun sent(text: String, ago: Long, status: String = "idle", images: Int = 0, queued: Boolean = false) = ChatState().apply {
        val p = sent(text, images, rows, status, now - ago - 100)
        update(p.id) { it.typed(now - ago) }
        pending = followPending(pending, rows, status, now) { queued }
    }

    @Test
    fun conversation() = capture("conversation", poll())

    // --- The quieter title bar in the chat (render terminal-map; spaces spec, "The title bar keeps a
    // place for the context gauge", "fits its controls"): the gauge (a ring since usage-gauge), then the map, the switch
    // as an icon and the menu button. Strips 260 dp high, as the render's. ---

    /** Render terminal-map, row 2: Codex with a known window (the ring at 47%), second of two; 412 dp at 130%. */
    @Test
    fun barCodex() = bar("chat-map-codex", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, codex, font = 1.3f)

    /** Render terminal-map, row 3: Claude Code with tokens only (the ring's track), first of three; 412 dp at 130%. */
    @Test
    fun barClaude() = bar("chat-map-claude", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, poll(), font = 1.3f)

    /** Render terminal-map, row 6: 360 dp at 2x; the gauge hidden, the map kept, the name cut. */
    @Test
    fun barNarrowLargestFont() = bar("chat-map-360-2x", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, poll(), font = 2f, widthDp = 360)

    /** No token count yet: no gauge, and no empty place where it would be. */
    @Test
    fun barWithoutGauge() = bar("chat-map-no-gauge", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, poll(used = null), font = 1.3f)

    /** Render terminal-map, row 4 in the chat: the menu open, holding Changes (its own window: a screen capture). */
    @Test
    fun menuOpen() = bar("chat-menu-open", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, poll(), font = 1.3f, menuOpen = true)

    private val codex get() = poll(agent = "codex", used = 223_000u, window = 475_000u, percent = 47u)

    // --- The context ring (usage-gauge task 4.2, render usage-ring): 412 dp at 130% font, both themes. ---

    /** Share known: Codex at 47%, the share in the text colour. */
    @Test
    fun ringShare() = bar("chat-ring-share", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, codex, font = 1.3f)

    /** Track only: Claude Code with tokens and no sensor window. */
    @Test
    fun ringTrackOnly() = bar("chat-ring-track", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, poll(), font = 1.3f)

    /** The working colour from 80%. */
    @Test
    fun ringWorking() = bar("chat-ring-80", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, codexAt(380_000u, 80u), font = 1.3f)

    /** The needs-you colour from 95%. */
    @Test
    fun ringNeedsYou() = bar("chat-ring-95", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, codexAt(451_000u, 95u), font = 1.3f)

    /** Over 100%: the ring full, in the needs-you colour. */
    @Test
    fun ringOver() = bar("chat-ring-over", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, codexAt(546_000u, 115u), font = 1.3f)

    private fun codexAt(used: ULong, percent: UInt) = poll(agent = "codex", used = used, window = 475_000u, percent = percent)

    // --- The usage sheet (usage-gauge task 4.3, render usage-sheet): the three sheets, both themes,
    // at 130% and at the largest font (2x). Thursday 26 November 2026, UTC, 24 hours. ---

    private val utc = java.time.ZoneId.of("UTC")
    private fun nov26(h: Int, m: Int) = java.time.ZonedDateTime.of(2026, 11, 26, h, m, 0, 0, utc).toEpochSecond()
    private val tuesday7 = java.time.ZonedDateTime.of(2026, 12, 1, 7, 0, 0, 0, utc).toEpochSecond()

    /** Codex with one weekly window; the phone at 14:07. */
    private val usageCodex get() = codex.copy(limits = listOf(ChatWindow(10_080u, 6.0, tuesday7)), limitsAt = nov26(14, 6))

    /** Claude Code with the sensor: read at 14:02, the 5-hour window's reset at 15:00 passed; the phone at 15:24. */
    private val usageSensor get() = poll(used = 283_000u, window = 1_000_000u, percent = 28u).copy(
        limits = listOf(ChatWindow(300u, 92.0, nov26(15, 0)), ChatWindow(10_080u, 70.0, tuesday7)), limitsAt = nov26(14, 2),
    )

    /** Claude Code without the sensor; the phone at 14:07. */
    private val usageNoSensor get() = poll().copy(usageNote = UsageNote.SENSOR_OFF)

    @Test
    fun usageCodex() = usage("chat-usage-codex", TitleBarFixtures.apiTestsHeader, TitleBarFixtures.apiTestsMap, usageCodex, nov26(14, 7))

    @Test
    fun usageSensor() = usage("chat-usage-sensor", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, usageSensor, nov26(15, 24))

    @Test
    fun usageNoSensor() = usage("chat-usage-no-sensor", TitleBarFixtures.pricingHeader, TitleBarFixtures.pricingMap, usageNoSensor, nov26(14, 7))

    private fun usage(scene: String, header: TerminalHeader, map: TitleMap, poll: ChatPoll, now: Long) {
        val clock = UsageClock(now, utc, is24h = true, java.util.Locale.US)
        try {
            for ((font, size) in listOf(1.3f to "130", 2f to "200")) {
                RuntimeEnvironment.setFontScale(font)
                for (dark in listOf(false, true)) {
                    captureRoboImage("src/test/snapshots/$scene-$size-${if (dark) "graphite" else "paper"}.png") {
                        KuddeTheme(dark = dark) {
                            ChatScreen(header, actions, poll, ChatState().apply { usageOpen = true }, source, { this.now }, onTerminal = {}, onPick = {}, onSend = {},
                                animate = false, onChanges = {}, map = map, onMap = {}, machine = "workstation", usageClock = clock)
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    /** As TerminalScreenshotTest's bars: with [menuOpen] the menu is drawn where its window puts it. */
    private fun bar(scene: String, header: TerminalHeader, map: TitleMap, poll: ChatPoll, font: Float, widthDp: Int = 412, menuOpen: Boolean = false) {
        RuntimeEnvironment.setQualifiers("w${widthDp}dp-h260dp-xhdpi")
        RuntimeEnvironment.setFontScale(font)
        try {
            for (dark in listOf(false, true)) {
                val path = "src/test/snapshots/$scene-${if (dark) "graphite" else "paper"}.png"
                val content: @androidx.compose.runtime.Composable () -> Unit = {
                    KuddeTheme(dark = dark) {
                        Box {
                            ChatScreen(header, actions, poll, ChatState(), source, { now }, onTerminal = {}, onPick = {}, onSend = {},
                                animate = false, onChanges = {}, map = map, onMap = {}, menuState = TitleBarMenuState(open = menuOpen))
                            if (menuOpen) {
                                Box(Modifier.align(Alignment.TopEnd).padding(top = 62.dp, end = 8.dp)) {
                                    TitleBarMenuPanel(listOf(dev.kudde.android.ui.changes.changesMenuItem {})) {}
                                }
                            }
                        }
                    }
                }
                if (menuOpen) captureWithMenuWindow(path, content) else captureRoboImage(path, content = content)
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    /** Render first-run-hint, chat: the hint over the messages' top, the message box uncovered; both themes. */
    @Test
    fun hintOverTheChat() {
        for (dark in listOf(false, true)) {
            val hint = dev.kudde.android.ui.hint.TitleBarHintSetting(
                RuntimeEnvironment.getApplication().getSharedPreferences("hint-golden-${dark}", android.content.Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            )
            captureRoboImage("src/test/snapshots/first-run-hint-chat-${if (dark) "graphite" else "paper"}.png") {
                KuddeTheme(dark = dark) {
                    ChatScreen(header, actions, poll(), ChatState(), source, { now }, onTerminal = {}, onPick = {}, onSend = {},
                        animate = false, onChanges = {}, map = TitleBarFixtures.pricingMap, onMap = {}, hint = hint)
                }
            }
        }
    }

    @Test
    fun thinkingUpdate() = capture(
        "update",
        poll(rows = rows.take(3) + row("150:0", "update", "The retry counter starts at the limit, so the loop never runs again; checking the test next.") + rows.drop(3)),
    )

    @Test
    fun noMessagesYet() = capture("empty", poll(rows = emptyList(), found = ChatFound.EMPTY, used = null))

    @Test
    fun sending() = capture("sending", poll()) { sent("Also check the upload size limit", ago = 1_000, images = 2) }

    @Test
    fun queued() = capture("queued", poll(status = "working", queued = listOf("Then push it"))) {
        sent("Then push it", ago = 20_000, status = "working", queued = true)
    }

    @Test
    fun notArrived() = capture("not-arrived", poll()) { sent("Run the tests again", ago = 31_000) }

    @Test
    fun waitingLine() = capture("waiting", poll()) {
        // The screen shows the /usage dialog in place of the input box.
        sent("/usage", ago = 4_000).apply { sawScreen("claude", listOf("   Esc to cancel"), now) }
    }

    @Test
    fun refusedSend() = capture("refused", poll(status = "blocked")) {
        ChatState().apply {
            draft = "Use three retries"
            refusal = refusalOf(ChatRefusal.Waiting)
        }
    }

    /** A live turn: the running command shimmers and the working line sits at the bottom. */
    @Test
    fun working() = capture("working", poll(status = "working", rows = rows + row("1800:0", "tools", calls = listOf(call("Bash", "Check the build", done = false, out = "")))))

    @Test
    fun toolSheet() = capture("sheet", poll()) { ChatState().apply { sheet = "140:0" } }

    @Test
    fun toolDetail() = capture("detail", poll()) { ChatState().apply { sheet = "140:0"; detail = 2 } }

    private val withImages = listOf(
        row("10:0", "user", "The login button sits too low on this phone. Fix it?", images = listOf(img("log:s:100:0"), img("log:s:200:0"))),
        row("90:0", "said", "Taking a screenshot of the current screen first."),
        row("140:0", "tools", calls = listOf(call("Bash", "Take a screenshot"), call("Read", "Read shots/login.png", images = listOf(img("log:s:300:0"))))),
        row("300:0", "said", "The button is pushed down by the keyboard inset."),
    )

    @Test
    fun images() = capture("images", poll(rows = withImages))

    @Test
    fun viewer() = capture("viewer", poll(rows = withImages)) { ChatState().apply { viewer = Viewer("140:0", "log:s:300:0") } }

    @Test
    fun imageNotAvailable() = capture("image-missing", poll(rows = withImages + row("400:0", "user", "And this one?", images = listOf(img("missing")))))

    @Test
    fun degraded() = capture("degraded", poll(health = ChatHealth.Degraded))

    @Test
    fun broken() = capture("broken", poll(health = ChatHealth.Broken("message records renamed")))

    @Test
    fun exited() = capture("exited", poll(exited = true, status = "", found = ChatFound.NONE))

    @Test
    fun failedRead() = capture("problem", poll(problem = "Can't read new messages; retrying"))

    @Test
    fun looking() = capture("looking", null)

    @Test
    fun noConversation() = capture("none", poll(rows = emptyList(), found = ChatFound.MISSED, used = null))

    @Test
    fun attached() = capture("attach", poll(rows = withImages)) {
        ChatState().apply {
            draft = "Same bug here"
            attached = listOf(Attachment("a.png", ByteArray(0), shots.getValue("log:s:100:0")), Attachment("b.png", ByteArray(0), shots.getValue("log:s:200:0")))
        }
    }
}
