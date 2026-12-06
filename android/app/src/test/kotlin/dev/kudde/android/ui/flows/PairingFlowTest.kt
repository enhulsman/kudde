package dev.kudde.android.ui.flows

import androidx.compose.runtime.saveable.SaverScope
import dev.kudde.android.hub.FakeHub
import dev.kudde.android.hub.HubHost
import dev.kudde.android.ui.addmachine.FieldError
import dev.kudde.android.ui.addmachine.MachineInput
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
import dev.kudde.android.ui.setup.SetupPhase
import dev.kudde.android.ui.setup.step1Errors
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.kudde_mobile.HubListener
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.MachineState
import uniffi.kudde_mobile.MachineView
import uniffi.kudde_mobile.PinOutcome
import uniffi.kudde_mobile.ProbeOutcome
import uniffi.kudde_mobile.ReachKind
import uniffi.kudde_mobile.SearchOutcome
import uniffi.kudde_mobile.SetupOutcome

// Scanning the code from the machine, step 1 and step 2 (openspec/changes/qr-pairing,
// task 2.5; first-run spec "Step 1 offers to scan the machine's code" to "A code that
// finds nothing keeps its keys", design D2, D3 and D5). No camera, no network and no
// decoder: the permission and the search are fakes, and the decoder's texts are handed
// to the flows as the scan screen would. The texts are parsed by the real Rust parser.
class PairingFlowTest {
    private val hub = FakeHub()
    private lateinit var listener: HubListener
    private val hubHost = HubHost(createHub = { listener = it; hub }, mainExecutor = Executor { it.run() })
    private val camera = FakeCamera()
    private val search = FakeSearch()
    private val ports = SetupFlowTest.FakePorts()
    private val field = SetupFlowTest.TestField()
    private var progress = MemorySetupProgress(SetupPhase.UNSET)
    private var flows = newFlows()

    init {
        hubHost.start()
    }

    private fun newFlows() = MachineFlows(hubHost, progress, ports, field, { true }, camera, search)

    private fun publish(vararg machines: MachineView): HubSnapshot {
        val s = HubSnapshot(machines.toList(), emptyList(), emptyList(), null)
        listener.onSnapshot(s)
        flows.onSnapshot(s)
        return s
    }

    private fun machine(name: String, state: MachineState, host: String = "$name.example.org", port: UShort = 22u) =
        MachineView(name, host, port, "dev", null, state, null)

    /** workstation as a scan lists it: key A confirmed, held, never connected. */
    private val held = machine("workstation", MachineState.Paused, host = "192.0.2.10").copy(hostKey = A, held = true)

    /** First setup's step 1. */
    private fun stepOne() {
        flows.startFirstSetup()
        assertEquals(Screen.Setup, flows.screen)
        assertEquals(1, flows.setupStep)
    }

    /** After first setup: Machines' "Add machine" opens step 1 for a new machine. */
    private fun completed() {
        progress = MemorySetupProgress(SetupPhase.COMPLETED)
        flows = newFlows()
    }

    /** The scan screen reads [code]; the search must have started. */
    private fun scan(code: String) {
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals("the scan screen opens with the camera allowed", ScanPanel.SCANNING, flows.scanPanel)
        val before = search.calls.size
        flows.onScanned(code)
        assertEquals("a kudde code starts the search", before + 1, search.calls.size)
    }

    // Step 1: the button and its line.

    @Test fun theButtonShowsOnAPhoneWithACamera() {
        stepOne()
        assertTrue(flows.scanOffered)
        assertEquals(CameraLine.GUIDE, flows.cameraLine)
        assertEquals(ScanPanel.NONE, flows.scanPanel)
    }

    @Test fun aPhoneWithoutACameraHasNoButtonAndStepOneIsToday() {
        camera.hasCamera = false
        stepOne()
        assertFalse(flows.scanOffered)
        flows.tapScan()
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertEquals(0, camera.requests)
    }

    @Test fun typingStillWorksWithoutAScan() {
        stepOne()
        flows.changeInput(MachineInput("", "workstation.example.net", "22", "dev"))
        flows.submit()
        assertEquals(listOf("add workstation workstation.example.net 22 dev"), hub.calls)
        assertTrue(search.calls.isEmpty())
    }

    // The camera permission (design D5).

