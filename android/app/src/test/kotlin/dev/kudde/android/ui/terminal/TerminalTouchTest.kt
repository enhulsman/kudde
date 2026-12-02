package dev.kudde.android.ui.terminal

import dev.kudde.android.ui.agent.AgentHost
import dev.kudde.android.ui.agent.AgentRouteRig
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.click
import dev.kudde.android.testing.composeRoots
import androidx.compose.ui.text.AnnotatedString
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.connected
import dev.kudde.android.ui.agents.row
import dev.kudde.android.ui.agents.snapshot
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

// Touch on the terminal itself, through the real view hierarchy (terminal-view
// spec: "Scrollback with a way back to live", "Fit to width, zoom and pan"). The
// first phone round found the terminal ignoring drags in every mode while the
// screenshot tests and the layout maths passed, so these drive real
// MotionEvents into the activity.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class TerminalTouchTest {
    private var hostRig: AgentRouteRig? = null
    private val key = AgentKey("workstation", "t1")
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()

    /** Ends the screen, so its composition does not run on into later tests. */
    @After
    fun closeScreen() {
        try {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        } finally { hostRig?.close() }
    }
    private var hub = snapshot(machines = listOf(connected("workstation")), agents = listOf(row("t1", AgentAttention.WORKING)))
    private val opened = mutableListOf<AgentKey>()

    private fun idle() {
        hostRig?.frames() ?: shadowOf(Looper.getMainLooper()).idle()
    }

    /** The phone keyboard as the screen asks for it. */
    private class Keyboard : TerminalInputHandle {
        val asked = mutableListOf<String>()
        override fun show() {
            asked += "show"
        }

        override fun hide() {
            asked += "hide"
        }
    }

    private val keyboard = Keyboard()
    private val swipes = mutableListOf<String>()
    private val tabs = mutableListOf<String>()
    private lateinit var actions: TerminalActions

    /** [seed]: a desk-sized observer image shows instead of a live frame (live-sibling-panes). */
    private fun open(
        phase: TermPhase, cols: Int, rows: Int, typing: Boolean,
        keyBar: KeyBar = KeyBar.standard, onGrid: (GridSize) -> Unit = {}, seed: Boolean = false,
    ): Triple<FakeTerminalView, TerminalScreenState, TerminalSession> {
        val view = FakeTerminalView()
        val session = TerminalSession(key) { it.run() }
        session.attach(view)
        session.listener.onState(TermState(phase, cols.toUShort(), rows.toUShort()))
        if (seed) {
            session.showWatched(frameOf(96, 44, (0 until 44).associateWith { if (it == 0) cellsOf("desk seed") else emptyList() }))
            assertTrue(session.showingWatchedFrame)
        } else {
            session.listener.onFrame(SessionFixture.frame(cols, rows, wide = cols > 60, bottom = false))
        }
        val screen = TerminalScreenState().apply {
            this.typing = typing
        }
        // Built as AgentHost builds them, so a step reads this screen's compose text.
        actions = terminalActions(
            screen,
            onBack = {},
            onOpen = { opened += it },
            onSwipe = { swipes += if (it) "up" else "down"; true },
            onTab = { tabs += if (it) "next" else "previous"; true },
            onPhoneGrid = onGrid,
        )
        activity.setContent {
            KuddeTheme(dark = true) {
                TerminalScreen(terminalUi(hub, key, activity.resources), session, screen, actions, keyboard,
                    composeFocus = false, keyBar = keyBar)
            }
        }
        idle()
        return Triple(view, screen, session)
    }

    private fun send(event: MotionEvent) {
        activity.window.decorView.dispatchTouchEvent(event)
        event.recycle()
        idle()
    }

    /** One finger from ([x], [y0]) to ([endX], [y1]) in [steps] moves. */
    private fun drag(x: Float, y0: Float, y1: Float, steps: Int = 12, endX: Float = x) {
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y0, 0))
        for (i in 1..steps) {
            val y = y0 + (y1 - y0) * i / steps
            val currentX = x + (endX - x) * i / steps
            send(MotionEvent.obtain(down, down + i * 10L, MotionEvent.ACTION_MOVE, currentX, y, 0))
        }
        send(MotionEvent.obtain(down, down + (steps + 1) * 10L, MotionEvent.ACTION_UP, endX, y1, 0))
    }

    /** Two fingers on a horizontal line around ([cx], [cy]), spreading from [from] to [to] px apart. */
    private fun pinch(cx: Float, cy: Float, from: Float, to: Float, steps: Int = 12) {
        val down = SystemClock.uptimeMillis()
        val props = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun coords(gap: Float) = arrayOf(
            MotionEvent.PointerCoords().apply { x = cx - gap / 2; y = cy; pressure = 1f; size = 1f },
            MotionEvent.PointerCoords().apply { x = cx + gap / 2; y = cy; pressure = 1f; size = 1f },
        )
        fun event(t: Long, action: Int, count: Int, gap: Float) =
            MotionEvent.obtain(down, t, action, count, props, coords(gap), 0, 0, 1f, 1f, 0, 0, 0, 0)
        send(event(down, MotionEvent.ACTION_DOWN, 1, from))
        send(event(down + 5, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, from))
        for (i in 1..steps) {
            send(event(down + 5 + i * 10L, MotionEvent.ACTION_MOVE, 2, from + (to - from) * i / steps))
        }
        val end = down + 5 + (steps + 1) * 10L
        send(event(end, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, to))
        send(event(end + 5, MotionEvent.ACTION_UP, 1, to))
    }

    private val midX get() = activity.window.decorView.width / 2f
    private val midY get() = activity.window.decorView.height / 2f

    private fun scrolled(view: FakeTerminalView) = view.calls.filter { it.startsWith("scroll ") }.sumOf { it.removePrefix("scroll ").toInt() }

    // Review 148 LOW 3: typing has started but the shown attach has not painted yet, so the
    // desk-sized seed is what the person sees; a tap mapped with the phone's font would click
    // a cell that is not the one under the finger, so it clicks nothing.
    @Test
    fun aTapWhileTheDeskSeedShowsDuringTypingClicksNothing() {
        val (view, _, session) = open(TermPhase.Typing, 53, 40, typing = true, seed = true)
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, midX, midY, 0))
        send(MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, midX, midY, 0))
        assertTrue(session.showingWatchedFrame)
        assertTrue("calls: ${view.calls}", view.calls.none { it.startsWith("click") })
    }

    /** A complete phone-sized frame: the first one replaces the desk seed. */
    private fun phoneFrame() = frameOf(53, 40, (0 until 40).associateWith { if (it == 0) cellsOf("phone row") else emptyList() })

    // Review 153 F3: the press lands on the desk seed, then the phone's first complete frame
    // replaces it before the lift. The gesture began on desk content, so it still clicks nothing.
    @Test
    fun aTapThatStartsOnTheDeskSeedClicksNothingWhenThePhoneFrameArrivesBeforeTheLift() {
        val (view, _, session) = open(TermPhase.Typing, 53, 40, typing = true, seed = true)
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, midX, midY, 0))
        session.listener.onFrame(phoneFrame())
        idle()
        assertFalse(session.showingWatchedFrame)
        send(MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, midX, midY, 0))
        assertTrue("calls: ${view.calls}", view.calls.none { it.startsWith("click") })
    }

    // The latch is per gesture: once the phone frame shows, the next tap clicks its cell.
    @Test
    fun aTapAfterThePhoneFrameReplacedTheSeedClicks() {
        val (view, _, session) = open(TermPhase.Typing, 53, 40, typing = true, seed = true)
        tap(midX, midY)
        session.listener.onFrame(phoneFrame())
        idle()
        assertFalse(session.showingWatchedFrame)
        tap(midX, midY)
        assertEquals("calls: ${view.calls}", 1, view.calls.count { it.startsWith("click") })
    }

    @Test
    fun aDragDownWhileWatchingScrollsBackInHistory() {
        val (view, _, _) = open(TermPhase.Watching, 96, 44, typing = false)
        drag(midX, midY - 300f, midY + 300f)
        assertTrue("scroll calls: ${view.calls}", scrolled(view) < 0)
    }

    @Test
    fun aDragDownWhileTypingScrollsBackInHistory() {
        val (view, _, _) = open(TermPhase.Typing, 53, 40, typing = true)
        drag(midX, midY - 300f, midY + 300f)
        assertTrue("scroll calls: ${view.calls}", scrolled(view) < 0)
    }

    @Test
    fun aDragUpAfterScrollingBackGoesForward() {
        val (view, _, _) = open(TermPhase.Typing, 53, 40, typing = true)
        drag(midX, midY - 300f, midY + 300f)
        val back = scrolled(view)
        drag(midX, midY + 300f, midY - 300f)
        assertTrue("scroll calls: ${view.calls}", scrolled(view) > back)
    }

    /** A quick tap at ([x], [y]). */
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        send(MotionEvent.obtain(down, down + 30, MotionEvent.ACTION_UP, x, y, 0))
    }

    /** The terminal's top on screen: under the system bar and the title bar (one agent: no queue strip). */
    private fun terminalTop(): Float {
        val d = activity.resources.displayMetrics.density
        val bar = activity.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())?.top ?: 0
        return bar + KuddeLayout.terminalTitleHeight.value * d
    }

    @Test
    fun aTapWhileTypingOnlyClicksTheCellUnderTheFinger() {
        val (view, screen, _) = open(TermPhase.Typing, 53, 40, typing = true)
        val d = activity.resources.displayMetrics.density
        val font = KuddeType.terminalPhone.fontSize.value * d
        val padX = KuddeLayout.terminalPaddingX.value * d
        val padTop = KuddeLayout.terminalPaddingTop.value * d
        // the middle of cell (7, 3)
        val x = padX + font * TerminalMetrics.ADVANCE_EM * 7.5f
        val y = terminalTop() + padTop + font * TerminalMetrics.LINE_EM * 3.5f
        tap(x, y)
        assertEquals("calls: ${view.calls}", listOf("click 7 3"), view.calls)
        assertEquals("the keyboard stays down: reading and clicking", emptyList<String>(), keyboard.asked)
        assertFalse(screen.inputOpen)
    }

    @Test
    fun aTapWhileWatchingTakesOverAtPhoneSizeWithoutTheKeyboard() {
        val (view, screen, _) = open(TermPhase.Watching, 96, 44, typing = false)
        tap(midX, midY)
        assertEquals("calls: ${view.calls}", listOf("lead"), view.calls)
        assertEquals(emptyList<String>(), keyboard.asked)
        assertFalse(screen.inputOpen)
    }

    /** The middle of a key in the two keys rows: [col] of 9, [line] 0 (top) or 1, above the system bar. */
    private fun keyAt(col: Int, line: Int): Pair<Float, Float> {
        val d = activity.resources.displayMetrics.density
        val bottomBar = activity.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())?.bottom ?: 0
        val bottom = activity.window.decorView.height - bottomBar
        val rowH = KuddeLayout.keysRowHeight.value * d
        val y = bottom - rowH * (2 - line) + rowH / 2
        val inner = activity.window.decorView.width - 12 * d
        val keyW = (inner - 8 * 4 * d) / 9
        val x = 6 * d + col * (keyW + 4 * d) + keyW / 2
        return x to y
    }

    @Test
    fun theKeyboardKeyInTheMiddleOfTheTopRowBringsTheKeyboardUp() {
        val (view, screen, _) = open(TermPhase.Typing, 53, 40, typing = true)
        val (x, y) = keyAt(4, 0)
        tap(x, y)
        assertEquals(listOf("show"), keyboard.asked)
        assertTrue(screen.inputOpen)
        assertTrue("no key typed: ${view.calls}", view.calls.isEmpty())
    }

    @Test
    fun bothKeysRowsTypeTheirKeys() {
        val (view, _, _) = open(TermPhase.Typing, 53, 40, typing = true)
        val keys = mapOf(
            (0 to 0) to "tap Esc", (3 to 0) to "tap Tab", (7 to 0) to "tap Up",
            (0 to 1) to "tap CtrlC", (1 to 1) to "tap ShiftTab", (3 to 1) to "tap Enter",
            (6 to 1) to "tap Left", (7 to 1) to "tap Down", (8 to 1) to "tap Right",
        )
        for ((at, call) in keys) {
            view.calls.clear()
            val (x, y) = keyAt(at.first, at.second)
            tap(x, y)
            assertEquals("key at $at", listOf(call), view.calls)
        }
    }

    @Test
    fun savedBarAppearsInTwoTerminalsAndKeysShareTheRow() {
        val rig = AgentRouteRig().also { it.install(); hostRig = it }
        rig.home.onSnapshot(rig.snapshot)
        rig.app.chatView.choose(false)
        val setting = rig.app.keyBar
        val before = setting.bar.value
        val bar = KeyBar.repair(listOf(listOf("esc", "keyboard", "home", "end", "tab")), emptyList())
        setting.save(bar)
        try {
            activity.setContent {
                KuddeTheme(dark = true) {
                    rig.home.openKey?.let { AgentHost(rig.app, rig.home, it, rig.ports) }
                }
            }
            val names = listOf("Escape. Hold to interrupt", "Keyboard", "Home", "End", "Tab")
            for (id in listOf("t1", "t2")) {
                val terminal = AgentKey("workstation", id)
                rig.home.open(terminal)
                rig.await("the saved bar on $id") {
                    composeRoots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
                    rig.ports.opens.lastOrNull()?.key == terminal &&
                        names.all { (nodeSaying(it)?.boundsInRoot?.width ?: 0f) > 0f }
                }
                val bounds = names.map { nodeSaying(it)!!.boundsInRoot }
                val density = activity.resources.displayMetrics.density
                val expected = (activity.window.decorView.width - 28 * density) / 5
                for (key in bounds) assertEquals(expected, key.width, 1f)
            }
        } finally {
            setting.save(before)
        }
    }

    @Test
    fun visibleRowsReserveTheRightReportedGridWithKeyboardHidden() {
        val grids = mutableListOf<GridSize>()
        val areas = mutableListOf<androidx.compose.ui.geometry.Rect>()
        val bar = KeyBar.repair(listOf(listOf("keyboard", "esc"), listOf("tab"), listOf("home")), emptyList())
        for (count in 1..3) {
            val model = KeyBar.repair(bar.rows.take(count), emptyList())
            var grid: GridSize? = null
            open(TermPhase.Typing, 53, 40, typing = true, keyBar = model, onGrid = { grid = it })
            BoundedFrames.step(4)
            composeRoots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
            idle()
            grids += requireNotNull(grid)
            areas += requireNotNull(nodeSaying("Terminal")).boundsInRoot
            assertEquals(count >= 2, nodeSaying("Tab") != null)
            assertEquals(count >= 3, nodeSaying("Home") != null)
        }
        assertTrue(keyboard.asked.isEmpty())
        val d = activity.resources.displayMetrics.density
        for ((index, grid) in grids.withIndex()) {
            val height = areas[0].height - index * 48 * d
            assertEquals(height, areas[index].height, 1f)
            assertEquals(phoneGrid(areas[0].width, height,
                KuddeLayout.terminalPaddingX.value * d, KuddeLayout.terminalPaddingTop.value * d,
                KuddeType.terminalPhone.fontSize.value * d), grid)
        }
    }

    @Test
    fun bottomRowEscapeInterruptsAndTextTapKeepsTheWholeActivation() {
        val record = KeyBar.standard.saveText(null, "clear", "/clear", true)!!.texts
        val bar = KeyBar.repair(listOf(listOf("keyboard", "text:1"), listOf("esc")), record)
        val (view, _, session) = open(TermPhase.Typing, 53, 40, typing = true, keyBar = bar)
        val escape = nodeSaying("Escape. Hold to interrupt")!!
        assertTrue(escape.config[SemanticsActions.OnLongClick].action!!.invoke())
        session.listener.onInterrupt("Stopped")
        assertEquals("Stopped", session.report)
        assertTrue(nodeSaying("clear. Types /clear, then Enter")!!.click())
        assertEquals(listOf("interrupt", "plain /clear true"), view.calls)
    }

    @Test
    fun aPinchOutWhileWatchingZoomsIn() {
        val (_, screen, _) = open(TermPhase.Watching, 160, 44, typing = false)
        pinch(midX, midY, 200f, 600f)
        assertTrue("zoom: ${screen.watch.zoom}", screen.watch.zoom > 1f)
    }

    @Test
    fun aHorizontalDragOnAZoomedTerminalPansWithoutStepping() {
        val (_, screen, _) = open(TermPhase.Watching, 160, 44, typing = false)
        pinch(midX, midY, 200f, 600f)
        val before = screen.watch.panX
        drag(midX, midY, midY, endX = midX - 180f)
        assertNotEquals("the drag pans the zoomed terminal", before, screen.watch.panX)
        assertTrue("the drag never steps to another pane", tabs.isEmpty() && swipes.isEmpty())
    }

    /** One finger along the title bar's middle, from ([x0], [y0]) to ([x1], [y1]). */
    private fun dragOnTitle(x0: Float, x1: Float, dy: Float = 0f) {
        val d = activity.resources.displayMetrics.density
        val bar = activity.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())?.top ?: 0
        val y = bar + KuddeLayout.terminalTitleHeight.value * d / 2
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x0, y, 0))
        for (i in 1..10) {
            send(MotionEvent.obtain(down, down + i * 10L, MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 10, y + dy * i / 10, 0))
        }
        send(MotionEvent.obtain(down, down + 120, MotionEvent.ACTION_UP, x1, y + dy, 0))
    }

    @Test
    fun aSidewaysSwipeOnTheTitleBarMovesBetweenTabs() {
        open(TermPhase.Typing, 53, 40, typing = true)
        dragOnTitle(midX + 200f, midX - 200f)
        assertEquals("finger to the left: the next tab", listOf("next"), tabs)
        dragOnTitle(midX - 200f, midX + 200f)
        assertEquals(listOf("next", "previous"), tabs)
        assertEquals("no queue step", emptyList<String>(), swipes)
    }

    @Test
    fun anUpwardSwipeOnTheTitleBarStillStepsTheQueue() {
        open(TermPhase.Typing, 53, 40, typing = true)
        dragOnTitle(midX, midX + 20f, dy = -300f)
        assertEquals(listOf("up"), swipes)
        assertEquals(emptyList<String>(), tabs)
    }

    // spaces spec, "Steps start only on the title bar": a drag that starts on the queue strip never
    // steps, whatever its direction; a real tap on it still opens the next agent that needs you.
    private fun needsYouToo() {
        hub = snapshot(
            machines = listOf(connected("workstation")),
            agents = listOf(row("t1", AgentAttention.WORKING), row("t2", AgentAttention.NEEDS_YOU, kind = "Permission")),
        )
    }

    private fun stripY(): Float = terminalTop() + KuddeLayout.queueStripHeight.value * activity.resources.displayMetrics.density / 2

    private fun dragOnStrip(x0: Float, x1: Float, dy: Float = 0f) {
        val y = stripY()
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x0, y, 0))
        for (i in 1..10) {
            send(MotionEvent.obtain(down, down + i * 10L, MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 10, y + dy * i / 10, 0))
        }
        send(MotionEvent.obtain(down, down + 120, MotionEvent.ACTION_UP, x1, y + dy, 0))
    }

    @Test
    fun aSidewaysDragOnTheQueueStripNeverOpensTheNextAgent() {
        needsYouToo()
        open(TermPhase.Typing, 53, 40, typing = true)
        dragOnStrip(midX + 150f, midX - 150f)
        dragOnStrip(midX - 150f, midX + 150f)
        assertEquals("no open", emptyList<AgentKey>(), opened)
        assertEquals("no step", emptyList<String>(), swipes)
        assertEquals("no tab step", emptyList<String>(), tabs)
    }

    @Test
    fun aVerticalDragOnTheQueueStripNeverOpensTheNextAgent() {
        needsYouToo()
        open(TermPhase.Typing, 53, 40, typing = true)
        dragOnStrip(midX, midX, dy = 120f)
        assertEquals(emptyList<AgentKey>(), opened)
        assertEquals(emptyList<String>(), swipes)
    }

    @Test
    fun aTapOnTheQueueStripStillOpensTheNextAgent() {
        needsYouToo()
        open(TermPhase.Typing, 53, 40, typing = true)
        tap(midX, stripY())
        assertEquals(listOf(AgentKey("workstation", "t2")), opened)
    }

    // spaces spec, "A draft in the compose sheet": a step in any direction is
    // refused while the compose sheet holds text (design D4); AgentHost
    // reads the screen's own compose text, so the refusal ends once it is sent
    // or cleared.
    @Test
    fun aStepIsRefusedWhileTheComposeTextIsNotEmptyInTheTerminal() {
        val (_, screen, session) = open(TermPhase.Typing, 53, 40, typing = true)
        assertFalse(actions.stepRefused())
        screen.composeOpen = true
        screen.composeText = "ls -la"
        idle()
        assertTrue(actions.stepRefused())
        assertEquals(Paste.SENT, screen.sendCompose(session::paste))
        idle()
        assertFalse("sent", actions.stepRefused())

        screen.composeOpen = true
        screen.composeText = "git status"
        idle()
        assertTrue(actions.stepRefused())
        // A tap on the scrim above the sheet cancels it and clears the text.
        tap(midX, terminalTop() + 40f)
        assertFalse(screen.composeOpen)
        assertFalse("cleared", actions.stepRefused())
    }

    @Test
    fun aStepIsRefusedWhileTheComposeTextIsNotEmptyUnderTheChat() {
        val rig = AgentRouteRig().also { it.install(); hostRig = it }
        val next = AgentKey("workstation", "t2")
        // The fixture already puts t1 and t2 in the same tab. Give the vertical
        // walk a next agent too, so neither refusal is merely the end of a walk.
        rig.publish(rig.snapshot.copy(agents = rig.snapshot.agents.map {
            if (it.machine == next.machine && it.address == next.address) it.copy(attention = AgentAttention.NEEDS_YOU) else it
        }))
        rig.home.onSnapshot(rig.snapshot)
        rig.home.open(key)
        rig.app.chatView.choose(false)
        activity.setContent {
            KuddeTheme(dark = true) {
                rig.home.openKey?.let { AgentHost(rig.app, rig.home, it, rig.ports) }
            }
        }
        rig.await("the real host shows the terminal and its compose key") {
            nodeSaying("Compose") != null && nodeSaying("Chat") != null
        }
        fun tapLabel(label: String) {
            val node = nodeSaying(label) ?: error("No node saying $label")
            assertTrue("$label is clickable", node.click())
            rig.frames()
        }
        fun edit(text: String) {
            val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            rig.frames()
        }
        fun fieldText() = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text

        tapLabel("Compose")
        val draft = "a draft kept from the terminal"
        edit(draft)
        assertEquals(draft, fieldText())
        tapLabel("Chat")
        rig.await("the real host shows chat with the terminal draft kept") { nodeSaying("Terminal") != null }

        dragOnTitle(midX + 200f, midX - 200f)
        assertEquals("refused: sideways walk leaves the open key unchanged", key, rig.home.openKey)
        assertFalse("refused: sideways walk was not a step", rig.home.arrivedByStep)
        dragOnTitle(midX, midX + 20f, dy = -300f)
        assertEquals("refused: neither walk is asked", key, rig.home.openKey)
        assertFalse("refused: neither walk was a step", rig.home.arrivedByStep)

        tapLabel("Terminal")
        assertEquals("the refused walks keep the compose text", draft, fieldText())
        edit("")
        assertEquals("cleared through the compose field", "", fieldText())
        tapLabel("Chat")
        rig.await("the real host shows chat after clearing the draft") { nodeSaying("Terminal") != null }
        dragOnTitle(midX + 200f, midX - 200f)
        assertEquals("cleared: the next stop in the tab opens", next, rig.home.openKey)
        assertTrue("cleared: the sideways walk was a step", rig.home.arrivedByStep)
    }

    // spaces spec, "Input during the wait is never lost": a tap on the chip
    // above the keys, shown while the terminal attaches, ends the wait too.
    @Test
    fun aTapOnTheChipDuringTheWaitAsksToOpen() {
        val session = TerminalSession(key) { it.run() }
        var asked = 0
        session.onInputWithoutView = { asked++ }
        val screen = TerminalScreenState()
        actions = terminalActions(screen, onBack = {}, onOpen = {}, onSwipe = { true }, onTab = { true }, onPhoneGrid = {})
        activity.setContent {
            KuddeTheme(dark = true) {
                TerminalScreen(terminalUi(hub, key, activity.resources), session, screen, actions, keyboard, composeFocus = false)
            }
        }
        idle()
        val d = activity.resources.displayMetrics.density
        val bottomBar = activity.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())?.bottom ?: 0
        tap(midX, activity.window.decorView.height - bottomBar - 36 * d)
        assertEquals(listOf("show"), keyboard.asked)
        assertEquals(1, asked)
    }
}
