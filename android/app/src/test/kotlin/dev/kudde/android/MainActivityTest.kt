package dev.kudde.android

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Looper
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.inPlaceActivity
import dev.kudde.android.testing.lightBarAppearance
import dev.kudde.android.testing.withNight
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.NightModeAdapter
import dev.kudde.android.ui.theme.NightModePlatform
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.followAppMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

// appearance spec, "In-place mode changes refresh system bars" (design D4):
// MainActivity handles uiMode itself, so a mode change re-themes it without
// recreating it, and on each change of the app's mode both bars' icons are set
// again (light icons on dark chrome, dark icons on light). Tested on an activity
// declared with MainActivity's configChanges, through Android's configuration
// callback and the night-mode adapter, not only through Compose colours.
@RunWith(KuddeTestRunner::class)
@Suppress("DEPRECATION") // getActivityInfo(_, Int): Robolectric 4.17 lacks the ComponentInfoFlags overload.
class MainActivityTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences(ThemeSetting.FILE, Context.MODE_PRIVATE)
    private val darkChrome = false to false
    private val lightChrome = true to true

    /** Runs what Android posted: the bars are set again once the window's own update is done. */
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun theActivityHandlesUiModeItself() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertTrue("MainActivity would be recreated on a mode change", info.configChanges and ActivityInfo.CONFIG_UI_MODE != 0)
    }

    // Scenario "Light to dark in place", the bars.
    @Test
    fun lightToDarkThroughThePhoneWhileFollowing() {
        val setting = ThemeSetting(prefs)
        val controller = inPlaceActivity(night = false)
        val activity = controller.get()
        activity.followAppMode(setting)
        assertEquals(lightChrome, activity.lightBarAppearance())

        controller.configurationChange(activity.withNight(true))
        idle()
        assertSame("the activity was recreated", activity, controller.get())
        assertEquals(darkChrome, activity.lightBarAppearance())

        controller.configurationChange(activity.withNight(false))
        idle()
        assertEquals(lightChrome, activity.lightBarAppearance())
        controller.pause().stop().destroy()
    }

    // Scenario "Dark to light in place", the bars: the choice goes through the adapter,
    // and Android answers with the configuration change the activity handles.
    @Test
    fun darkToLightThroughTheAppearanceChoice() {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(Appearance.Dark)
        val controller = inPlaceActivity(night = false)
        val activity = controller.get()
        val platform = PlatformAnswering(phoneNight = false) { night -> controller.configurationChange(activity.withNight(night)) }
        NightModeAdapter(platform, setting).start()
        activity.followAppMode(setting)
        idle()
        assertEquals(darkChrome, activity.lightBarAppearance())

        setting.setAppearance(Appearance.Light)
        idle()
        assertSame(activity, controller.get())
        assertEquals(listOf(UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO), platform.modes)
        assertEquals(lightChrome, activity.lightBarAppearance())

        // Back to following a light phone: light chrome stays, bars set again.
        setting.setAppearance(Appearance.System)
        idle()
        assertEquals(lightChrome, activity.lightBarAppearance())
        setting.setAppearance(Appearance.Dark)
        idle()
        assertEquals(darkChrome, activity.lightBarAppearance())
        controller.pause().stop().destroy()
    }

    // Without the platform's answer (it comes later on a phone), the stored choice already sets the bars.
    @Test
    fun theBarsFollowTheStoredChoiceBeforeAndroidAnswers() {
        val setting = ThemeSetting(prefs)
        val controller = inPlaceActivity(night = false)
        val activity = controller.get()
        activity.followAppMode(setting)
        setting.setAppearance(Appearance.Dark)
        assertEquals(darkChrome, activity.lightBarAppearance())
        // A destroyed activity is no longer told.
        controller.pause().stop().destroy()
        setting.setAppearance(Appearance.Light)
    }
}

/**
 * Android's per-app night mode as the platform applies it: YES and NO fix the
 * app's mode, AUTO leaves it to the phone; the app is told by a configuration change.
 */
class PlatformAnswering(private val phoneNight: Boolean, private val deliver: (Boolean) -> Unit) : NightModePlatform {
    val modes = mutableListOf<Int>()

    override fun setApplicationNightMode(mode: Int) {
        modes += mode
        deliver(
            when (mode) {
                UiModeManager.MODE_NIGHT_YES -> true
                UiModeManager.MODE_NIGHT_NO -> false
                else -> phoneNight
            },
        )
    }
}
