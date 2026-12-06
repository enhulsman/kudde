package dev.kudde.android.ui.pairing

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// The scan screens (design/renders/qr-pairing.html, qr-reason and qr-scan).
// Task 2.5 stubs: drawn with task 3.3.

/** Kudde's reason before Android's camera dialog, over step 1 (lines 6 and 7). */
@Composable
fun CameraReason(onNotNow: () -> Unit, onContinue: () -> Unit, modifier: Modifier = Modifier) {
}

/**
 * The scan screen (lines 3, 4, 5, 10 and 11): the camera only while it shows.
 * [decoder] starts when the screen appears and stops when it goes.
 */
@Composable
fun ScanScreen(
    message: ScanMessage?,
    decoder: CodeDecoder,
    onText: (String) -> Unit,
    onCameraFailed: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
}
