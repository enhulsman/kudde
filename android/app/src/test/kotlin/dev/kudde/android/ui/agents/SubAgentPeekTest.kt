package dev.kudde.android.ui.agents

import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.focused
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.agent.AgentRouteRig
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.terminal.TerminalInputView
import dev.kudde.android.ui.terminal.terminalTheme
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.kuddeColors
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import dev.kudde.android.testing.KuddeTestRunner
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.SubAgent
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SubAgentPeekTest {
    private val rig = AgentRouteRig()
    private var controller: ActivityController<ComponentActivity>? = null
    private val activity get() = controller!!.get()
    private var wasSpaces = false
    private val dark = androidx.compose.runtime.mutableStateOf(true)
    private var inputMode: androidx.compose.ui.input.InputModeManager? = null

    @Before
    fun install() {
        rig.install()
        wasSpaces = rig.app.homeView.spaces
        rig.app.homeView.choose(false)
    }

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        rig.frames()
        rig.app.homeView.choose(wasSpaces)
        rig.close()
    }

    @Test
    fun longPressShowsEachChildAndItsStateAsOneClickableItem() {
        showParent()
        assertNotNull(nodeSaying("Sub-agents"))
        for (label in listOf("write tests · working", "review docs · idle")) {
            val spoken = semanticsNodes().filter { label in it.texts() }
            assertEquals(label, 1, spoken.size)
            assertEquals(listOf(label), spoken.single().texts())
            assertTrue(spoken.single().clickable())
        }
        assertNull(nodeSaying("write tests"))
        assertNull(nodeSaying("review docs"))
        assertTrue(rig.ports.opens.isEmpty())
    }

    @Test
    fun noChildrenHidesTheSection() {
        showParent(emptyList())
        assertNotNull(nodeSaying("Close"))
        assertNull(nodeSaying("Sub-agents"))
    }

    @Test
    fun aChildOpensHalfHeightAndTappingOrDraggingTheTerminalCannotTakeOver() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        assertEquals(AgentKey("workstation", "t2"), opened.key)
        assertFalse(opened.lead)
        val terminal = nodeSaying("Terminal")!!
        val root = activity.findViewById<View>(android.R.id.content)
        assertTrue(terminal.boundsInWindow.top > root.height * 0.45f)
        assertTrue(terminal.boundsInWindow.top < root.height * 0.66f)
        val point = terminal.boundsInWindow.center
        assertTrue(opened.view.calls.isEmpty())
        touch(point.x, point.y, point.y)
        assertEquals("tap", emptyList<String>(), opened.view.calls)
        touch(point.x, point.y, point.y - 90f)
        assertTrue("drag scrolls locally", opened.view.calls.isNotEmpty())
        assertTrue(opened.view.calls.toString(), opened.view.calls.all { it.startsWith("local scroll ") })
        assertFalse(hasInput(root))
        assertNull(nodeSaying("Show keyboard"))
        val chip = semanticsNodes().single { it.texts().any { text -> text.startsWith("Watching at desk size") } }
        assertFalse(chip.clickable())
        assertFalse(chip.texts().single().contains("tap to type"))
        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNotNull(nodeSaying("Sub-agents"))
        assertNull(nodeSaying("Terminal"))
        assertTrue("observer detached", "detach" in opened.view.calls)
    }

    // Review 2026-12-07 M2: the observer engine takes the app's palette from its first
    // frame, not libghostty's default; a light or dark flip re-opens it in the new one.
    @Test
    fun thePeekOpensItsObserverWithTheAppsTheme() {
        showParent()
        openPeek()
        assertEquals(kuddeColors(ThemeName.Graphite).terminalTheme(), rig.ports.opens.single().initialTheme)
    }

    @Test
    fun aThemeChangeReopensThePeekInTheNewTheme() {
        showParent()
        openPeek()
        val first = rig.ports.opens.single()
        dark.value = false
        rig.frames()
        assertTrue("the old observer detached", "detach" in first.view.calls)
        assertEquals(2, rig.ports.opens.size)
        assertEquals(kuddeColors(ThemeName.Paper).terminalTheme(), rig.ports.opens.last().initialTheme)
        assertNotNull(nodeSaying("Terminal"))
    }

    @Test
    fun draggingTheSheetUpExpandsTheTerminal() {
        showParent()
        openPeek()
        val bounds = nodeSaying("Terminal")!!.boundsInWindow
        val handle = semanticsNodes().single { it.config.getOrNull(SemanticsActions.Expand) != null }.boundsInWindow
        touch(handle.center.x, handle.center.y, handle.center.y - bounds.top * 0.8f)
        val expanded = nodeSaying("Terminal")!!.boundsInWindow
        assertTrue("full-height terminal begins near the top ($bounds -> $expanded)", expanded.top < bounds.top / 2)
        assertEquals("expansion preserves the observer", 1, rig.ports.opens.size)
        assertEquals("expansion issues no view calls", emptyList<String>(), rig.ports.opens.single().view.calls)
    }

    @Test
    fun stoppingTheActivityDetachesAndStartingItReattachesTheObserver() {
        val stay = rig.app.stayConnected
        val wasOn = stay.isOn()
        if (!wasOn) stay.toggle()
        try {
            showParent()
            openPeek()
            val opened = rig.ports.opens.single()
            controller!!.pause().stop()
            rig.frames()
            assertTrue("observer detached while stopped", "detach" in opened.view.calls)
            assertEquals(1, rig.ports.opens.size)
            controller!!.restart().start().resume().visible()
            rig.frames()
            assertEquals(2, rig.ports.opens.size)
            val reopened = rig.ports.opens.last()
            assertEquals(opened.key, reopened.key)
            assertFalse(reopened.lead)
            assertNotNull(nodeSaying("Terminal"))
        } finally {
            if (!wasOn) stay.toggle()
        }
    }

    @Test
    fun removingTheChildDuringAnAttachRetryEndsThePeek() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        opened.listener.onState(TermState(TermPhase.Failed("Gone"), 0u, 0u))
        rig.frames()
        assertNull(nodeSaying("Ended."))
        assertFalse("detach" in opened.view.calls)

        rig.publish(subAgentSnapshot(subAgents.drop(1)))
        rig.frames()
        draw()
        assertNotNull(nodeSaying("Ended."))
        assertTrue("observer detached after child disappeared", "detach" in opened.view.calls)
        assertEquals(1, rig.ports.opens.size)
    }

    @Test
    fun theParentEndingDoesNotEndAStillRunningPeek() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()

        // The parent's row goes, and its children's list with it; the child runs on.
        rig.publish(snapshot(listOf(connected("workstation").copy(liveChildren = listOf("t2", "t3"))), emptyList()))
        rig.frames()
        draw()
        assertNull(nodeSaying("Ended."))
        assertFalse("observer kept while the child runs", "detach" in opened.view.calls)
        assertNotNull(nodeSaying("Terminal"))
    }

    @Test
    fun givingTheChildAPaneKeepsItsPeekWatching() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()

        // The desk gives t2 a pane: it leaves the parent's list but runs on.
        rig.publish(subAgentSnapshot(subAgents.drop(1), live = listOf("t2", "t3")))
        rig.frames()
        opened.paint("after the pane")
        rig.frames()
        draw()
        assertNull(nodeSaying("Ended."))
        assertFalse("observer kept for a child with a pane", "detach" in opened.view.calls)
        assertNotNull(nodeSaying("Terminal"))
        assertEquals(1, rig.ports.opens.size)

        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNull("the row left the parent's sheet", nodeSaying("write tests · working"))
        assertNotNull(nodeSaying("review docs · idle"))
    }

    @Test
    fun reconnectingAfterOnlyTheParentEndedKeepsWatching() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        loseConnection(opened)

        // Back with a fresh list: the parent is gone, the child still runs.
        rig.publish(snapshot(listOf(connected("workstation").copy(liveChildren = listOf("t2"))), emptyList()))
        rig.frames()
        draw()
        assertNull(nodeSaying("Ended."))
        assertFalse("observer kept for a running child", "detach" in opened.view.calls)
        assertNotNull(nodeSaying("Terminal"))
    }

    @Test
    fun reconnectingAfterTheParentAndChildEndedShowsEndedAndStopsRetrying() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        loseConnection(opened)

        // Back with a fresh list that has neither.
        rig.publish(snapshot(listOf(connected("workstation").copy(liveChildren = emptyList())), emptyList()))
        rig.frames()
        draw()
        assertNotNull(nodeSaying("Ended."))
        assertTrue("retries stop with the observer", "detach" in opened.view.calls)
        assertEquals(1, rig.ports.opens.size)
    }

    /** The machine drops while the child is watched: what runs there is unknown, so the peek waits. */
    private fun loseConnection(opened: dev.kudde.android.ui.agent.FakeAgentPorts.Open) {
        val away = unreachable("workstation", lastConnected = 0L)
        rig.publish(subAgentSnapshot().copy(machines = listOf(away)))
        opened.listener.onState(TermState(TermPhase.Failed("Lost"), 0u, 0u))
        rig.frames()
        draw()
        assertNull(nodeSaying("Ended."))
        assertFalse("observer kept while the machine is away", "detach" in opened.view.calls)
    }

    @Test
    fun aKeyboardStaysInThePeekAndReturnsToItsRowOnClose() {
        showParent()
        val peekRow = "write tests · working"
        var guard = 0
        useKeyboard()
        while (focusedLabel() != peekRow && guard++ < 40) key(KeyEvent.KEYCODE_TAB)
        assertEquals("Tab reaches the child's row", peekRow, focusedLabel())
        // With only the parent's sheet open, Tab stays in it as well.
        repeat(6) {
            key(KeyEvent.KEYCODE_TAB)
            assertTrue("Tab left the sheet for ${focusedLabel()}", focusedLabel() in setOf(peekRow, "review docs · idle", "Close"))
        }
        while (focusedLabel() != peekRow && guard++ < 60) key(KeyEvent.KEYCODE_TAB, shift = true)
        key(KeyEvent.KEYCODE_ENTER)
        assertNotNull("Enter opens the peek", nodeSaying("Terminal"))
        assertEquals(1, rig.ports.opens.size)

        // Every move and Enter with both sheets open: nothing behind the peek may act.
        val moves = listOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        for (move in moves) {
            repeat(6) {
                key(move)
                key(KeyEvent.KEYCODE_ENTER)
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                val what = "${KeyEvent.keyCodeToString(move)} #$it"
                assertNull("$what opened an agent", rig.home.openKey)
                assertEquals("$what opened a terminal", 1, rig.ports.opens.size)
                assertNotNull("$what closed the peek", nodeSaying("Terminal"))
            }
        }
        key(KeyEvent.KEYCODE_TAB, shift = true)
        key(KeyEvent.KEYCODE_ENTER)
        assertNull(rig.home.openKey)
        assertEquals(1, rig.ports.opens.size)

        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNull(nodeSaying("Terminal"))
        assertNotNull("the parent's sheet stayed open", nodeSaying("Sub-agents"))
        assertEquals("focus returns to the row that opened the peek", peekRow, focusedLabel())
    }

    @Test
    fun aKeyboardReturnsToTheSheetWhenItsRowLeftDuringThePeek() {
        showParent()
        useKeyboard()
        val peekRow = "write tests · working"
        var guard = 0
        while (focusedLabel() != peekRow && guard++ < 40) key(KeyEvent.KEYCODE_TAB)
        key(KeyEvent.KEYCODE_ENTER)
        assertNotNull(nodeSaying("Terminal"))

        // The desk gives the child a pane while it is watched: its row goes.
        rig.publish(subAgentSnapshot(subAgents.drop(1), live = listOf("t2", "t3")))
        rig.frames()
        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNull(nodeSaying("Terminal"))
        assertTrue("focus is back in the sheet, not lost: ${focusedLabel()}", focusedLabel() in setOf("review docs · idle", "Close"))
    }

    @Test
    fun aStreamCloseWhileTheListStillHasTheChildDoesNotEndThePeek() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        opened.listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
        rig.frames()
        draw()
        assertNull("a close is not confirmed absence", nodeSaying("Ended."))
        assertChipReopens()
        assertFalse("observer kept", "detach" in opened.view.calls)
        assertNotNull(nodeSaying("Terminal"))

        // Only a fresh list without the address ends it.
        rig.publish(subAgentSnapshot(subAgents.drop(1)))
        rig.frames()
        draw()
        assertNotNull(nodeSaying("Ended."))
        assertTrue("detached on confirmed absence", "detach" in opened.view.calls)
    }

    @Test
    fun aStreamCloseWhileMembershipIsUnknownDoesNotEndThePeek() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        rig.publish(subAgentSnapshot().copy(machines = listOf(unreachable("workstation", lastConnected = 0L))))
        opened.listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
        rig.frames()
        draw()
        assertNull(nodeSaying("Ended."))
        assertChipReopens()
        assertFalse("observer kept while membership is unknown", "detach" in opened.view.calls)
    }

    /** Review 147 (medium 4): a close of a child that may run on is not "the terminal ended". */
    private fun assertChipReopens() {
        assertNotNull("the chip says the peek reopens", nodeSaying("Opening the terminal"))
        val ended = semanticsNodes().flatMap { it.texts() + it.descriptions() }.filter { "The terminal ended" in it }
        assertTrue("no end message while the child may run on: $ended", ended.isEmpty())
    }

    /**
     * Review 147 (medium 1): once a fresh list proved the child gone, the peek
     * stays ended when the machine then goes away (membership unknown), and an
     * activity start does not reopen it.
     */
    @Test
    fun aConfirmedEndStaysEndedWhenTheMachineGoesAway() {
        val stay = rig.app.stayConnected
        val wasOn = stay.isOn()
        if (!wasOn) stay.toggle()
        try {
            showParent()
            openPeek()
            val opened = rig.ports.opens.single()
            rig.publish(subAgentSnapshot(subAgents.drop(1)))
            rig.frames()
            draw()
            assertNotNull(nodeSaying("Ended."))
            assertTrue("detach" in opened.view.calls)

            rig.publish(subAgentSnapshot().copy(machines = listOf(unreachable("workstation", lastConnected = 0L))))
            rig.frames()
            draw()
            assertNotNull("unknown membership does not undo a confirmed end", nodeSaying("Ended."))

            controller!!.pause().stop()
            rig.frames()
            controller!!.restart().start().resume().visible()
            rig.frames()
            draw()
            assertEquals("no observer reopened after a confirmed end", 1, rig.ports.opens.size)
            assertNotNull(nodeSaying("Ended."))
        } finally {
            if (!wasOn) stay.toggle()
        }
    }

    @Test
    fun aClosedStreamOfALiveChildReattachesWhenTheActivityStarts() {
        val stay = rig.app.stayConnected
        val wasOn = stay.isOn()
        if (!wasOn) stay.toggle()
        try {
            showParent()
            openPeek()
            val opened = rig.ports.opens.single()
            opened.listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
            rig.frames()
            controller!!.pause().stop()
            rig.frames()
            controller!!.restart().start().resume().visible()
            rig.frames()
            assertEquals("retried after the close", 2, rig.ports.opens.size)
            assertNull(nodeSaying("Ended."))
        } finally {
            if (!wasOn) stay.toggle()
        }
    }

    @Test
    fun aTouchOpenedPeekReturnsToItsRowWhenDismissedAfterSwitchingToKeyboard() {
        showParent()
        val peekRow = "review docs · idle"
        assertTrue(nodeSaying(peekRow)!!.click())
        rig.frames()
        assertNotNull(nodeSaying("Terminal"))
        useKeyboard()
        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNull(nodeSaying("Terminal"))
        assertEquals("focus returns to the touched row", peekRow, focusedLabel())
    }

    @Test
    fun aTouchOpenedPeekDismissedInTouchModeTakesNoFocus() {
        showParent()
        assertTrue(nodeSaying("review docs · idle")!!.click())
        rig.frames()
        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNull(nodeSaying("Terminal"))
        assertNull("touch mode focuses nothing", focusedLabel())
    }

    private fun useKeyboard() {
        // A keyboard is in use: only then do tappable boxes take focus.
        inputMode!!.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        composeView().requestFocus()
        rig.frames()
    }

    private fun key(code: Int, shift: Boolean = false) {
        val meta = if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val now = SystemClock.uptimeMillis()
            activity.dispatchKeyEvent(KeyEvent(now, now, action, code, 0, meta))
        }
        rig.frames()
    }

    private fun composeView(): View {
        fun find(v: View): View? = if (v is androidx.compose.ui.platform.ViewRootForTest) v
            else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(activity.window.decorView)!!
    }

    /** The first text in the focused node or under it. */
    private fun focusedLabel(): String? {
        fun text(n: androidx.compose.ui.semantics.SemanticsNode): String? =
            n.texts().firstOrNull() ?: n.children.firstNotNullOfOrNull(::text)
        return unmergedSemanticsNodes().firstOrNull { it.focused() }?.let(::text)
    }

    @Test
    fun theEndedChipIsDrawnAboveOpenSelection() {
        showParent()
        openPeek()
        val point = nodeSaying("Terminal")!!.boundsInWindow.center
        touch(point.x, point.y, point.y, hold = true)
        assertTrue(selectionShown())

        rig.ports.opens.single().listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
        rig.publish(subAgentSnapshot(subAgents.drop(1)))
        rig.frames()
        draw()
        assertTrue(selectionShown())
        val bounds = nodeSaying("Ended.")!!.boundsInWindow
        // Sample the chip's fill in the padding above its text. Semantics alone
        // can still report the chip when the opaque selection layer covers it.
        val x = bounds.center.x.toInt()
        val y = (bounds.top - activity.resources.displayMetrics.density * 2).toInt()
        val withChip = draw { it.getPixel(x, y) }
        assertTrue(nodeSaying("Done")!!.click())
        rig.frames()
        assertEquals("selection leaves the chip visible", draw { it.getPixel(x, y) }, withChip)
    }

    @Test
    fun thePeekHasALabelledDismissAction() {
        showParent()
        openPeek()
        val action = semanticsNodes().mapNotNull { it.config.getOrNull(SemanticsActions.Dismiss) }
            .singleOrNull { it.label == "Close" }
        assertNotNull("labelled sheet dismiss action", action)
        assertTrue(action!!.action!!.invoke())
        rig.frames()
        assertNull(nodeSaying("Terminal"))
        assertNotNull(nodeSaying("Sub-agents"))
        assertTrue("detach" in rig.ports.opens.single().view.calls)
    }

    @Test
    fun anEndedChildKeepsItsLastViewAndTheEndedMessage() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        opened.listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
        opened.listener.onState(TermState(TermPhase.Failed("Gone"), 0u, 0u))
        rig.publish(subAgentSnapshot(subAgents.drop(1)))
        rig.frames()
        draw()
        val ended = nodeSaying("Ended.")!!.boundsInWindow
        val terminal = nodeSaying("Terminal")!!.boundsInWindow
        assertTrue("Ended at the bottom of the terminal ($ended versus $terminal)", ended.center.y > terminal.center.y)
        assertEquals(1, rig.ports.opens.size)
    }

    private fun showParent(children: List<SubAgent> = subAgents) {
        rig.publish(subAgentSnapshot(children))
        ShadowChoreographer.setPaused(false)
        try {
            controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        } finally {
            PopupSafeClock.paused()
        }
        val flows = MachineFlows(rig.app.hubHost)
        activity.setContent {
            KuddeTheme(dark = dark.value) {
                inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
                AgentsRoute(rig.app, flows, rig.home, rig.ports)
            }
        }
        rig.frames()
        val row = semanticsNodes().single { "website update" in it.texts() }
        assertTrue(row.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() == true)
        rig.frames()
    }

    private fun openPeek() {
        assertTrue(nodeSaying("write tests · working")!!.click())
        rig.frames()
        draw()
        assertNotNull(nodeSaying("Terminal"))
    }

    private fun draw() = draw {}

    private fun <T> draw(read: (Bitmap) -> T): T {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            return read(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun selectionShown() = semanticsNodes().any { "Select text to copy" in it.texts() }

    private fun touch(x: Float, from: Float, to: Float, hold: Boolean = false) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float, ms: Long) {
            MotionEvent.obtain(down, down + ms, action, x, y, 0).also {
                activity.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, from, 0)
        if (hold) {
            rig.await(
                "a held finger opens the selection layer",
                realWaitMs = ViewConfiguration.getLongPressTimeout().toLong() * 2 + 250,
            ) { selectionShown() }
        }
        if (from != to) {
            for (i in 1..8) {
                send(MotionEvent.ACTION_MOVE, from + (to - from) * i / 8, i * 24L)
                rig.frames(1)
            }
        }
        send(MotionEvent.ACTION_UP, to, if (hold) SystemClock.uptimeMillis() - down else 220)
        rig.frames()
    }

    private fun hasInput(view: View): Boolean = when (view) {
        is TerminalInputView -> true
        is ViewGroup -> (0 until view.childCount).any { hasInput(view.getChildAt(it)) }
        else -> false
    }
}

internal val subAgents = listOf(
    SubAgent("t2", "t1", "write tests", true),
    SubAgent("t3", "t1", "review docs", false),
)

internal fun subAgentSnapshot(
    children: List<SubAgent> = subAgents,
    live: List<String> = children.map { it.address },
) = snapshot(
    listOf(connected("workstation").copy(liveChildren = live)),
    listOf(row("t1", AgentAttention.WORKING, name = "website update").copy(subAgents = children)),
)
