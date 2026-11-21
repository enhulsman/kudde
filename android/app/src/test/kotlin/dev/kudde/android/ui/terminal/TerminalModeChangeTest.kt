package dev.kudde.android.ui.terminal

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import dev.kudde.android.PlatformAnswering
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.inPlaceActivity
import dev.kudde.android.testing.lightBarAppearance
import dev.kudde.android.testing.withNight
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.connected
import dev.kudde.android.ui.agents.row
import dev.kudde.android.ui.agents.snapshot
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.NightModeAdapter
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.followAppMode
import dev.kudde.android.ui.theme.kuddeColors
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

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
    private val key = AgentKey("workstation", "t1")
    private val hub = snapshot(listOf(connected("workstation")), listOf(row("t1", AgentAttention.WORKING)))
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})

    private class Shown {
        val sessions = mutableListOf<TerminalSession>()
        val screens = mutableListOf<TerminalScreenState>()
    }

    private fun inputViews(view: View): List<TerminalInputView> = when (view) {
        is TerminalInputView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { inputViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** A screen of 44 rows, scrolled up 40 rows from the bottom of 200 rows, drawn in [theme]'s defaults. */
    private fun scrolledFrame(theme: ThemeName): ByteArray {
        val t = kuddeColors(theme).terminalTheme()
        return frameOf(
            cols = 40, rows = 44, content = mapOf(0 to cellsOf("scrolled up")), live = false,
            fg = t.fg.toInt(), bg = t.bg.toInt(), total = 200, offset = 200 - 44 - 40,
        )
    }

    private fun idleOneSecond() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))

    private fun showTerminal(setting: ThemeSetting, night: Boolean, adapter: ((Boolean) -> Unit) -> Unit = {}): Triple<
        org.robolectric.android.controller.ActivityController<androidx.activity.ComponentActivity>, Shown, FakeTerminalView> {
        val controller = inPlaceActivity(night)
        val activity = controller.get()
        adapter { n -> controller.configurationChange(activity.withNight(n)) }
        activity.followAppMode(setting)
        val shown = Shown()
        val view = FakeTerminalView()
        val contrast = ContrastSetting.open(app)
        activity.setContent {
            KuddeTheme(contrast, setting) {
                val session = rememberTerminalSession(key, generation = 0, executor = { it.run() })
                if (shown.sessions.lastOrNull() !== session) {
                    shown.sessions += session
                    session.attach(view)
                }
                val screen = androidx.compose.runtime.remember { TerminalScreenState() }
                if (shown.screens.lastOrNull() !== screen) shown.screens += screen
                val input = TerminalKeyboard(key, NoKeys)
                TerminalScreen(terminalUi(hub, key, activity.resources), session, screen, actions, input, composeFocus = false)
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        return Triple(controller, shown, view)
    }

    private fun goLive(session: TerminalSession, theme: ThemeName) {
        session.listener.onState(TermState(TermPhase.Watching, 40u, 44u))
        session.listener.onFrame(scrolledFrame(theme))
        shadowOf(Looper.getMainLooper()).idle()
    }

    // Scenario "Light to dark in place".
    @Test
    fun lightToDarkThroughThePhoneWhileFollowing() {
        val setting = ThemeSetting(prefs)
        val (controller, shown, view) = showTerminal(setting, night = false)
        val activity = controller.get()
        val session = shown.sessions.single()
        goLive(session, ThemeName.Paper)
        val offset = session.grid.offset
        val keyboard = inputViews(activity.window.decorView).single()
        view.calls.clear()
        view.themes.clear()

        controller.configurationChange(activity.withNight(true))
        idleOneSecond()

        assertSame("the activity was recreated", activity, controller.get())
        assertEquals("one session, never reopened", listOf(session), shown.sessions)
        assertEquals(1, shown.screens.size)
        assertSame(keyboard, inputViews(activity.window.decorView).single())
        assertEquals(listOf(kuddeColors(ThemeName.Graphite).terminalTheme()), view.themes)
        // Only the theme reached the core: no attach, detach, resize, scroll or input.
        assertEquals(listOf("theme"), view.calls)
        assertEquals(offset, session.grid.offset)
        assertFalse(session.grid.live)
        // The engine's next full frame comes in graphite, at the same place.
        session.listener.onFrame(scrolledFrame(ThemeName.Graphite))
        assertEquals(kuddeColors(ThemeName.Graphite).terminalTheme().bg.toInt(), session.grid.defaultBg)
        assertEquals(offset, session.grid.offset)
        assertEquals(false to false, activity.lightBarAppearance())
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    // Scenario "Dark to light in place": always dark on a light phone, then always light.
    @Test
    fun darkToLightThroughTheAppearanceChoice() {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(Appearance.Dark)
        var platform: PlatformAnswering? = null
        val (controller, shown, view) = showTerminal(setting, night = false) { deliver ->
            platform = PlatformAnswering(phoneNight = false, deliver).also { NightModeAdapter(it, setting).start() }
        }
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val session = shown.sessions.single()
        goLive(session, ThemeName.Graphite)
        val offset = session.grid.offset
        val keyboard = inputViews(activity.window.decorView).single()
        view.calls.clear()
        view.themes.clear()

        setting.setAppearance(Appearance.Light)
        idleOneSecond()

        assertSame(activity, controller.get())
        assertEquals(android.app.UiModeManager.MODE_NIGHT_NO, platform!!.modes.last())
        assertEquals(listOf(session), shown.sessions)
        assertEquals(1, shown.screens.size)
        assertSame(keyboard, inputViews(activity.window.decorView).single())
        assertEquals(listOf(kuddeColors(ThemeName.Paper).terminalTheme()), view.themes)
        assertEquals(listOf("theme"), view.calls)
        assertEquals(offset, session.grid.offset)
        assertEquals(true to true, activity.lightBarAppearance())
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private object NoKeys : KeyboardSink {
        override fun type(text: String) = Unit
        override fun backspace() = Unit
    }
}
