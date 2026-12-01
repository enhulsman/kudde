package dev.kudde.android.ui.agents

import android.app.KeyguardManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.ui.platform.LocalContext
import dev.kudde.android.ui.agent.AgentPorts
import dev.kudde.android.ui.agent.HubPorts
import dev.kudde.android.ui.agent.renameDialogState
import dev.kudde.android.ui.agent.SiblingPanes
import uniffi.kudde_mobile.HubSnapshot
import dev.kudde.android.KuddeApp
import dev.kudde.android.ui.components.rememberWallClock
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.spaces.SpacesScreen
import dev.kudde.android.ui.terminal.terminalTheme
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.spaces.TabOverviewRoute
import dev.kudde.android.ui.spaces.spacesTexts
import dev.kudde.android.ui.spaces.spacesUi
import dev.kudde.android.ui.agent.AgentHost
import dev.kudde.android.ui.setup.HomeDeviceSecurity
import dev.kudde.android.ui.setup.openScreenLockSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import uniffi.kudde_mobile.HubSnapshot

/**
 * The home fed by the app's hub, [flows] (Machines, Add machine) and
 * [home] (the open terminal, "Other terminals"): the Agents view or the
 * Spaces view, the one chosen last (app.homeView), and the tab overview
 * opened from a tab line. An open agent shows its terminal screen
 * (AgentHost), with the home composed underneath only while leaving. One clock ticks each second while the
 * screen is started; only the ages read it every tick, and the rows are
 * rebuilt once a minute for "last connected".
 */
