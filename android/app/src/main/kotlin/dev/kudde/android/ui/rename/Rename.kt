package dev.kudde.android.ui.rename

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.kudde.android.ui.agents.AgentKey
import uniffi.kudde_mobile.DeskPaneView
import uniffi.kudde_mobile.DeskSpaceView
import uniffi.kudde_mobile.DeskTabView
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.MachineState
import uniffi.kudde_mobile.RenameOutcome
import uniffi.kudde_mobile.RenameTarget

// Renaming a pane, tab or space from the phone (rename-from-phone, #44; spaces
// spec "Panes, tabs and spaces can be renamed from the phone"; design D4):
// what may be renamed, the dialog's state, and how a rename's outcome shows.
// The hub writes the name into the desk's layout document; this side only
// offers it where it can work and maps the outcome to the approved texts.

enum class RenameKind { Pane, Tab, Space }

/** A rename to offer: [target] on [machine], a [kind], whose own name is [current] ("" when it has none). */
data class RenameAsk(val machine: String, val target: RenameTarget, val kind: RenameKind, val current: String)

/**
 * A name as the dialog sends it, cleaned as names are for display (agent-names
 * spec): control characters removed, whitespace runs collapsed to one space,
 * trimmed. Not cut: the desk keeps the whole name.
 */
fun cleanName(text: String): String =
    text.filterNot { it.isISOControl() }.replace(Regex("\\s+"), " ").trim()

/** D4: offered only while the machine is connected (its layout read since). */
private fun connected(snapshot: HubSnapshot, machine: String): Boolean =
    snapshot.machines.firstOrNull { it.name == machine }?.state is MachineState.Connected

/** The pane [key]'s terminal sits in, renamable: null in no pane, or one the hub cannot find by id. */
fun paneRename(snapshot: HubSnapshot, key: AgentKey): RenameAsk? {
    if (!connected(snapshot, key.machine)) return null
    val desk = snapshot.machines.first { it.name == key.machine }.desk ?: return null
    // A terminal in two panes is a terminal in its first only: the reading leaves the others vacant.
    val cell = desk.spaces.asSequence().flatMap { it.tabs }.flatMap { it.cells }
        .firstOrNull { (it.pane as? DeskPaneView.Terminal)?.address == key.address } ?: return null
    val id = cell.paneId ?: return null
    return RenameAsk(key.machine, RenameTarget.Pane(id), RenameKind.Pane, cell.title.orEmpty())
}

/** [tab] of [machine], renamable: null when the hub could not find it by its id, or the machine is not connected. */
fun tabRename(snapshot: HubSnapshot, machine: String, tab: DeskTabView): RenameAsk? =
    if (tab.renamable && connected(snapshot, machine)) RenameAsk(machine, RenameTarget.Tab(tab.id), RenameKind.Tab, tab.ownName) else null

/** [space] of [machine], renamable, as [tabRename]. */
fun spaceRename(snapshot: HubSnapshot, machine: String, space: DeskSpaceView): RenameAsk? =
    if (space.renamable && connected(snapshot, machine)) RenameAsk(machine, RenameTarget.Space(space.id), RenameKind.Space, space.ownName) else null

/** Why the dialog stays open after Rename: each has its approved text. */
enum class RenameProblem { DeskKeptChanging, NotConnected }

/**
 * The rename dialog, held by the screen that shows it. [rename] runs the hub's
 * rename for an ask and the cleaned name; it may block, the caller moves it off
 * the main thread.
 */
class RenameDialogState(
    private val rename: suspend (RenameAsk, String) -> RenameOutcome = { _, _ -> RenameOutcome.NOT_CONNECTED },
) {
    var ask by mutableStateOf<RenameAsk?>(null)
        private set
    var text by mutableStateOf(TextFieldValue(""))
    /** A rename is under way: Rename waits for it. */
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<RenameProblem?>(null)
        private set
    /** The field takes the focus (and the keyboard) when the dialog opens; off for still screenshots. */
    var focusField = true

    /** Rename is enabled while the cleaned text differs from the current name, and no rename runs. */
    val canRename: Boolean
        get() = ask?.let { !busy && cleanName(text.text) != cleanName(it.current) } ?: false

    /** Opens the dialog for [ask], its current name filled in, the cursor at its end. */
    fun open(ask: RenameAsk) {
        this.ask = ask
        text = TextFieldValue(ask.current, TextRange(ask.current.length))
        busy = false
        problem = null
    }

    fun close() {
        ask = null
        busy = false
        problem = null
    }

    /**
     * Renames to the cleaned text. Renamed and Gone close the dialog (a target
     * that is gone shows nothing: the desk view follows); the desk that kept
     * changing and a machine that is not connected keep it open with their
     * text; any other failure keeps it open as it was.
     */
    suspend fun submit() {
        val asked = ask ?: return
        if (!canRename) return
        busy = true
        problem = null
        val outcome = rename(asked, cleanName(text.text))
        if (ask !== asked) return
        busy = false
        when (outcome) {
            RenameOutcome.RENAMED, RenameOutcome.GONE -> close()
            RenameOutcome.DESK_KEPT_CHANGING -> problem = RenameProblem.DeskKeptChanging
            RenameOutcome.NOT_CONNECTED -> problem = RenameProblem.NotConnected
            RenameOutcome.FAILED -> Unit
        }
    }
}
