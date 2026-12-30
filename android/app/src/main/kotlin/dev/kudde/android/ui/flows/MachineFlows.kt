package dev.kudde.android.ui.flows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.kudde.android.hub.HubHost
import dev.kudde.android.ui.addmachine.FieldError
import dev.kudde.android.ui.addmachine.FormErrors
import dev.kudde.android.ui.addmachine.MachineInput
import dev.kudde.android.ui.addmachine.ValidMachine
import dev.kudde.android.ui.addmachine.derivedMachineName
import dev.kudde.android.ui.addmachine.validateMachine
import dev.kudde.android.ui.hostkey.HostKeyPrompt
import dev.kudde.android.ui.hostkey.hostKeyChange
import dev.kudde.android.ui.hostkey.hostKeyPrompt
import dev.kudde.android.ui.machines.MachinesActions
import dev.kudde.android.ui.pairing.CameraAccess
import dev.kudde.android.ui.pairing.CameraLine
import dev.kudde.android.ui.pairing.CameraPermission
import dev.kudde.android.ui.pairing.PairingNotice
import dev.kudde.android.ui.pairing.PairingSearch
import dev.kudde.android.ui.pairing.ScanMessage
import dev.kudde.android.ui.pairing.ScanPanel
import dev.kudde.android.ui.pairing.SearchHandle
import dev.kudde.android.ui.setup.KeyChoice
import dev.kudde.android.ui.setup.MemorySetupProgress
import dev.kudde.android.ui.setup.PasswordPanel
import dev.kudde.android.ui.setup.PasswordPorts
import dev.kudde.android.ui.setup.PasswordSetup
import dev.kudde.android.ui.setup.SecretField
import dev.kudde.android.ui.setup.SetupCheckpoint
import dev.kudde.android.ui.setup.SetupPhase
import dev.kudde.android.ui.setup.SetupProgress
import dev.kudde.android.ui.setup.StringSecretField
import uniffi.kudde_mobile.HubException
import uniffi.kudde_mobile.HubInterface
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.MachineState
import uniffi.kudde_mobile.MachineView
import uniffi.kudde_mobile.PairingException
import uniffi.kudde_mobile.PinOutcome
import uniffi.kudde_mobile.ReachKind
import uniffi.kudde_mobile.SearchOutcome
import uniffi.kudde_mobile.parsePairingCode

/** The app's screens; switched by state, without a navigation library. */
enum class Screen {
    /** First start: before home, Machines or any alert, until a real machine connects. */
    Welcome,

    /** A phone without a screen lock, after the welcome and before step 1. */
    LockNotice,

    /** The start screen: every agent, the ones that need you first (renders 1 and 2). */
    Agents,
    Machines,
    Setup,

    /** A machine presented a different host key: both fingerprints, and only "Forget this machine's key". */
    HostKeyChanged,

    /** The restricted authorized_keys line with its Copy button. */
    KeyCommand,

    /** Appearance and the theme chosen for each mode. */
    Theme,

    /** The terminal's key bar: arrange, add, remove and reset its keys (key-bar-editor). */
    Keys,
}

/**
 * Where the person is among the Machines flows, and the hub calls those flows
 * make (machine-connection spec: add machine, host keys, the restricted line).
 * Kept in Compose state so the screens follow it, and plain enough to test
 * without a composition (MachineFlowsTest).
 *
 * The host-key rules it keeps: a trust dialog exists only for a machine whose
 * state is HostKeyUnconfirmed and confirms exactly the fingerprint it showed;
 * a changed key leads to [Screen.HostKeyChanged], where the only call is
 * forgetting the old key, and only after [askForget]'s second confirm. After
 * forgetting, nothing opens the trust dialog by itself: the machine's card
 * offers it as for any first connection.
 *
 * Removing a machine asks first ([askRemove]); only the confirm's Remove
 * calls the hub, and a refusal is kept in [error] for the Machines screen.
 */
