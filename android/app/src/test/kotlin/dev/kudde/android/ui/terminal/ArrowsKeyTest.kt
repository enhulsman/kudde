package dev.kudde.android.ui.terminal

import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.connected
import dev.kudde.android.ui.agents.row
import dev.kudde.android.ui.agents.snapshot
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.theme.KuddeTheme
import java.time.Duration
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import uniffi.kudde_mobile.ArrowDirection
import uniffi.kudde_mobile.ArrowDirection.*

class ArrowsKeyTest {
    private class Drag {
        val steps = mutableListOf<ArrowDirection>()
        val repeats = mutableListOf<ArrowDirection>()
        var starts = 0
        var cancellations = 0
        var now = 0L
        val motion = ArrowsMotion(
            Offset.Zero, 24f, 8f,
            step = { steps += it },
            repeat = { repeats += it },
            startRepeat = { starts++ },
            cancelRepeat = { cancellations++ },
        )

        fun move(x: Int, y: Int) = motion.move(Offset(x.toFloat(), y.toFloat()), now)
        fun until(ms: Long) {
            require(ms >= now)
            while ((motion.nextRepeatAt ?: Long.MAX_VALUE) <= ms) {
                now = motion.nextRepeatAt!!
                motion.tick(now)
            }
            now = ms
        }
    }

    @Test
    fun gesturesStepByDominantAxisAndReverseImmediately() {
        assertEquals(listOf(DOWN, DOWN), Drag().apply { move(0, 50); motion.stop() }.steps)
        assertEquals(listOf(DOWN, UP), Drag().apply { move(0, 30); move(0, 0) }.steps)
        assertEquals(listOf(RIGHT), Drag().apply { move(30, 10) }.steps)
        assertEquals(listOf(RIGHT), Drag().apply { move(30, 30) }.steps)
        assertTrue(Drag().apply { motion.stop() }.steps.isEmpty())
        val resting = Drag().apply { move(10, 0); until(1000) }
        assertTrue(resting.steps.isEmpty())
        assertTrue(resting.repeats.isEmpty())
    }

    @Test
    fun holdingStartsAt400MsThenRepeatsEvery100WithOneFeedback() {
        val drag = Drag()
        drag.move(0, 30)
        drag.until(200)
        drag.move(2, 32)
        drag.until(399)
        assertTrue(drag.repeats.isEmpty())
        drag.until(400)
        assertEquals(listOf(DOWN), drag.repeats)
        drag.until(499)
        assertEquals(1, drag.repeats.size)
        drag.until(600)
        assertEquals(listOf(DOWN, DOWN, DOWN), drag.repeats)
        assertEquals(1, drag.starts)
        assertEquals(listOf(DOWN), drag.steps)
        drag.motion.stop()
        drag.until(1000)
        assertEquals(3, drag.repeats.size)
        assertEquals(1, drag.cancellations)
    }

    @Test
    fun liftBeforeDelayAndCancellationStopAnyFurtherRepeat() {
        val short = Drag().apply { move(0, 30); until(300); motion.stop(); until(1000) }
        assertTrue(short.repeats.isEmpty())
        val cancelled = Drag().apply { move(0, 30); until(400); motion.stop(); move(50, 0); until(1000) }
        assertEquals(listOf(DOWN), cancelled.steps)
        assertEquals(listOf(DOWN), cancelled.repeats)
    }

    @Test
    fun leavingSlopCancelsRepeatAndReanchorsSteps() {
        val drag = Drag()
        drag.move(0, 30)
        drag.until(400)
        drag.move(0, 20)
        assertEquals(1, drag.cancellations)
        drag.until(500)
        assertEquals(listOf(DOWN), drag.repeats)
        drag.move(0, -4)
        assertEquals(listOf(DOWN, UP), drag.steps)
        drag.until(899)
        assertEquals(listOf(DOWN), drag.repeats)
        drag.until(900)
        assertEquals(listOf(DOWN, UP), drag.repeats)
        assertEquals(2, drag.starts)
    }
}


