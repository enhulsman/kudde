package dev.kudde.android.ui.terminal

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.descriptions
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// Issue 97: the title fades out and back in only when the bar moves to another
// terminal. A terminal whose own title changes (an agent's spinner frame, a
// rename) swaps the name in place at full strength; before the fix every such
// change restarted the fade, so a spinner kept the title blank most of the time.
// Frames are stepped by hand with animations on: the old name stays on screen
// for the whole fade, the new one shows the frame after a same-terminal change.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class TitleBarFadeTest {
    private val res = RuntimeEnvironment.getApplication()
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val controller = run {
        PopupSafeClock.paused()
        Settings.Global.putFloat(res.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    private val build = AgentKey("workstation", "t1")
    private val docs = AgentKey("workstation", "t2")
    private fun header(name: String) = TerminalHeader(name, ProgramIcon.Codex, "website · workstation")

    private var subject by mutableStateOf(build)
    private var shown by mutableStateOf(header("⠋ build"))

    @After
    fun close() {
        controller.pause().stop().destroy()
        BoundedFrames.drain()
    }

    private fun showBar() {
        controller.get().setContent {
            KuddeTheme(dark = true) { TitleBar(shown, actions, subject = subject) }
        }
        BoundedFrames.settle(minFrames = 2)
    }

    // The title is one reader node, "name, line two" (design D9).
    private fun showing(name: String) = semanticsNodes().any { n -> n.descriptions().any { it.startsWith("$name, ") } }

    @Test
    fun aNewTitleOfTheSameTerminalShowsAtOnceWithoutAFade() {
        showBar()
        assertTrue(showing("⠋ build"))
        // A spinner's frames, one after another, faster than the fade takes.
        for (frame in listOf("⠙ build", "⠹ build", "⠸ build")) {
            shown = header(frame)
            BoundedFrames.step(2)
            assertTrue("$frame shows the frame after it arrives", showing(frame))
        }
    }

    @Test
    fun anotherTerminalStillFadesTheOldTitleOut() {
        showBar()
        subject = docs
        shown = header("docs nav")
        BoundedFrames.step(2)
        // Mid-fade: the old title is still the one fading out.
        assertTrue(showing("⠋ build"))
        assertFalse(showing("docs nav"))
        BoundedFrames.settle(minFrames = AgentMotionFrames)
        assertTrue(showing("docs nav"))
        assertFalse(showing("⠋ build"))
    }

    private companion object {
        // Enough frames to cover the 110 ms fade.
        const val AgentMotionFrames = 12
    }
}