    @Test fun firstScanShowsTheReasonAndAsksTheSystemOnlyAfterContinue() {
        stepOne()
        camera.permission = CameraPermission.ASK
        flows.tapScan()
        assertEquals(ScanPanel.REASON, flows.scanPanel)
        assertEquals("the system dialog waits for Continue", 0, camera.requests)
        flows.cameraReasonContinue()
        assertEquals(1, camera.requests)
        camera.answer(true)
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
    }

    @Test fun notNowReturnsToStepOneAndAsksNothing() {
        stepOne()
        flows.changeInput(TYPED)
        camera.permission = CameraPermission.ASK
        flows.tapScan()
        assertEquals(ScanPanel.REASON, flows.scanPanel)
        flows.cameraReasonNotNow()
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertEquals(0, camera.requests)
        assertTrue("the button still shows", flows.scanOffered)
        assertEquals(CameraLine.GUIDE, flows.cameraLine)
        assertEquals(TYPED, flows.input)
    }

    @Test fun refusedShowsTheRefusedLineAndKeepsWhatWasTyped() {
        stepOne()
        flows.changeInput(TYPED)
        camera.permission = CameraPermission.ASK
        flows.tapScan()
        flows.cameraReasonContinue()
        camera.answer(false)
        assertEquals(CameraLine.REFUSED, flows.cameraLine)
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertTrue(flows.scanOffered)
        assertEquals(TYPED, flows.input)
    }

    @Test fun refusedForGoodGoesStraightToTheRefusedLine() {
        stepOne()
        camera.permission = CameraPermission.REFUSED_FOR_GOOD
        flows.tapScan()
        assertEquals(CameraLine.REFUSED, flows.cameraLine)
        assertEquals("no reason screen", ScanPanel.NONE, flows.scanPanel)
        assertEquals("no dialog", 0, camera.requests)
    }

    @Test fun allowedInSettingsTheRefusedLineGoesOnReturn() {
        stepOne()
        camera.permission = CameraPermission.REFUSED_FOR_GOOD
        flows.tapScan()
        assertEquals(CameraLine.REFUSED, flows.cameraLine)
        camera.permission = CameraPermission.GRANTED
        flows.onCameraReturn()
        assertEquals(CameraLine.GUIDE, flows.cameraLine)
    }

    @Test fun alreadyGrantedOpensTheScanScreenDirectly() {
        stepOne()
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        assertEquals(0, camera.requests)
    }

    @Test fun aCameraThatCannotBeOpenedSaysSoAndKeepsTheButton() {
        stepOne()
        flows.changeInput(TYPED)
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        flows.onCameraFailed()
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertEquals(CameraLine.CANNOT_OPEN, flows.cameraLine)
        assertTrue("the button stays, to try again", flows.scanOffered)
        assertEquals(TYPED, flows.input)
    }

    // The scan screen's outcomes.

    @Test fun aKuddeCodeClosesTheScreenAndStartsTheSearch() {
        stepOne()
        scan(CODE)
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertTrue(flows.searching)
        assertEquals(FakeSearch.Call(listOf("workstation.local", "192.0.2.10"), 22, listOf(A)), search.calls.single())
        assertEquals(listOf(A), flows.heldKeys)
        assertEquals("dev", flows.input.user)
        assertEquals("22", flows.input.port)
        assertTrue("nothing is listed before a match", hub.calls.isEmpty())
    }

    @Test fun anotherQrCodeSaysSoAndScanningGoesOn() {
        stepOne()
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        flows.onScanned("https://example.org/menu")
        assertEquals(ScanMessage.NOT_KUDDE, flows.scanMessage)
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        assertTrue(search.calls.isEmpty())
        assertTrue(hub.calls.isEmpty())
        assertTrue(flows.heldKeys.isEmpty())
    }

    @Test fun aNewerCodeAsksForAnUpdateAndScanningGoesOn() {
        stepOne()
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        flows.onScanned("KUDDE2;u=dev;k=$A")
        assertEquals(ScanMessage.NEWER, flows.scanMessage)
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        assertTrue(search.calls.isEmpty())
    }

    @Test fun aBrokenKuddeCodeIsNotAKuddeCode() {
        stepOne()
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        for (text in listOf(
            "KUDDE1;u=dev;a=192.0.2.10",
            "KUDDE1;u=dev;k=MD5:00:11:22;a=192.0.2.10",
            "KUDDE1;u=dev;k=SHA256:tooShort",
            "KUDDE0;u=dev;k=$A",
            "KUDDE1;u=dev;k=$A;a=" + "w".repeat(1_100),
            "KUDDE1;u=dev@workstation;k=$A",
        )) {
            flows.onScanned("KUDDE2;u=dev;k=$A")
            assertEquals(ScanMessage.NEWER, flows.scanMessage)
            flows.onScanned(text)
            assertEquals(text.take(40), ScanMessage.NOT_KUDDE, flows.scanMessage)
            assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        }
        assertTrue(search.calls.isEmpty())
    }

