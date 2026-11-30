package dev.kudde.android.ui.terminal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Magnifier
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import dev.kudde.android.PlatformAnswering
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.inPlaceActivity
import dev.kudde.android.testing.lightBarAppearance
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.testing.withNight
import dev.kudde.android.ui.agent.AgentHost
import dev.kudde.android.ui.agent.AgentRouteRig
import dev.kudde.android.ui.agent.advanceExactly
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.NightModeAdapter
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.awaitThemeSaves
import dev.kudde.android.ui.theme.followAppMode
import dev.kudde.android.ui.theme.kuddeColors
import dev.kudde.android.ui.themepicker.layout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowChoreographer
import uniffi.kudde_mobile.TerminalTheme

// appearance spec, "Evening switch with a terminal open" and "In-place mode
// changes refresh system bars" (design D4), both directions: a live terminal
// scrolled up 40 rows keeps its session, its place, its screen state and its
// keyboard view through a mode change Android delivers in place; the terminal
// paints the new colours within one second; nothing else reaches the fake core (no
// attach, detach, resize or input); and both bars follow the new chrome.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

    @Test
    @Config(shadows = [SelectionMagnifierShadow::class])
    fun theSelectionKeepsItsTextAndRecoloursWhenTheNewFrameArrives() = changesMode(false, true, selecting = true)

    private fun changesMode(fromDark: Boolean, toDark: Boolean, selecting: Boolean = false) {
        val setting = ThemeSetting(prefs)
        setting.setAppearance(if (fromDark) Appearance.Dark else Appearance.System)
        setting.awaitThemeSaves()
        val rig = AgentRouteRig()
        rig.install()
        try {
            rig.ports.markScrollback = true
            rig.ports.paintOnThemeChange = !selecting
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
                val canvas = semanticsNodes().first { "Terminal" in it.descriptions() }.boundsInWindow
                assertTerminalPaint(activity, canvas, oldTheme)
                val selection = if (selecting) {
                    hold(activity, rig, canvas.center) {
                        unmergedSemanticsNodes().any { "Select text to copy" in it.texts() }
                    }
                    selectionText().also { text ->
                        val origin = text.boundsInWindow.topLeft
                        val letter = text.layout().getBoundingBox(2).center
                        hold(activity, rig, origin + letter) { selectionHandles() == 2 }
                        assertSelectionPaint(activity, canvas, oldTheme)
                    }
                } else null
                val keyboard = inputViews(activity.window.decorView).single()
                opened.view.calls.clear()
                opened.view.themes.clear()

                if (fromDark) {
                    setting.setAppearance(Appearance.Light)
                    setting.awaitThemeSaves()
                } else {
                    platform.changePhoneMode(toDark)
                }
                if (selecting) {
                    // Let the surrounding chrome recompose before the engine sends its recolour.
                    rig.frames()
                    assertEquals(1, opened.view.themes.size)
                    assertSelectionPaint(activity, canvas, oldTheme)
                    opened.paint("later terminal output")
                    rig.frames()
                } else {
                    rig.advanceExactly(1000)
                }

                assertSame(activity, controller.get())
                assertSame("the terminal was reopened", opened, rig.ports.opens.single())
                assertSame(keyboard, inputViews(activity.window.decorView).single())
                val theme = kuddeColors(if (toDark) ThemeName.Graphite else ThemeName.Paper).terminalTheme()
                if (selection != null) {
                    assertEquals(selection.id, selectionText().id)
                    assertSelectionPaint(activity, canvas, theme)
                    assertEquals("the selected word still has both handles", 2, selectionHandles())
                } else {
                    assertTerminalPaint(activity, canvas, theme)
                }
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

    private fun selectionText() = unmergedSemanticsNodes().single {
        it.texts().singleOrNull()?.trim() == "scrollback 40"
    }

    private fun selectionHandles() = unmergedSemanticsNodes().count { node ->
        node.config.any { it.key.name == "SelectionHandleInfo" }
    }

    private fun hold(activity: ComponentActivity, rig: AgentRouteRig, at: Offset, ready: () -> Boolean) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { activity.window.decorView.dispatchTouchEvent(event) } finally { event.recycle() }
            rig.frames(2)
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            rig.await("a long press selects terminal text", realWaitMs = ViewConfiguration.getLongPressTimeout() * 2L + 250, ready = ready)
        } finally {
            send(MotionEvent.ACTION_UP)
        }
    }

    private fun assertSelectionPaint(activity: ComponentActivity, bounds: Rect, theme: TerminalTheme) {
        assertEquals(argb(theme.fg), selectionText().layout().layoutInput.style.color.toArgb())
        withPaint(activity) {
            assertEquals(argb(theme.bg), getPixel(bounds.center.x.toInt(), bounds.center.y.toInt()))
        }
    }

    private fun assertTerminalPaint(activity: ComponentActivity, bounds: Rect, theme: TerminalTheme) {
        withPaint(activity) {
            val left = bounds.left.toInt()
            val top = bounds.top.toInt()
            val width = bounds.width.toInt()
            val height = (bounds.height / 3).toInt()
            val pixels = IntArray(width * height)
            getPixels(pixels, 0, width, left, top, width, height)
            assertEquals(argb(theme.bg), getPixel(bounds.center.x.toInt(), bounds.center.y.toInt()))
            assertTrue("terminal foreground reaches the canvas", argb(theme.fg) in pixels)
            assertTrue("the displayed frame is 40 rows back", 0xff456728.toInt() in pixels)
        }
    }

    private fun argb(rgb: UInt) = 0xff000000.toInt() or rgb.toInt()

    private fun withPaint(activity: ComponentActivity, check: Bitmap.() -> Unit) {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            bitmap.check()
        } finally {
            bitmap.recycle()
        }
    }
}

/** The platform magnifier needs a Surface Robolectric doesn't supply. Selection handles still draw. */
@Implements(Magnifier::class)
@Suppress("UNUSED_PARAMETER")
class SelectionMagnifierShadow {
    @Implementation
    protected fun show(x: Float, y: Float) = Unit

    @Implementation
    protected fun show(x: Float, y: Float, windowX: Float, windowY: Float) = Unit

    @Implementation
    protected fun dismiss() = Unit
}
