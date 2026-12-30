package dev.kudde.android.ui.pairing

import android.content.Context
import android.content.res.Resources
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.agents.unfinishedSetup
import dev.kudde.android.ui.machines.CardLink
import dev.kudde.android.ui.machines.ReachText
import dev.kudde.android.ui.machines.machinesUi
import dev.kudde.android.ui.setup.AddressStatus
import dev.kudde.android.ui.setup.PrefsSetupProgress
import dev.kudde.android.ui.setup.SetupCheckpoint
import dev.kudde.android.ui.setup.addressStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.MachineState
import uniffi.kudde_mobile.MachineView
import uniffi.kudde_mobile.ReachKind

// What step 1, step 2, the card and the checkpoint make of a scan (qr-pairing task 2.5;
// first-run spec "A code that finds nothing keeps its keys", "A scanned code finds the
// machine and trusts its key", "One command at the machine adds the key and shows the host key").
@RunWith(KuddeTestRunner::class)
class PairingModelTest {
    private val res: Resources = RuntimeEnvironment.getApplication().resources

    private val held = MachineView("workstation", "192.0.2.10", 22u, "dev", A, MachineState.Paused, null).copy(held = true)

    // The lines above the fields after a search that kept no address.

    @Test fun aMismatchNamesTheAddressThatAnswered() {
        assertEquals(
            ReachText(
                "192.0.2.10 answered with a different key than the code: it is another machine, or something is in between.",
                "Check the port, or type the address you use for this machine.",
            ),
            pairingNoticeText(PairingNotice.Mismatch("192.0.2.10"), res),
        )
    }

    @Test fun nothingAnsweredAsksForTheAddress() {
        assertEquals(
            ReachText(
                "The code was read, but the machine did not answer at any of its addresses.",
                "Type the address you use to reach it.",
            ),
            pairingNoticeText(PairingNotice.NothingAnswered, res),
        )
    }

    @Test fun networkOffIsTodaysTextWithOpenSettings() {
        assertEquals(
            ReachText("Network permission is off", "Allow Network for kudde in Android settings."),
            pairingNoticeText(PairingNotice.NetworkOff, res),
        )
        assertTrue(pairingNoticeOpensSettings(PairingNotice.NetworkOff))
        assertFalse(pairingNoticeOpensSettings(PairingNotice.NothingAnswered))
        assertFalse(pairingNoticeOpensSettings(PairingNotice.Mismatch("192.0.2.10")))
    }

    @Test fun aRefusedPortIsTodaysRefusedText() {
        assertEquals(
            ReachText("192.0.2.10 answered, but nothing listens on port 22.", "Check that the OpenSSH server is running there, and the port."),
            pairingNoticeText(PairingNotice.Refused("192.0.2.10", 22), res),
        )
    }

    @Test fun aTypedAddressThatDoesNotAnswerIsTodaysNoAnswerText() {
        assertEquals(
            ReachText("No answer from 192.0.2.99.", "Check that the phone is on the same Wi-Fi or VPN as the machine, and that the address is right."),
            pairingNoticeText(PairingNotice.Unreached("192.0.2.99", 22, ReachKind.NO_ANSWER), res),
        )
    }

    @Test fun aTypedNameThatIsNotFoundIsTodaysNameText() {
        assertEquals(
            ReachText("The phone cannot find a machine called workstation.local.", "Check the spelling. With a VPN such as Tailscale, check that it is on, on this phone."),
            pairingNoticeText(PairingNotice.Unreached("workstation.local", 22, ReachKind.NAME_NOT_FOUND), res),
        )
    }

    @Test fun aTypedAddressWithNoRouteIsTodaysNoRouteText() {
        assertEquals(
            ReachText("This network has no way to 192.0.2.99.", "Join the same Wi-Fi as the machine, or turn the VPN on."),
            pairingNoticeText(PairingNotice.Unreached("192.0.2.99", 22, ReachKind.NO_ROUTE), res),
        )
    }

    @Test fun anyOtherTypedFailureIsTodaysOtherTextWithoutAStep() {
        val text = pairingNoticeText(PairingNotice.Unreached("192.0.2.99", 22, ReachKind.OTHER), res)
        assertTrue(text.reason, text.reason.startsWith("Could not connect to 192.0.2.99"))
        assertNull(text.recovery)
        assertFalse(pairingNoticeOpensSettings(PairingNotice.Unreached("192.0.2.99", 22, ReachKind.NO_ROUTE)))
    }

    // Step 1 while searching: line 12, line 13 after five seconds.

    @Test fun searchingIsItsOwnStatus() {
        assertEquals(AddressStatus.Searching(slow = false), addressStatus(null, "", slow = false, reach = null, searching = true))
        assertEquals(AddressStatus.Searching(slow = true), addressStatus(null, "", slow = true, reach = null, searching = true))
        assertEquals(AddressStatus.Idle, addressStatus(null, "", slow = false, reach = null, searching = false))
    }

    @Test fun aTypedAddressSearchedAloneShowsTodaysConnectingLine() {
        // Design D3: "Continue" with keys held shows "Connecting to <address>:<port>…" and the 5-second line.
        assertEquals(
            AddressStatus.Waiting("192.0.2.10:22", slow = false),
            addressStatus(null, "192.0.2.10:22", slow = false, reach = null, searching = true, typedSearch = "192.0.2.10:22"),
        )
        assertEquals(
            AddressStatus.Waiting("192.0.2.10:22", slow = true),
            addressStatus(null, "", slow = true, reach = null, searching = true, typedSearch = "192.0.2.10:22"),
        )
    }

