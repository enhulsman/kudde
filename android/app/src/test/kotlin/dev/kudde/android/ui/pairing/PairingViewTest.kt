package dev.kudde.android.ui.pairing

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.role
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.addmachine.MachineInput
import dev.kudde.android.ui.machines.ReachText
import dev.kudde.android.ui.setup.AddressActions
import dev.kudde.android.ui.setup.AddressStatus
import dev.kudde.android.ui.setup.AddressStep
import dev.kudde.android.ui.setup.AddressUi
import dev.kudde.android.ui.setup.KeyActions
import dev.kudde.android.ui.setup.KeyNotice
import dev.kudde.android.ui.setup.KeyStep
import dev.kudde.android.ui.setup.KeyUi
import dev.kudde.android.ui.setup.PairingNoticeUi
import dev.kudde.android.ui.setup.ScanUi
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// What the scan screens and the scan parts of steps 1 and 2 say, to the eye and to a
// screen reader, and what their taps do (qr-pairing task 2.5; proposal lines 1 to 17,
// 24 to 26 and 30; design/renders/qr-pairing.html for the structure).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class PairingViewTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()

    @After fun close() { controller.pause().stop().destroy() }

    private fun show(content: @Composable () -> Unit) {
        activity.setContent { KuddeTheme(dark = true) { content() } }
        BoundedFrames.settle(minFrames = 3)
    }

    private fun texts() = semanticsNodes().flatMap { it.texts() }
    private fun saying(text: String): SemanticsNode? = semanticsNodes().firstOrNull { text in it.texts() || text in it.descriptions() }
    private fun button(label: String): SemanticsNode? = semanticsNodes().firstOrNull { it.clickable() && (label in it.texts() || label in it.descriptions()) }
    /** [node], or an assertion failure naming [what]: a missing node is a red test, never a crash. */
    private fun need(node: SemanticsNode?, what: String): SemanticsNode {
        assertNotNull("$what shows", node)
        return node!!
    }

    private fun live(node: SemanticsNode?): LiveRegionMode? {
        var n = node
        while (n != null) {
            n.config.getOrNull(SemanticsProperties.LiveRegion)?.let { return it }
            n = n.parent
        }
        return null
    }

    private val typed = MachineInput("", "", "22", "")
    private fun step1(
        scan: ScanUi? = ScanUi(CameraLine.GUIDE),
        status: AddressStatus = AddressStatus.Idle,
        notice: PairingNoticeUi? = null,
        held: Boolean = false,
        input: MachineInput = typed,
    ) = AddressUi(input, null, status, null, false, null, scan = scan, pairingNotice = notice, heldKeys = held)

    private val noAddress = AddressActions({}, {}, {}, {})

    // Step 1: line 1 and, under it, the pairing line with its Copy and Share (lines 34 to 37).

    private val runThis = "On the machine, as the user kudde signs in as, run this line, then scan the code it draws:"

    @Test fun theButtonSitsAboveAddressWithThePairingLineUnderIt() {
        show { AddressStep(step1(), noAddress) }
        val scan = need(button("Scan the code from the machine"), "the scan button")
        assertEquals(Role.Button, scan.role())
        assertTrue(texts().toString(), texts().any { it == runThis })
        assertTrue("line 2 is retired", texts().none { it == "On the machine, run the pairing line from the Setup guide." })
        val address = need(saying("Address"), "Address")
        assertTrue("above Address", scan.boundsInRoot.bottom <= address.boundsInRoot.top + 1f)
        assertTrue("Address, User, Port and Name as today", texts().containsAll(listOf("Address", "User", "Port", "Name")))
    }

    @Test fun theButtonScansAndSetupGuideOpensTheGuide() {
        val taps = mutableListOf<String>()
        show { AddressStep(step1(), noAddress.copy(onScan = { taps += "scan" }, onGuide = { taps += "guide" })) }
        assertTrue(need(button("Scan the code from the machine"), "Scan the code from the machine").click())
        val guide = semanticsNodes().firstOrNull { it.clickable() && (it.texts() + it.descriptions()).any { t -> "Setup guide" in t } }
        assertNotNull("Setup guide in line 35 is a link", guide)
        assertTrue(need(guide, "Setup guide").click())
        assertEquals(listOf("scan", "guide"), taps)
    }

    @Test fun theLineShowsInTheCommandBoxNamedPairingLineWithCopyAndShareUnderLine34() {
        show { AddressStep(step1(), noAddress) }
        val box = need(saying("Pairing line"), "the line box")
        assertTrue(box.texts().toString() + box.descriptions(), PAIRING_LINE in box.texts() || box.children.any { PAIRING_LINE in it.texts() })
        assertEquals("curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v1.3.0/scripts/kudde-pair.sh && sh kudde-pair.sh", PAIRING_LINE)
        assertNull("not the step 2 name", saying("Setup command"))
        val above = need(saying(runThis), "line 34")
        val copy = need(button("Copy"), "Copy")
        val share = need(button("Share"), "Share")
        val read = need(saying("To read the script before it runs, see the Setup guide."), "line 35")
        assertTrue("34 above the box", above.boundsInRoot.bottom <= box.boundsInRoot.top + 1f)
        assertTrue("box above the buttons", box.boundsInRoot.bottom <= copy.boundsInRoot.top + 1f)
        assertTrue("Copy and Share on one row", copy.boundsInRoot.top == share.boundsInRoot.top)
        assertTrue("buttons above 35", copy.boundsInRoot.bottom <= read.boundsInRoot.top + 1f)
        assertEquals(Role.Button, copy.role())
    }

    @Test fun lineThirtyFiveUnderlinesSetupGuideAndOpensTheGuide() {
        var guide = 0
        show { AddressStep(step1(), noAddress.copy(onGuide = { guide++ })) }
        val read = need(semanticsNodes().firstOrNull { it.clickable() && "To read the script before it runs, see the Setup guide." in it.texts() }, "line 35 as a link")
        assertTrue(read.click())
        assertEquals(1, guide)
    }

    @Test fun copyTapsCopyAndOnceCopiedItSaysCopied() {
        var copies = 0
        show { AddressStep(step1(scan = ScanUi(CameraLine.GUIDE, copied = true)), noAddress.copy(onCopyLine = { copies++ })) }
        assertNull("no Copy once copied", button("Copy"))
        assertTrue(need(button("Copied"), "Copied").click())
        assertEquals(1, copies)
    }

    @Test fun copyShowsCopyBeforeAnyCopy() {
        var copies = 0
        show { AddressStep(step1(), noAddress.copy(onCopyLine = { copies++ })) }
        assertNull(button("Copied"))
        assertTrue(need(button("Copy"), "Copy").click())
        assertEquals(1, copies)
    }

    @Test fun shareTapsShare() {
        var shares = 0
        show { AddressStep(step1(), noAddress.copy(onShareLine = { shares++ })) }
        assertTrue(need(button("Share"), "Share").click())
        assertEquals(1, shares)
    }

    @Test fun withoutACameraNeitherTheButtonNorItsLineShows() {
        show { AddressStep(step1(scan = null), noAddress) }
        assertNull(saying("Scan the code from the machine"))
        assertTrue(texts().none { it.startsWith("On the machine, ") })
        assertNull(saying("Pairing line"))
        assertNull(button("Copy"))
        assertTrue(texts().containsAll(listOf("Address", "User", "Port", "Name")))
    }

    // Lines 8, 9 and 26 in place of line 2.

    @Test fun theRefusedLineShowsNoPairingLine() {
        var opened = 0
        show { AddressStep(step1(scan = ScanUi(CameraLine.REFUSED)), noAddress.copy(onOpenSettings = { opened++ })) }
        assertTrue(texts().contains("kudde may not use the camera. Type the address below, or allow the camera in Settings."))
        assertTrue(texts().none { it.startsWith("On the machine, ") })
        assertNull(saying("Pairing line"))
        assertNull(button("Copy"))
        assertNull(button("Share"))
        assertNotNull("the button stays", button("Scan the code from the machine"))
        assertTrue(need(button("Open settings"), "Open settings").click())
        assertEquals(1, opened)
    }

    @Test fun aCameraThatCannotBeOpenedHasNoOpenSettings() {
        show { AddressStep(step1(scan = ScanUi(CameraLine.CANNOT_OPEN)), noAddress) }
        assertTrue(texts().contains("The camera cannot be opened. Type the address below."))
        assertNull(button("Open settings"))
        assertNull(saying("Pairing line"))
        assertNull(button("Copy"))
        assertTrue(texts().none { it.startsWith("On the machine, ") })
        assertNotNull(button("Scan the code from the machine"))
        assertTrue(texts().none { it.startsWith("On the machine, run the pairing line") })
    }

    // Lines 6 and 7: kudde's reason before Android's dialog.

    @Test fun theReasonReadsItsLineWithNotNowAndContinue() {
        val taps = mutableListOf<String>()
        show { CameraReason(onNotNow = { taps += "not now" }, onContinue = { taps += "continue" }) }
        assertTrue(texts().contains("kudde uses the camera only to read the code."))
        val notNow = button("Not now")
        val go = button("Continue")
        assertEquals(Role.Button, notNow?.role())
        assertEquals(Role.Button, go?.role())
        need(notNow, "Not now").click()
        need(go, "Continue").click()
        assertEquals(listOf("not now", "continue"), taps)
    }

    // The scan screen: lines 3, 4, 5, 10 and 11, and the decoder only while it shows.

    private val decoder = FakeDecoder()

    @Test fun theScanScreenHasItsTitleItsLineAndCancel() {
        var cancelled = 0
        show { ScanScreen(null, decoder, {}, {}, onCancel = { cancelled++ }) }
        val title = saying("Scan the code")
        assertNotNull(title)
        assertTrue("the title is a heading", need(title, "Scan the code").config.contains(SemanticsProperties.Heading))
        assertTrue(texts().contains("Point the camera at the code in the terminal."))
        assertTrue(texts().none { it == "This is not a code from the kudde setup line." })
        assertTrue(need(button("Cancel"), "Cancel").click())
        assertEquals(1, cancelled)
    }

    @Test fun theCameraPreviewIsNamedForTheScreenReaderOnly() {
        show { ScanScreen(null, decoder, {}, {}, {}) }
        val preview = semanticsNodes().firstOrNull { "Camera view" in it.descriptions() }
        assertNotNull("the preview says Camera view to TalkBack", preview)
        assertFalse("it is not a button", preview!!.clickable())
        assertTrue("it is no visible text", texts().none { it == "Camera view" })
    }

    @Test fun aCodeItWillNotUseIsSaidPolitely() {
        show { ScanScreen(ScanMessage.NOT_KUDDE, decoder, {}, {}, {}) }
        val other = saying("This is not a code from the kudde setup line.")
        assertNotNull(other)
        assertEquals(LiveRegionMode.Polite, live(other))
        show { ScanScreen(ScanMessage.NEWER, decoder, {}, {}, {}) }
        val newer = saying("This code is from a newer kudde. Update kudde on this phone.")
        assertNotNull(newer)
        assertEquals(LiveRegionMode.Polite, live(newer))
    }

    @Test fun theDecoderRunsOnlyWhileTheScanScreenShows() {
        val read = mutableListOf<String>()
        var failed = 0
        show { ScanScreen(null, decoder, onText = { read += it }, onCameraFailed = { failed++ }, onCancel = {}) }
        assertEquals("started when the screen appears", 1, decoder.starts)
        decoder.read("KUDDE1;u=dev;k=SHA256:aB3dE5fG7hJ9kL1mN3pQ5rS7tU9vW1xY3zA5bC7dE9f")
        decoder.fail()
        assertEquals(listOf("KUDDE1;u=dev;k=SHA256:aB3dE5fG7hJ9kL1mN3pQ5rS7tU9vW1xY3zA5bC7dE9f"), read)
        assertEquals(1, failed)
        assertEquals(0, decoder.stops)
        show { AddressStep(step1(), noAddress) }
        assertEquals("stopped when the screen goes", 1, decoder.stops)
    }

    // Step 1 while searching: line 12, line 13, the fields locked.

    @Test fun searchingSaysCodeReadAndLocksTheFields() {
        show { AddressStep(step1(scan = ScanUi(CameraLine.GUIDE, enabled = false), status = AddressStatus.Searching(slow = false)), noAddress) }
        val line = saying("Code read. Looking for the machine…")
        assertNotNull(line)
        assertEquals(LiveRegionMode.Polite, live(line))
        assertTrue(texts().none { it == "Still no answer. This can take 20 seconds." })
        val fields = semanticsNodes().filter { it.config.contains(SemanticsProperties.EditableText) }
        assertEquals(4, fields.size)
        assertTrue("every field is locked", fields.all { it.config.contains(SemanticsProperties.Disabled) })
    }

    @Test fun afterFiveSecondsTheSlowLineFollows() {
        show { AddressStep(step1(status = AddressStatus.Searching(slow = true)), noAddress) }
        assertTrue(texts().contains("Code read. Looking for the machine…"))
        assertTrue(texts().contains("Still no answer. This can take 20 seconds."))
    }

    // Lines 14 to 17: no match, the keys held.

    @Test fun theLineAboveTheFieldsAndTheHeldKeysUnderThem() {
        var forgot = 0
        val mismatch = ReachText(
            "192.0.2.10 answered with a different key than the code: it is another machine, or something is in between.",
            "Check the port, or type the address you use for this machine.",
        )
        show {
            AddressStep(
                step1(notice = PairingNoticeUi(mismatch), held = true, input = MachineInput("", "", "22", "dev")),
                noAddress.copy(onForget = { forgot++ }),
            )
        }
        val above = saying(mismatch.reason)
        assertNotNull(above)
        assertTrue(texts().contains(mismatch.recovery))
        assertEquals(LiveRegionMode.Polite, live(above))
        val address = need(saying("Address"), "Address")
        assertTrue("above the fields", need(above, "line 14").boundsInRoot.bottom <= address.boundsInRoot.top + 1f)
        val kept = saying("The machine's keys from the scanned code are kept: once it answers at the address you type, there is nothing to compare.")
        assertNotNull(kept)
        val name = need(saying("Name"), "Name")
        // positionInRoot, not boundsInRoot: with the pairing line in step 1 the page scrolls, and bounds are clipped to the window.
        assertTrue("under the fields", need(kept, "line 16").positionInRoot.y >= name.positionInRoot.y + name.size.height - 1f)
        val forget = button("Forget the scanned code")
        assertEquals(Role.Button, forget?.role())
        need(forget, "Forget the scanned code").click()
        assertEquals(1, forgot)
    }

    @Test fun networkOffAboveTheFieldsOffersOpenSettings() {
        var opened = 0
        val off = ReachText("Network permission is off", "Allow Network for kudde in Android settings.")
        show { AddressStep(step1(notice = PairingNoticeUi(off, openSettings = true), held = true), noAddress.copy(onOpenSettings = { opened++ })) }
        assertNotNull(saying("Network permission is off"))
        assertTrue(need(button("Open settings"), "Open settings").click())
        assertEquals(1, opened)
    }

    @Test fun withoutHeldKeysThereIsNoForgetButton() {
        show { AddressStep(step1(), noAddress) }
        assertNull(button("Forget the scanned code"))
        assertTrue(texts().none { it.startsWith("The machine's keys from the scanned code") })
    }

    // Step 2 for a scanned machine: lines 24, 25 and 30.

    private val noKey = KeyActions({}, {}, {}, {}, {}, {}, {})
    private fun step2(command: String?, scanned: Boolean, confirmed: Boolean, canCompare: Boolean = false) =
        KeyUi("workstation", "dev", KeyNotice.None, command == null, command, false, canCompare, true, false, scanned = scanned, keyConfirmed = confirmed)

    @Test fun whileHeldTheChoicesSayTheKeyCameFromTheCode() {
        show { KeyStep(step2(null, scanned = true, confirmed = true), noKey) }
        assertTrue(texts().contains("The host key came from the scanned code."))
        assertNotNull(button("kudde adds it for you"))
        assertNotNull(button("Add it yourself"))
        assertTrue("no failure line", texts().none { it.contains("did not accept the phone key") })
    }

    @Test fun whileHeldAddItYourselfShowsConnectInPlaceOfCompare() {
        var connected = 0
        show { KeyStep(step2("cmd", scanned = true, confirmed = true), noKey.copy(onConnect = { connected++ })) }
        assertTrue(texts().contains("The host key came from the scanned code."))
        assertNull(button("Compare the fingerprint"))
        val connect = button("Connect")
        assertEquals(Role.Button, connect?.role())
        need(connect, "Connect").click()
        assertEquals(1, connected)
        assertTrue(texts().contains(CONFIRMED_NOTE))
        assertFalse(texts().contains(UNCONFIRMED_NOTE))
    }

    @Test fun afterTheReleaseBothLinesGoAndTheNoteStaysLineThirty() {
        show { KeyStep(step2("cmd", scanned = false, confirmed = true), noKey) }
        assertTrue(texts().none { it == "The host key came from the scanned code." })
        assertNull(button("Connect"))
        assertTrue(texts().contains(CONFIRMED_NOTE))
    }

    @Test fun anUnconfirmedKeyKeepsTodaysNoteAndCompare() {
        show { KeyStep(step2("cmd", scanned = false, confirmed = false, canCompare = true), noKey) }
        assertTrue(texts().contains(UNCONFIRMED_NOTE))
        assertNotNull(button("Compare the fingerprint"))
        assertNull(button("Connect"))
    }

    class FakeDecoder : CodeDecoder {
        var starts = 0
        var stops = 0
        private var onText: ((String) -> Unit)? = null
        private var onFailed: (() -> Unit)? = null

        override fun start(onText: (String) -> Unit, onCameraFailed: () -> Unit): ScanHandle {
            starts++
            this.onText = onText
            onFailed = onCameraFailed
            return ScanHandle { stops++ }
        }

        fun read(text: String) {
            val deliver = onText
            assertNotNull("the decoder was never started", deliver)
            deliver!!(text)
        }

        fun fail() {
            val deliver = onFailed
            assertNotNull("the decoder was never started", deliver)
            deliver!!()
        }
    }

    private companion object {
        const val CONFIRMED_NOTE = "It adds this phone's key. With this key, SSH runs only herdr-core: no terminal session, no forwarding. " +
            "herdr-core can still run commands as that user, so treat the key like a shell login."
        const val UNCONFIRMED_NOTE = "It adds this phone's key, then prints the machine's host key. With this key, SSH runs only herdr-core: " +
            "no terminal session, no forwarding. herdr-core can still run commands as that user, so treat the key like a shell login."
    }
}
