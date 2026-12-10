package dev.kudde.android.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import java.time.Duration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.terminal.liveScreen
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.TermPhase

// waiting-rows (issue 39), tasks 2.1 and 2.2: the terminal's bottom rows under
// a slash command's waiting line (chat-view delta "The waiting line shows the
// terminal's bottom rows"; design D1 to D3).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatWaitRowsTest {
    private val now = 100_000L

    // ---- 2.1 rows

    @Test
    fun theLast16RowsAfterTheBlankRowsAtTheBottom() {
        val screen = (1..20).map { "row $it" } + listOf("", "   ", "")
        assertEquals((5..20).map { "row $it" }, bottomRows(screen))
    }

    @Test
    fun fewerRowsWhenTheScreenHasFewer() {
        val screen = listOf("● Done.", "", "  Select model", "❯ 1. Fast", "", "", "")
        assertEquals("a blank row between rows stays", listOf("● Done.", "", "  Select model", "❯ 1. Fast"), bottomRows(screen))
        assertEquals(emptyList<String>(), bottomRows(listOf("", " ", "")))
        assertEquals(emptyList<String>(), bottomRows(emptyList()))
    }

    @Test
    fun theRowsAreTheOnesTheWaitDecisionRead() {
        val p = pendingFor(1, "/model", 0, emptyList(), "idle", now = 0).typed(0)
        val dialog = p.boxSeen("claude", claudePicker, now = 3_200)
        assertTrue("the decision this read keeps the line", dialog.showsWait(now = 3_200))
        assertEquals(bottomRows(claudePicker), dialog.waitRows.map(WaitRow::text))
        // A look before the three seconds counts for nothing: no rows from it either.
        val early = p.boxSeen("claude", claudePicker, now = 1_500)
        assertEquals(emptyList<String>(), early.waitRows.map(WaitRow::text))
        // The next look is the one the rows follow.
        val moved = dialog.boxSeen("claude", claudeMoved, now = 4_000)
        assertTrue(moved.showsWait(now = 4_000))
        assertEquals(bottomRows(claudeMoved), moved.waitRows.map(WaitRow::text))
        // Through the chat's state, as the poll feeds it.
        val s = ChatState().apply {
            val sent = sent("/model", 0, emptyList(), "idle", 0)
            update(sent.id) { it.typed(0) }
            sawScreen("codex", codexPicker, 3_500)
        }
        assertEquals(bottomRows(codexPicker), s.pending.single().waitRows.map(WaitRow::text))
    }

    @Test
    fun changesAboveTheDisplayedRowsDoNotReplacePendingState() {
        val screen = (1..25).map { "row $it" } + listOf("", " ")
        val state = sent(screen = screen)
        val before = state.pending
        assertEquals(screen.subList(9, 25), before.single().waitRows.map(WaitRow::text))

        state.sawScreen("claude", listOf("changed above the panel") + screen.drop(1), now + 500)
        assertSame("only the displayed rows are held and compared", before, state.pending)
    }

    @Test
    fun theScreenIsLiveOnlyWhileAttached() {
        assertTrue(liveScreen(TermPhase.Watching))
        assertTrue(liveScreen(TermPhase.Typing))
        assertFalse("the machine is not connected", liveScreen(TermPhase.Waiting))
        assertFalse("reattaching", liveScreen(TermPhase.Attaching))
        assertFalse(liveScreen(TermPhase.Failed("refused")))
        assertFalse(liveScreen(TermPhase.Ended("exit 0")))
        assertFalse("before the first state", liveScreen(null))
    }

    // ---- 2.2 the panel

    private val header = TerminalHeader("model switch", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val noImages = object : ChatImageSource {
        override fun cached(key: String) = null
        override suspend fun load(key: String) = null
    }
    private val rows = listOf(ChatRow("10:0", "said", "Done.", "", emptyList(), emptyList()))
    private fun poll(agent: String = "claude") = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = agent, title = "Model switch", version = "2.1.330", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows,
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
    )

    private var controller: ActivityController<ComponentActivity>? = null
    private var screenAttachment by mutableStateOf<Any?>(standaloneWaitScreen)
    private var sends = 0
    private var terminals = 0

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** [text] sent [ago] ms before [now]; [screen] read at [now] when given. */
    private fun sent(text: String = "/model", ago: Long = 4_000, agent: String = "claude", screen: List<String>? = null) = ChatState().apply {
        val p = sent(text, 0, rows, "idle", now - ago)
        update(p.id) { it.typed(now - ago + 100) }
        if (screen != null) sawScreen(agent, screen, now)
    }

    private fun show(state: ChatState, agent: String = "claude"): ChatState {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent {
            KuddeTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(
                        header, actions, poll(agent), state, noImages, { now },
                        onTerminal = { terminals++ }, onPick = {}, onSend = { sends++ }, animate = false,
                        screenAttachment = screenAttachment,
                    )
                }
            }
        }
        idle()
        return state
    }

    /** Placement after a scroll is redone on a draw, which this surface never does by itself. */
    private fun drawn() {
        val view = controller!!.get().window.decorView
        view.draw(Canvas(Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)))
    }

    private fun allTexts() = semanticsNodes().flatMap { it.texts() }
    private fun rowNode(row: String): SemanticsNode? = semanticsNodes().firstOrNull { row in it.texts() }
    private fun showsRows(screen: List<String>) = bottomRows(screen).filter { it.isNotBlank() }.all { it in allTexts() }
    private fun showsNoRowOf(screen: List<String>) = bottomRows(screen).filter { it.isNotBlank() }.none { it in allTexts() }

    /** The panel: the one node that scrolls sideways. */
    private fun panel(): SemanticsNode {
        val sideways = semanticsNodes().filter { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
        assertEquals("one sideways scroll for all rows", 1, sideways.size)
        return sideways.single()
    }

    private fun top(n: SemanticsNode) = n.positionInRoot.y
    private fun bottom(n: SemanticsNode) = n.positionInRoot.y + n.size.height
    private fun left(n: SemanticsNode) = n.positionInRoot.x
    private fun right(n: SemanticsNode) = n.positionInRoot.x + n.size.width

    private val waitText = "Waiting for the terminal: /model may have opened a dialog there."

    @Test
    fun theRowsShowOnlyWithTheWaitingLine() {
        show(sent(ago = 2_000, screen = claudePicker))
        assertFalse("before 3 s: no line", waitText in allTexts())
        assertTrue("and no rows", showsNoRowOf(claudePicker))
        close()
        show(sent(screen = claudeIdle))
        assertFalse("a free box: no line", waitText in allTexts())
        assertTrue(showsNoRowOf(claudeIdle))
        close()
        show(sent(text = "Run the tests", screen = claudePicker))
        assertTrue("not a slash command: no rows", showsNoRowOf(claudePicker))
        close()
        show(sent(screen = claudePicker))
        assertTrue(waitText in allTexts())
        assertTrue("the picker's rows show under the line", showsRows(claudePicker))
        assertTrue("the chosen line marked as the terminal marks it", " ❯ 2. Steady                  Everyday work ✔" in allTexts())
    }

    @Test
    fun thePanelFollowsTheScreen() {
        val s = show(sent(screen = claudePicker))
        s.sawScreen("claude", claudeMoved, now + 500)
        idle()
        assertTrue(showsRows(claudeMoved))
        assertTrue("the mark moved down one line", " ❯ 3. Quick                   Short answers" in allTexts())
        assertFalse(" ❯ 2. Steady                  Everyday work ✔" in allTexts())
    }

    @Test
    fun theRowsGoWithTheLine() {
        val s = show(sent(screen = claudePicker))
        s.sawScreen("claude", claudeIdle, now + 500)
        idle()
        assertFalse(waitText in allTexts())
        assertTrue(showsNoRowOf(claudePicker))
        close()
        val d = show(sent(screen = claudePicker))
        semanticsNodes().first { "Dismiss" in it.texts() }.config[SemanticsActions.OnClick].action!!.invoke()
        idle()
        assertFalse(d.pending.single().showsWait(now))
        assertTrue("Dismiss takes the rows with the line", showsNoRowOf(claudePicker))
    }

    @Test
    fun theRowsHideWhileTheScreenIsNotLive() {
        val s = show(sent(screen = claudePicker))
        assertTrue(showsRows(claudePicker))
        screenAttachment = null
        idle()
        assertTrue("the line stays", waitText in allTexts())
        assertNotNull("with its button to the terminal", semanticsNodes().firstOrNull { "Show the terminal" in it.texts() })
        assertTrue("no stale copy", showsNoRowOf(claudePicker))
        val reattached = Any()
        screenAttachment = reattached
        idle()
        assertTrue("live again without a new decision: still no stale copy", showsNoRowOf(claudePicker))
        s.sawScreen("claude", claudeMoved, now + 500, reattached)
        idle()
        assertTrue("the next decision shows only the new rows", showsRows(claudeMoved))
        assertFalse(" ❯ 2. Steady                  Everyday work ✔" in allTexts())
    }

    @Test
    fun aTapOnTheRowsSendsNothing() {
        val s = show(sent(screen = claudePicker))
        val before = s.pending
        val row = rowNode(" ❯ 2. Steady                  Everyday work ✔")
        assertNotNull(row)
        for (r in bottomRows(claudePicker).filter { it.isNotBlank() }) assertFalse("\"$r\" takes no tap", rowNode(r)!!.clickable())
        assertFalse("nor does the panel", panel().clickable())
        // A real tap on the row's middle.
        val x = (left(row!!) + right(row)) / 2
        val y = (top(row) + bottom(row)) / 2
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(down, down, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            controller!!.get().window.decorView.dispatchTouchEvent(e)
            e.recycle()
            idle()
        }
        assertEquals("nothing sent", 0, sends)
        assertEquals("nothing opened", 0, terminals)
        assertSame("the wait is untouched", before, s.pending)
        assertEquals("", s.draft)
    }

    @Test
    fun aWideRowScrollsSidewaysWithAllRows() {
        val wide = (" │ 4. Custom model   " + "a model named in the settings file ".repeat(4)).take(117) + "end"
        assertEquals(120, wide.length)
        val screen = claudePicker.take(8) + wide + claudePicker.drop(8)
        show(sent(screen = screen))
        val p = panel()
        val w = rowNode(wide)
        assertNotNull("the wide row is one row, not wrapped", w)
        assertTrue("wider than the panel", w!!.size.width > p.size.width)
        val range = p.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(range.maxValue() > 0f)
        val shown = bottomRows(screen).filter { it.isNotBlank() }
        val before = shown.associateWith { left(rowNode(it)!!) }
        assertTrue(p.config[SemanticsActions.ScrollBy].action!!.invoke(range.maxValue(), 0f))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        drawn()
        val moved = shown.map { before.getValue(it) - left(rowNode(it)!!) }
        assertTrue("it moved: $moved", moved.first() > 0f)
        moved.forEach { assertEquals("all rows move together", moved.first(), it, 0.5f) }
        assertTrue("the end shows", right(rowNode(wide)!!) <= right(panel()) + 0.5f)
    }

    @Test
    @Config(qualifiers = "w412dp-h520dp-xhdpi")
    fun thePanelTakesAtMost45PercentStartingAtTheBottom() {
        val tall = (1..16).map { " ${it.toString().padStart(2)}. option $it" }
        show(sent(screen = tall))
        val list = semanticsNodes().first { it.config.getOrNull(SemanticsProperties.CollectionInfo) != null }
        panel()
        // The panel's height is its vertical scroll's: the one vertical scroll that is not the list.
        val p = semanticsNodes().single {
            it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.config.getOrNull(SemanticsProperties.CollectionInfo) == null
        }
        assertTrue("capped: ${p.size.height} of ${list.size.height}", p.size.height <= list.size.height * WAIT_ROWS_HEIGHT + 1f)
        assertTrue("it scrolls", p.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f)
        val last = rowNode(tall.last())!!
        val first = rowNode(tall.first())!!
        assertTrue("the last row shows", bottom(last) <= bottom(p) + 0.5f && top(last) >= top(p))
        assertTrue("the first is scrolled away above", top(first) < top(p))
    }

    @Test
    fun talkBackReadsTheRowsInOrderAfterTheLine() {
        show(sent(screen = claudePicker))
        val read = semanticsNodes().map { (it.descriptions() + it.texts()).joinToString(" | ") }.filter { it.isNotEmpty() }
        val line = read.indexOf(waitText)
        assertTrue(line >= 0)
        val want = bottomRows(claudePicker).filter { it.isNotBlank() }
        val at = want.map { read.indexOf(it) }
        assertTrue("each row is read on its own: $read", at.all { it > line })
        assertEquals("in the screen's order", at.sorted(), at)
        for (r in want) assertTrue(rowNode(r)!!.config.getOrNull(SemanticsProperties.InvisibleToUser) == null)
    }

    @Test
    fun codexsPickerShowsItsRows() {
        show(sent(agent = "codex", screen = codexPicker), agent = "codex")
        assertTrue(showsRows(codexPicker))
        assertTrue("its chosen line keeps Codex's mark", "› 2. astra-6.2               Careful reasoning" in allTexts())
    }

    companion object {
        /** Claude Code's model picker in place of its input box (invented content). */
        val claudePicker = listOf(
            "● Done.",
            "",
            "─".repeat(120),
            " Select model",
            " Switch between models. Applies to this session.",
            "",
            "   1. Default (recommended)   Balanced for most tasks",
            " ❯ 2. Steady                  Everyday work ✔",
            "   3. Quick                   Short answers",
            "",
            " Enter to confirm · Esc to exit",
            "",
            "",
        )

        /** The same picker after the person at the desk moved the choice down one line. */
        val claudeMoved = claudePicker.map {
            when {
                it.startsWith(" ❯ 2.") -> "   2. Steady                  Everyday work ✔"
                it.startsWith("   3.") -> " ❯ 3. Quick                   Short answers"
                else -> it
            }
        }

        /** Claude Code with its box free: no dialog. */
        val claudeIdle = listOf("● Done.", "", "─".repeat(120), "❯ ", "─".repeat(120), "  ? for shortcuts")

        /** Codex's model picker in place of its footer, moved one line off the current model (invented content). */
        val codexPicker = listOf(
            "› hello",
            "",
            "• Hello.",
            "",
            "  Select Model and Effort",
            "  Pick a model for this session.",
            "",
            "  1. sol-6.2 (current)       Everyday work",
            "› 2. astra-6.2               Careful reasoning",
            "  3. sol-6.2-mini            Short answers",
            "",
            "  Press enter to select or esc to go back",
            "",
        )
    }
}