@Composable
fun AgentsRoute(app: KuddeApp, flows: MachineFlows, home: AgentsHome, ports: AgentPorts = remember(app) { HubPorts(app) }) {
    val snapshot by app.hubHost.snapshot.collectAsState()
    val startError by app.hubHost.startError.collectAsState()
    val terminalTheme = KuddeTheme.colors.terminalTheme()
    val currentTheme by rememberUpdatedState(terminalTheme)
    val watches = remember(home, ports) { SiblingPanes(ports) { currentTheme } }
    DisposableEffect(app, home, watches) {
        val listener: (HubSnapshot) -> Unit = { watches.refresh(home.openKey, it, app.hubHost.hub) }
        app.hubHost.addSnapshotListener(listener)
        home.onWatchedStep = watches::takeStepFrame
        onDispose {
            app.hubHost.removeSnapshotListener(listener)
            home.onWatchedStep = null
        }
    }
    LifecycleStartEffect(watches) {
        watches.start(home.openKey, app.hubHost.snapshot.value, app.hubHost.hub)
        onStopOrDispose { watches.stop() }
    }
    val clock = rememberWallClock()
    val minute by remember(clock) { derivedStateOf { clock.value / 60_000 } }
    val context = LocalContext.current
    val deviceSecurity = remember(context) {
        HomeDeviceSecurity { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { deviceSecurity.onReturn() }
    val secure = deviceSecurity.secure
    val res = context.resources
    val is24 = DateFormat.is24HourFormat(context)
    val time = remember(is24) { timeFormat(is24) }
    // Read without subscribing: the route follows [minute], not every tick.
    val ui = remember(snapshot, startError, minute, res, time, secure) {
        agentsUi(snapshot, Snapshot.withoutReadObservation { clock.value }, res, time, startError, isDeviceSecure = secure)
    }
    val spin = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    var sheetKey by remember { mutableStateOf<AgentKey?>(null) }
    var peek by remember { mutableStateOf<SubAgentUi?>(null) }
    val sheet = sheetKey?.let { agentSheet(ui, it, res) }
    val actions = remember(flows, home, app, context) {
        AgentsActions(
            onMachines = flows::openMachines,
            onAddMachine = flows::openAddMachine,
            onOpen = home::open,
            onCloseSheet = home::close,
            onToggleOthers = home::toggleOthers,
            onRetry = app.hubHost::retry,
            onContinueSetup = { flows.openSetup(it) },
            onNewTerminal = app.newTerminal::tapNew,
            onScreenLock = { openScreenLockSettings { context.startActivity(it) } },
            onShowSheet = { sheetKey = it },
        )
    }
    val new = app.newTerminal
    val newUi = NewEntryUi(
        enabled = newEnabled(snapshot),
        sheet = new.sheet?.let { newSheetUi(snapshot, it, res) },
        noMachine = new.noMachine,
    )
    val newActions = remember(new) {
        NewSheetActions(
            onNew = new::tapNew,
            onNoMachineGone = new::noMachineShown,
            onMachine = new::chooseMachine,
            onPlace = new::choosePlace,
            onStart = new::start,
            onClose = new::close,
        )
    }
    // The Spaces view's place is held here, above the terminal that replaces the list,
    // so Back from a terminal shows it where it was (design D6).
    val spacesState = rememberLazyListState()
    val rename = remember(ports) { renameDialogState(ports) }
    // The tab overview opened from a tab line; Back from it returns to Spaces, and a
    // terminal opened from it returns to it.
    var overview by remember { mutableStateOf<OverviewAt?>(null) }
    val homeView = app.homeView
    val open = home.openKey
    LaunchedEffect(open, sheet, peek) {
        if (open != null || (sheet == null && peek == null)) sheetKey = null
        if (open != null) peek = null
    }
    val at = overview
    val list: @Composable () -> Unit = {
        when {
            at != null -> TabOverviewRoute(app, at.machine, at.spaceId, at.tabId, onBack = { overview = null }, onOpen = home::open, ports = ports)
            homeView.spaces -> {
                BackHandler(enabled = new.sheet != null, onBack = new::close)
                val spaces = remember(snapshot, ui, res) { spacesUi(snapshot, ui, spacesTexts(res)) }
                SpacesScreen(
                    spaces, clock, spin, actions,
                    onTab = { machine, spaceId, tabId -> overview = OverviewAt(machine, spaceId, tabId) },
                    state = spacesState,
                    needsYou = ui.needsYou.size,
                    onHomeView = homeView::choose,
                    new = newUi,
                    newActions = newActions,
                    rename = rename,
                )
            }
            else -> {
                BackHandler(enabled = new.sheet != null, onBack = new::close)
                AgentsScreen(ui, home.othersExpanded, null, clock, spin, actions, new = newUi, newActions = newActions, onHomeView = homeView::choose)
            }
        }
    }
    if (open != null) AgentHost(app, home, open, ports, watches, leaveContent = list)
    else Box(Modifier.fillMaxSize()) {
        SideEffect { watches.show(null, app.hubHost.snapshot.value, app.hubHost.hub) }
        val closeSheet = { sheetKey = null }
        val closePeek = { peek = null }
        // Each sheet covers what is under it for the keyboard as well as for
        // readers: focus stays in the topmost layer and cannot enter a covered one.
        Box(
            Modifier.layer(covered = sheet != null || peek != null, top = false)
                .then(if (sheet != null || peek != null) Modifier.clearAndSetSemantics {} else Modifier),
        ) { list() }
        BackHandler(enabled = sheet != null, onBack = closeSheet)
        sheet?.let {
            Box(
                Modifier.fillMaxSize().layer(covered = peek != null, top = peek == null)
                    .then(if (peek != null) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                AgentSheet(it, clock, closeSheet, onPeek = { child -> peek = child }, covered = peek != null)
            }
        }
        BackHandler(enabled = peek != null, onBack = closePeek)
        peek?.let { child ->
            // The child's own lifetime decides, not the parent's list: a pane at
            // the desk takes it off that list while it runs on. It has ended only
            // when a connected machine's fresh list lacks it; while the machine
            // is away that is unknown, and the peek waits for it.
            val present = childLive(snapshot, child.key) != false
            Box(Modifier.fillMaxSize().layer(covered = false, top = true)) {
                SubAgentPeek(child, present, ports, closePeek)
            }
        }
    }
}

/** A layer of the home: a covered one cannot be entered, the top sheet cannot be left. */
private fun Modifier.layer(covered: Boolean, top: Boolean) = focusProperties {
    if (covered) onEnter = { cancelFocusChange() }
    if (top) onExit = { cancelFocusChange() }
}.focusGroup()

/** Whether [key] is a live child on its machine; null while that machine's terminal list is not current. */
internal fun childLive(snapshot: HubSnapshot, key: AgentKey): Boolean? =
    snapshot.machines.find { it.name == key.machine }?.liveChildren?.contains(key.address)

/** Where the tab overview opened from the Spaces view shows: a machine's space, at a tab. */
private data class OverviewAt(val machine: String, val spaceId: String, val tabId: String)

/** "14:05", or "2:05 PM" when the phone uses a 12-hour clock. */
internal fun timeFormat(is24: Boolean): (Long) -> String {
    val pattern = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.getDefault())
    return { ms -> pattern.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())) }
}
