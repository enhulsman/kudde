package dev.kudde.android.ui.keys

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.captureWithMenuWindow
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

// The Keys screen against the signed-off render keys-screen
// (design/checkpoints/keys-screen.png; design D6 and D8): the standard bar at
// the screen's full scroll height in graphite and paper, twice the font size
// on a 360 dp phone, and the render's frames of a drag, an open menu, the text
// key, Ctrl + letter and reset dialogs and a three-row bar. Reference phone
// 412 dp wide at density 2; the system bars are not drawn. All still: no
// looping animation runs in any frame.
// Goldens: src/test/snapshots/keys-*.png.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class KeysScreenScreenshotTest {
    // The render's sample text keys: clear (Enter on) is text:1, yes (Enter off) text:2.
    private val texts = KeyBar.standard.saveText(null, "clear", "/clear", true)!!
        .saveText(null, "yes", "yes, go ahead", false)!!.texts

    private fun bar(vararg rows: List<String>) = KeyBar.repair(rows.toList(), texts)

    private val custom = bar(
        listOf("esc", "text:1", "ctrl", "alt", "keyboard", "tab"),
        listOf("ctrl:c", "enter", "compose", "text:2", "arrows"),
    )
    private val threeRows = bar(*custom.rows.toTypedArray(), listOf("home", "end", "pgup", "pgdn", "del"))
    private val drag = bar(listOf("esc", "ctrl", "text:1", "alt", "keyboard", "tab"), custom.rows[1])

    /** The list scrolled to the keys to add, as the render's dialog frames are. */
    private fun atAddLists(bar: KeyBar) = LazyListState(firstVisibleItemIndex = keysEntries(bar).size)

    @Test fun graphite() = full("keys-screen-graphite", dark = true)

    @Test fun paper() = full("keys-screen-paper", dark = false)

    /** Render frame "360 dp · 2× font": three rows with text keys and the arrows key. */
    @Test
    fun narrowTwiceTheFont() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-xhdpi")
        capture("keys-screen-360-2x-graphite", dark = true, fontScale = 2f) { KeysScreen(threeRows, {}, {}) }
    }

    @Test fun threeRowsGraphite() = capture("keys-three-rows-graphite", dark = true) { KeysScreen(threeRows, {}, {}) }

    @Test
    fun textDialogGraphite() = capture("keys-text-dialog-graphite", dark = true) {
        KeysScreen(
            KeyBar.standard.let { b -> KeyBar.repair(b.rows, texts) }, {}, {},
            state = KeysScreenState(dialog = KeysDialog.Text(null, "clear", "/clear", enter = true)),
            listState = atAddLists(KeyBar.standard),
        )
    }

    @Test
    fun ctrlDialogGraphite() = capture("keys-ctrl-dialog-graphite", dark = true) {
        KeysScreen(KeyBar.standard, {}, {}, state = KeysScreenState(dialog = KeysDialog.Ctrl("r")), listState = atAddLists(KeyBar.standard))
    }

    /** The Add button while no letter is typed: the disabled dialog button (the merged rename and key bar look). */
    @Test
    fun ctrlDialogEmptyGraphite() = capture("keys-ctrl-dialog-empty-graphite", dark = true) {
        KeysScreen(KeyBar.standard, {}, {}, state = KeysScreenState(dialog = KeysDialog.Ctrl()), listState = atAddLists(KeyBar.standard))
    }

    @Test
    fun resetGraphite() = capture("keys-reset-graphite", dark = true) {
        KeysScreen(custom, {}, {}, state = KeysScreenState(dialog = KeysDialog.Reset), listState = atAddLists(custom))
    }

    /** Render frame "Text key menu": the menu of clear, in its own window. */
    @Test
    fun menuGraphite() {
        captureWithMenuWindow("src/test/snapshots/keys-menu-graphite.png") {
            KuddeTheme(dark = true) { KeysScreen(custom, {}, {}, state = KeysScreenState(menu = "text:1")) }
        }
    }

    /** Render frame "Key mid-drag": clear lifted by its handle and held between ctrl and alt's places. */
    @Test
    fun dragGraphite() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val state = KeysScreenState()
        try {
            activity.setContent { KuddeTheme(dark = true) { KeysScreen(drag, {}, {}, state = state) } }
            PopupSafeClock.paused()
            BoundedFrames.step(4)
            val handle = unmergedSemanticsNodes()
                .single { it.config.getOrNull(SemanticsProperties.TestTag) == "handle:text:1" }.boundsInWindow.center
            val density = activity.resources.displayMetrics.density
            val began = SystemClock.uptimeMillis()
            fun touch(action: Int, dy: Float) {
                val event = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, handle.x, handle.y + dy * density, 0)
                activity.window.decorView.dispatchTouchEvent(event)
                event.recycle()
                BoundedFrames.step(1)
            }
            touch(MotionEvent.ACTION_DOWN, 0f)
            for (dy in 4..20 step 4) touch(MotionEvent.ACTION_MOVE, dy.toFloat())
            BoundedFrames.step(30)
            assertEquals("the drag started", "text:1", state.dragging)
            captureScreenRoboImage("src/test/snapshots/keys-drag-graphite.png")
            touch(MotionEvent.ACTION_CANCEL, 20f)
        } finally {
            controller.pause().stop().destroy()
            BoundedFrames.settle(minFrames = 3)
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun full(name: String, dark: Boolean) {
        RuntimeEnvironment.setQualifiers("w412dp-h${FULL_HEIGHT_DP}dp-xhdpi")
        capture(name, dark) { KeysScreen(KeyBar.standard, {}, {}) }
    }

    private fun capture(name: String, dark: Boolean, fontScale: Float = 1f, content: @Composable () -> Unit) {
        captureRoboImage("src/test/snapshots/$name.png") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KuddeTheme(dark = dark) { content() }
            }
        }
    }

    private companion object {
        /** The whole screen with the standard bar and every key to add, top to bottom. */
        const val FULL_HEIGHT_DP = 2620
    }
}