    @Test fun cancelReturnsToStepOneUnchanged() {
        stepOne()
        flows.changeInput(TYPED)
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        flows.cancelScan()
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertEquals(TYPED, flows.input)
        assertEquals(Screen.Setup, flows.screen)
        assertEquals(1, flows.setupStep)
        assertTrue(hub.calls.isEmpty())
        assertTrue(search.calls.isEmpty())
    }

    @Test fun backOnTheScanScreenIsCancel() {
        stepOne()
        flows.changeInput(TYPED)
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        assertTrue(flows.back())
        assertEquals(ScanPanel.NONE, flows.scanPanel)
        assertEquals(Screen.Setup, flows.screen)
        assertEquals(TYPED, flows.input)
    }

    // The search's outcomes on step 1 (design D2, D3).

    @Test fun foundOnTheVpnAndTheLocalNetworkListsItHeldAndShowsStepTwo() {
        stepOne()
        scan("KUDDE1;u=dev;p=22;k=$A;a=198.51.100.5,workstation.local,192.0.2.10")
        search.answer(SearchOutcome.Found("198.51.100.5", A, "ED25519"))
        assertEquals(listOf("add pinned workstation 198.51.100.5 22 dev $A"), hub.calls)
        assertEquals("198.51.100.5", flows.input.host)
        assertEquals("dev", flows.input.user)
        assertEquals("22", flows.input.port)
        assertEquals("workstation", flows.machine)
        assertFalse(flows.searching)
        publish(held.copy(host = "198.51.100.5"))
        assertEquals(2, flows.setupStep)
        assertNull("no Connecting to… line after a scan", flows.waitingFor)
    }

    @Test fun onlyTheLocalNetworkAnswers() {
        stepOne()
        scan("KUDDE1;u=dev;p=22;k=$A;a=198.51.100.5,workstation.local,192.0.2.10")
        search.answer(SearchOutcome.Found("workstation.local", A, "ED25519"))
        assertEquals(listOf("add pinned workstation workstation.local 22 dev $A"), hub.calls)
        assertEquals("workstation.local", flows.input.host)
    }

    @Test fun withoutALocalNameTheKeptAddressNamesTheMachine() {
        stepOne()
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.10")
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertEquals(listOf("add pinned 192.0.2.10 192.0.2.10 22 dev $A"), hub.calls)
    }

    @Test fun nothingAnsweredKeepsTheKeysAndFillsUserAndPort() {
        stepOne()
        scan("KUDDE1;u=dev;p=8022;k=$A;a=workstation.local,192.0.2.10")
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertEquals(PairingNotice.NothingAnswered, flows.pairingNotice)
        assertEquals("", flows.input.host)
        assertEquals("dev", flows.input.user)
        assertEquals("8022", flows.input.port)
        assertEquals(listOf(A), flows.heldKeys)
        assertFalse(flows.searching)
        assertEquals(1, flows.setupStep)
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun aDifferentKeyNamesItsAddressAndIsRuledOut() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        assertEquals(PairingNotice.Mismatch("192.0.2.10"), flows.pairingNotice)
        assertEquals(listOf(B), flows.ruledOut)
        assertEquals(listOf(A), flows.heldKeys)
        assertTrue("nothing is listed", hub.calls.isEmpty())
    }

