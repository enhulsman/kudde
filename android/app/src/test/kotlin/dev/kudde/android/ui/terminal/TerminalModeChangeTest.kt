package dev.kudde.android.ui.terminal

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import dev.kudde.android.ui.agent.AgentHost
import dev.kudde.android.ui.agent.AgentRouteRig
import org.robolectric.shadows.ShadowChoreographer
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.PlatformAnswering
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.inPlaceActivity
import dev.kudde.android.testing.lightBarAppearance
import dev.kudde.android.testing.withNight
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.NightModeAdapter
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.followAppMode
import dev.kudde.android.ui.theme.kuddeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// appearance spec, "Evening switch with a terminal open" and "In-place mode
// changes refresh system bars" (design D4), both directions: a live terminal
// scrolled up 40 rows keeps its session, its place, its screen state and its
// keyboard view through a mode change Android delivers in place; the showing
// theme is set on it within one second; nothing else reaches the fake core (no
// attach, detach, resize or input); and both bars follow the new chrome.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class TerminalModeChangeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences(ThemeSetting.FILE, Context.MODE_PRIVATE)
    private fun inputViews(view: View): List<TerminalInputView> = when (view) {
        is TerminalInputView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { inputViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun lightToDarkThroughThePhoneWhileFollowing() = changesMode(false, true)

    @Test
    fun darkToLightThroughTheAppearanceChoice() = changesMode(true, false)

    private fun changesMode(fromDark: Boolean, toDark: Boolean) {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(if (fromDark) Appearance.Dark else Appearance.System)
        val rig = AgentRouteRig()
        rig.install()
        try {
            rig.app.chatView.choose(false)
            rig.home.open(rig.key)
            ShadowChoreographer.setPaused(false)
            val controller = try { inPlaceActivity(night = false) } finally { PopupSafeClock.paused() }
            try {
                val activity = controller.get()
                val platform = PlatformAnswering(phoneNight = false) { night ->
                    controller.configurationChange(activity.withNight(night))
                }
                NightModeAdapter(platform, setting).start()
                activity.followAppMode(setting)
                activity.setContent {
                    KuddeTheme(ContrastSetting.open(app), setting) {
                        AgentHost(rig.app, rig.home, rig.key, rig.ports)
                    }
                }
                rig.await("terminal opens") { rig.ports.opens.size == 1 }
                rig.advance(TerminalMetrics.SETTLE_MS * 2)
                val opened = rig.ports.opens.single()
                val oldTheme = kuddeColors(if (fromDark) ThemeName.Graphite else ThemeName.Paper).terminalTheme()
                assertEquals(oldTheme, opened.initialTheme)
                opened.offset = 40
                opened.paint("scrollback 40")
                rig.frames()
                val keyboard = inputViews(activity.window.decorView).single()
                opened.view.calls.clear()
                opened.view.themes.clear()

                if (fromDark) setting.setAppearance(Appearance.Light)
                else controller.configurationChange(activity.withNight(toDark))
                rig.advance(1000)

                assertSame(activity, controller.get())
                assertSame("the terminal was reopened", opened, rig.ports.opens.single())
                assertSame(keyboard, inputViews(activity.window.decorView).single())
                val theme = kuddeColors(if (toDark) ThemeName.Graphite else ThemeName.Paper).terminalTheme()
                assertEquals(listOf(theme), opened.view.themes)
                assertEquals(listOf("theme"), opened.view.calls)
                assertEquals(40, opened.offset)
                assertEquals(!toDark to !toDark, activity.lightBarAppearance())
                if (fromDark) assertEquals(android.app.UiModeManager.MODE_NIGHT_NO, platform.modes.last())
            } finally {
                controller.pause().stop().destroy()
            }
        } finally {
            rig.close()
        }
    }
}
