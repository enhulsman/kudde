package dev.kudde.android.ui.pairing

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kudde.android.testing.KuddeTestRunner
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
import dev.kudde.android.ui.setup.LocalSetupMotion
import dev.kudde.android.ui.setup.PairingNoticeUi
import dev.kudde.android.ui.setup.ScanUi
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The scan screens in both themes, against design/renders/qr-pairing.html (qr-step1,
// qr-reason, qr-camera-lines, qr-scan, qr-searching, qr-held, qr-step2). Goldens:
// src/test/snapshots/qr-*.png, recorded with task 3.3 after the render is signed off
// (task 1.3); none exist yet, so these compare nothing until then.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class PairingScreenshotTest {
    private val empty = MachineInput("", "", "22", "")
    private val actions = AddressActions({}, {}, {}, {})
    private fun step1(
        line: CameraLine = CameraLine.GUIDE,
        status: AddressStatus = AddressStatus.Idle,
        notice: PairingNoticeUi? = null,
        held: Boolean = false,
        input: MachineInput = empty,
    ) = AddressUi(input, null, status, null, false, null, scan = ScanUi(line, enabled = status !is AddressStatus.Searching), pairingNotice = notice, heldKeys = held)

    private val mismatch = PairingNoticeUi(
        ReachText(
            "192.0.2.10 answered with a different key than the code: it is another machine, or something is in between.",
            "Check the port, or type the address you use for this machine.",
        ),
    )
    private val nothing = PairingNoticeUi(
        ReachText("The code was read, but the machine did not answer at any of its addresses.", "Type the address you use to reach it."),
    )

    private val decoder = object : CodeDecoder {
        override fun start(onText: (String) -> Unit, onCameraFailed: () -> Unit) = ScanHandle {}
    }

    private val command = "(\n  umask 077\n  mkdir -p ~/.ssh && chmod 700 ~/.ssh &&\n  touch ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys &&\n  cat >> ~/.ssh/authorized_keys <<'KUDDE_KEY'\n\nrestrict,command=\"sh -c '…'\" ecdsa-sha2-nistp256 AAAA… kudde\nKUDDE_KEY\n)"
    private val keyActions = KeyActions({}, {}, {}, {}, {}, {}, {})
    private fun step2(command: String?) =
        KeyUi("workstation", "dev", KeyNotice.None, command == null, command, false, false, true, false, scanned = true, keyConfirmed = true)

    private fun both(name: String, content: @Composable () -> Unit) {
        capture("$name-graphite", true, content)
        capture("$name-paper", false, content)
    }

    @Test fun stepOne() = both("qr-step1") { AddressStep(step1(), actions) }

    @Test fun reason() = both("qr-reason") {
        Box {
            AddressStep(step1(), actions)
            CameraReason({}, {})
        }
    }

    @Test fun cameraLines() {
        both("qr-camera-refused") { AddressStep(step1(CameraLine.REFUSED), actions) }
        both("qr-camera-cannot-open") { AddressStep(step1(CameraLine.CANNOT_OPEN), actions) }
    }

    @Test fun scanScreen() {
        both("qr-scan") { ScanScreen(null, decoder, {}, {}, {}) }
        both("qr-scan-not-kudde") { ScanScreen(ScanMessage.NOT_KUDDE, decoder, {}, {}, {}) }
        both("qr-scan-newer") { ScanScreen(ScanMessage.NEWER, decoder, {}, {}, {}) }
    }

    @Test fun searching() {
        both("qr-searching") { AddressStep(step1(status = AddressStatus.Searching(slow = false)), actions) }
        both("qr-searching-slow") { AddressStep(step1(status = AddressStatus.Searching(slow = true)), actions) }
    }

    @Test fun keysHeld() {
        both("qr-held-mismatch") { AddressStep(step1(notice = mismatch, held = true, input = MachineInput("", "", "22", "dev")), actions) }
        both("qr-held-nothing") { AddressStep(step1(notice = nothing, held = true, input = MachineInput("", "", "8022", "dev")), actions) }
    }

    @Test fun stepTwoWhileHeld() {
        both("qr-step2-choices") { KeyStep(step2(null), keyActions) }
        both("qr-step2-manual") { KeyStep(step2(command), keyActions) }
    }

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        captureRoboImage("src/test/snapshots/$name.png") {
            KuddeTheme(dark = dark) { CompositionLocalProvider(LocalSetupMotion provides false) { content() } }
        }
    }
}
