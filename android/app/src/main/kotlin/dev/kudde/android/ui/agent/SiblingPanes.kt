package dev.kudde.android.ui.agent

import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.spaces.DeskOrder
import dev.kudde.android.ui.spaces.DeskStop
import dev.kudde.android.ui.terminal.TerminalGrid
import uniffi.kudde_mobile.HubInterface
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState
import uniffi.kudde_mobile.TerminalListener
import uniffi.kudde_mobile.TerminalTheme

/** Main-thread owner of the watches for the tab of the committed host. */
internal class SiblingPanes(private val ports: AgentPorts, private val theme: () -> TerminalTheme? = { null }) {
    private data class Tab(val machine: String, val spaceId: String, val tabId: String)

    private val entries = mutableMapOf<AgentKey, Watch>()
    private var tab: Tab? = null
    private var shown: AgentKey? = null
    private var started = false
    private var lastSnapshot: HubSnapshot? = null
    private var lastHub: HubInterface? = null
    private var watchedTheme: TerminalTheme? = null

    fun start(key: AgentKey?, snapshot: HubSnapshot, hub: HubInterface?) {
        started = true
        refresh(key, snapshot, hub)
    }

    fun stop() {
        started = false
        lastSnapshot = null
        lastHub = null
        watchedTheme = null
        clear()
    }

    /** Called after the old host's effects have released its shown session. */
    fun show(key: AgentKey?, snapshot: HubSnapshot, hub: HubInterface?) {
        if (shown != key) lastSnapshot = null
        shown = key
        refresh(key, snapshot, hub)
    }

    /** A snapshot can change membership before the next Compose frame. */
    fun refresh(key: AgentKey?, snapshot: HubSnapshot, hub: HubInterface?) {
        if (!started || key != shown) return
        val appTheme = theme()
        if (lastSnapshot === snapshot && lastHub === hub && watchedTheme == appTheme) return
        // A watch keeps the palette it opened with, so a theme change reopens them all.
        if (lastHub !== hub || watchedTheme != appTheme) clear()
        lastSnapshot = snapshot
        lastHub = hub
        watchedTheme = appTheme

        val stops = key?.let { DeskOrder.stops(snapshot, it) }.orEmpty()
        val currentTab = stops.firstOrNull { it.key == key }?.tab()
        if (currentTab != tab) {
            clear()
            tab = currentTab
        }
        if (currentTab == null) return

        val wanted = stops.asSequence().map { it.key }.filterNot { it == key }.toSet()
        (entries.keys - wanted).forEach(::retire)
        for (sibling in wanted - entries.keys) {
            val watch = Watch()
            val handle = ports.watchTerminal(sibling, watch, appTheme)
            if (handle == null) {
                watch.release()
                continue
            }
            watch.handle = handle
            entries[sibling] = watch
        }
    }

    /** Uses the same current snapshot as the committed navigation step. */
    fun takeStepFrame(snapshot: HubSnapshot, from: AgentKey, to: AgentKey): ByteArray? {
        if (shown != from || !started) return null
        val stops = DeskOrder.stops(snapshot, from)
        val currentTab = stops.firstOrNull { it.key == from }?.tab()
        if (currentTab != tab || stops.none { it.key == to }) return null
        val watch = entries.remove(to) ?: return null
        return watch.release(takeFrame = true)
    }

    /** Also used just before the shown attach, for entry paths other than a step. */
    fun retire(key: AgentKey) {
        entries.remove(key)?.release()
    }

    private fun clear() {
        val old = entries.values.toList()
        entries.clear()
        tab = null
        old.forEach { it.release() }
    }

    private fun DeskStop.tab() = Tab(key.machine, spaceId, tabId)

    /**
     * Native callbacks arrive in order on one background thread. Only this
     * grid crosses threads, and snapshot and retirement share its monitor.
     */
    private class Watch : TerminalListener {
        var handle: SiblingHandle? = null
        private var watching = false
        private var released = false
        private var grid = TerminalGrid()

        @Synchronized
        override fun onFrame(frame: ByteArray) {
            if (!released && watching) grid.apply(frame, requireComplete = grid.isEmpty)
        }

        @Synchronized
        override fun onState(state: TermState) {
            if (released) return
            watching = state.phase == TermPhase.Watching
            grid = TerminalGrid()
        }

        override fun onInterrupt(report: String) = Unit

        fun release(takeFrame: Boolean = false): ByteArray? {
            val frame = synchronized(this) {
                released = true
                // A state still on its way clears this grid when it lands: the desk may have
                // retired it already (review 153 F1). Checked under the lock its delivery needs.
                val frame = if (takeFrame && handle?.statePending() != true) grid.toFullFrameOrNull() else null
                grid = TerminalGrid()
                frame
            }
            // Native detach can race the listener. It must not hold the grid lock.
            handle?.close()
            handle = null
            return frame
        }
    }
}
