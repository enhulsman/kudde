package dev.kudde.android.ui.terminal

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.ViewTreeObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.kudde.android.R
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme
import kotlin.math.abs
import uniffi.kudde_mobile.ArrowDirection

private val ARROW_STEP = 24.dp
private const val REPEAT_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 100L

/** Distance stepping and hold timing for a single pointer, in pixels and uptime milliseconds. */
internal class ArrowsMotion(
    origin: Offset,
    private val distance: Float,
    private val slop: Float,
    private val step: (ArrowDirection) -> Unit,
    private val repeat: (ArrowDirection) -> Unit,
    private val startRepeat: () -> Unit,
    private val cancelRepeat: () -> Unit,
) {
    private var anchor = origin
    private var stillAt = origin
    private var last: ArrowDirection? = null
    private var repeating = false
    private var active = true
    var nextRepeatAt: Long? = null
        private set

    /** Returns true when the hold timer needs to be restarted. */
    fun move(to: Offset, now: Long): Boolean {
        if (!active) return false
        val beyondSlop = (to - stillAt).getDistance() > slop
        if (repeating) {
            if (!beyondSlop) return false
            repeating = false
            cancelRepeat()
            anchor = to
        }
        var stepped = false
        while (active) {
            val delta = to - anchor
            val horizontal = abs(delta.x) >= abs(delta.y)
            val travel = if (horizontal) abs(delta.x) else abs(delta.y)
            if (travel < distance) break
            val direction = if (horizontal) {
                if (delta.x > 0) ArrowDirection.RIGHT else ArrowDirection.LEFT
            } else {
                if (delta.y > 0) ArrowDirection.DOWN else ArrowDirection.UP
            }
            // Consume the same fraction of both axes. The smaller axis of a
            // diagonal step does not become an extra step on its own.
            anchor += delta * (distance / travel)
            last = direction
            stepped = true
            step(direction)
        }
        if (!active || last == null || (!beyondSlop && !stepped)) return false
        stillAt = to
        nextRepeatAt = now + REPEAT_DELAY_MS
        return true
    }

    fun tick(now: Long) {
        val direction = last ?: return
        val deadline = nextRepeatAt ?: return
        if (!active || now < deadline) return
        if (!repeating) {
            repeating = true
            startRepeat()
        }
        nextRepeatAt = now + REPEAT_INTERVAL_MS
        repeat(direction)
    }

    fun stop() {
        active = false
        if (nextRepeatAt != null) cancelRepeat()
        nextRepeatAt = null
    }
}

private class ArrowCancellation {
    var stop: (() -> Unit)? = null
}

@Composable
internal fun RowScope.ArrowsKey(session: TerminalSession) {
    val c = KuddeTheme.colors
    val view = LocalView.current
    val cancellation = remember(session) { ArrowCancellation() }
    val ready = session.arrowsReady
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { cancellation.stop?.invoke() }
    DisposableEffect(view, cancellation) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (!focused) cancellation.stop?.invoke()
        }
        observer.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
            cancellation.stop?.invoke()
        }
    }

    val name = stringResource(R.string.key_arrows)
    val actions = listOf(
        stringResource(R.string.key_up) to ArrowDirection.UP,
        stringResource(R.string.key_down) to ArrowDirection.DOWN,
        stringResource(R.string.key_left) to ArrowDirection.LEFT,
        stringResource(R.string.key_right) to ArrowDirection.RIGHT,
    ).map { (label, direction) ->
        CustomAccessibilityAction(label) {
            val drag = session.beginArrows() ?: return@CustomAccessibilityAction false
            try {
                session.arrow(drag, direction, repeat = false).also { sent ->
                    if (sent) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            } finally {
                session.endArrows(drag)
            }
        }
    }
    Box(
        Modifier.weight(1f)
            .height(40.dp)
            .clip(RoundedCornerShape(KuddeRadius.key))
            .background(c.raised)
            .semantics {
                contentDescription = name
                role = Role.Button
                customActions = actions
            }
            .pointerInput(session, ready) {
                if (!ready) return@pointerInput
                val distance = ARROW_STEP.toPx()
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val drag = session.beginArrows() ?: return@awaitEachGesture
                    down.consume()
                    val motion = ArrowsMotion(
                        down.position, distance, slop,
                        step = { direction ->
                            if (session.arrow(drag, direction, repeat = false)) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            } else {
                                cancellation.stop?.invoke()
                            }
                        },
                        repeat = { direction ->
                            if (!session.arrow(drag, direction, repeat = true)) cancellation.stop?.invoke()
                        },
                        startRepeat = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) },
                        cancelRepeat = { session.cancelArrowRepeat(drag) },
                    )
                    val timer = object : Runnable {
                        override fun run() {
                            motion.tick(SystemClock.uptimeMillis())
                            motion.nextRepeatAt?.let { view.postDelayed(this, delayUntil(it)) }
                        }
                    }
                    val stop = {
                        view.removeCallbacks(timer)
                        motion.stop()
                        session.endArrows(drag)
                        cancellation.stop = null
                    }
                    cancellation.stop = stop
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || !change.pressed) break
                            if (motion.move(change.position, SystemClock.uptimeMillis())) {
                                view.removeCallbacks(timer)
                                motion.nextRepeatAt?.let { view.postDelayed(timer, delayUntil(it)) }
                            }
                            change.consume()
                        }
                    } finally {
                        if (cancellation.stop === stop) stop()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        LineIconImage(LineIcon.Arrows, c.fg, 18.dp)
    }
}

private fun delayUntil(at: Long): Long = (at - SystemClock.uptimeMillis()).coerceAtLeast(0)
