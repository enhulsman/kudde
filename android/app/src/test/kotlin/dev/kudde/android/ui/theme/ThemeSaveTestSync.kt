package dev.kudde.android.ui.theme

import android.os.Looper
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows.shadowOf

internal fun ThemeSetting.awaitThemeSaves() {
    repeat(20) {
        if (!hasPendingSaves) return
        ThemeSetting.saveExecutor.submit {}.get(2, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }
    check(!hasPendingSaves) { "Theme saves did not finish" }
}
