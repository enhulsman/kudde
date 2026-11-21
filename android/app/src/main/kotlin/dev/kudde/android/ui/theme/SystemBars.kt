package dev.kudde.android.ui.theme

import android.content.res.Configuration
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.util.Consumer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Whether the app is dark under this choice in [configuration]: the stored choice, or the phone's mode while following it. */
fun Appearance.isDark(configuration: Configuration): Boolean =
    isDark(configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)

/**
 * Draws edge to edge and keeps both system bars' icons in step with the app's
 * mode (design D4): light icons on dark chrome, dark icons on light. The
 * manifest lets the activity handle uiMode itself, so nothing recreates it on
 * a mode change, and `SystemBarStyle.auto` would not look again: the bars are
 * set again on every configuration change and every Appearance choice, until
 * the activity is destroyed.
 */
fun ComponentActivity.followAppMode(setting: ThemeSetting) {
    fun refresh(configuration: Configuration) = showSystemBars(dark = setting.appearance.value.isDark(configuration))
    // Android tells the activity first and its window after, and the window's own update can put
    // the bars back as they were: set them now and again once that update is done.
    val onConfiguration = Consumer<Configuration> {
        refresh(it)
        window.decorView.post { refresh(resources.configuration) }
    }
    val onAppearance: (Appearance) -> Unit = { refresh(resources.configuration) }
    refresh(resources.configuration)
    addOnConfigurationChangedListener(onConfiguration)
    setting.addAppearanceListener(onAppearance)
    lifecycle.addObserver(
        object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                removeOnConfigurationChangedListener(onConfiguration)
                setting.removeAppearanceListener(onAppearance)
            }
        },
    )
}

/** Transparent bars with light icons for [dark] chrome, dark icons for light. */
private fun ComponentActivity.showSystemBars(dark: Boolean) {
    val transparent = Color.TRANSPARENT
    val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
    enableEdgeToEdge(style, style)
}