    @Test fun aWrongPortInTheCodeShowsTodaysRefusedText() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Refused("192.0.2.10"))
        assertEquals(PairingNotice.Refused("192.0.2.10", 22), flows.pairingNotice)
        assertEquals(listOf(A), flows.heldKeys)
    }

    @Test fun networkOffShowsTodaysText() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.NetworkOff)
        assertEquals(PairingNotice.NetworkOff, flows.pairingNotice)
        assertEquals(listOf(A), flows.heldKeys)
    }

    // Continue while keys are held (typed address after held keys).

    private fun nothingAnswered() {
        stepOne()
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.99")
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertEquals(listOf(A), flows.heldKeys)
    }

    @Test fun typingTheAddressUnderWslSearchesItAloneAndListsAMatch() {
        nothingAnswered()
        flows.changeInput(flows.input.copy(host = "192.0.2.10"))
        flows.submit()
        assertTrue("never today's unpinned listing", hub.calls.none { it.startsWith("add ") })
        assertEquals(FakeSearch.Call(listOf("192.0.2.10"), 22, listOf(A)), search.calls.last())
        assertTrue(flows.searching)
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertEquals(listOf("add pinned 192.0.2.10 192.0.2.10 22 dev $A"), hub.calls)
    }

    @Test fun aTypedAddressWithAnotherKeyListsNothing() {
        nothingAnswered()
        flows.changeInput(flows.input.copy(host = "192.0.2.10"))
        flows.submit()
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        assertEquals(PairingNotice.Mismatch("192.0.2.10"), flows.pairingNotice)
        assertTrue(hub.calls.isEmpty())
        assertEquals(listOf(A), flows.heldKeys)
        assertTrue(B in flows.ruledOut)
    }

    @Test fun aTypedAddressThatDoesNotAnswerShowsTodaysText() {
        nothingAnswered()
        flows.changeInput(flows.input.copy(host = "192.0.2.99"))
        flows.submit()
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertEquals(PairingNotice.Unreached("192.0.2.99", 22, ReachKind.NO_ANSWER), flows.pairingNotice)
        assertEquals(listOf(A), flows.heldKeys)
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun aTypedNameThatIsNotFoundShowsTodaysTextForItsKind() {
        nothingAnswered()
        flows.changeInput(flows.input.copy(host = "workstation.local", port = "8022"))
        flows.submit()
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NAME_NOT_FOUND))
        assertEquals(PairingNotice.Unreached("workstation.local", 8022, ReachKind.NAME_NOT_FOUND), flows.pairingNotice)
        assertEquals("the fields stay open", "workstation.local", flows.input.host)
        assertEquals(listOf(A), flows.heldKeys)
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun afterAScanTheKindOfTheFirstAddressStillShowsOneLine() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NAME_NOT_FOUND))
        assertEquals(PairingNotice.NothingAnswered, flows.pairingNotice)
    }

    @Test fun forgettingTheCodeDropsTheHeldKeysAndContinueIsToday() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        flows.forgetScannedCode()
        assertTrue(flows.heldKeys.isEmpty())
        assertEquals("the ruled-out keys stay for the visit", listOf(B), flows.ruledOut)
        val searches = search.calls.size
        flows.changeInput(flows.input.copy(host = "workstation.example.net"))
        flows.submit()
        assertEquals(searches, search.calls.size)
        assertEquals(listOf("add workstation workstation.example.net 22 dev"), hub.calls)
    }

    @Test fun theRuledOutKeyAfterForgettingRemovesTheMachineThisVisitAdded() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        flows.forgetScannedCode()
        flows.changeInput(flows.input.copy(host = "192.0.2.10"))
        flows.submit()
        assertEquals("add 192.0.2.10 192.0.2.10 22 dev", hub.calls.last())
        publish(machine("192.0.2.10", MachineState.HostKeyUnconfirmed(B, "ED25519"), host = "192.0.2.10"))
        assertEquals("remove 192.0.2.10", hub.calls.last())
        assertEquals(PairingNotice.Mismatch("192.0.2.10"), flows.pairingNotice)
        assertEquals(1, flows.setupStep)
        assertNull("B is never offered for comparison", flows.trusting)
    }

    @Test fun aNewScanReplacesTheHeldKeysAndTheRuledOutSet() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        scan("KUDDE1;u=dev;k=$C;a=192.0.2.20")
        assertEquals(listOf(C), flows.heldKeys)
        assertTrue(flows.ruledOut.isEmpty())
    }

    // Back, leave, process death and a cold launch.

    @Test fun backDuringTheSearchStopsItAndKeepsTheKeys() {
        stepOne()
        scan(CODE)
        assertTrue(flows.searching)
        assertTrue(flows.back())
        assertEquals(1, search.cancels)
        assertFalse(flows.searching)
        assertEquals(listOf(A), flows.heldKeys)
        assertEquals(Screen.Setup, flows.screen)
        assertEquals(1, flows.setupStep)
        assertNull(flows.pairingNotice)
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertTrue("a late answer lists nothing", hub.calls.isEmpty())
        assertTrue(flows.back())
        assertEquals("a second Back leaves step 1", Screen.Welcome, flows.screen)
    }

    @Test fun leavingStepOneDropsTheKeysAndStoresNothingOfTheCode() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        assertEquals(listOf(A), flows.heldKeys)
        assertTrue(flows.back())
        assertEquals(Screen.Welcome, flows.screen)
        assertTrue(progress.checkpoint?.heldKeys.orEmpty().isEmpty())
        assertTrue(progress.checkpoint?.ruledOut.orEmpty().isEmpty())
        flows.startFirstSetup()
        assertTrue(flows.heldKeys.isEmpty())
        assertTrue(flows.ruledOut.isEmpty())
    }

    @Test fun processDeathDuringTheSearchRestoresTheKeysWithNoSearchRunning() {
        stepOne()
        scan(CODE)
        assertTrue(flows.searching)
        val back = restore(save(), process = "after process death")
        assertEquals(Screen.Setup, back.screen)
        assertEquals(1, back.setupStep)
        assertEquals(listOf(A), back.heldKeys)
        assertFalse(back.searching)
        assertEquals("no new search", 1, search.calls.size)
        val cold = newFlows()
        assertEquals(listOf(A), cold.heldKeys)
        assertFalse(cold.searching)
    }

    @Test fun aRotationDuringTheSearchLeavesTheDiscardedFlowsQuietAndSearchesAgain() {
        stepOne()
        scan(CODE)
        val old = flows
        val back = rotate()
        assertEquals("the discarded instance's search is stopped", 1, search.cancels)
        assertTrue("the shown instance searches again", back.searching)
        assertEquals(2, search.calls.size)
        assertEquals("the same addresses, port and keys", search.calls[0], search.calls[1])
        val kept = progress.checkpoint
        search.answerSearch(0, SearchOutcome.Found("workstation.local", A, "ED25519"))
        assertTrue("the old answer lists nothing", hub.calls.isEmpty())
        assertEquals("and writes no checkpoint", kept, progress.checkpoint)
        assertFalse(old.searching)
        assertTrue(back.searching)
        search.answerSearch(1, SearchOutcome.Found("workstation.local", A, "ED25519"))
        assertEquals(listOf("add pinned workstation workstation.local 22 dev $A"), hub.calls)
        assertEquals("workstation", back.machine)
        assertEquals("workstation", progress.checkpoint?.machine)
    }

    @Test fun aRotationAfterTheSearchAnsweredStartsNoSearch() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        val back = rotate()
        assertFalse(back.searching)
        assertEquals(1, search.calls.size)
        assertEquals(listOf(A), back.heldKeys)
        assertEquals(listOf(B), back.ruledOut)
    }

    @Test fun aRotationDuringATypedSearchSearchesTheTypedAddressAgain() {
        nothingAnswered()
        flows.changeInput(flows.input.copy(host = "192.0.2.10"))
        flows.submit()
        val back = rotate()
        assertTrue(back.searching)
        assertEquals(FakeSearch.Call(listOf("192.0.2.10"), 22, listOf(A)), search.calls.last())
        assertEquals("still a typed address's search", "192.0.2.10:22", back.searchingTyped)
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertEquals("today's text for a typed address", PairingNotice.Unreached("192.0.2.10", 22, ReachKind.NO_ANSWER), back.pairingNotice)
    }

    // Leaving setup another way than Back stops the search as Back does.

    @Test fun anAlertTapDuringTheSearchStopsItAndListsNothing() {
        completed()
        flows.openAddMachine()
        scan(CODE)
        assertTrue(flows.searching)
        flows.openAgents()
        assertEquals(Screen.Agents, flows.screen)
        assertFalse(flows.searching)
        assertEquals(1, search.cancels)
        search.answer(SearchOutcome.Found("workstation.local", A, "ED25519"))
        assertTrue("no machine listed afterwards", hub.calls.isEmpty())
    }

    @Test fun anAlertTapOnTheScanScreenClosesIt() {
        completed()
        flows.openAddMachine()
        camera.permission = CameraPermission.GRANTED
        flows.tapScan()
        assertEquals(ScanPanel.SCANNING, flows.scanPanel)
        flows.openAgents()
        assertEquals(ScanPanel.NONE, flows.scanPanel)
    }

    // A typed address searched alone shows today's waiting line, not line 12.

    @Test fun aTypedSearchIsNamedForTheWaitingLineAndAScanIsNot() {
        stepOne()
        scan(CODE)
        assertNull("a scan's search: line 12", flows.searchingTyped)
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertNull(flows.searchingTyped)
        flows.changeInput(flows.input.copy(host = "192.0.2.10", port = "8022"))
        flows.submit()
        assertEquals("192.0.2.10:8022", flows.searchingTyped)
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        assertNull(flows.searchingTyped)
    }

    // A taken name after a typed search with held keys.

    @Test fun aTakenNameAfterATypedSearchIsTheFlowsFieldCheck() {
        completed()
        flows.openAddMachine()
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.99")
        search.answer(SearchOutcome.NothingAnswered(ReachKind.NO_ANSWER))
        flows.changeInput(flows.input.copy(host = "192.0.2.10"))
        val submitted = flows.submit()
        assertNotNull("the submit itself was valid", submitted.valid)
        // The name is taken only by the time the search answers (Continue's own check catches it before).
        publish(machine("192.0.2.10", MachineState.Connected("0.1.16"), host = "192.0.2.99").copy(hostKey = B, lastConnectedMs = 1uL))
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertEquals(FieldError.NameTaken, flows.pairingErrors?.name)
        assertEquals("what step 1 shows: the flows' check wins", FieldError.NameTaken, step1Errors(submitted, flows.pairingErrors)?.name)
        assertTrue(hub.calls.none { it.startsWith("add") })
        // Editing the name checks it again, as after a refused "Continue".
        flows.changeInput(flows.input.copy(name = "desk"))
        assertNull(flows.pairingErrors?.name)
        flows.changeInput(flows.input.copy(name = "192.0.2.10"))
        assertEquals(FieldError.NameTaken, flows.pairingErrors?.name)
    }

    @Test fun aNewContinueClearsTheFlowsFieldCheck() {
        completed()
        publish(machine("192.0.2.10", MachineState.Connected("0.1.16"), host = "192.0.2.99").copy(hostKey = B, lastConnectedMs = 1uL))
        flows.openAddMachine()
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.10")
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertEquals(FieldError.NameTaken, flows.pairingErrors?.name)
        flows.changeInput(flows.input.copy(name = "desk", port = "0"))
        val submitted = flows.submit()
        assertNull("the submit's own check shows", flows.pairingErrors)
        assertEquals(submitted, step1Errors(submitted, flows.pairingErrors))
    }

    @Test fun processDeathWithKeysHeldKeepsThemAndTheFields() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        val back = restore(save())
        assertEquals(listOf(A), back.heldKeys)
        assertEquals(listOf(B), back.ruledOut)
        assertEquals("dev", back.input.user)
        assertEquals("22", back.input.port)
    }

    @Test fun aColdLaunchKeepsTheKeysInTheSetupCheckpoint() {
        stepOne()
        scan(CODE)
        search.answer(SearchOutcome.Mismatch("192.0.2.10", listOf(B)))
        assertEquals(listOf(A), progress.checkpoint?.heldKeys)
        assertEquals(listOf(B), progress.checkpoint?.ruledOut)
        val cold = newFlows()
        assertEquals(Screen.Setup, cold.screen)
        assertEquals(1, cold.setupStep)
        assertEquals(listOf(A), cold.heldKeys)
        assertEquals(listOf(B), cold.ruledOut)
        assertEquals("dev", cold.input.user)
        assertEquals("22", cold.input.port)
    }

    // Which hub call per case (design D3).

    @Test fun aListedUnpinnedMachineThatNeverConnectedIsReplaced() {
        completed()
        flows.openAddMachine()
        flows.changeInput(MachineInput("", "192.0.2.99", "22", "dev"))
        flows.submit()
        publish(machine("192.0.2.99", MachineState.Unreachable(ReachKind.NO_ANSWER, "timeout"), host = "192.0.2.99"))
        scan("KUDDE1;u=dev;k=$A;a=workstation.local,192.0.2.10")
        search.answer(SearchOutcome.Found("192.0.2.10", A, "ED25519"))
        assertEquals("replace pinned 192.0.2.99 workstation 192.0.2.10 22 dev $A", hub.calls.last())
    }

    @Test fun aHeldMachineBackFromStepTwoIsUpdatedAndKeepsItsName() {
        completed()
        publish(held)
        flows.openSetup("workstation", atLeast = 2)
        assertTrue(flows.back())
        assertEquals(1, flows.setupStep)
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.20")
        search.answer(SearchOutcome.Found("192.0.2.20", A, "ED25519"))
        assertEquals("update pinned workstation 192.0.2.20 22 dev $A", hub.calls.last())
        assertTrue(flows.nameLocked)
        assertTrue(hub.calls.none { it.startsWith("release") })
    }

    @Test fun aMachineThatConnectedBeforeGetsTheNewAddressAndIsNotHeld() {
        completed()
        publish(
            machine("workstation", MachineState.Unreachable(ReachKind.NO_ANSWER, "timeout"), host = "192.0.2.10")
                .copy(hostKey = A, lastConnectedMs = 1uL),
        )
        flows.actions(MachinesActions.Preview).onChangeAddress("workstation")
        assertEquals(1, flows.setupStep)
        scan("KUDDE1;u=dev;k=$A;a=192.0.2.20")
        search.answer(SearchOutcome.Found("192.0.2.20", A, "ED25519"))
        assertEquals("update pinned workstation 192.0.2.20 22 dev $A", hub.calls.last())
        assertTrue("connected before: nothing to release", hub.calls.none { it.startsWith("release") })
        assertEquals("workstation", flows.machine)
    }

    @Test fun aReinstalledMachineWritesNothingAndTheChangedKeyScreenFollows() {
        completed()
        publish(machine("workstation", MachineState.KeyRejected, host = "192.0.2.10").copy(hostKey = A))
        flows.openSetup("workstation")
        flows.changeAddress()
        assertEquals(1, flows.setupStep)
        hub.pinOutcome = PinOutcome.KEY_CHANGED
        scan("KUDDE1;u=dev;k=$C;a=192.0.2.10")
        search.answer(SearchOutcome.Found("192.0.2.10", C, "ED25519"))
        assertEquals(listOf("update pinned workstation 192.0.2.10 22 dev $C", "retry"), hub.calls.takeLast(2))
        publish(machine("workstation", MachineState.HostKeyMismatch(A, C, "ED25519"), host = "192.0.2.10").copy(hostKey = A))
        assertEquals(Screen.HostKeyChanged, flows.screen)
    }

    @Test fun aTakenDerivedNameStopsOnTheNameFieldWithTheKeysHeld() {
        completed()
        publish(machine("workstation", MachineState.Connected("0.1.16")).copy(hostKey = B, lastConnectedMs = 1uL))
        flows.openAddMachine()
        scan("KUDDE1;u=dev;k=$A;a=workstation.local")
        search.answer(SearchOutcome.Found("workstation.local", A, "ED25519"))
        assertTrue("nothing is listed", hub.calls.none { it.startsWith("add") || it.startsWith("replace") || it.startsWith("update") })
        assertEquals(FieldError.NameTaken, flows.pairingErrors?.name)
        assertEquals(listOf(A), flows.heldKeys)
        assertEquals(1, flows.setupStep)
    }

    // A held machine: its card, step 2, "Connect" and the password way.

    private fun heldAtStepTwo() {
        completed()
        publish(held)
        flows.openSetup("workstation", atLeast = 2)
        assertEquals(2, flows.setupStep)
        hub.calls.clear()
    }

    @Test fun theCardOfAHeldMachineContinuesAtStepTwo() {
        completed()
        publish(held)
        flows.actions(MachinesActions.Preview).onContinueSetup("workstation")
        assertEquals(Screen.Setup, flows.screen)
        assertEquals(2, flows.setupStep)
    }

    @Test fun aHeldMachineWaitsForConnectAndConnectReleasesIt() {
        heldAtStepTwo()
        flows.chooseKey(KeyChoice.MANUAL)
        val s = publish(held)
        assertTrue("no attempt before Connect", hub.calls.isEmpty())
        assertNull(flows.trusting)
        assertNull("no failure line", flows.failure(s))
        flows.connect()
        assertEquals(listOf("release workstation"), hub.calls)
    }

    @Test fun connectReleasesNothingForAMachineThatIsNotHeld() {
        completed()
        publish(held.copy(held = false, state = MachineState.KeyRejected))
        flows.openSetup("workstation", atLeast = 2)
        hub.calls.clear()
        flows.connect()
        assertTrue(hub.calls.none { it.startsWith("release") })
    }

    @Test fun thePasswordWayAfterAScanShowsNoTrustDialogAndKeepsThePin() {
        heldAtStepTwo()
        flows.chooseKey(KeyChoice.PASSWORD)
        assertNull(flows.trusting)
        assertEquals(A, ports.probes.single().pinned)
    }

    private fun passwordRun() {
        heldAtStepTwo()
        flows.chooseKey(KeyChoice.PASSWORD)
        ports.answerProbe(ProbeOutcome.Password)
        field.text = "pw"
        flows.addKey()
        assertEquals(A, ports.setups.single().pinned)
    }

    @Test fun thePasswordWaysDoneReleasesTheHold() {
        passwordRun()
        ports.answerSetup(SetupOutcome.Done)
        assertTrue(hub.calls.toString(), "release workstation" in hub.calls)
    }

    @Test fun cancelledKeyAddedReleasesTheHold() {
        passwordRun()
        assertTrue(flows.back())
        ports.answerSetup(SetupOutcome.CancelledKeyAdded)
        assertTrue(hub.calls.toString(), "release workstation" in hub.calls)
    }

    @Test fun aChangedKeyInThePasswordWayReleasesTheHold() {
        passwordRun()
        ports.answerSetup(SetupOutcome.HostKeyChanged(C))
        assertTrue(hub.calls.toString(), "release workstation" in hub.calls)
    }

    @Test fun aWrongPasswordReleasesNothing() {
        passwordRun()
        ports.answerSetup(SetupOutcome.WrongPassword)
        assertTrue(hub.calls.none { it.startsWith("release") })
    }

    @Test fun aTypedAddressAfterForgettingIsTodaysUpdate() {
        heldAtStepTwo()
        assertTrue(flows.back())
        flows.forgetScannedCode()
        flows.changeInput(flows.input.copy(host = "192.0.2.20"))
        flows.submit()
        assertEquals(listOf("workstation", "192.0.2.20", "22", "dev"), hub.updates.last())
        assertTrue(hub.calls.none { it.startsWith("update pinned") })
    }

    // Helpers.

    private fun save(): Any {
        val saver = MachineFlows.saver(hubHost, progress, ports, field, camera, search) { true }
        val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }
        return with(saver) { scope.save(flows) }!!
    }

    /** A restore in this process (a rotation), or after process death when [process] names another one. */
    private fun restore(saved: Any, process: String = MachineFlows.PROCESS): MachineFlows =
        MachineFlows.saver(hubHost, progress, ports, field, camera, search, process = process) { true }.restore(saved)!!

    /** A rotation: Compose saves the flows, disposes the composition that held them, and restores a new instance. */
    private fun rotate(): MachineFlows {
        val saved = save()
        flows.dispose()
        flows = restore(saved)
        return flows
    }

    class FakeCamera : CameraAccess {
        override var hasCamera = true
        var permission = CameraPermission.ASK
        var requests = 0
        private var done: ((Boolean) -> Unit)? = null

        override fun permission() = permission
        override fun request(done: (granted: Boolean) -> Unit) {
            requests++
            this.done = done
        }

        /** The person's answer in Android's dialog. */
        fun answer(granted: Boolean) {
            val pending = done
            assertNotNull("Android's dialog was never asked for", pending)
            permission = if (granted) CameraPermission.GRANTED else CameraPermission.ASK
            done = null
            pending!!(granted)
        }
    }

    class FakeSearch : PairingSearch {
        data class Call(val addresses: List<String>, val port: Int, val fingerprints: List<String>)

        val calls = mutableListOf<Call>()
        var cancels = 0
        private var done: ((SearchOutcome) -> Unit)? = null
        private val answers = mutableListOf<(SearchOutcome) -> Unit>()

        override fun search(addresses: List<String>, port: Int, fingerprints: List<String>, done: (SearchOutcome) -> Unit): SearchHandle {
            calls += Call(addresses, port, fingerprints)
            this.done = done
            answers += done
            return SearchHandle { cancels++ }
        }

        /** The answer to search number [index] (from 0), as the hub's thread would post it, also after a cancel. */
        fun answerSearch(index: Int, outcome: SearchOutcome) = answers[index](outcome)

        /** What the hub's search found; also delivered after a cancel, as a late answer would be. */
        fun answer(outcome: SearchOutcome) {
            val pending = done
            assertNotNull("no search was started", pending)
            pending!!(outcome)
        }
    }

    companion object {
        const val A = "SHA256:aB3dE5fG7hJ9kL1mN3pQ5rS7tU9vW1xY3zA5bC7dE9f"
        const val B = "SHA256:Pq2Rs4Tu6Vw8Xy0Za2Bc4De6Fg8Hi0Jk2Lm4No6Pq8R"
        const val C = "SHA256:m9N7b5V3c1X9z7L5k3J1h9G7f5D3s1A9p7O5i3U1y9T"
        const val CODE = "KUDDE1;u=dev;p=22;k=$A;a=workstation.local,192.0.2.10"
        val TYPED = MachineInput("", "typed.example.org", "8022", "dev")
    }
}
