package dev.kudde.android.ui.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.SemanticsActions
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.unreachable
import dev.kudde.android.ui.spaces.SpacesFixtures
import dev.kudde.android.ui.terminal.FCell
import dev.kudde.android.ui.terminal.GridSize
import dev.kudde.android.ui.terminal.cellsOf
import dev.kudde.android.ui.terminal.frameOf
import dev.kudde.android.ui.terminal.terminalTheme
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.kuddeColors
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.DeskTabView
import uniffi.kudde_mobile.HubInterface
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState
import uniffi.kudde_mobile.TerminalListener

@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class AgentRouteSiblingTest {
    private val next = AgentKey("workstation", "t2")
    private val shell = AgentKey("workstation", "t3")

    private val FakeAgentPorts.Open.detaches get() = view.calls.count { it == "detach" }

    private fun AgentRouteScenario.watch(key: AgentKey): FakeAgentPorts.Open =
        rig.ports.watches.lastOrNull { it.key == key }
            ?: throw AssertionError("Expected an observer for ${key.address}")

    private fun AgentRouteScenario.replaceTabs(vararg tabs: DeskTabView) {
        val machine = rig.snapshot.machines.single()
        val desk = machine.desk!!
        val space = desk.spaces.single()
        rig.publish(rig.snapshot.copy(machines = listOf(machine.copy(
            desk = desk.copy(spaces = listOf(space.copy(tabs = tabs.toList()))),
        ))))
        rig.frames()
    }

    private fun AgentRouteScenario.readerOn() {
        val manager = rig.app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
    }

    private fun heard(text: String) = semanticsNodes().any { node ->
        node.descriptions().any { text in it }
    }

    private fun AgentRouteScenario.assertDeskEdgeIsPainted() {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("the last cell of the 80-column desk grid is visible", pixels.any { it == 0xffde02c4.toInt() })
        } finally {
            bitmap.recycle()
        }
    }

    private fun FakeAgentPorts.Open.deskFrame(first: String, second: String) {
        listener.onState(TermState(TermPhase.Watching, 80u, 2u))
        listener.onFrame(frameOf(80, 2, mapOf(0 to cellsOf(first), 1 to cellsOf(second))))
    }

    @Test fun shellAndAgentAreWatchedAndSwappingKeepsTheOtherWatch() = AgentRouteScenario().use {
        it.show()
        val ports = it.rig.ports
        assertEquals(setOf(next, shell), ports.watches.map { o -> o.key }.toSet())
        assertEquals(2, ports.watches.size)
        val a = it.opened
        val b = it.watch(next)
        val c = it.watch(shell)
        val oldInput = it.inputViews().single().onCreateInputConnection(EditorInfo())
        ports.beforeOpen = { open ->
            if (open.key == a.key) assertEquals(1, a.detaches)
            if (open.key == next && open.lead) assertEquals(1, b.detaches)
        }

        assertTrue(it.rig.home.tab(true))
        it.rig.frames()
        assertEquals(1, b.detaches)
        assertEquals(0, c.detaches)
        assertEquals(1, ports.watches.count { o -> o.key == shell })
        val aWatch = it.watch(a.key)
        oldInput.commitText("late", 1)
        assertFalse(a.view.calls.contains("type late"))
        it.inputViews().single().onCreateInputConnection(EditorInfo()).commitText("y", 1)
        it.rig.frames()
        val shownB = it.opened
        assertEquals(next, shownB.key)
        assertEquals(listOf("type y"), shownB.view.calls.filter { call -> call.startsWith("type ") })

        assertTrue(it.rig.home.tab(true))
        it.rig.frames()
        assertEquals(1, shownB.detaches)
        assertEquals(1, c.detaches)
        assertEquals(0, aWatch.detaches)
        assertEquals(2, ports.watches.count { o -> o.key == next })
        assertTrue(ports.watches.all { o -> !o.lead && o.view.calls.all { call -> call == "detach" || call == "destroy" } })
    }

    @Test fun watchCallbacksKeepShownFocusAndDoNotMarkSeen() = AgentRouteScenario().use {
        val seen = mutableListOf<AgentKey>()
        val hubHost = it.rig.app.hubHost
        val hub = hubHost.javaClass.getDeclaredField("hub").apply { isAccessible = true }
        val original = hub.get(hubHost)
        val type = HubInterface::class.java
        val recordingHub = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "markSeen" -> seen.add(AgentKey(args[0] as String, args[1] as String))
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                else -> null
            }
        }
        hub.set(hubHost, recordingHub)
        try {
            it.show()
            assertEquals(listOf(it.rig.key), seen)
            val shown = it.opened
            val editor = it.inputViews().single()
            assertTrue(editor.requestFocus())
            it.rig.frames()
            assertTrue("fixture editor has Android focus", editor.isFocused)
            val calls = shown.view.calls.toList()
            val watch = it.watch(next)
            watch.deskFrame("watched output", "second row")
            watch.listener.onInterrupt("watch interrupt report")
            watch.listener.onState(TermState(TermPhase.Failed("stream ended"), 80u, 2u))
            it.rig.frames()
            assertSame(editor, it.inputViews().single())
            assertTrue("watch callbacks leave Android focus with the shown editor", editor.isFocused)
            assertEquals(listOf(it.rig.key), seen)
            assertEquals(it.rig.key, it.rig.home.openKey)
            assertEquals(calls, shown.view.calls)
            assertTrue(watch.view.calls.isEmpty())
        } finally {
            hub.set(hubHost, original)
        }
    }

    // Review 148 MED 2: a sibling reaches the hub as an observer (watchTerminal), so only
    // siblings, never the shown pane, report "Attaching" while a desk resize reattaches.
    @Test fun hubPortsWatchSiblingsAsObserversNotAsOpenTerminals() = AgentRouteScenario().use {
        val calls = mutableListOf<String>()
        val hubHost = it.rig.app.hubHost
        val hub = hubHost.javaClass.getDeclaredField("hub").apply { isAccessible = true }
        val original = hub.get(hubHost)
        val type = HubInterface::class.java
        val recordingHub = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                else -> { calls += "${method.name} ${args?.take(2)}"; null }
            }
        }
        hub.set(hubHost, recordingHub)
        try {
            val listener = object : TerminalListener {
                override fun onFrame(frame: ByteArray) {}
                override fun onState(state: TermState) {}
                override fun onInterrupt(report: String) {}
            }
            assertNull(HubPorts(it.rig.app).watchTerminal(next, listener, null))
            assertEquals(listOf("watchTerminal [workstation, t2]"), calls)
        } finally {
            hub.set(hubHost, original)
        }
    }

    // Sibling watches open with the app's theme from the start, so a swipe preview never
    // paints the engine's default palette before the shown attach replaces it.
    @Test fun siblingWatchesOpenWithTheAppsTheme() = AgentRouteScenario().use {
        it.show()
        val graphite = kuddeColors(ThemeName.Graphite).terminalTheme()
        val watches = it.rig.ports.watches
        assertEquals(2, watches.size)
        assertEquals(listOf(graphite, graphite), watches.map { w -> w.theme })
        assertEquals(graphite, it.opened.theme)
    }

    @Test fun aThemeChangeReopensTheSiblingWatchesInTheNewTheme() = AgentRouteScenario().use {
        it.show()
        val paper = kuddeColors(ThemeName.Paper).terminalTheme()
        val old = it.rig.ports.watches.toList()
        it.dark = false
        it.rig.frames(2)
        it.draw()
        assertTrue("the old watches were released", old.all { w -> w.detaches == 1 })
        val fresh = it.rig.ports.watches.drop(old.size)
        assertEquals(setOf(next, shell), fresh.map { w -> w.key }.toSet())
        assertEquals(listOf(paper, paper), fresh.map { w -> w.theme })
    }

    @Test fun theNewestWatchRowsAppearBeforeTakeoverAndYieldToTheShownFrame() = AgentRouteScenario().use {
        it.readerOn()
        it.show()
        val b = it.watch(next)
        val ports = it.rig.ports
        val deskRow = List(80) { col ->
            when (col) {
                79 -> FCell(bg = 0xde02c4)
                else -> FCell(text = "fixed desk row".getOrNull(col)?.toString().orEmpty())
            }
        }
        b.listener.onState(TermState(TermPhase.Watching, 80u, 2u))
        b.listener.onFrame(frameOf(80, 2, mapOf(0 to deskRow, 1 to cellsOf("old row"))))
        b.listener.onFrame(frameOf(80, 2, mapOf(1 to cellsOf("latest desk row")), full = false))
        it.rig.cache.store(next, frameOf(80, 2, mapOf(0 to cellsOf("older disk row"))))
        ports.paintOnOpen = { open -> open.key != next }
        var now = 0L
        ports.clock = { now }
        val step = semanticsNodes().flatMap { node -> node.config.getOrElse(SemanticsActions.CustomActions) { emptyList() } }
            .single { action -> action.label == "Next terminal" }
        assertTrue(step.action())
        it.rig.await("the opening paint contains both observer rows") {
            heard("fixed desk row") && heard("latest desk row")
        }
        it.assertDeskEdgeIsPainted()
        assertFalse(heard("old row"))
        assertFalse(heard("older disk row"))
        now = 399
        it.rig.frames()
        assertEquals(1, ports.opens.size)
        assertTrue(heard("latest desk row"))
        now = 400
        it.rig.await("the measured destination opens at 400 ms", realWaitMs = 1_500) { ports.opens.size == 2 }
        val shown = it.opened
        assertTrue(shown.lead)
        assertEquals(it.rig.key, ports.opens.first().key)
        val requested = GridSize(shown.cols.toInt(), shown.rows.toInt())
        assertEquals(it.rig.app.lastPhoneGrid, requested)
        assertNotEquals(GridSize(80, 2), requested)
        assertTrue(heard("latest desk row"))
        shown.listener.onState(TermState(TermPhase.Typing, shown.cols, shown.rows))
        it.rig.frames()
        it.assertDeskEdgeIsPainted()
        assertTrue(heard("latest desk row"))

        val liveRows = (0 until requested.rows).associateWith { row ->
            if (row == 0) cellsOf("shown reply") else emptyList()
        }
        shown.listener.onFrame(frameOf(requested.cols, requested.rows, liveRows))
        b.deskFrame("late observer row", "late observer row")
        it.rig.await("the shown reply replaces the seed", realWaitMs = 2_500) { heard("shown reply") }
        assertFalse(heard("latest desk row"))
        assertFalse(heard("late observer row"))
    }

    @Test fun aDeltaWithoutACurrentFullFrameFallsBack() = AgentRouteScenario().use {
        it.readerOn()
        it.rig.ports.paintOnOpen = { open -> open.key != next }
        it.show()
        val b = it.watch(next)
        b.listener.onState(TermState(TermPhase.Watching, 80u, 2u))
        b.listener.onFrame(frameOf(80, 2, mapOf(1 to cellsOf("delta without base")), full = false))
        it.rig.cache.store(next, frameOf(80, 2, mapOf(0 to cellsOf("opening fallback"))))
        it.rig.ports.clock = { 0 }
        assertTrue(it.rig.home.tab(true))
        it.rig.await("the existing fallback opens", realWaitMs = 2_500) { heard("opening fallback") }
        assertFalse(heard("delta without base"))
    }

    // Review 153 F1: the desk resized B and Rust queued Attaching, but the listener has not
    // heard it yet. The step must not take the retired grid.
    @Test fun aStateStillOnItsWayKeepsTheOldGridFromSeedingTheStep() = AgentRouteScenario().use {
        it.readerOn()
        it.rig.ports.paintOnOpen = { open -> open.key != next }
        it.show()
        val b = it.watch(next)
        b.deskFrame("pre resize", "old row")
        b.view.pendingState = true
        it.rig.cache.store(next, frameOf(80, 2, mapOf(0 to cellsOf("opening fallback"))))
        it.rig.ports.clock = { 0 }
        assertTrue(it.rig.home.tab(true))
        it.rig.await("the existing fallback opens", realWaitMs = 2_500) { heard("opening fallback") }
        assertFalse(heard("pre resize"))
    }

    @Test fun reconnectAndFreshAttachDiscardTheOldImage() = AgentRouteScenario().use {
        it.readerOn()
        it.rig.ports.paintOnOpen = { open -> open.key != next }
        it.show()
        val original = it.rig.snapshot
        val b = it.watch(next)
        val c = it.watch(shell)
        val machine = original.machines.single()
        it.rig.publish(original.copy(machines = listOf(unreachable(machine.name, 1L).copy(desk = machine.desk))))
        it.rig.frames()
        assertEquals(1, b.detaches)
        assertEquals(1, c.detaches)
        it.rig.publish(original.copy(others = emptyList()))
        it.rig.frames()
        val replacement = it.watch(next)
        assertNotSame(b, replacement)
        assertEquals(1, it.rig.ports.watches.count { open -> open.key == shell })
        b.deskFrame("retired observer", "old row")
        replacement.deskFrame("pre resize", "old row")
        replacement.listener.onState(TermState(TermPhase.Attaching, 80u, 2u))
        replacement.listener.onState(TermState(TermPhase.Watching, 90u, 2u))
        replacement.listener.onFrame(frameOf(90, 2, mapOf(1 to cellsOf("delta after resize")), full = false))
        it.rig.cache.store(next, frameOf(80, 2, mapOf(0 to cellsOf("opening fallback"))))
        it.rig.ports.clock = { 0 }
        assertTrue(it.rig.home.tab(true))
        it.rig.await("fallback after resize with no fresh full frame", realWaitMs = 2_500) { heard("opening fallback") }
        assertFalse(heard("pre resize"))
        assertFalse(heard("retired observer"))
        assertFalse(heard("delta after resize"))
    }

    @Test fun reopeningFromStopRebuildsOnceAndKeepsTheShownSession() = AgentRouteScenario().use {
        it.rig.ports.paintOnOpen = { open -> open.key != next }
        it.show()
        val shown = it.opened
        val b = it.watch(next)
        val c = it.watch(shell)
        val stay = it.rig.app.stayConnected
        val wasOn = stay.isOn()
        if (!wasOn) stay.toggle()
        try {
            it.controller!!.pause().stop()
            assertEquals(1, b.detaches)
            assertEquals(1, c.detaches)
            assertEquals(0, shown.detaches)
            b.deskFrame("late pending frame", "ignored")
            it.controller!!.restart().start().resume()
            it.rig.frames()
            assertEquals(4, it.rig.ports.watches.size)
            assertNotSame(b, it.watch(next))
            assertNotSame(c, it.watch(shell))
            assertEquals(1, it.rig.ports.opens.size)
            assertEquals(0, shown.detaches)
            it.rig.home.close()
            it.rig.frames()
            assertTrue(it.rig.ports.watches.all { open -> open.detaches == 1 })
        } finally {
            if (!wasOn) stay.toggle()
        }
    }

    @Test fun layoutChangesKeepMatchingHandlesAndDeskCloseKeepsTheVisit() = AgentRouteScenario().use {
        it.show()
        val main = SpacesFixtures.MAIN
        val b = it.watch(next)
        val c = it.watch(shell)
        it.replaceTabs(main.copy(cells = main.cells.reversed()), SpacesFixtures.TWO)
        assertEquals(2, it.rig.ports.watches.size)
        val added = AgentKey(it.rig.key.machine, "b1")
        it.replaceTabs(main.copy(cells = listOf(main.cells[0], main.cells[2], SpacesFixtures.BUILD.cells[1])))
        assertEquals(1, b.detaches)
        assertEquals(0, c.detaches)
        val new = it.watch(added)
        b.deskFrame("retired observer", "old row")
        assertEquals(3, it.rig.ports.watches.size)
        assertEquals(it.rig.key, it.rig.home.openKey)
        assertEquals(1, it.rig.ports.opens.size)
        it.replaceTabs()
        assertEquals(1, c.detaches)
        assertEquals(1, new.detaches)
        assertEquals(it.rig.key, it.rig.home.openKey)
        assertEquals(0, it.opened.detaches)
    }

    @Test fun aDeskMoveChangesTheTabWithoutReopeningTheShownSession() = AgentRouteScenario().use {
        it.show()
        val main = SpacesFixtures.MAIN
        val b = it.watch(next)
        val c = it.watch(shell)
        val original = it.rig.snapshot
        val machine = original.machines.single()
        val desk = machine.desk!!
        val space = desk.spaces.single()
        val oldTab = main.copy(cells = main.cells.drop(1))
        val newTab = main.copy(cells = listOf(main.cells[0], SpacesFixtures.TWO.cells.single()))
        // The same tab ID in a different space is a different tab.
        val spaces = listOf(space.copy(tabs = listOf(oldTab)), space.copy(id = "s-tools", tabs = listOf(newTab)))
        it.rig.publish(original.copy(machines = listOf(machine.copy(desk = desk.copy(spaces = spaces)))))
        it.rig.frames()
        assertEquals(1, b.detaches)
        assertEquals(1, c.detaches)
        assertEquals(AgentKey(it.rig.key.machine, "t5"), it.rig.ports.watches.last().key)
        assertEquals(3, it.rig.ports.watches.size)
        assertEquals(1, it.rig.ports.opens.size)
        assertEquals(0, it.opened.detaches)
    }

    @Test fun switchingMachinesDoesNotReuseWatchersWithMatchingLayoutIds() = AgentRouteScenario().use {
        val snapshot = it.rig.snapshot
        val second = "server"
        it.rig.publish(snapshot.copy(
            machines = snapshot.machines + snapshot.machines.single().copy(name = second),
            agents = snapshot.agents + snapshot.agents.map { row -> row.copy(machine = second) },
            others = snapshot.others + snapshot.others.map { row -> row.copy(machine = second) },
        ))
        it.show()
        val b = it.watch(next)
        val c = it.watch(shell)
        val newShown = it.rig.key.copy(machine = second)
        it.rig.home.open(newShown)
        it.rig.frames()
        assertEquals(1, b.detaches)
        assertEquals(1, c.detaches)
        assertEquals(newShown, it.opened.key)
        assertEquals(setOf(next.copy(machine = second), shell.copy(machine = second)),
            it.rig.ports.watches.filter { watch -> watch.detaches == 0 }.map { watch -> watch.key }.toSet())
    }

    @Test fun selectingASinglePaneTabClosesEveryOldWatch() = AgentRouteScenario().use {
        it.show()
        val b = it.watch(next)
        val c = it.watch(shell)
        it.rig.home.open(AgentKey(it.rig.key.machine, "t5"))
        it.rig.frames()
        assertEquals(1, b.detaches)
        assertEquals(1, c.detaches)
        assertEquals(2, it.rig.ports.watches.size)
    }
}
