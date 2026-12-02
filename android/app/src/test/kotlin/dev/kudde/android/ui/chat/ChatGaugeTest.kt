package dev.kudde.android.ui.chat

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.role
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.stateText
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.testing.windowRoots
import dev.kudde.android.ui.terminal.SessionFixture
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalInputHandle
import dev.kudde.android.ui.terminal.TerminalScreen
import dev.kudde.android.ui.terminal.TerminalScreenState
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.terminal.TerminalUi
import dev.kudde.android.ui.terminal.TitleBarFixtures
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.kuddeColors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow

// spaces spec, "The title bar keeps a place for the context gauge" (design
// D10): the chat's bar holds the gauge with the map, the switch and the menu
// button, in the render's order (terminal-map: gauge, map, switch, menu); a
// chat without a token count has no gauge and no empty place where it would
// be; the terminal's bar has none.
//
// usage-gauge, task 4.2 (chat-view spec "A context gauge shows in the top
// bar", "The context gauge is a small ring", "The gauge and the sheet can be
// heard and reached"): the gauge is a ring, one node with its spoken value,
// a button with the action "Show usage", 48 dp to the touch, range
// information only with a share; a tap opens the usage sheet, puts no line
// under the bar and sends nothing to the terminal. Goldens of the ring are in
// ChatScreenshotTest (chat-ring-*).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatGaugeTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    /** Everything the chat screen could hand on towards the terminal session, counted. */
    private val reached = mutableListOf<String>()
    private val actions = TerminalActions(
        onBack = { reached += "back" }, onOpen = { reached += "open $it" }, onSwipe = { reached += "swipe"; false }, onPhoneGrid = { reached += "grid" },
    )
    private val images = object : ChatImageSource {
        override fun cached(key: String): ImageBitmap? = null
        override suspend fun load(key: String): ImageBitmap? = null
    }
    private val map = "Tab overview, terminal 1 of 3"

    @After
    fun close() {
        controller.pause().stop().destroy()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private val said = "The retry loop is fixed."
    private val rows = listOf(ChatRow("10:0", "said", said, "", emptyList(), emptyList()))

    private fun poll(used: ULong?, window: ULong? = null, percent: UInt? = null, agent: String = "claude") = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = agent, title = "", version = "", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows,
        gaugeUsed = used, gaugeWindow = window, gaugePercent = percent, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
    )

    private fun showChat(used: ULong?, window: ULong? = null, percent: UInt? = null, state: ChatState = ChatState()) {
        activity.setContent {
            KuddeTheme(dark = true) {
                ChatScreen(TitleBarFixtures.pricingHeader, actions, poll(used, window, percent), state, images, { 0L },
                    onTerminal = { reached += "terminal" }, onPick = { reached += "pick" }, onSend = { reached += "send" },
                    onOlder = { reached += "older" }, animate = false, onChanges = { reached += "changes" },
                    map = TitleBarFixtures.pricingMap, onMap = { reached += "map" }, onAnswer = { reached += "answer $it" })
            }
        }
        idle()
    }

    /** The ring: the one node that says how full the context is. */
    private fun ring(): SemanticsNode = semanticsNodes().single { it.stateText()?.startsWith("Context, ") == true }

    private fun rings() = semanticsNodes().filter { node ->
        node.stateText()?.startsWith("Context, ") == true || node.config.getOrNull(SemanticsActions.OnClick)?.label == "Show usage"
    }

    private fun SemanticsNode.range(): ProgressBarRangeInfo? = config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

    private fun showTerminal() {
        val ui = TerminalUi(TitleBarFixtures.pricing, TitleBarFixtures.pricingHeader, null, TitleBarFixtures.pricingMap)
        val session = TerminalSession(TitleBarFixtures.pricing) { it.run() }
        session.listener.onFrame(SessionFixture.frame(96, 44, wide = true, bottom = false))
        activity.setContent {
            KuddeTheme(dark = true) {
                TerminalScreen(ui, session, TerminalScreenState(), actions, TerminalInputHandle.None, composeFocus = false,
                    onChat = {}, onChanges = {}, onMap = {})
            }
        }
        idle()
    }

    private fun bounds(spoken: String): Rect =
        semanticsNodes().single { spoken in it.descriptions() || it.texts() == listOf(spoken) }.boundsInWindow

    @Test
    fun theChatsBarHoldsTheGaugeWithTheMapTheSwitchAndTheMenu() {
        showChat(used = 283_000u)
        val gauge = ring().boundsInWindow
        val onMap = bounds(map)
        val switch = bounds("Terminal")
        val menu = bounds("More options")
        assertTrue("gauge before the map", gauge.right <= onMap.left)
        assertTrue("map before the switch", onMap.right <= switch.left)
        assertTrue("the menu button last", switch.right <= menu.left)
    }

    @Test
    fun withoutATokenCountThereIsNoGaugeAndNoEmptyPlace() {
        showChat(used = null)
        assertTrue("no ring without a token count", rings().isEmpty())
        val chat = listOf(bounds(map), bounds("Terminal"), bounds("More options"))
        // The terminal's bar holds the same controls without a gauge: the chat's close up to the same places.
        showTerminal()
        val terminal = listOf(bounds(map), bounds("Chat"), bounds("More options"))
        assertEquals(terminal.map { it.left }, chat.map { it.left })
    }

    @Test
    fun theTerminalsBarHasNoGauge() {
        showTerminal()
        assertTrue("no ring in the terminal's bar", rings().isEmpty())
        assertTrue(semanticsNodes().none { node -> node.texts().any { it.endsWith("%") || it.endsWith("k") } })
    }

    // --- The ring (usage-gauge 4.2) ---

    @Test
    fun theRingIsOneButtonNodeSpokenWithItsShare() {
        // "A Codex session", "The ring heard": 223k of 475k.
        showChat(used = 223_000u, window = 475_000u, percent = 47u)
        val ring = ring()
        assertEquals("Context, 47% used", ring.stateText())
        assertEquals(Role.Button, ring.role())
        assertEquals("the action is named", "Show usage", ring.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertTrue("one node: nothing inside it is read on its own", ring.children.isEmpty())
        assertTrue("no text of its own beside the spoken value", ring.texts().isEmpty() && ring.descriptions().isEmpty())
        assertEquals("range information with a share", ProgressBarRangeInfo(47f, 0f..100f), ring.range())
        // Read once: no other node says the context's share or tokens.
        val others = semanticsNodes().filter { it.id != ring.id }
        assertTrue(others.none { n -> (n.texts() + n.descriptions() + listOfNotNull(n.stateText())).any { "47%" in it || "Context" in it } })
    }

    @Test
    fun noShareTextShowsInTheBar() {
        // "Filled to the share": the ring draws the share, the bar shows no "47%".
        showChat(used = 223_000u, window = 475_000u, percent = 47u)
        assertTrue(semanticsNodes().none { n -> n.texts().any { "47%" in it || "223k" in it } })
    }

    @Test
    fun withoutAShareTheRingSaysItsTokensAndCarriesNoRange() {
        // "A Claude Code session without the sensor", "Tokens only, heard".
        showChat(used = 283_000u)
        val ring = ring()
        assertEquals("Context, 283k tokens used", ring.stateText())
        assertEquals(Role.Button, ring.role())
        assertEquals("Show usage", ring.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertNull("no range information without a share", ring.range())
    }

    @Test
    fun aClaudeCodeShareFromTheSensorIsSpokenAsAShare() {
        // "A Claude Code session with the sensor": 283k of a 1,000,000 window.
        showChat(used = 283_000u, window = 1_000_000u, percent = 28u)
        assertEquals("Context, 28% used", ring().stateText())
        assertEquals(ProgressBarRangeInfo(28f, 0f..100f), ring().range())
    }

    @Test
    fun overTheWindowTheRingIsFullAndSpokenAsItIs() {
        // "Over the window": 230k of a 200,000 window.
        showChat(used = 230_000u, window = 200_000u, percent = 115u)
        assertEquals("Context, 115% used", ring().stateText())
        assertEquals("the range is full, not past its end", ProgressBarRangeInfo(100f, 0f..100f), ring().range())
    }

    @Test
    fun atExactlyTheWindowTheRingIsFull() {
        showChat(used = 200_000u, window = 200_000u, percent = 100u)
        assertEquals("Context, 100% used", ring().stateText())
        assertEquals(ProgressBarRangeInfo(100f, 0f..100f), ring().range())
    }

    // --- What Android gives TalkBack (202 F1): Compose 1.11.4 names a node with range
    // information a ProgressBar unless the ring says otherwise; the class, the range and the
    // click action are read together from the platform's node, not the Compose tree. ---

    private fun ringInfo(): AccessibilityNodeInfo {
        val ring = ring()
        val host = windowRoots().flatMap(::composeRoots).first { r -> r.semanticsOwner.rootSemanticsNode.id != -1 } as View
        return host.accessibilityNodeProvider!!.createAccessibilityNodeInfo(ring.id)!!
    }

    private fun AccessibilityNodeInfo.click(): AccessibilityNodeInfo.AccessibilityAction? =
        actionList.singleOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }

    @Test
    fun androidReadsTheRingWithAShareAsAButtonWithItsRange() {
        showChat(used = 223_000u, window = 475_000u, percent = 47u)
        val info = ringInfo()
        assertEquals("a button, not a progress bar", "android.widget.Button", info.className)
        assertEquals("Context, 47% used", info.stateDescription?.toString())
        val range = info.rangeInfo
        assertTrue("range information with a share", range != null)
        assertEquals(47f, range!!.current, 0f)
        assertEquals(0f, range.min, 0f)
        assertEquals(100f, range.max, 0f)
        assertEquals("one click action, named", "Show usage", info.click()?.label?.toString())
        assertTrue(info.isClickable)
    }

    @Test
    fun androidReadsTheRingWithoutAShareAsAButtonWithNoRange() {
        showChat(used = 283_000u)
        val info = ringInfo()
        assertEquals("android.widget.Button", info.className)
        assertEquals("Context, 283k tokens used", info.stateDescription?.toString())
        assertNull("no range information without a share", info.rangeInfo)
        assertEquals("Show usage", info.click()?.label?.toString())
    }

    @Test
    fun androidReadsTheRingOverTheWindowAsAButtonWithAFullRange() {
        showChat(used = 230_000u, window = 200_000u, percent = 115u)
        val info = ringInfo()
        assertEquals("android.widget.Button", info.className)
        assertEquals("Context, 115% used", info.stateDescription?.toString())
        assertEquals(100f, info.rangeInfo!!.current, 0f)
    }

    @Test
    fun theRingIsAtLeast48dpToTheTouch() {
        showChat(used = 283_000u)
        val px = 48 * activity.resources.displayMetrics.density
        val b = ring().boundsInWindow
        assertTrue("width ${b.width} px, at least $px", b.width >= px - 0.5f)
        assertTrue("height ${b.height} px, at least $px", b.height >= px - 0.5f)
    }

    /** A finger's tap on the ring's middle, through the window like any touch. */
    private fun tapRing() {
        val b = ring().boundsInWindow
        val down = SystemClock.uptimeMillis()
        for ((action, t) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 50)) {
            val e = MotionEvent.obtain(down, t, action, b.center.x, b.center.y, 0)
            activity.window.decorView.dispatchTouchEvent(e)
            e.recycle()
            idle()
        }
    }

    /** The sheet's title, where a screen reader and the eye find it. */
    private fun sheetTitleShows(): Boolean = semanticsNodes().any { it.texts() == listOf("Usage") }

    @Test
    fun aTapOpensTheSheetAndPutsNoLineUnderTheBar() {
        val state = ChatState()
        showChat(used = 223_000u, window = 475_000u, percent = 47u, state = state)
        // Read from the unmerged tree: the open sheet hides the chat from a screen reader (task 4.3).
        val before = unmergedSemanticsNodes().first { n -> n.texts().any { said in it } }.boundsInWindow
        assertFalse(state.usageOpen)
        assertFalse(sheetTitleShows())
        tapRing()
        assertTrue("the usage sheet is open", state.usageOpen)
        assertTrue("its title shows", sheetTitleShows())
        val after = unmergedSemanticsNodes().first { n -> n.texts().any { said in it } }.boundsInWindow
        assertEquals("no strip under the title bar moved the chat", before, after)
    }

    @Test
    fun aTapSendsNothingToTheTerminal() {
        val state = ChatState()
        state.draft = "Half a message"
        showChat(used = 283_000u, state = state)
        tapRing()
        assertTrue("the sheet opened", sheetTitleShows())
        assertEquals("nothing handed on towards the terminal", emptyList<String>(), reached)
        assertEquals("the draft stays in the box", "Half a message", state.draft)
        assertTrue("nothing pending", state.pending.isEmpty())
    }

    @Test
    fun theShareTakesTheWarningColoursByItsOwnShare() {
        // "Warning colours": the text colour below 80%, working from 80%, needs-you from 95%.
        for (theme in ThemeName.entries) {
            val c = kuddeColors(theme)
            assertEquals(c.fg, shareColor(0u, c))
            assertEquals(c.fg, shareColor(79u, c))
            assertEquals(c.working, shareColor(80u, c))
            assertEquals(c.working, shareColor(94u, c))
            assertEquals(c.blocked, shareColor(95u, c))
            assertEquals(c.blocked, shareColor(100u, c))
            assertEquals(c.blocked, shareColor(115u, c))
        }
    }
}
