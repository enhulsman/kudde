package dev.kudde.android.ui.pairing

import android.content.res.Resources
import dev.kudde.android.R
import dev.kudde.android.ui.machines.ReachText
import uniffi.kudde_mobile.MachineView
import uniffi.kudde_mobile.ReachKind
import uniffi.kudde_mobile.SearchOutcome

// Scanning the code from the machine (openspec/changes/qr-pairing, design D2,
// D3 and D5): the seams that keep the camera, the decoder and the network out
// of the tests, and what step 1 and step 2 show for a scan.

/** Whether kudde may use the camera when "Scan the code from the machine" is tapped. */
enum class CameraPermission {
    GRANTED,

    /** Not granted, and Android would still show its dialog: kudde's reason first. */
    ASK,

    /** Android no longer shows the dialog for kudde: straight to the refused line. */
    REFUSED_FOR_GOOD,
}

/** The phone's camera and its permission, behind a seam (no camera in tests). */
interface CameraAccess {
    /** False on a phone without a camera: no button and no line on step 1. */
    val hasCamera: Boolean

    fun permission(): CameraPermission

    /** Android's permission dialog; answers once. */
    fun request(done: (granted: Boolean) -> Unit)

    /** A phone without a camera, and flows that never scan. */
    object None : CameraAccess {
        override val hasCamera = false
        override fun permission() = CameraPermission.REFUSED_FOR_GOOD
        override fun request(done: (granted: Boolean) -> Unit) = Unit
    }
}

/** One run of the decoder; stopped as soon as the scan screen goes. */
fun interface ScanHandle {
    fun stop()
}

/** Reads QR codes from the camera (CameraX and ZXing in the app, a fake in tests). */
interface CodeDecoder {
    /** Starts the camera; [onText] gets every decoded text, [onCameraFailed] when the camera cannot be opened. */
    fun start(onText: (String) -> Unit, onCameraFailed: () -> Unit): ScanHandle
}

/** Stops a running search: every dial is dropped. */
fun interface SearchHandle {
    fun cancel()
}

/** The hub's search after a scan (design D2), a real network call: off the caller's thread, answering once. */
interface PairingSearch {
    fun search(addresses: List<String>, port: Int, fingerprints: List<String>, done: (SearchOutcome) -> Unit): SearchHandle

    object None : PairingSearch {
        override fun search(addresses: List<String>, port: Int, fingerprints: List<String>, done: (SearchOutcome) -> Unit) =
            SearchHandle {}
    }
}

/**
 * The pairing line (design D4), the one copy in the app: the guides (README, docs/pairing.md) carry the same
 * line word for word, and scripts/test-kudde-pair.sh fails when they differ. Fixed at release.
 */
const val PAIRING_LINE = "curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v1.3.0/scripts/kudde-pair.sh && sh kudde-pair.sh"

/** What shows under the scan button: the pairing line with Copy and Share (lines 34, 35), line 8 with "Open settings", or line 26. */
enum class CameraLine { GUIDE, REFUSED, CANNOT_OPEN }

/** What covers step 1 after the button: kudde's reason before the permission, or the scan screen. */
enum class ScanPanel { NONE, REASON, SCANNING }

/** The scan screen's line for a code it will not use (lines 10 and 11); scanning goes on. */
enum class ScanMessage { NOT_KUDDE, NEWER }

/** What step 1 says above the fields after a search that kept no address (design D3). */
sealed interface PairingNotice {
    /** Line 14: [address] answered with a key outside the code. */
    data class Mismatch(val address: String) : PairingNotice

    /** Line 15. */
    data object NothingAnswered : PairingNotice

    /** Today's Network off text, with "Open settings". */
    data object NetworkOff : PairingNotice

    /** Today's Refused text for the first address that refused [port]. */
    data class Refused(val address: String, val port: Int) : PairingNotice

    /** A typed address searched alone that failed another way: today's text for [kind]. */
    data class Unreached(val address: String, val port: Int, val kind: ReachKind) : PairingNotice
}

/** The words of [notice]: the reason, and what to check. */
fun pairingNoticeText(notice: PairingNotice, res: Resources): ReachText = when (notice) {
    is PairingNotice.Mismatch -> ReachText(res.getString(R.string.scan_mismatch, notice.address), res.getString(R.string.scan_mismatch_help))
    PairingNotice.NothingAnswered -> ReachText(res.getString(R.string.scan_nothing), res.getString(R.string.scan_nothing_help))
    PairingNotice.NetworkOff -> ReachText(res.getString(R.string.status_network_off), res.getString(R.string.status_network_off_detail))
    is PairingNotice.Refused -> refusedText(notice.address, notice.port, res)
    is PairingNotice.Unreached -> unreachedText(notice, res)
}

private fun refusedText(address: String, port: Int, res: Resources) =
    ReachText(res.getString(R.string.setup_reach_refused, address, port), res.getString(R.string.setup_reach_refused_help))

/** Today's step 1 text for [notice]'s kind (reachText's table, for an address the hub has not listed). */
private fun unreachedText(notice: PairingNotice.Unreached, res: Resources): ReachText {
    fun text(reason: Int, recovery: Int) = ReachText(res.getString(reason, notice.address, notice.port), res.getString(recovery))
    return when (notice.kind) {
        ReachKind.NO_ANSWER -> text(R.string.setup_reach_no_answer, R.string.setup_reach_no_answer_help)
        ReachKind.REFUSED -> refusedText(notice.address, notice.port, res)
        ReachKind.NAME_NOT_FOUND -> text(R.string.setup_reach_name_not_found, R.string.setup_reach_name_not_found_help)
        ReachKind.NO_ROUTE -> text(R.string.setup_reach_no_route, R.string.setup_reach_no_route_help)
        // The search carries no reason text: line 33.
        ReachKind.OTHER, ReachKind.CORE_STARTUP_CLOSED -> ReachText(res.getString(R.string.setup_reach_other_bare, notice.address), null)
    }
}

/** Whether [notice] offers "Open settings" (Network off). */
fun pairingNoticeOpensSettings(notice: PairingNotice): Boolean = notice == PairingNotice.NetworkOff

/**
 * The host key type the step 2 command prints, or null for the Phone key
 * variant: a machine whose key is confirmed (by comparison or by a scanned
 * code) has nothing left to compare. [seen] is the type the machine presented.
 */
fun commandHostKeyAlgorithm(machine: MachineView?, seen: String?): String? = if (machine?.hostKey != null) null else seen

/** Step 2 for a machine listed from a scanned code and not released yet: line 24 and "Connect". */
fun keyFromScan(machine: MachineView?): Boolean = machine?.held == true
