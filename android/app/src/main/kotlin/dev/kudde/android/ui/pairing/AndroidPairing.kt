package dev.kudde.android.ui.pairing

import android.Manifest
import android.app.Activity
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.core.content.edit
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import uniffi.kudde_mobile.ReachKind
import uniffi.kudde_mobile.SearchOutcome
import uniffi.kudde_mobile.SetupCancel
import uniffi.kudde_mobile.searchPairingCode

// The seams of Pairing.kt on a phone: Android's camera permission and the hub's search.

/**
 * The camera and its permission. Android tells no "refused for good" apart from
 * "never asked": both have no rationale to show, so kudde remembers having asked.
 */
class AndroidCameraAccess(private val activity: Activity, private val prefs: SharedPreferences) : CameraAccess {
    /** Starts Android's dialog; set by the composition that registered for its result. */
    var launch: ((String) -> Unit)? = null
    private var pending: ((Boolean) -> Unit)? = null

    override val hasCamera: Boolean = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    override fun permission(): CameraPermission = when {
        activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> CameraPermission.GRANTED
        prefs.getBoolean(ASKED, false) && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) ->
            CameraPermission.REFUSED_FOR_GOOD
        else -> CameraPermission.ASK
    }

    override fun request(done: (granted: Boolean) -> Unit) {
        val start = launch ?: return done(false)
        pending = done
        prefs.edit { putBoolean(ASKED, true) }
        start(Manifest.permission.CAMERA)
    }

    /** Android's answer; after process death nobody waits for it, and the button asks again. */
    fun answered(granted: Boolean) {
        val done = pending ?: return
        pending = null
        done(granted)
    }

    companion object {
        const val FILE = "camera"
        private const val ASKED = "asked"
    }
}

/** The hub's search (design D2) on a background thread, answering on [main]. */
class UniffiPairingSearch(private val main: Executor) : PairingSearch {
    override fun search(addresses: List<String>, port: Int, fingerprints: List<String>, done: (SearchOutcome) -> Unit): SearchHandle {
        val token = SetupCancel()
        val finished = AtomicBoolean(false)
        Thread {
            val outcome = try {
                searchPairingCode(addresses, port.toUShort(), fingerprints, token)
            } catch (e: Exception) {
                // Only the hub's runtime failing to start ends here.
                SearchOutcome.NothingAnswered(ReachKind.OTHER)
            }
            finished.set(true)
            runCatching { token.close() }
            main.execute { done(outcome) }
        }.start()
        return SearchHandle { if (!finished.get()) runCatching { token.cancel() } }
    }
}