    @Test fun anUnnamedFailureOfATypedAddressIsLine33() {
        for (kind in listOf(ReachKind.OTHER, ReachKind.CORE_STARTUP_CLOSED)) {
            assertEquals(
                ReachText("Could not connect to 192.0.2.99", null),
                pairingNoticeText(PairingNotice.Unreached("192.0.2.99", 22, kind), res),
            )
        }
    }

    // Step 2: line 24 and "Connect" while held, the Phone key command for a confirmed key.

    @Test fun stepTwoSaysTheKeyCameFromTheCodeOnlyWhileHeld() {
        assertTrue(keyFromScan(held))
        assertFalse("after Connect both lines go", keyFromScan(held.copy(held = false)))
        assertFalse(keyFromScan(null))
    }

    @Test fun aConfirmedKeyGetsThePhoneKeyCommand() {
        assertNull("held", commandHostKeyAlgorithm(held, "ED25519"))
        assertNull("confirmed by comparison", commandHostKeyAlgorithm(held.copy(held = false), "ED25519"))
        val unconfirmed = held.copy(hostKey = null, held = false, state = MachineState.HostKeyUnconfirmed(B, "ED25519"))
        assertEquals("ED25519", commandHostKeyAlgorithm(unconfirmed, "ED25519"))
    }

    // A held machine's card: today's "Its setup is not finished." with "Continue setup", never "Paused".

    @Test fun aHeldMachinesCardIsAnUnfinishedSetup() {
        val card = machinesUi(HubSnapshot(listOf(held), emptyList(), emptyList(), null), null, NOW, res).machines.single()
        assertEquals("Its setup is not finished.", card.statusText)
        assertFalse(card.statusText.contains("Paused"))
        assertEquals(CardLink.ContinueSetup, card.link?.kind)
        assertEquals("Continue setup", card.link?.label)
    }

    @Test fun theHomeOffersToFinishAHeldMachineAtStepTwo() {
        val unfinished = unfinishedSetup(held)
        assertNotNull(unfinished)
        assertEquals(2, unfinished!!.step)
    }

    // The setup checkpoint across a cold launch.

    @Test fun theCheckpointKeepsTheHeldAndRuledOutKeys() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PrefsSetupProgress.FILE, Context.MODE_PRIVATE)
        val kept = SetupCheckpoint(
            machine = null, step = 1, choice = null, origin = "Agents", name = "", host = "", port = "22", user = "dev",
            added = false, reached = false, heldKeys = listOf(A, C), ruledOut = listOf(B),
        )
        PrefsSetupProgress(prefs).checkpoint = kept
        assertEquals("a new process reads them back", kept, PrefsSetupProgress(prefs).checkpoint)
        PrefsSetupProgress(prefs).checkpoint = kept.copy(heldKeys = emptyList(), ruledOut = emptyList())
        assertEquals(emptyList<String>(), PrefsSetupProgress(prefs).checkpoint?.heldKeys)
        assertEquals(emptyList<String>(), PrefsSetupProgress(prefs).checkpoint?.ruledOut)
        PrefsSetupProgress(prefs).checkpoint = null
        assertNull(PrefsSetupProgress(prefs).checkpoint)
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val A = "SHA256:aB3dE5fG7hJ9kL1mN3pQ5rS7tU9vW1xY3zA5bC7dE9f"
        const val B = "SHA256:Pq2Rs4Tu6Vw8Xy0Za2Bc4De6Fg8Hi0Jk2Lm4No6Pq8R"
        const val C = "SHA256:m9N7b5V3c1X9z7L5k3J1h9G7f5D3s1A9p7O5i3U1y9T"
    }

    // Step 1's pairing line: Copy and Share (first-run spec "Step 1 shows the line").

    @Test fun theConstantIsTheGuidesLineWithOnePinnedTag() {
        assertEquals(
            "curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v1.3.0/scripts/kudde-pair.sh && sh kudde-pair.sh",
            PAIRING_LINE,
        )
    }

    @Test fun copyPutsTheLineOnTheClipboardUnchanged() {
        val clip = dev.kudde.android.ui.setup.pairingLineClip(PAIRING_LINE, res)
        assertEquals(1, clip.itemCount)
        assertEquals(PAIRING_LINE, clip.getItemAt(0).text.toString())
        assertTrue(clip.description.hasMimeType("text/plain"))
    }

    @Test fun shareOffersTheLineAsPlainTextTitledPairingLine() {
        val send = dev.kudde.android.ui.setup.pairingLineShareIntent(PAIRING_LINE, res)
        assertEquals(android.content.Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(PAIRING_LINE, send.getStringExtra(android.content.Intent.EXTRA_TEXT))
        assertEquals("kudde pairing line", send.getStringExtra(android.content.Intent.EXTRA_TITLE))
        assertFalse(send.hasExtra(android.content.Intent.EXTRA_SUBJECT))
        var chooser: android.content.Intent? = null
        assertTrue(dev.kudde.android.ui.setup.sharePairingLine(PAIRING_LINE, res) { chooser = it })
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser!!.action)
    }

    @Test fun aMissingShareTargetIsNotACrash() {
        assertFalse(dev.kudde.android.ui.setup.sharePairingLine(PAIRING_LINE, res) { throw android.content.ActivityNotFoundException() })
    }
}
