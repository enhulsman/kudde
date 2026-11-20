package dev.kudde.android.ui.theme

import android.app.UiModeManager
import android.content.Context

/** What the night-mode adapter needs from Android (D4), behind an interface so the mapping is tested without it. */
interface NightModePlatform {
    /** [UiModeManager.setApplicationNightMode]: YES, NO, or AUTO for no per-app override. */
    fun setApplicationNightMode(mode: Int)
}

/** The real platform: the per-app night mode Android 12 and later keep for the app (also for its splash). */
class AndroidNightModePlatform(context: Context) : NightModePlatform {
    private val manager = context.getSystemService(UiModeManager::class.java)

    override fun setApplicationNightMode(mode: Int) {
        manager.setApplicationNightMode(mode)
    }
}

/**
 * Applies the stored Appearance through Android's per-app night mode, so the
 * status bar, the keyboard, system dialogs and the splash follow it (D4):
 * always dark is YES, always light NO, and follow the phone is AUTO, which the
 * platform turns into no per-app override, so the app takes the phone's own
 * mode, manual or scheduled. It never writes the stored choice: the selection is
 * read from [setting], never from configuration.
 */
class NightModeAdapter(
    private val platform: NightModePlatform,
    private val setting: ThemeSetting,
) {
    fun start() {
        setting.addAppearanceListener { apply(it) }
        apply(setting.appearance.value)
    }

    private fun apply(appearance: Appearance) {
        platform.setApplicationNightMode(
            when (appearance) {
                Appearance.System -> UiModeManager.MODE_NIGHT_AUTO
                Appearance.Dark -> UiModeManager.MODE_NIGHT_YES
                Appearance.Light -> UiModeManager.MODE_NIGHT_NO
            },
        )
    }
}
