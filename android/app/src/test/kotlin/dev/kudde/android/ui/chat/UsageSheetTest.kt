package dev.kudde.android.ui.chat

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.focused
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.stateText
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.agent.AgentRouteScenario
import dev.kudde.android.ui.agent.FakeAgentChat
import dev.kudde.android.ui.agent.advanceBoth
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TitleBarFixtures
import dev.kudde.android.ui.theme.KuddeTheme
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatWindow
import uniffi.kudde_mobile.UsageNote

// usage-gauge task 4.3 (chat-view spec "The usage sheet shows the context and
// the plan limits", "Old limit readings are marked", the sheet's part of "The
// gauge and the sheet can be heard and reached", and the sheet's lines of
// "Claude Code's window and limits come from the usage sensor"; decisions.md
// 2026-12-02 on the sensor with no reading at all). Read from the merged
// semantics tree, as TalkBack gets it; what the sheet shows is read from the
// unmerged tree, where a row's parts stay visible. Goldens are in
// ChatScreenshotTest (usage-*).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class UsageSheetTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val reached = mutableListOf<String>()
    private val actions = TerminalActions(
        onBack = { reached += "back" }, onOpen = { reached += "open $it" }, onSwipe = { reached += "swipe"; false }, onPhoneGrid = { reached += "grid" },
    )
    private val images = object : ChatImageSource {
        override fun cached(key: String): ImageBitmap? = null
        override suspend fun load(key: String): ImageBitmap? = null
    }

    @After
    fun close() {
        RuntimeEnvironment.setFontScale(1f)
        controller.pause().stop().destroy()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Frames for [ms]: a settle or close animation runs to its end. */
    private fun frames(ms: Long = 1_000) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    // Thursday 26 November 2026, UTC: next Tuesday is 1 December.
    private val utc = ZoneId.of("UTC")
    private fun at(month: Int, day: Int, h: Int, m: Int) = ZonedDateTime.of(2026, month, day, h, m, 0, 0, utc).toEpochSecond()
    private fun today(h: Int, m: Int) = at(11, 26, h, m)
    private val tuesday7 = at(12, 1, 7, 0)
    private fun clock(h: Int, m: Int, is24h: Boolean = true) = UsageClock(today(h, m), utc, is24h, Locale.US)

    private val said = "The retry loop is fixed."
    private val rows = listOf(ChatRow("10:0", "said", said, "", emptyList(), emptyList()))

    private fun poll(
        agent: String = "codex",
        used: ULong? = 223_000u,
        window: ULong? = 475_000u,
        percent: UInt? = 47u,
        limits: List<ChatWindow> = listOf(ChatWindow(10_080u, 6.0, tuesday7)),
        at: Long? = today(14, 6),
        name: String? = null,
        note: UsageNote? = null,
        missing: Boolean = false,
    ) = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = agent, title = "", version = "", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows,
        gaugeUsed = used, gaugeWindow = window, gaugePercent = percent, limits = limits, limitsAt = at, limitsName = name,
        usageNote = note, sensorWindowMissing = missing, queued = emptyList(), timings = "",
    )

    // The render's three sheets.
    private val codex get() = poll()
    private val sensor get() = poll(
        agent = "claude", used = 283_000u, window = 1_000_000u, percent = 28u,
        limits = listOf(ChatWindow(300u, 41.0, today(15, 0)), ChatWindow(10_080u, 70.0, tuesday7)),
    )
    private val noSensor get() = poll(agent = "claude", used = 283_000u, window = null, percent = null, limits = emptyList(), at = null, note = UsageNote.SENSOR_OFF)

    private var shown by mutableStateOf<ChatPoll?>(null)
    private var now by mutableStateOf(clock(14, 7))

    private fun show(poll: ChatPoll, clock: UsageClock = clock(14, 7), open: Boolean = true, font: Float = 1f): ChatState {
        RuntimeEnvironment.setFontScale(font)
        val state = ChatState().apply { usageOpen = open }
        shown = poll
        now = clock
        activity.setContent {
            KuddeTheme(dark = true) {
                ChatScreen(TitleBarFixtures.apiTestsHeader, actions, shown, state, images, { 0L },
                    onTerminal = { reached += "terminal" }, onPick = { reached += "pick" }, onSend = { reached += "send" },
                    onOlder = { reached += "older" }, animate = false, onChanges = { reached += "changes" },
                    map = TitleBarFixtures.apiTestsMap, onMap = { reached += "map" }, onAnswer = { reached += "answer $it" },
                    machine = "workstation", usageClock = now)
            }
        }
        idle()
        return state
    }

    /** What the sheet shows, in order: every text from its title on. */
    private fun sheetTexts(): List<String> {
        val all = unmergedSemanticsNodes().flatMap { it.texts() }
        val from = all.indexOf("Usage")
        return if (from < 0) emptyList() else all.drop(from)
    }

    private fun assertInOrder(expected: List<String>, actual: List<String> = sheetTexts()) {
        var at = 0
        for (e in expected) {
            val i = actual.subList(at, actual.size).indexOf(e)
            assertTrue("\"$e\" in order in $actual", i >= 0)
            at += i + 1
        }
    }

    private fun rowNode(spoken: String): SemanticsNode = semanticsNodes().single { spoken in it.descriptions() }
    private fun bars(): Int = unmergedSemanticsNodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == USAGE_BAR }
    private fun pane(): SemanticsNode? = unmergedSemanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) != null }
    private fun messageTop(): Float = unmergedSemanticsNodes().first { n -> n.texts().any { said in it } }.boundsInWindow.top

    // --- "The usage sheet shows the context and the plan limits" ---

    @Test
    fun aCodexSheet() {
        show(codex)
        assertInOrder(listOf("Usage", "Codex on workstation", "Context", "223k of 475k tokens", "47% used", "Plan limits", "Week", "6% used", "Resets Tue 07:00"))
        assertEquals("one bar for the context, one for the week", 2, bars())
    }

    @Test
    fun aClaudeCodeSheetWithTheSensor() {
        show(sensor)
        assertInOrder(
            listOf(
                "Usage", "Claude Code on workstation", "Context", "283k of 1M tokens", "28% used", "Plan limits",
                "5 hours", "41% used", "Resets 15:00", "Week", "70% used", "Resets Tue 07:00",
            ),
        )
        assertEquals(3, bars())
    }

    @Test
    fun windowsAreNamedFromTheirLength() {
        show(poll(limits = listOf(300u, 10_080u, 120u, 2_880u).map { ChatWindow(it, 10.0, tuesday7) }))
        assertInOrder(listOf("5 hours", "Week", "2 hours", "2 days"))
    }

    @Test
    fun aNamedCodexLimit() {
        show(poll(name = "Turbo"))
        assertInOrder(listOf("Plan limits", "Week · Turbo", "6% used"))
        assertNotNull(rowNode("Week · Turbo, 6% used, resets at Tue 07:00"))
    }

    @Test
    fun theSheetFollowsANewReadingWithoutClosing() {
        val state = show(codex)
        assertInOrder(listOf("223k of 475k tokens", "47% used"))
        shown = poll(used = 250_000u, percent = 53u)
        idle()
        assertTrue(state.usageOpen)
        assertInOrder(listOf("250k of 475k tokens", "53% used"))
        assertFalse("47% used" in sheetTexts())
    }

    @Test
    fun backClosesTheSheetAndLeavesTheChatAsItWas() {
        show(codex, open = false)
        val top = messageTop()
        val state = show(codex)
        activity.onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse(state.usageOpen)
        assertNull("the sheet is gone", pane())
        assertEquals("the chat at the same place", top, messageTop())
        assertEquals("nothing reached the terminal", emptyList<String>(), reached)
    }

    @Test
    fun aTapAboveTheSheetClosesIt() {
        show(codex, open = false)
        val top = messageTop()
        val state = show(codex)
        val above = pane()!!.boundsInWindow.top / 2
        tap(activity.window.decorView.width / 2f, above)
        assertFalse(state.usageOpen)
        assertEquals(top, messageTop())
        assertEquals(emptyList<String>(), reached)
    }

    @Test
    fun aTapOnTheSheetKeepsItOpen() {
        val state = show(codex)
        val sheet = pane()!!.boundsInWindow
        tap(sheet.center.x, sheet.center.y)
        assertTrue(state.usageOpen)
    }

    @Test
    fun aSwipeDownClosesTheSheet() {
        show(codex, open = false)
        val top = messageTop()
        val state = show(codex)
        val sheet = pane()!!.boundsInWindow
        drag(sheet.center.x, sheet.top + 20f, sheet.top + 20f + sheet.height * 0.8f)
        frames()
        assertFalse(state.usageOpen)
        assertEquals(top, messageTop())
        assertEquals(emptyList<String>(), reached)
    }

    @Test
    fun aShortPullSpringsBack() {
        val state = show(codex)
        val sheet = pane()!!.boundsInWindow
        drag(sheet.center.x, sheet.top + 20f, sheet.top + 40f, steps = 20, stepMs = 40)
        frames()
        assertTrue(state.usageOpen)
        assertEquals(sheet, pane()!!.boundsInWindow)
    }

    @Test
    fun nothingToActOn() {
        // Spec "Nothing to act on": a Codex token count with credits ("12.50") and a plan type
        // ("team"). The hub's poll of it carries neither (usage_tests.rs,
        // codex_credits_and_plan_type_never_reach_the_poll): one weekly window, no limit name.
        show(poll(limits = listOf(ChatWindow(10_080u, 6.0, tuesday7)), name = null))
        assertInOrder(listOf("Plan limits", "Week", "6% used"))
        val texts = sheetTexts().joinToString(" ").lowercase()
        for (word in listOf("credit", "12.50", "balance", "spend", "plan type", "team", "buy", "reset now")) assertFalse(word, word in texts)
        assertTrue(
            "no button in the sheet, and the chat behind is not reachable",
            semanticsNodes().none { it.config.getOrNull(SemanticsActions.OnClick) != null },
        )
    }

    // --- "Old limit readings are marked" ---

    @Test
    fun aFreshReadingHasNoAsOfLine() {
        show(codex, clock(14, 9))
        assertInOrder(listOf("Plan limits", "Week", "6% used"))
        assertTrue(sheetTexts().none { it.startsWith("As of") })
    }

    @Test
    fun anOldReading() {
        show(poll(at = today(14, 2)), clock(15, 30))
        assertInOrder(listOf("Plan limits", "As of 14:02", "Week", "6% used"))
    }

    @Test
    fun anAsOfLineInTwelveHourForm() {
        show(poll(at = today(14, 2)), clock(15, 30, is24h = false))
        assertInOrder(listOf("Plan limits", "As of 2:02 PM"))
    }

    @Test
    fun pastTheReset() {
        show(poll(agent = "claude", limits = listOf(ChatWindow(300u, 92.0, today(15, 0))), at = today(15, 10)), clock(15, 20))
        assertInOrder(listOf("Plan limits", "5 hours", "Reset at 15:00, no reading since"))
        assertFalse("no share", "92% used" in sheetTexts())
        assertEquals("only the context's bar", 1, bars())
        assertNotNull(rowNode("5 hours, reset at 15:00, no reading since"))
    }

    @Test
    fun aNewerReadingAfterTheReset() {
        show(poll(agent = "claude", limits = listOf(ChatWindow(300u, 92.0, today(15, 0))), at = today(15, 10)), clock(15, 20))
        shown = poll(agent = "claude", limits = listOf(ChatWindow(300u, 3.0, today(20, 0))), at = today(15, 20))
        idle()
        assertInOrder(listOf("5 hours", "3% used", "Resets 20:00"))
        assertEquals(2, bars())
    }

    @Test
    fun aWindowWithoutAResetKeepsItsBarAndShare() {
        // Spec "A window without a reset"; check 194: a reset that cannot be shown is left out the same way.
        for (reset in listOf<Long?>(null, Long.MAX_VALUE)) {
            show(poll(limits = listOf(ChatWindow(10_080u, 20.0, reset))))
            assertInOrder(listOf("Plan limits", "Week", "20% used"))
            assertTrue("no reset line for $reset", sheetTexts().none { it.startsWith("Resets") || it.startsWith("Reset at") })
            assertEquals(2, bars())
        }
    }

    // --- The sheet's notes (sensor requirement, decision of 2 December) ---

    @Test
    fun codexWithoutLimitsSaysSo() {
        show(poll(limits = emptyList(), at = null, note = UsageNote.CODEX_NOT_YET))
        assertInOrder(listOf("Context", "223k of 475k tokens", "47% used", "Plan limits", "Codex has not reported its limits yet."))
    }

    @Test
    fun claudeCodeWithoutTheSensor() {
        show(noSensor)
        assertInOrder(
            listOf(
                "Claude Code on workstation", "Context", "283k tokens used", "The window size comes with the usage sensor.", "Plan limits",
                "Claude Code shares its limits only with its status line. Run kudde-push usage on at the machine to see them here.",
            ),
        )
        assertEquals("no bar without a share", 0, bars())
    }

    @Test
    fun aSensorWithoutLimitsInThePayload() {
        show(poll(agent = "claude", used = 283_000u, window = 1_000_000u, percent = 28u, limits = emptyList(), at = null, note = UsageNote.SENSOR_NO_LIMITS))
        assertInOrder(listOf("283k of 1M tokens", "28% used", "Plan limits", "This Claude Code does not report its limits to its status line."))
        assertTrue(sheetTexts().none { it.startsWith("No window size") || it.startsWith("The window size") })
    }

    @Test
    fun aSensorWithNoReadingForThisSession() {
        show(
            poll(
                agent = "claude", used = 283_000u, window = null, percent = null,
                limits = listOf(ChatWindow(300u, 41.0, today(15, 0))), at = today(14, 5), missing = true,
            ),
        )
        assertInOrder(
            listOf(
                "Context", "283k tokens used",
                "No window size for this session yet. It comes when Claude Code draws its status line, unless this project sets its own.",
                "Plan limits", "5 hours", "41% used",
            ),
        )
        assertFalse(sheetTexts().contains("The window size comes with the usage sensor."))
    }

    @Test
    fun aReadingOfThisSessionWithoutAWindowSizeShowsTheTokensOnly() {
        // Review 206: the session's own reading holds limits but no window size. The hub sets no
        // "missing" flag for it (usage_tests.rs), and the context shows the tokens used and no other line.
        show(poll(agent = "claude", used = 283_000u, window = null, percent = null, limits = listOf(ChatWindow(300u, 41.0, today(15, 0))), at = today(14, 5)))
        val texts = sheetTexts()
        val context = texts.subList(texts.indexOf("Context") + 1, texts.indexOf("Plan limits"))
        assertEquals("the tokens used and no other line", listOf("283k tokens used"), context)
        assertInOrder(listOf("Plan limits", "5 hours", "41% used"))
    }

    @Test
    fun aSensorWithNoReadingAtAll() {
        // decisions.md 2026-12-02: the tokens only, and the limits section's note.
        show(poll(agent = "claude", used = 283_000u, window = null, percent = null, limits = emptyList(), at = null, note = UsageNote.SENSOR_NO_READING, missing = true))
        val texts = sheetTexts()
        val context = texts.subList(texts.indexOf("Context") + 1, texts.indexOf("Plan limits"))
        assertEquals("the tokens used and no other line", listOf("283k tokens used"), context)
        assertInOrder(listOf("Plan limits", "No reading yet. It comes when Claude Code draws its status line, unless this project sets its own."))
    }

    // --- "The gauge and the sheet can be heard and reached" ---

    @Test
    fun theSheetIsHeardAsUsageAndTakesTheFocus() {
        show(codex)
        assertEquals("Usage", pane()?.config?.getOrNull(SemanticsProperties.PaneTitle))
        val focused = unmergedSemanticsNodes().singleOrNull { it.focused() }
        assertNotNull("the focus moved into the sheet", focused)
        assertEquals(listOf("Usage"), focused!!.texts())
    }

    @Test
    fun theFocusMovesFromTheMessageBoxIntoTheSheet() {
        val state = show(codex, open = false)
        val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
        field.config[SemanticsActions.RequestFocus].action!!.invoke()
        idle()
        assertTrue(unmergedSemanticsNodes().any { it.focused() && it.config.getOrNull(SemanticsActions.SetText) != null })
        val ring = ringNode().boundsInWindow
        tap(ring.center.x, ring.center.y)
        assertTrue(state.usageOpen)
        assertEquals(listOf("Usage"), unmergedSemanticsNodes().single { it.focused() }.texts())
    }

    @Test
    fun eachRowIsOneNode() {
        show(sensor, clock(14, 7))
        for (spoken in listOf("5 hours, 41% used, resets at 15:00", "Week, 70% used, resets at Tue 07:00")) {
            val row = rowNode(spoken)
            assertTrue("$spoken: nothing inside is read on its own", row.children.isEmpty())
            assertTrue(row.texts().isEmpty())
        }
        // The row's parts are not stops of their own.
        assertTrue(semanticsNodes().none { n -> n.texts().any { it == "5 hours" || it == "41% used" || it == "Resets 15:00" } })
    }

    @Test
    fun aPassedRowIsHeardWithItsReset() {
        show(sensor, clock(15, 24))
        assertNotNull(rowNode("5 hours, reset at 15:00, no reading since"))
        assertNotNull(rowNode("Week, 70% used, resets at Tue 07:00"))
    }

    @Test
    @Config(qualifiers = "w412dp-h420dp-xhdpi")
    fun theSheetScrollsToItsLastRowAtTheLargestFont() {
        // Two windows, the context and a named limit, at 2x on a 412 dp phone that is short.
        show(sensor.copy(limitsName = "Turbo"), clock(14, 7), font = 2f)
        val last = "Week · Turbo, 70% used, resets at Tue 07:00"
        val scroller = semanticsNodes().single { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        val sheet = pane()!!.boundsInWindow
        assertTrue("the sheet stays below the top", sheet.top >= 0f)
        assertTrue(scroller.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 10_000f))
        idle()
        val row = rowNode(last).boundsInWindow
        val view = scroller.boundsInWindow
        assertTrue("the last row is in view: $row in $view", row.top >= view.top - 0.5f && row.bottom <= view.bottom + 0.5f)
    }

    @Test
    fun theSheetHasNoControlUnder48dp() {
        // Its ways to act are Back, a tap above and a swipe down on its handle; the handle and any
        // control it gains must be 48 dp to the touch.
        show(sensor)
        val px = 48 * activity.resources.displayMetrics.density - 0.5f
        val sheet = pane()!!.boundsInWindow
        val handle = unmergedSemanticsNodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == USAGE_HANDLE }
        assertEquals("the drag handle is a control of the sheet", 1, handle.size)
        val controls = handle + semanticsNodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInWindow.overlaps(sheet) }
        assertTrue("controls to measure", controls.isNotEmpty())
        for (c in controls) {
            val b = c.boundsInWindow
            assertTrue("${c.config} is ${b.width} x ${b.height} px, at least $px", b.width >= px && b.height >= px)
        }
    }

    @Test
    fun theChatBehindIsHiddenFromAScreenReaderWhileTheSheetShows() {
        val state = show(codex, open = false)
        fun chatHeard() = semanticsNodes().any { n -> n.texts().any { said in it } }
        fun barHeard() = semanticsNodes().any { it.stateText()?.startsWith("Context, ") == true }
        assertTrue(chatHeard() && barHeard())
        state.usageOpen = true
        idle()
        assertNotNull(pane())
        assertFalse("the messages are not read behind the sheet", chatHeard())
        assertFalse("nor the title bar", barHeard())
        activity.onBackPressedDispatcher.onBackPressed()
        idle()
        assertNull(pane())
        assertTrue("both are read again once it closes", chatHeard() && barHeard())
    }

    // --- The route: Back closes the sheet first, and the hub knows while it is open ---

    // Review 206: the hub reads limits only while the sheet shows, so every way the sheet goes
    // reaches it, and a new route tells it what shows rather than trusting an older route.

    /** The route's chat at 283k tokens, shown, with the sheet opened by a finger on the ring. */
    private fun AgentRouteScenario.openedByTouch(): FakeAgentChat {
        val chat = rig.ports.chat(rig.key)
        chat.current = chat.current.copy(gaugeUsed = 283_000u, rows = rows)
        show(chat = true)
        val ring = ringNode().boundsInWindow
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, ring.center.x, ring.center.y, down)
        touch(MotionEvent.ACTION_UP, ring.center.x, ring.center.y, down)
        rig.await("the hub is told the sheet opened") { chat.usageOpens.lastOrNull() == true }
        assertTrue(state.usageOpen)
        rig.frames()
        draw()
        assertEquals("its title shows", "Usage", pane()?.config?.getOrNull(SemanticsProperties.PaneTitle))
        return chat
    }

    /** Waits out every call on its way, then gives what the hub was told after its last opening. */
    private fun AgentRouteScenario.toldAfterOpening(chat: FakeAgentChat): List<Boolean> {
        rig.advanceBoth(300)
        val told = chat.usageOpens.toList()
        return told.drop(told.indexOf(true) + 1)
    }

    @Test
    fun theRouteTellsTheHubAndBackClosesTheSheetFirst() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        it.back()
        assertFalse("Back closed the sheet", it.state.usageOpen)
        assertEquals("and stayed in the chat", it.rig.key, it.rig.home.openKey)
        it.rig.await("the hub is told the sheet closed") { chat.usageOpens.lastOrNull() == false }
        assertEquals("a new route tells what shows first: no sheet", listOf(false, true, false), chat.usageOpens.toList())
    }

    @Test
    fun aTapOnTheRingOpensTheSheetAndSendsNothingToTheSession() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        it.rig.advanceBoth(300)
        assertEquals("nothing reached the session through the chat", emptyList<String>(), chat.sent.toList())
        val typed = it.rig.ports.opens.flatMap { o -> o.view.calls }.filter { c -> listOf("paste", "type", "tap", "click", "backspace", "interrupt").any(c::startsWith) }
        assertEquals("nor through the terminal", emptyList<String>(), typed)
    }

    @Test
    fun dismissedThenLeftBeforeTheCloseIsToldTheHubHearsIt() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        // Back and leaving the agent in one go, with no frame between them.
        it.back(frames = false)
        it.rig.home.close()
        it.rig.frames()
        it.rig.await("the close reaches the hub") { chat.usageOpens.lastOrNull() == false }
        assertFalse(it.state.usageOpen)
        val told = it.toldAfterOpening(chat)
        assertTrue("$told: closed, never opened again", told.isNotEmpty() && told.none { open -> open })
    }

    @Test
    fun leavingTheChatWithTheSheetOpenClosesIt() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        it.rig.home.close()
        it.rig.frames()
        it.rig.await("the hub is told the sheet went") { chat.usageOpens.lastOrNull() == false }
        assertFalse("the sheet does not wait for the return", it.state.usageOpen)
        // Coming back opens the chat, not the sheet, and the hub hears no opening.
        it.rig.home.open(it.rig.key)
        it.rig.advanceBoth(300)
        assertNull(pane())
        assertTrue("no true for a sheet nobody sees", it.toldAfterOpening(chat).none { open -> open })
    }

    @Test
    fun theBackgroundTellsTheHubAndKeepsTheSheet() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        it.controller!!.pause().stop()
        it.rig.await("the hub is told nobody sees the sheet") { chat.usageOpens.lastOrNull() == false }
        assertTrue("the sheet stays for the return", it.state.usageOpen)
        it.controller!!.start().resume()
        it.rig.await("the hub is told it is seen again") { chat.usageOpens.lastOrNull() == true }
        it.rig.frames()
        it.draw()
        assertEquals("Usage", pane()?.config?.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(listOf(false, true), it.toldAfterOpening(chat))
    }

    @Test
    fun aRotationKeepsTheSheet() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        it.recreate()
        it.rig.await("the rebuilt route tells the hub the sheet is seen") {
            chat.usageOpens.toList().let { told -> told.size > 2 && told.last() }
        }
        assertTrue(it.state.usageOpen)
        assertEquals("the sheet shows in the rebuilt screen", "Usage", pane()?.config?.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals("closed while the screen was rebuilt, then open", listOf(false, true), it.toldAfterOpening(chat))
    }

    @Test
    fun aPollThatSwitchesToTheTerminalClosesTheSheet() = AgentRouteScenario().use {
        // Check 215: Usage opened before the first poll is answered; that poll finds no
        // conversation and switches the view to the terminal, whose stack stops the chat first.
        // With motion, as on a phone: the outgoing chat is stopped before it is disposed.
        android.provider.Settings.Global.putFloat(activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val chat = it.rig.ports.chat(it.rig.key)
        chat.current = chat.current.copy(answered = false, gaugeUsed = 283_000u, rows = rows)
        it.show(chat = true)
        val ring = ringNode().boundsInWindow
        val down = SystemClock.uptimeMillis()
        it.touch(MotionEvent.ACTION_DOWN, ring.center.x, ring.center.y, down)
        it.touch(MotionEvent.ACTION_UP, ring.center.x, ring.center.y, down)
        it.rig.await("the hub is told the sheet opened") { chat.usageOpens.lastOrNull() == true }
        chat.current = chat.current.copy(answered = true, found = ChatFound.NONE)
        it.rig.await("the terminal shows, the hub is told the sheet went") { ringNode0() == null && chat.usageOpens.lastOrNull() == false }
        it.rig.advanceBoth(1_000)
        assertFalse("the sheet went with the chat", it.state.usageOpen)
        // The conversation turns up: the terminal offers Chat again, and a tap reopens it.
        chat.current = chat.current.copy(found = ChatFound.FOUND)
        it.rig.await("the switch offers the chat") { nodeSaying("Chat") != null }
        it.tap("Chat")
        it.rig.advanceBoth(1_000)
        assertNotNull("the chat is back", ringNode0())
        assertNull("the chat comes back without the sheet", pane())
        assertTrue(it.toldAfterOpening(chat).none { open -> open })
    }

    @Test
    fun aNewRouteDoesNotTrustAnOpenHub() = AgentRouteScenario().use {
        // The hub still holds an opening an earlier route told it; this route shows no sheet.
        val chat = it.rig.ports.chat(it.rig.key)
        chat.current = chat.current.copy(gaugeUsed = 283_000u)
        chat.setUsageOpen(true)
        it.show(chat = true)
        it.rig.await("the route tells it the sheet is closed") { chat.usageOpens.toList() == listOf(true, false) }
    }

    @Test
    fun theSheetGoingWithTheGaugeIsToldToTheHub() = AgentRouteScenario().use {
        val chat = it.openedByTouch()
        chat.current = chat.current.copy(gaugeUsed = null)
        it.rig.await("the poll without a token count closes the sheet's reading") { chat.usageOpens.lastOrNull() == false }
        assertNull(pane())
    }

    private fun ringNode0(): SemanticsNode? = semanticsNodes().singleOrNull { it.stateText()?.startsWith("Context, ") == true }

    private fun ringNode(): SemanticsNode = semanticsNodes().single { it.stateText()?.startsWith("Context, ") == true }

    private fun send(e: MotionEvent) {
        activity.window.decorView.dispatchTouchEvent(e)
        e.recycle()
        idle()
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        send(MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, x, y, 0))
        frames(400)
    }

    private fun drag(x: Float, y0: Float, y1: Float, steps: Int = 12, stepMs: Long = 10) {
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y0, 0))
        for (i in 1..steps) send(MotionEvent.obtain(down, down + i * stepMs, MotionEvent.ACTION_MOVE, x, y0 + (y1 - y0) * i / steps, 0))
        send(MotionEvent.obtain(down, down + (steps + 1) * stepMs, MotionEvent.ACTION_UP, x, y1, 0))
    }

    private fun Rect.overlaps(o: Rect) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}
