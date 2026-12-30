package dev.kudde.android

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Looper
import android.view.ContextThemeWrapper
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.inPlaceActivity
import dev.kudde.android.testing.lightBarAppearance
import dev.kudde.android.testing.withNight
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.NightModeAdapter
import dev.kudde.android.ui.theme.NightModePlatform
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.awaitThemeSaves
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

    @Test
    fun theLaunchWindowResolvesALightBackgroundInDayMode() {
        assertLaunchWindowBackground(night = false, expected = Color.WHITE)
    }

    @Test
    fun theLaunchWindowResolvesADarkBackgroundInNightMode() {
        assertLaunchWindowBackground(night = true, expected = 0xff17191d.toInt())
    }

    private fun assertLaunchWindowBackground(night: Boolean, expected: Int) {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        val configuration = Configuration(app.resources.configuration)
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        val launch = ContextThemeWrapper(app.createConfigurationContext(configuration), info.themeResource)
        val background = launch.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground, android.R.attr.windowSplashScreenBackground))
        try {
            assertEquals(expected, background.getColor(0, Color.TRANSPARENT))
            assertEquals(expected, background.getColor(1, Color.TRANSPARENT))
        } finally {
            background.recycle()
        }
    }

    // Scenario "Light to dark in place", the bars.
    @Test
    fun lightToDarkThroughThePhoneWhileFollowing() {
        val setting = ThemeSetting(prefs)
        val controller = inPlaceActivity(night = false)
        val activity = controller.get()
        val platform = PlatformAnswering(phoneNight = false) { night -> controller.configurationChange(activity.withNight(night)) }
        NightModeAdapter(platform, setting).start()
        activity.followAppMode(setting)
        assertEquals(lightChrome, activity.lightBarAppearance())

        platform.changePhoneMode(true)
        idle()
        assertSame("the activity was recreated", activity, controller.get())
        assertEquals(darkChrome, activity.lightBarAppearance())

        platform.changePhoneMode(false)
        idle()
        assertEquals(lightChrome, activity.lightBarAppearance())
        controller.pause().stop().destroy()
    }

    @Test
    fun leavingAlwaysLightOnADarkPhoneRestoresThePhoneModeAndFollowsLaterChanges() {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
        val controller = inPlaceActivity(night = false)
        try {
            val activity = controller.get()
            val platform = PlatformAnswering(phoneNight = true) { night ->
                controller.configurationChange(activity.withNight(night))
            }
            NightModeAdapter(platform, setting).start()
            activity.followAppMode(setting)
            idle()
            assertEquals(Configuration.UI_MODE_NIGHT_NO, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(lightChrome, activity.lightBarAppearance())

            setting.setAppearance(Appearance.System)
            setting.awaitThemeSaves()
            assertEquals(Configuration.UI_MODE_NIGHT_YES, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(darkChrome, activity.lightBarAppearance())

            platform.changePhoneMode(false)
            idle()
            assertSame(activity, controller.get())
            assertEquals(Configuration.UI_MODE_NIGHT_NO, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(lightChrome, activity.lightBarAppearance())
            assertEquals(listOf(UiModeManager.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_AUTO), platform.modes)
            assertEquals(Appearance.System, setting.appearance.value)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    // Scenario "Dark to light in place", the bars: the choice goes through the adapter,
    // and Android answers with the configuration change the activity handles.
    @Test
    fun darkToLightThroughTheAppearanceChoice() {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()
        val controller = inPlaceActivity(night = false)
        val activity = controller.get()
        val platform = PlatformAnswering(phoneNight = false) { night -> controller.configurationChange(activity.withNight(night)) }
        NightModeAdapter(platform, setting).start()
        activity.followAppMode(setting)
        idle()
        assertEquals(darkChrome, activity.lightBarAppearance())

        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
        assertSame(activity, controller.get())
        assertEquals(listOf(UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO), platform.modes)
        assertEquals(lightChrome, activity.lightBarAppearance())

        // Back to following a light phone: light chrome stays, bars set again.
        setting.setAppearance(Appearance.System)
        setting.awaitThemeSaves()
        assertEquals(lightChrome, activity.lightBarAppearance())
        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()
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
        setting.awaitThemeSaves()
        assertEquals(darkChrome, activity.lightBarAppearance())
        // A destroyed activity is no longer told.
        controller.pause().stop().destroy()
        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
    }
}

/**
 * YES and NO fix the app's mode. Android clears the override for AUTO and CUSTOM,
 * and reports the effective mode through a configuration change.
 */
class PlatformAnswering(private var phoneNight: Boolean, private val deliver: (Boolean) -> Unit) : NightModePlatform {
    val modes = mutableListOf<Int>()
    private var overrideNight: Boolean? = null

    override fun setApplicationNightMode(mode: Int) {
        overrideNight = when (mode) {
            UiModeManager.MODE_NIGHT_YES -> true
            UiModeManager.MODE_NIGHT_NO -> false
            UiModeManager.MODE_NIGHT_AUTO, UiModeManager.MODE_NIGHT_CUSTOM -> null
            else -> throw IllegalArgumentException("Unknown application night mode: $mode")
        }
        modes += mode
        deliver(overrideNight ?: phoneNight)
    }

    fun changePhoneMode(night: Boolean) {
        if (night == phoneNight) return
        phoneNight = night
        if (overrideNight == null) deliver(night)
    }
}