class MachineFlows(
    private val hubHost: HubHost,
    private val progress: SetupProgress = MemorySetupProgress(SetupPhase.COMPLETED),
    private val ports: PasswordPorts = PasswordPorts.None,
    field: SecretField = StringSecretField(),
    private val isDeviceSecure: () -> Boolean = { true },
    private val camera: CameraAccess = CameraAccess.None,
    private val search: PairingSearch = PairingSearch.None,
) {
    var screen by mutableStateOf(Screen.Agents)
        private set

    /** The password way's state, with the field that is never saved. */
    val password = PasswordSetup(ports, field)

    /** The key-install detail open within step 2 (the two choices show when null). */
    var keyDetail by mutableStateOf<KeyChoice?>(null)
        private set

    /** First setup is not finished: the welcome, the lock notice and setup are all there is. */
    private val firstSetup: Boolean get() = progress.phase != SetupPhase.COMPLETED


    /** The machine [Screen.HostKeyChanged] or [Screen.Setup] is about (none for the Phone key row). */
    var machine by mutableStateOf<String?>(null)
        private set

    /** Only a submitted step 1 is waiting for its first result. */
    var waitingFor by mutableStateOf<String?>(null)
        private set

    var setupStep by mutableStateOf(1)
        private set
    var input by mutableStateOf(MachineInput())
        private set
    private var addedThisVisit by mutableStateOf(false)
    private var reachedThisVisit by mutableStateOf(false)
    private var setupOrigin = Screen.Agents

    val nameLocked: Boolean
        get() = current().machines.find { it.name == machine }?.let {
            it.hostKey != null || it.lastConnectedMs != null
        } ?: false

    fun changeInput(value: MachineInput) {
        input = if (nameLocked) value.copy(name = machine.orEmpty()) else value
        // After a search stopped on a field, each edit checks the fields again, as after a refused "Continue".
        if (pairingErrors != null) pairingErrors = validateMachine(input, current().machines.map { it.name }.filter { it != machine })
        persist()
    }

    /** The machine whose trust dialog is open, over whichever screen is showing. */
    var trusting by mutableStateOf<String?>(null)
        private set

    /** The second confirm on [Screen.HostKeyChanged] is open. */
    var confirmingForget by mutableStateOf(false)
        private set

    /** The machine whose Remove confirm is open on the Machines screen. */
    var removing by mutableStateOf<String?>(null)
        private set

    // Scanning the code from the machine (qr-pairing, design D2, D3, D5).

    /** Step 1 shows "Scan the code from the machine": the phone has a camera. */
    val scanOffered: Boolean get() = camera.hasCamera

    /** What shows under the scan button. */
    var cameraLine by mutableStateOf(CameraLine.GUIDE)
        private set

    /** Kudde's reason before the permission, or the scan screen, over step 1. */
    var scanPanel by mutableStateOf(ScanPanel.NONE)
        private set

    /** The scan screen's line for a code it will not use. */
    var scanMessage by mutableStateOf<ScanMessage?>(null)
        private set

    /** Fingerprints of the scanned code, held until a match, "Forget the scanned code", Back or a new scan. */
    var heldKeys by mutableStateOf<List<String>>(emptyList())
        private set

    /** Fingerprints that answered as a mismatch in this visit. */
    var ruledOut by mutableStateOf<List<String>>(emptyList())
        private set

    /** The search after a scan (or after "Continue" with keys held) runs: the fields are locked. */
    var searching by mutableStateOf(false)
        private set

    /** What step 1 says above the fields after a search that kept no address. */
    var pairingNotice by mutableStateOf<PairingNotice?>(null)
        private set

    /** The field checks after a match whose derived name is taken. */
    var pairingErrors by mutableStateOf<FormErrors?>(null)
        private set

    /** The running search; never saved, so process death ends it. */
    private var searchHandle: SearchHandle? = null

    /** Counts searches: the answer of one that was stopped or replaced changes nothing. */
    private var searchRun = 0

    /** The scanned code's addresses while its search runs (the name comes from its `.local` one); null for a typed address. */
    private var searchedCode: List<String>? = null

    /** What the running search dials: saved, so a rotation searches again (process death does not). */
    private class SearchArgs(val addresses: List<String>, val port: Int, val fromCode: Boolean)

    private var running by mutableStateOf<SearchArgs?>(null)

    private val onStepOne: Boolean get() = screen == Screen.Setup && setupStep == 1

    /** `<address>:<port>` while a typed address is searched alone (today's "Connecting to…" line); null for a scan's search. */
    val searchingTyped: String?
        get() = running?.takeIf { !it.fromCode }?.let { "${it.addresses.first()}:${it.port}" }

    /**
     * The composition that showed these flows is gone (a rotation, any recreation): the search
     * stops, so a late answer lists nothing and writes no checkpoint. A restored instance
     * searches again ([saver]).
     */
    fun dispose() {
        stopSearch()
    }

    /** "Scan the code from the machine": the scan screen, after the permission when it is not granted. */
    fun tapScan() {
        if (!scanOffered || !onStepOne || searching || scanPanel != ScanPanel.NONE) return
        when (camera.permission()) {
            CameraPermission.GRANTED -> openScanner()
            CameraPermission.ASK -> scanPanel = ScanPanel.REASON
            CameraPermission.REFUSED_FOR_GOOD -> cameraLine = CameraLine.REFUSED
        }
    }

    private fun openScanner() {
        cameraLine = CameraLine.GUIDE
        scanMessage = null
        scanPanel = ScanPanel.SCANNING
    }

    /** The reason screen's "Not now": nothing is asked of the system. */
    fun cameraReasonNotNow() {
        if (scanPanel == ScanPanel.REASON) scanPanel = ScanPanel.NONE
    }

    /** The reason screen's "Continue": Android's dialog. */
    fun cameraReasonContinue() {
        if (scanPanel != ScanPanel.REASON) return
        scanPanel = ScanPanel.NONE
        camera.request { granted ->
            if (!onStepOne || searching) return@request
            if (granted) openScanner() else cameraLine = CameraLine.REFUSED
        }
    }

    /** Step 1 shows again (back from Settings): a granted camera clears the refused line. */
    fun onCameraReturn() {
        if (cameraLine == CameraLine.REFUSED && camera.permission() == CameraPermission.GRANTED) cameraLine = CameraLine.GUIDE
    }

    /** The camera is allowed but cannot be opened. */
    fun onCameraFailed() {
        if (scanPanel != ScanPanel.SCANNING) return
        scanPanel = ScanPanel.NONE
        scanMessage = null
        cameraLine = CameraLine.CANNOT_OPEN
    }

    /** A text the decoder read on the scan screen: a kudde code closes it and starts the search. */
    fun onScanned(text: String) {
        if (scanPanel != ScanPanel.SCANNING) return
        val code = try {
            parsePairingCode(text)
        } catch (e: PairingException.Newer) {
            scanMessage = ScanMessage.NEWER
            return
        } catch (e: Exception) {
            scanMessage = ScanMessage.NOT_KUDDE
            return
        }
        scanPanel = ScanPanel.NONE
        scanMessage = null
        // A new scan replaces the held keys and the ruled-out set.
        heldKeys = code.fingerprints
        ruledOut = emptyList()
        pairingErrors = null
        input = input.copy(host = "", port = code.port.toString(), user = code.user)
        startSearch(code.addresses, code.port.toInt(), code = code.addresses)
    }

    /** The scan screen's "Cancel": step 1 unchanged, the camera off. */
    fun cancelScan() {
        if (scanPanel != ScanPanel.SCANNING) return
        scanPanel = ScanPanel.NONE
        scanMessage = null
    }

    /** "Forget the scanned code": the held keys go, the ruled-out keys stay for the visit. */
    fun forgetScannedCode() {
        if (searching) return
        heldKeys = emptyList()
        pairingNotice = null
        pairingErrors = null
        persist()
    }

    /** Step 2's "Connect" for a held machine: its first attempt starts. */
    fun connect() {
        val name = machine ?: return
        if (screen != Screen.Setup || setupStep != 2) return
        if (current().machines.find { it.name == name }?.held != true) return
        call { it.releaseMachine(name) }
    }

    /** After the password way's run: a held machine is released (its first attempt), any other retried. */
    private fun releaseOrRetry(name: String) {
        if (current().machines.find { it.name == name }?.held == true) call { it.releaseMachine(name) } else retry()
    }

    /** Searches [addresses] for a key in [heldKeys] (design D2); [code] is the scanned code's list, null for a typed address. */
    private fun startSearch(addresses: List<String>, port: Int, code: List<String>?) {
        stopSearch()
        val run = searchRun
        searchedCode = code
        running = SearchArgs(addresses, port, fromCode = code != null)
        searching = true
        pairingNotice = null
        waitingFor = null
        error = null
        persist()
        val typed = if (code == null) addresses.firstOrNull() else null
        val handle = search.search(addresses, port, heldKeys) { outcome ->
            if (run != searchRun || !searching) return@search
            // Only step 1 takes the answer; leaving it stops the search (show), this is a second guard.
            if (onStepOne) searchDone(outcome, port, typed) else stopSearch()
        }
        if (run == searchRun && searching) searchHandle = handle
    }

    /** Every dial is dropped, and a late answer changes nothing. */
    private fun stopSearch() {
        searchHandle?.cancel()
        searchHandle = null
        searchRun++
        searching = false
        running = null
    }

    private fun searchDone(outcome: SearchOutcome, port: Int, typed: String?) {
        searching = false
        running = null
        searchHandle = null
        when (outcome) {
            is SearchOutcome.Found -> listPinned(outcome.address, port, outcome.fingerprint)
            is SearchOutcome.Mismatch -> {
                ruledOut = (ruledOut + outcome.ruledOut).distinct()
                pairingNotice = PairingNotice.Mismatch(outcome.address)
            }
            SearchOutcome.NetworkOff -> pairingNotice = PairingNotice.NetworkOff
            is SearchOutcome.Refused -> pairingNotice = PairingNotice.Refused(outcome.address, port)
            // After a scan one line says it; a typed address searched alone gets today's text for its kind.
            is SearchOutcome.NothingAnswered -> pairingNotice =
                if (typed == null) PairingNotice.NothingAnswered else PairingNotice.Unreached(typed, port, outcome.kind)
            SearchOutcome.Cancelled -> Unit
        }
        searchedCode = null
        persist()
    }

    /**
     * A match: Address, User and Port are what was found, the name is derived as today (from the
     * code's `.local` name when it has one), and the hub call depends on what step 1 is about (design D3).
     */
    private fun listPinned(address: String, port: Int, fingerprint: String) {
        val old = current().machines.find { it.name == machine }
        val typedName = input.name.trim()
        val name = when {
            old != null && (old.hostKey != null || old.lastConnectedMs != null) -> old.name
            typedName.isNotEmpty() -> typedName
            else -> derivedMachineName(searchedCode?.firstOrNull { it.endsWith(".local", ignoreCase = true) } ?: address)
        }
        input = input.copy(host = address, port = port.toString())
        val errors = validateMachine(
            MachineInput(name, address, port.toString(), input.user),
            current().machines.map { it.name }.filter { it != machine },
        )
        val valid = errors.valid
        if (valid == null) {
            // As "Continue" would: the field says what is wrong, and the keys stay held.
            if (errors.name == FieldError.NameTaken) input = input.copy(name = name)
            pairingErrors = errors
            return
        }
        pairingErrors = null
        val held: Boolean
        val listed = when {
            old == null -> {
                held = true
                call { it.addMachinePinned(valid.name, valid.host, valid.port, valid.user, fingerprint) }.also { if (it) addedThisVisit = true }
            }
            old.hostKey == null && old.lastConnectedMs == null -> {
                held = true
                call { it.replaceMachinePinned(old.name, valid.name, valid.host, valid.port, valid.user, fingerprint) }
            }
            else -> {
                held = old.lastConnectedMs == null
                var outcome = PinOutcome.PINNED
                val ok = call { outcome = it.updateMachinePinned(old.name, valid.host, valid.port, valid.user, fingerprint) }
                if (ok && outcome == PinOutcome.KEY_CHANGED) {
                    // A reinstalled machine: nothing was written. The hub's own pinned dial reports the
                    // changed key, and the changed-key screen follows.
                    retry()
                    return
                }
                ok
            }
        }
        if (!listed) return
        machine = valid.name
        pairingNotice = null
        // The search was the reach: a held machine goes to step 2 with no "Connecting to…" line;
        // one that connected before connects under the new pin, as after "Trust and connect".
        reachedThisVisit = true
        waitingFor = if (held) null else valid.name
        input = MachineInput(if (nameLocked) valid.name else input.name, valid.host, valid.port.toString(), valid.user)
    }

    /** A typed setup reached a machine that presents a key that answered as a mismatch in this visit. */
    private fun dropRuledOut(m: MachineView) {
        trusting = null
        keyDetail = null
        password.close()
        waitingFor = null
        if (addedThisVisit && m.lastConnectedMs == null && call { it.removeMachine(m.name) }) {
            machine = null
            addedThisVisit = false
        }
        setupStep = 1
        pairingNotice = PairingNotice.Mismatch(m.host)
    }

    /** A new visit to step 1: nothing scanned, unless a checkpoint kept [held] and [ruled]. */
    private fun resetScan(held: List<String> = emptyList(), ruled: List<String> = emptyList()) {
        stopSearch()
        scanPanel = ScanPanel.NONE
        scanMessage = null
        cameraLine = CameraLine.GUIDE
        heldKeys = held
        ruledOut = ruled
        pairingNotice = null
        pairingErrors = null
    }

    /** Why the last hub call failed, shown where it was made. */
    var error by mutableStateOf<String?>(null)
        private set

    private fun current(): HubSnapshot = hubHost.snapshot.value

    /** The Machines screen's seams, wired to these flows. */
    fun actions(base: MachinesActions): MachinesActions = base.copy(
        onHostKey = ::openHostKey,
        onAddPhoneKey = { name -> openSetup(name, atLeast = 2) },
        onKeyChoice = ::openKeyChoice,
        onContinueSetup = { name -> openSetup(name) },
        onChangeAddress = { name ->
            openSetup(name)
            changeAddress()
        },
        onPhoneKey = { show(Screen.KeyCommand, null) },
        onTheme = { show(Screen.Theme, null) },
        onKeys = { show(Screen.Keys, null) },
        onAddMachine = ::openAddMachine,
        onRemove = ::askRemove,
        onConfirmRemove = ::remove,
        onCancelRemove = ::cancelRemove,
    )

    /** The Agents home's Machines button and machine notices. */
    fun openMachines() {
        if (firstSetup) return
        show(Screen.Machines, null)
    }

    /** A tapped alert: the Agents home, where its terminal opens; closes any dialog. */
    fun openAgents() {
        if (firstSetup) return
        trusting = null
        show(Screen.Agents, null)
    }

    /** Start a fresh visit; back from step 1 returns to its caller. */
    fun openAddMachine() {
        if (firstSetup) return
        beginStepOne(screen.takeIf { it == Screen.Machines } ?: Screen.Agents, MachineInput())
    }

    private fun beginStepOne(origin: Screen, fields: MachineInput) {
        setupOrigin = origin
        show(Screen.Setup, null)
        setupStep = 1
        input = fields
        addedThisVisit = false
        reachedThisVisit = false
        resetScan()
        persist()
    }

    /** The welcome's one main action: the lock notice if the phone has none, else step 1, resuming kept fields. */
    fun startFirstSetup() {
        if (screen != Screen.Welcome) return
        progress.phase = SetupPhase.IN_PROGRESS
        if (!isDeviceSecure()) {
            show(Screen.LockNotice, null)
            return
        }
        enterFirstSetup()
    }

    /** The lock notice's return from Android's settings: continues only once a lock exists. */
    fun lockNoticeContinue() {
        if (screen != Screen.LockNotice || !isDeviceSecure()) return
        enterFirstSetup()
    }

    private fun enterFirstSetup() {
        val kept = progress.checkpoint
        if (kept != null) restoreCheckpoint(kept) else beginStepOne(Screen.Agents, MachineInput())
        persist()
    }

    /** Every start before a real connection: the welcome, or the step the person left. */
    private fun resumeFirstSetup() {
        val kept = progress.checkpoint
        if (progress.phase == SetupPhase.IN_PROGRESS && kept != null) {
            restoreCheckpoint(kept)
        } else {
            screen = Screen.Welcome
        }
    }

    private fun restoreCheckpoint(kept: SetupCheckpoint) {
        screen = Screen.Setup
        // A cold start restores before the hub's first snapshot: the saved machine is kept pending, then
        // reconciled by the first real snapshot (onSnapshot), which also reopens the password choice once.
        val listed = kept.machine?.let { name -> current().machines.any { it.name == name } } == true
        machine = if (listed) kept.machine else kept.machine
        pendingMachine = kept.machine != null && !listed
        setupStep = kept.step.coerceIn(1, 3)
        input = MachineInput(kept.name, kept.host, kept.port, kept.user)
        addedThisVisit = kept.added
        reachedThisVisit = kept.reached
        resetScan(kept.heldKeys, kept.ruledOut)
        setupOrigin = runCatching { Screen.valueOf(kept.origin) }.getOrDefault(Screen.Agents)
        password.newVisit()
        keyDetail = kept.choice
        if (kept.choice == KeyChoice.PASSWORD && setupStep == 2) {
            if (pendingMachine) keyDetail = null else chooseKey(KeyChoice.PASSWORD)
        }
        pendingChoice = if (pendingMachine) kept.choice else null
    }

    /** The saved machine of a restored checkpoint, not yet seen in a snapshot. */
    private var pendingMachine = false
    private var pendingChoice: KeyChoice? = null

    /** The first snapshot that lists machines settles a pending restore: reopen the saved choice, or drop a machine that is gone. */
    private fun settlePending(snapshot: HubSnapshot) {
        if (!pendingMachine) return
        val name = machine
        when {
            name != null && snapshot.machines.any { it.name == name } -> {
                pendingMachine = false
                val choice = pendingChoice
                pendingChoice = null
                if (choice != null && screen == Screen.Setup && setupStep == 2) {
                    keyDetail = choice
                    if (choice == KeyChoice.PASSWORD) chooseKey(KeyChoice.PASSWORD)
                }
            }
            snapshot.machines.isNotEmpty() -> {
                pendingMachine = false
                pendingChoice = null
                machine = null
                keyDetail = null
            }
        }
    }

    /** An update with no record: completed only by a machine that has actually connected. */
    private fun inferCompletion(snapshot: HubSnapshot) {
        if (progress.phase == SetupPhase.UNSET && snapshot.machines.any { it.lastConnectedMs != null }) {
            progress.phase = SetupPhase.COMPLETED
            progress.checkpoint = null
            if (screen == Screen.Welcome) screen = Screen.Agents
        }
    }

    /** Only steps 1 and 2 are kept: step 3 means connected, and step 4 is never resumed. */
    private fun persist() {
        if (screen != Screen.Setup) return
        if (setupStep >= 3) {
            progress.checkpoint = null
            return
        }
        progress.checkpoint = SetupCheckpoint(
            machine = machine, step = setupStep, choice = keyDetail, origin = setupOrigin.name,
            name = input.name, host = input.host, port = input.port, user = input.user,
            added = addedThisVisit, reached = reachedThisVisit,
            heldKeys = heldKeys, ruledOut = ruledOut,
        )
    }

    /** Step 4's routes on, and step 3's way to the home: setup is over (first setup completed at step 3). */
    fun finishSetup() {
        if (screen == Screen.Setup && setupStep >= 3) show(Screen.Agents, null)
    }

    /** Step 3's "Continue"; step 4 is reached nowhere else. */
    fun continueToAlerts() {
        if (screen == Screen.Setup && setupStep == 3) setupStep = 4
    }

    /** One of step 2's two choices, from the step itself. */
    fun chooseKey(choice: KeyChoice) {
        val name = machine ?: return
        if (screen != Screen.Setup || setupStep != 2) return
        // After "still refused" the password is not offered again in this visit.
        if (choice == KeyChoice.PASSWORD && password.unavailable) return
        password.close()
        keyDetail = choice
        if (choice == KeyChoice.MANUAL) {
            persist()
            return
        }
        val m = current().machines.find { it.name == name } ?: return
        when {
            hostKeyPrompt(current(), name) != null -> compareFingerprint()
            m.hostKey != null -> probe(m.hostKey!!)
        }
        persist()
    }

    /** A Machines card's choice for a listed machine: opens step 2 with that detail. */
    fun openKeyChoice(name: String, choice: KeyChoice) {
        openSetup(name, atLeast = 2)
        if (screen == Screen.Setup && setupStep == 2) chooseKey(choice)
    }

    private fun probe(pinned: String) {
        val m = current().machines.find { it.name == machine } ?: return
        password.open(m.host, m.port.toInt(), m.user, pinned, onChangedKey = { releaseOrRetry(m.name) })
    }

    /** "Add the key": the field is emptied before the call starts. */
    fun addKey() {
        val m = current().machines.find { it.name == machine }?.takeIf { it.hostKey != null } ?: return
        if (keyDetail != KeyChoice.PASSWORD) return
        password.addKey(
            m.host, m.port.toInt(), m.user, m.hostKey!!,
            // A machine listed from a scan is released by the run (its first attempt); others retry.
            onDone = { releaseOrRetry(m.name) },
            onChangedKey = { releaseOrRetry(m.name) },
        )
    }

    /** Resume a listed machine. Card desk actions explicitly open step 2. */
    fun openSetup(name: String, atLeast: Int = 1) {
        val m = current().machines.find { it.name == name } ?: return
        setupOrigin = if (firstSetup) Screen.Agents else screen.takeIf { it == Screen.Agents } ?: Screen.Machines
        password.newVisit()
        show(Screen.Setup, name)
        setupStep = when {
            m.state is MachineState.Connected -> 3
            m.hostKey == null && m.state !is MachineState.HostKeyUnconfirmed -> 1
            else -> 2
        }.coerceAtLeast(atLeast.coerceIn(1, 2))
        val name = if (m.hostKey == null && m.lastConnectedMs == null && m.name == derivedMachineName(m.host)) "" else m.name
        input = MachineInput(name, m.host, m.port.toString(), m.user)
        addedThisVisit = false
        reachedThisVisit = setupStep >= 2
        resetScan()
        if (m.state is MachineState.HostKeyMismatch) show(Screen.HostKeyChanged, name) else persist()
    }

    /** The only deliberate backward step; preserves this visit's ownership. */
    fun changeAddress() {
        if (screen != Screen.Setup || machine == null) return
        setupStep = 1
        keyDetail = null
        password.close()
        trusting = null
        waitingFor = null
        persist()
    }

    fun retry() {
        call { it.retry() }
    }

    /** The hub owns grace. Neither deadlines nor the number of snapshots matter. */
    fun failure(snapshot: HubSnapshot): MachineState? {
        val m = snapshot.machines.find { it.name == machine } ?: return null
        // The key not being accepted yet is what the password way fixes: its panel says so.
        if (m.state == MachineState.KeyRejected && keyDetail == KeyChoice.PASSWORD) return null
        return when (val state = m.state) {
            is MachineState.Unreachable -> if (
                state.kind == ReachKind.CORE_STARTUP_CLOSED && m.startupRetryPending
            ) null else state
            MachineState.Connecting, MachineState.Paused,
            is MachineState.Connected, is MachineState.HostKeyUnconfirmed -> null
            else -> state
        }
    }

    private fun show(next: Screen, about: String?) {
        if (next != Screen.Setup) {
            // Leaving setup any way (an alert tap, the "New" sheet) stops the search as Back does.
            if (searching) stopSearch()
            scanPanel = ScanPanel.NONE
            scanMessage = null
        }
        screen = next
        keyDetail = null
        password.close()
        machine = about
        waitingFor = null
        confirmingForget = false
        removing = null
        error = null
    }

    /** The card opens the desk step; comparison is a separate deliberate action. */
    fun openHostKey(name: String) {
        when (current().machines.find { it.name == name }?.state) {
            is MachineState.HostKeyUnconfirmed -> openSetup(name, atLeast = 2)
            is MachineState.HostKeyMismatch -> show(Screen.HostKeyChanged, name)
            else -> Unit
        }
    }

    fun compareFingerprint() {
        val name = machine ?: return
        val prompt = hostKeyPrompt(current(), name)
        if (screen != Screen.Setup || setupStep != 2 || prompt == null) return
        // A key that answered as a mismatch to a scanned code is never offered for comparison.
        if (prompt.fingerprint in ruledOut) return
        error = null
        trusting = name
    }

    /** The trust dialog's content, or null when no dialog should show. */
    fun trustPrompt(snapshot: HubSnapshot): HostKeyPrompt? = trusting?.let { hostKeyPrompt(snapshot, it) }

    /** Follow settlements forward, closing dialogs whose keys are no longer presented. */
    fun onSnapshot(snapshot: HubSnapshot) {
        inferCompletion(snapshot)
        settlePending(snapshot)
        if (screen == Screen.Setup) {
            snapshot.machines.find { it.name == machine }?.let { m ->
                val presented = (m.state as? MachineState.HostKeyUnconfirmed)?.presented
                if (presented != null && presented in ruledOut && setupStep <= 2) {
                    dropRuledOut(m)
                    return@let
                }
                when (m.state) {
                    is MachineState.Connected -> {
                        if (setupStep < 3) {
                            setupStep = 3
                            keyDetail = null
                            password.close()
                        }
                        reachedThisVisit = true
                        waitingFor = null
                        // A real connection at step 3 completes first setup.
                        progress.phase = SetupPhase.COMPLETED
                        progress.checkpoint = null
                    }
                    is MachineState.HostKeyMismatch -> show(Screen.HostKeyChanged, m.name)
                    is MachineState.HostKeyUnconfirmed -> {
                        // Not while a scan or its search runs over step 1, as for a confirmed pin below.
                        if (setupStep < 2 && !searching && scanPanel == ScanPanel.NONE) setupStep = 2
                        reachedThisVisit = true
                        waitingFor = null
                    }
                    else -> {
                        if (m.state == MachineState.KeyRejected) password.phoneKeyStillRefused()
                        // A confirmed pin also proves that the machine was reached,
                        // including before its first successful core connection.
                        if (m.hostKey != null) {
                            // Not while a scan or its search runs over step 1: its own answer decides.
                            if (setupStep < 2 && !searching && scanPanel == ScanPanel.NONE) setupStep = 2
                            reachedThisVisit = true
                        }
                        if (m.state != MachineState.Connecting && m.state != MachineState.Paused) waitingFor = null
                    }
                }
            }
            persist()
        }
        trusting?.let { name ->
            if (hostKeyPrompt(snapshot, name) == null) {
                trusting = null
                error = null
            }
        }
        if (screen == Screen.HostKeyChanged && hostKeyChange(snapshot, machine) == null) {
            leaveChangedKey()
        }
        removing?.let { name ->
            if (snapshot.machines.none { it.name == name }) removing = null
        }
    }

    /** Form seam for the later production screen; own name is never a conflict. */
    fun submit(): FormErrors {
        val value = if (nameLocked) input.copy(name = machine.orEmpty()) else input
        val errors = validateMachine(value, current().machines.map { it.name }.filter { it != machine })
        if (searching) return errors
        // This "Continue" checks the fields itself; a search it starts may stop on a field later.
        pairingErrors = null
        // While scanned keys are held, "Continue" searches the typed address for them; it lists only on a match.
        if (heldKeys.isNotEmpty()) {
            errors.valid?.let { startSearch(listOf(it.host), it.port.toInt(), code = null) }
            return errors
        }
        errors.valid?.let(::save)
        return errors
    }

    /** Only an unpinned, never-connected entry may be replaced to follow a name edit. */
    fun save(valid: ValidMachine) {
        val old = current().machines.find { it.name == machine }
        val listedName = if (old != null && (old.hostKey != null || old.lastConnectedMs != null)) old.name else valid.name
        val saved = if (old == null) {
            call { it.addMachine(listedName, valid.host, valid.port, valid.user) }.also {
                if (it) addedThisVisit = true
            }
        } else if (old.hostKey != null || old.lastConnectedMs != null) {
            call { it.updateMachine(old.name, valid.host, valid.port, valid.user) }
        } else {
            if (!call { it.removeMachine(old.name) }) return
            // If adding is refused, retain the typed fields and clear the removed
            // identity so the next submit can retry the add.
            machine = null
            call { it.addMachine(valid.name, valid.host, valid.port, valid.user) }
        }
        if (saved) {
            machine = listedName
            waitingFor = listedName
            input = MachineInput(if (nameLocked) listedName else input.name, valid.host, valid.port.toString(), valid.user)
        }
    }

    /** "Trust and connect": confirms the fingerprint the dialog showed, nothing else. */
    fun trust(prompt: HostKeyPrompt) {
        if (trusting != prompt.machine || trustPrompt(current()) != prompt) return
        if (call { it.confirmHostKey(prompt.machine, prompt.fingerprint) }) {
            trusting = null
            waitingFor = null
            if (keyDetail == KeyChoice.PASSWORD && screen == Screen.Setup) probe(prompt.fingerprint)
        }
    }

    /** "Cancel": nothing is trusted and the machine stays unconfirmed. */
    fun cancelTrust() {
        trusting = null
        error = null
        // A password choice that was waiting on this confirm has nothing to show.
        if (keyDetail == KeyChoice.PASSWORD && password.panel == PasswordPanel.Hidden) {
            keyDetail = null
            persist()
        }
    }

    /** "Forget this machine's key": opens the second confirm; calls nothing. */
    fun askForget() {
        if (screen == Screen.HostKeyChanged) {
            error = null
            confirmingForget = true
        }
    }

    fun cancelForget() {
        confirmingForget = false
        error = null
    }

    /** The second confirm's "Forget key": the next connection asks as a first one. */
    fun forget() {
        val name = machine
        if (screen != Screen.HostKeyChanged || !confirmingForget || name == null) return
        if (call { it.forgetHostKey(name) }) leaveChangedKey()
    }

    /** The card's "Remove machine": opens the confirm; calls nothing. */
    fun askRemove(name: String) {
        error = null
        removing = name
    }

    /** Cancel, the scrim or back: nothing is removed. */
    fun cancelRemove() {
        removing = null
        error = null
    }

    /**
     * The confirm's Remove: the hub forgets the machine, its trusted host key
     * and its seen turns. The confirm closes either way; a refusal stays in [error].
     */
    fun remove() {
        val name = removing ?: return
        removing = null
        if (call { it.removeMachine(name) } && progress.checkpoint?.machine == name) progress.checkpoint = null
    }

    /** System back: closes a dialog first, then returns to Machines, then to the Agents home; false there. */
    fun back(): Boolean {
        return when {
            trusting != null -> {
                cancelTrust()
                true
            }
            confirmingForget -> {
                cancelForget()
                true
            }
            removing != null -> {
                cancelRemove()
                true
            }
            screen == Screen.Welcome -> false
            screen == Screen.LockNotice -> {
                progress.phase = SetupPhase.WELCOME
                show(Screen.Welcome, null)
                true
            }
            screen == Screen.Setup && scanPanel != ScanPanel.NONE -> {
                // Back on the scan screen is Cancel; on the reason screen it is "Not now".
                cancelScan()
                cameraReasonNotNow()
                true
            }
            screen == Screen.Setup && searching -> {
                // Stops the search; step 1 stays with the scanned keys held and no line.
                stopSearch()
                pairingNotice = null
                persist()
                true
            }
            screen == Screen.Setup -> backInSetup()
            screen == Screen.Machines -> {
                show(Screen.Agents, null)
                true
            }
            screen == Screen.HostKeyChanged -> {
                leaveChangedKey()
                true
            }
            screen != Screen.Agents -> {
                show(Screen.Machines, null)
                true
            }
            else -> false
        }
    }

    /** Leaving the changed-key screen: before the first connection back to setup's step, never to Machines or home. */
    private fun leaveChangedKey() {
        val name = machine
        if (firstSetup && name != null) {
            show(Screen.Setup, name)
            setupStep = setupStep.coerceIn(1, 2).coerceAtLeast(if (setupStep >= 2) 2 else 1)
            persist()
        } else {
            show(Screen.Machines, null)
        }
    }

    /** Back inside setup: a key detail to its two choices, else one step back (design D6). */
    private fun backInSetup(): Boolean {
        // While the key is being added, Cancel stops the core's session and waits for what it says.
        if (keyDetail != null && password.cancelRun()) return true
        if (keyDetail != null) {
            keyDetail = null
            password.close()
            persist()
            return true
        }
        when (setupStep) {
            4 -> setupStep = 3
            3 -> show(Screen.Agents, null)
            2 -> {
                setupStep = 1
                persist()
            }
            else -> {
                var kept = machine
                val m = current().machines.find { it.name == machine }
                if (addedThisVisit && !reachedThisVisit && m?.hostKey == null && m?.lastConnectedMs == null) {
                    val name = machine
                    if (name != null) {
                        if (!call { it.removeMachine(name) }) return true
                        kept = null
                    }
                }
                machine = kept
                // Leaving step 1 drops the scanned keys and the ruled-out set.
                resetScan()
                persist()
                if (firstSetup) {
                    progress.phase = SetupPhase.WELCOME
                    show(Screen.Welcome, null)
                } else {
                    show(setupOrigin, null)
                }
            }
        }
        return true
    }

    /** Runs a hub call; on failure keeps the reason in [error] and returns false. */
    private inline fun call(block: (HubInterface) -> Unit): Boolean {
        val hub = hubHost.hub ?: run {
            hubHost.ensureStarted()
            hubHost.hub
        }
        if (hub == null) {
            error = hubHost.startError.value ?: "the connection core is not running"
            return false
        }
        return try {
            block(hub)
            error = null
            true
        } catch (e: HubException) {
            error = hubErrorText(e)
            false
        }
    }

    init {
        inferCompletion(current())
        if (firstSetup) resumeFirstSetup()
    }

    companion object {
        /** Names this process in saved state: a restore that finds another name follows process death. */
        val PROCESS: String = java.util.UUID.randomUUID().toString()

        /** Keeps the flow across rotation and process death (the error is not kept). */
        fun saver(
            hubHost: HubHost,
            progress: SetupProgress = MemorySetupProgress(SetupPhase.COMPLETED),
            ports: PasswordPorts = PasswordPorts.None,
            field: SecretField = StringSecretField(),
            camera: CameraAccess = CameraAccess.None,
            search: PairingSearch = PairingSearch.None,
            // This process: a search runs again after a rotation, never after process death (design D2).
            process: String = PROCESS,
            // Last, so callers can still pass it as a trailing lambda.
            isDeviceSecure: () -> Boolean = { true },
        ): Saver<MachineFlows, Any> = listSaver(
            save = {
                // No password, no password state: the detail's name only, never its text.
                listOf(
                    it.screen.name, it.machine, it.waitingFor, it.trusting, it.confirmingForget, it.removing,
                    it.setupStep, it.addedThisVisit, it.reachedThisVisit, it.setupOrigin.name,
                    it.input.name, it.input.host, it.input.port, it.input.user, it.keyDetail?.name,
                    ArrayList(it.heldKeys), ArrayList(it.ruledOut),
                    it.running?.addresses?.let(::ArrayList), it.running?.port ?: 0, it.running?.fromCode ?: false, process,
                )
            },
            restore = { saved ->
                MachineFlows(hubHost, progress, ports, field, isDeviceSecure, camera, search).apply {
                    screen = Screen.valueOf(saved[0] as String)
                    machine = saved[1] as String?
                    waitingFor = saved[2] as String?
                    trusting = saved[3] as String?
                    confirmingForget = saved[4] as Boolean
                    removing = saved[5] as String?
                    setupStep = saved[6] as Int
                    addedThisVisit = saved[7] as Boolean
                    reachedThisVisit = saved[8] as Boolean
                    setupOrigin = Screen.valueOf(saved[9] as String)
                    input = MachineInput(saved[10] as String, saved[11] as String, saved[12] as String, saved[13] as String)
                    // No search yet: step 1 comes back with the keys held (a rotation's search starts again below).
                    @Suppress("UNCHECKED_CAST")
                    resetScan(saved[15] as List<String>, saved[16] as List<String>)
                    // Step 4 is never resumed: the home opens, and the card holds the alerts state.
                    if (screen == Screen.Setup && setupStep == 4) screen = Screen.Agents
                    val detail = (saved[14] as String?)?.let { KeyChoice.valueOf(it) }
                    keyDetail = detail
                    // The password detail comes back at its confirm or probe, with an empty field.
                    if (screen == Screen.Setup && setupStep == 2 && detail == KeyChoice.PASSWORD) chooseKey(KeyChoice.PASSWORD)
                    // A rotation during the search: the discarded instance stopped its own (dispose), this one
                    // searches again. After process death step 1 comes back with the keys held and no search.
                    @Suppress("UNCHECKED_CAST")
                    val addresses = saved[17] as List<String>?
                    if (addresses != null && saved[20] == process && onStepOne && heldKeys.isNotEmpty()) {
                        startSearch(addresses, saved[18] as Int, code = if (saved[19] as Boolean) addresses else null)
                    }
                }
            },
        )
    }
}

/**
 * The flows for one composition: saved and restored with it, and [MachineFlows.dispose]d when it
 * goes, so a discarded instance's search never acts on its answer (qr-pairing review B1).
 */
@Composable
fun rememberMachineFlows(saver: Saver<MachineFlows, Any>, create: () -> MachineFlows): MachineFlows {
    val flows = rememberSaveable(saver = saver, init = create)
    DisposableEffect(flows) { onDispose { flows.dispose() } }
    return flows
}

/** The hub's refusal in words (its Rust Display text; the form's own checks normally come first). */
fun hubErrorText(e: HubException): String = when (e) {
    is HubException.Invalid -> e.detail
    is HubException.Duplicate -> "a machine named \"${e.name}\" is already listed"
    is HubException.NotFound -> "no machine named \"${e.name}\""
    is HubException.Unreadable -> "not a machine list: ${e.detail}"
    is HubException.Storage -> e.detail
}
