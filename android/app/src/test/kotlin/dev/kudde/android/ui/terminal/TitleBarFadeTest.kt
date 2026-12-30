package dev.kudde.android.ui.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.descriptions
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.chat.ChatImageSource
import dev.kudde.android.ui.chat.ChatScreen
import dev.kudde.android.ui.chat.ChatState
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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

    private var inChat by mutableStateOf(false)

    private fun showBarIn(chat: Boolean) {
        inChat = chat
        val images = object : ChatImageSource {
            override fun cached(key: String): ImageBitmap? = null
            override suspend fun load(key: String): ImageBitmap? = null
        }
        controller.get().setContent {
            KuddeTheme(dark = true) {
                if (inChat) {
                    ChatScreen(shown, actions, null, ChatState(), images, { 0L },
                        onTerminal = {}, onPick = {}, onSend = {}, animate = false, focusOther = false, subject = subject)
                } else {
                    TitleBar(shown, actions, subject = subject)
                }
            }
        }
        BoundedFrames.settle(minFrames = 2)
    }

    // The title is one reader node, "name, line two" (design D9).
    private fun showing(name: String) = semanticsNodes().any { n -> n.descriptions().any { it.startsWith("$name, ") } }

    private fun opacity(): Float = semanticsNodes().firstNotNullOf { it.config.getOrNull(TitleOpacity) }

    private fun step(to: AgentKey, name: String) {
        subject = to
        shown = header(name)
    }

    @Test
    fun aNewTitleOfTheSameTerminalShowsAtOnceWithoutAFade() {
        for (chat in listOf(false, true)) {
            showBarIn(chat)
            shown = header("⠋ build")
            BoundedFrames.settle(minFrames = 2)
            // A spinner's frames, one after another, faster than the fade takes.
            for (frame in listOf("⠙ build", "⠹ build", "⠸ build")) {
                shown = header(frame)
                repeat(2) {
                    BoundedFrames.step(1)
                    assertEquals("chat $chat, $frame: full strength every frame", 1f, opacity())
                }
                assertTrue("chat $chat: $frame shows the frame after it arrives", showing(frame))
            }
        }
    }

    @Test
    fun anotherTerminalFadesTheOldTitleOutThenShowsTheNewAtFullStrength() {
        for (chat in listOf(false, true)) {
            showBarIn(chat)
            step(docs, "docs nav")
            BoundedFrames.step(3)
            // Mid-fade: the old title is the one fading out, partly.
            assertTrue("chat $chat", showing("⠋ build"))
            assertFalse("chat $chat", showing("docs nav"))
            assertTrue("chat $chat: ${opacity()}", opacity() > 0f && opacity() < 1f)
            // Once fading, the old title never returns to full strength.
            repeat(FADE_FRAMES) {
                BoundedFrames.step(1)
                assertFalse("chat $chat: the old title back at full strength", showing("⠋ build") && opacity() == 1f)
            }
            assertTrue("chat $chat", showing("docs nav"))
            assertEquals("chat $chat", 1f, opacity())
            step(build, "⠋ build")
            BoundedFrames.settle(minFrames = FADE_FRAMES)
        }
    }

    @Test
    fun aStepBackMidFadeReturnsToFullStrengthAtOnce() {
        showBarIn(false)
        step(docs, "docs nav")
        BoundedFrames.step(3)
        assertTrue(opacity() < 1f)
        step(build, "⠋ build")
        BoundedFrames.step(2)
        assertEquals(1f, opacity())
        assertTrue(showing("⠋ build"))
    }

    @Test
    fun aSecondStepMidFadeEndsWithinOneFade() {
        // Review 125: a step on to a third terminal mid-fade restarted a whole
        // fade from where it was, so the first title stayed dim for longer.
        showBarIn(false)
        step(docs, "docs nav")
        BoundedFrames.step(3)
        val third = AgentKey("workstation", "t3")
        step(third, "api tests")
        // Within one fade of the first step (7 frames) plus a frame to start and one to
        // compose the new title unseen.
        repeat(8) { frame ->
            BoundedFrames.step(1)
            assertFalse("frame ${frame + 1}: the old title at full strength", showing("⠋ build") && opacity() == 1f)
        }
        assertTrue(showing("api tests"))
        assertEquals(1f, opacity())
    }

    @Test
    fun severalEarlyStepsEndTheFadeByTheFirstStepsDeadline() {
        // Round 3: each step restarted a tween of fade-ms times the current opacity, which does
        // not recover the time an eased tween has left, so early steps kept prolonging the fade.
        showBarIn(false)
        step(docs, "docs nav")
        BoundedFrames.step(2)
        step(AgentKey("workstation", "t3"), "api tests")
        BoundedFrames.step(2)
        step(AgentKey("workstation", "t4"), "logs")
        // The fade runs on the first step's clock: 7 frames plus the start and
        // compose frames; 4 frames are spent already.
        repeat(FIRST_STEP_DEADLINE_FRAMES - 4) { frame ->
            BoundedFrames.step(1)
            assertFalse("frame ${frame + 5}: the old title at full strength",
                showing("⠋ build") && opacity() == 1f)
        }
        assertTrue("the last subject's title shows by the first step's deadline", showing("logs"))
        assertEquals(1f, opacity())
        assertFalse(showing("docs nav"))
        assertFalse(showing("api tests"))
    }

    @Test
    fun aStepOnAtAnyFrameOfTheFadeEndsOnTheLastTerminalAtFullStrength() {
        // A step on while the faded-out bar composes the next title unseen must not
        // leave the bar at full strength on a terminal it is no longer showing.
        for (at in 1..FIRST_STEP_DEADLINE_FRAMES + 1) {
            subject = build
            shown = header("⠋ build")
            showBarIn(false)
            step(docs, "docs nav")
            BoundedFrames.step(at)
            step(AgentKey("workstation", "t3"), "api tests")
            BoundedFrames.settle(minFrames = 2 * FADE_FRAMES)
            assertTrue("step on at frame $at", showing("api tests"))
            assertEquals("step on at frame $at", 1f, opacity())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theFadeIsDrawnNotOnlyReported() {
        // Review 143 (medium 7): the other tests read the opacity the bar reports, which
        // stays right if the layer that applies it is lost. This one reads the pixels.
        showBarIn(false)
        val rest = titleInk("⠋ build")
        assertTrue("the title draws at rest: $rest", rest > 0)
        step(docs, "docs nav")
        BoundedFrames.step(4)
        val o = opacity()
        assertTrue("mid-fade: $o", o > 0.05f && o < 0.95f)
        val mid = titleInk("⠋ build")
        assertTrue("drawn ink $mid against $rest at rest, opacity $o", mid < rest * (o + 0.15f))
        BoundedFrames.settle(minFrames = FADE_FRAMES)
    }

    /** How far the title's pixels are from the bar behind it, summed: its drawn ink. */
    private fun titleInk(name: String): Long {
        val node = semanticsNodes().first { n -> n.descriptions().any { it.startsWith("$name, ") } }
        val view = controller.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val b = node.boundsInWindow
        // The program mark's end padding, just left of the title: the bar's own colour.
        val bg = bitmap.getPixel(b.left.toInt() - 4, b.center.y.toInt())
        var ink = 0L
        for (y in b.top.toInt() until b.bottom.toInt()) {
            for (x in b.left.toInt() until b.right.toInt()) {
                val p = bitmap.getPixel(x, y)
                ink += Math.abs(((p shr 16) and 255) - ((bg shr 16) and 255)) +
                    Math.abs(((p shr 8) and 255) - ((bg shr 8) and 255)) +
                    Math.abs((p and 255) - (bg and 255))
            }
        }
        return ink
    }

    private companion object {
        // 7 frames of 16 ms cover the 110 ms fade, plus a frame to start, one for the tween's
        // first tick and one to compose the new title unseen (measured: the title shows on the 10th).
        const val FIRST_STEP_DEADLINE_FRAMES = 10
        // Enough frames to cover the 110 ms fade.
        const val FADE_FRAMES = 12
    }
}