@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ArrowsTouchTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val clock = shadowOf(Looper.getMainLooper())
    private val density get() = activity.resources.displayMetrics.density
    private val view = FakeTerminalView()
    private val agent = AgentKey("workstation", "t1")
    private val session = TerminalSession(agent) { it.run() }
    private var began = 0L
    private var x = 0f
    private var y = 0f

    private fun open() {
        session.attach(view)
        session.listener.onState(TermState(TermPhase.Typing, 53u, 32u))
        val hub = snapshot(listOf(connected("workstation")), listOf(row("t1", AgentAttention.WORKING)))
        val bar = KeyBar.repair(listOf(listOf("keyboard", "arrows", "up", "down", "left", "right")), emptyList())
        val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
        activity.setContent {
            KuddeTheme(dark = true) {
                TerminalScreen(terminalUi(hub, agent, activity.resources), session,
                    TerminalScreenState().apply { typing = true }, actions, TerminalInputHandle.None, keyBar = bar)
            }
        }
        clock.idle()
        val center = nodeSaying("Arrows")!!.boundsInWindow.center
        x = center.x
        y = center.y
    }

    private fun send(action: Int, dx: Float = 0f, dy: Float = 0f) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) began = now
        val event = MotionEvent.obtain(began, now, action, x + dx * density, y + dy * density, 0)
        activity.window.decorView.dispatchTouchEvent(event)
        event.recycle()
        clock.idle()
    }

    @After
    fun finish() {
        session.close()
        controller.pause().stop().destroy()
        clock.idle()
    }

    @Test
    fun realTouchStepsAndCancelEndsTheHold() {
        open()
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_MOVE, dy = 50f)
        assertEquals(listOf(DOWN, DOWN), view.arrowSteps)
        val composeView = composeRoots(activity.window.decorView).single() as View
        val haptics = shadowOf(composeView)
        assertEquals(HapticFeedbackConstants.KEYBOARD_TAP, haptics.lastHapticFeedbackPerformed())
        clock.idleFor(Duration.ofMillis(410))
        assertEquals(listOf(DOWN), view.arrowRepeats)
        assertEquals(HapticFeedbackConstants.LONG_PRESS, haptics.lastHapticFeedbackPerformed())
        composeView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        clock.idleFor(Duration.ofMillis(100))
        assertEquals(listOf(DOWN, DOWN), view.arrowRepeats)
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, haptics.lastHapticFeedbackPerformed())
        send(MotionEvent.ACTION_CANCEL, dy = 50f)
        clock.idleFor(Duration.ofSeconds(1))
        assertEquals(listOf(DOWN, DOWN), view.arrowRepeats)
    }

    @Test
    fun lifecyclePauseAndDetachEndTheHold() {
        open()
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_MOVE, dx = 30f)
        clock.idleFor(Duration.ofMillis(410))
        assertEquals(listOf(RIGHT), view.arrowRepeats)
        controller.pause()
        clock.idleFor(Duration.ofSeconds(1))
        assertEquals(listOf(RIGHT), view.arrowRepeats)
        controller.resume()
        send(MotionEvent.ACTION_CANCEL)
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_MOVE, dx = 30f)
        clock.idleFor(Duration.ofMillis(410))
        assertEquals(listOf(RIGHT, RIGHT), view.arrowRepeats)
        session.listener.onState(TermState(TermPhase.Attaching, 53u, 32u))
        clock.idleFor(Duration.ofSeconds(1))
        assertEquals(listOf(RIGHT, RIGHT), view.arrowRepeats)
    }

    @Test
    fun eachSpokenActionSendsOneArrowWithoutRepeating() {
        open()
        val actions = nodeSaying("Arrows")!!.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Up", "Down", "Left", "Right"), actions.map { it.label })
        actions.forEach { assertTrue(it.action()) }
        clock.idleFor(Duration.ofSeconds(1))
        assertEquals(listOf(UP, DOWN, LEFT, RIGHT), view.arrowSteps)
        assertTrue(view.arrowRepeats.isEmpty())
        for (name in listOf("Up", "Down", "Left", "Right")) assertNotNull(nodeSaying(name))
    }
}
