package dev.kudde.android.ui.agent

import android.content.Context
import android.os.SystemClock
import dev.kudde.android.KuddeApp
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.chat.Languages
import dev.kudde.android.ui.chat.PlatformLanguages
import dev.kudde.android.ui.chat.Speaker
import dev.kudde.android.ui.chat.TtsSpeaker
import dev.kudde.android.ui.rename.RenameDialogState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.kudde_mobile.RenameOutcome
import uniffi.kudde_mobile.RenameTarget
import uniffi.kudde_mobile.ChangesInterface
import uniffi.kudde_mobile.ChatInterface
import uniffi.kudde_mobile.HubException
import uniffi.kudde_mobile.TerminalListener
import uniffi.kudde_mobile.TerminalTheme
import uniffi.kudde_mobile.TerminalViewInterface

/** The native objects and monotonic time used by one visit to an agent. */
interface AgentPorts {
    fun openTerminal(key: AgentKey, cols: UShort, rows: UShort, lead: Boolean, listener: TerminalListener, theme: TerminalTheme?): TerminalViewInterface?
    /**
     * A desk-sized sibling observer exposing only its release operation and its pending-state
     * check to the owner. The hub opens it as an observer (watchTerminal), so a desk resize
     * marks only siblings Attaching.
     */
    fun watchTerminal(key: AgentKey, listener: TerminalListener, theme: TerminalTheme?): SiblingHandle? =
        openTerminal(key, 1u, 1u, false, listener, theme)?.releaseOnly()

    fun openChat(key: AgentKey): ChatInterface?
    fun openChanges(key: AgentKey): ChangesInterface?
    fun now(): Long

    /**
     * The terminal's screen as plain text for a tab overview tile, or null when the desk
     * gives none. Reads only (no attach, no seen mark). Blocks: call it off the main thread.
     */
    fun readScreen(key: AgentKey): String? = null

    /** Android's text-to-speech for reading answers aloud (read-aloud D1); made when the mode turns on. */
    fun openSpeaker(context: Context): Speaker? = TtsSpeaker(context)

    /** The platform's language detection, picking each answer's voice (read-aloud D3). */
    fun languages(context: Context): Languages = PlatformLanguages(context)

    /** Renames a space, tab or pane on [machine] (rename-from-phone). Blocks: call it off the main thread. */
    fun rename(machine: String, target: RenameTarget, name: String): RenameOutcome = RenameOutcome.NOT_CONNECTED

    /**
     * "Mute alerts" ([mute]) or "Unmute alerts" for [key]'s agent (mute-session): true
     * when the desk took it. [pid] and [start] come from the rendered agent.
     * Blocks: call it off the main thread.
     */
    fun setMuted(key: AgentKey, mute: Boolean, pid: Long, start: ULong?): Boolean = false
}

/** The rename dialog's state, renaming through [ports] off the main thread. */
fun renameDialogState(ports: AgentPorts) = RenameDialogState { ask, name ->
    withContext(Dispatchers.IO) { ports.rename(ask.machine, ask.target, name) }
}

/** Reads the current hub on each open, including after a failed start or a reconnect. */
class HubPorts(private val app: KuddeApp) : AgentPorts {
    override fun openTerminal(key: AgentKey, cols: UShort, rows: UShort, lead: Boolean, listener: TerminalListener, theme: TerminalTheme?): TerminalViewInterface? =
        app.hubHost.hub?.openTerminal(key.machine, key.address, cols, rows, lead, listener, theme)

    override fun watchTerminal(key: AgentKey, listener: TerminalListener, theme: TerminalTheme?): SiblingHandle? =
        app.hubHost.hub?.watchTerminal(key.machine, key.address, listener, theme)?.releaseOnly()

    override fun openChat(key: AgentKey): ChatInterface? =
        app.hubHost.hub?.openChat(key.machine, key.address)

    override fun openChanges(key: AgentKey): ChangesInterface? =
        app.hubHost.hub?.openChanges(key.machine, key.address)

    override fun readScreen(key: AgentKey): String? =
        app.hubHost.hub?.readScreen(key.machine, key.address)

    override fun rename(machine: String, target: RenameTarget, name: String): RenameOutcome =
        app.hubHost.hub?.rename(machine, target, name) ?: RenameOutcome.NOT_CONNECTED

    override fun setMuted(key: AgentKey, mute: Boolean, pid: Long, start: ULong?): Boolean {
        val hub = app.hubHost.hub ?: return false
        return try {
            hub.setMuted(key.machine, key.address, mute, pid, start)
            true
        } catch (_: HubException) {
            // No text approved for a refusal: the menu keeps offering the same item.
            false
        }
    }

    override fun now(): Long = SystemClock.uptimeMillis()
}

/** What the sibling owner may do with an observer: check for a state in transit, and release it. */
interface SiblingHandle : AutoCloseable {
    /** True while a state is on its way to the listener, so its grid may be retired (review 153 F1). */
    fun statePending(): Boolean
}

/** Detaches and frees the view on close; nothing else of it reaches the owner. */
private fun TerminalViewInterface.releaseOnly(): SiblingHandle = object : SiblingHandle {
    override fun statePending() = this@releaseOnly.statePending()
    override fun close() {
        detach()
        (this@releaseOnly as? AutoCloseable)?.close()
    }
}
