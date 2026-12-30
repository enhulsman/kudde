package dev.kudde.android.ui.flows

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.kudde.android.hub.FakeHub
import dev.kudde.android.hub.HubHost
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.pairing.CameraPermission
import dev.kudde.android.ui.setup.MemorySetupProgress
import dev.kudde.android.ui.setup.SetupPhase
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import uniffi.kudde_mobile.SearchOutcome

// The search belongs to the composition that shows its flows (qr-pairing review B1): when
// that composition goes (a rotation, any activity recreation), the discarded flows' search
// is stopped, so its answer lists nothing and writes no checkpoint. PairingFlowTest covers
// what the restored flows do; this pins the wiring in Root.
@RunWith(KuddeTestRunner::class)
class PairingCompositionTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val hub = FakeHub()
    private val hubHost = HubHost(createHub = { hub }, mainExecutor = Executor { it.run() })
    private val progress = MemorySetupProgress(SetupPhase.UNSET)
    private val camera = PairingFlowTest.FakeCamera().apply { permission = CameraPermission.GRANTED }
    private val search = PairingFlowTest.FakeSearch()

    @After fun close() { controller.pause().stop().destroy() }

    @Test fun whenTheCompositionGoesItsFlowsSearchStopsAndItsAnswerListsNothing() {
        hubHost.start()
        var shown: MachineFlows? = null
        activity.setContent {
            shown = rememberMachineFlows(MachineFlows.saver(hubHost, progress, camera = camera, search = search)) {
                MachineFlows(hubHost, progress, camera = camera, search = search)
            }
        }
        BoundedFrames.settle(minFrames = 3)
        val flows = shown
        assertNotNull(flows)
        flows!!.startFirstSetup()
        flows.tapScan()
        flows.onScanned(PairingFlowTest.CODE)
        assertTrue(flows.searching)
        hub.calls.clear()

        activity.setContent { }
        BoundedFrames.settle(minFrames = 3)

        assertEquals("the composition's going stops the search", 1, search.cancels)
        assertFalse(flows.searching)
        val kept = progress.checkpoint
        search.answer(SearchOutcome.Found("workstation.local", PairingFlowTest.A, "ED25519"))
        assertTrue("a late answer lists nothing", hub.calls.isEmpty())
        assertEquals("and writes no checkpoint", kept, progress.checkpoint)
    }
}
