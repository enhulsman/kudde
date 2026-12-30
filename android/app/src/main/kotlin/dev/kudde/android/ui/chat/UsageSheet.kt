package dev.kudde.android.ui.chat

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.kudde.android.ui.theme.KuddeScrim
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatWindow
import uniffi.kudde_mobile.UsageNote

// The usage sheet a tap on the ring opens (usage-gauge design D4, render
// usage-sheet, components.usageSheet): over the chat like the tool sheet,
// with a scrim, 28 dp top corners and the sheet colour; one stop at its
// content height, at most the screen below the safe top, scrolling inside.
// Back, a tap above it or a swipe down close it. It draws from the chat's
// poll, so a new reading updates it in place. The chat behind is hidden from
// a screen reader while it is open, and the focus moves to its title.

/** The phone's clock for ages and resets: Unix seconds, zone, 12/24 hours and locale. */
data class UsageClock(val now: Long, val zone: ZoneId, val is24h: Boolean, val locale: Locale)

/** The test tag of a share's bar: bars are drawn only, never read. */
const val USAGE_BAR = "usage-bar"

/** The test tag of the drag handle's touch target. */
const val USAGE_HANDLE = "usage-handle"

const val USAGE = "Usage"
const val USAGE_CONTEXT = "Context"
const val USAGE_PLAN_LIMITS = "Plan limits"
const val USAGE_NO_SENSOR_WINDOW = "The window size comes with the usage sensor."
const val USAGE_NO_SESSION_WINDOW =
    "No window size for this session yet. It comes when Claude Code draws its status line, unless this project sets its own."

/** The agent as the sheet names it: "Codex", "Claude Code". */
fun usageAgentName(agent: String): String = when (agent) {
    "codex" -> "Codex"
    "claude" -> "Claude Code"
    else -> agent
}

/** A window's name in the sheet: "Week", or "Week · Turbo" for a named Codex limit. */
fun usageWindowName(minutes: UInt?, limitName: String?): String =
    windowName(minutes) + (limitName?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")

/** The phone's clock, read again at each minute while the sheet shows. */
@Composable
fun rememberUsageClock(): UsageClock {
    val context = LocalContext.current
    fun read() = UsageClock(System.currentTimeMillis() / 1000, ZoneId.systemDefault(), DateFormat.is24HourFormat(context), Locale.getDefault())
    var clock by remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            clock = read()
        }
    }
    return clock
}

@Composable
internal fun UsageSheet(poll: ChatPoll, machine: String?, clock: UsageClock, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    BackHandler { close() }
    val c = KuddeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val top = WindowInsets.safeDrawing.getTop(density)
        // How far the sheet is pulled down, and its height at rest.
        var pulled by remember { mutableFloatStateOf(0f) }
        var height by remember { mutableFloatStateOf(0f) }
        val scope = rememberCoroutineScope()
        fun settle(velocity: Float) {
            val to = sheetSettle(height - pulled, velocity, listOf(height))
            scope.launch {
                animate(pulled, if (to < 0) height else 0f) { v, _ -> pulled = v }
                if (to < 0) close()
            }
        }
        val drag = rememberDraggableState { d -> pulled = (pulled + d).coerceIn(0f, height) }
        // The content scrolls first; a pull down from its top moves the sheet.
        val nested = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y >= 0 || pulled <= 0f) return Offset.Zero
                    val used = minOf(-available.y, pulled)
                    pulled -= used
                    return Offset(0f, -used)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
                    pulled = (pulled + available.y).coerceAtMost(height)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (pulled <= 0f) return Velocity.Zero
                    settle(available.y)
                    return available
                }
            }
        }
        Box(Modifier.fillMaxSize().background(KuddeScrim).pointerInput(Unit) { detectTapGestures { close() } })
        val title = remember { FocusRequester() }
        LaunchedEffect(Unit) { title.requestFocus() }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = with(density) { (constraints.maxHeight - top).toDp() })
                .onSizeChanged { height = it.height.toFloat() }
                .offset { IntOffset(0, pulled.roundToInt()) }
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(sheetColor())
                // Taps on the sheet stay on it: only a tap above closes.
                .pointerInput(Unit) { detectTapGestures {} }
                .nestedScroll(nested)
                .semantics { paneTitle = USAGE },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.input))
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp),
                ) {
                    BasicText(USAGE, Modifier.focusRequester(title).focusable(), style = KuddeType.sheetTitle.copy(color = c.fg))
                    if (machine != null) Line("${usageAgentName(poll.agent)} on $machine", c.muted)
                    ContextSection(poll)
                    LimitsSection(poll, clock)
                }
            }
            // The handle's touch target: 48 dp from the sheet's top edge, over the drawn handle
            // and the top of the content, so a swipe down there moves the sheet. Drawn nothing.
            Box(
                Modifier.fillMaxWidth().height(48.dp).testTag(USAGE_HANDLE)
                    .draggable(drag, Orientation.Vertical, onDragStopped = { settle(it) }),
            )
        }
    }
}

private val heading: TextStyle @Composable get() = KuddeType.rowName.copy(color = KuddeTheme.colors.fg, fontWeight = FontWeight.SemiBold)

@Composable
private fun Section(content: @Composable () -> Unit) {
    val c = KuddeTheme.colors
    Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(1.dp).background(c.border))
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) { content() }
}

@Composable
private fun Line(text: String, color: Color, modifier: Modifier = Modifier) =
    BasicText(text, modifier, style = KuddeType.secondary.copy(color = color))

/** A part's name and its share on one line, the share at the end. */
@Composable
private fun Detail(name: String, share: String?) {
    val c = KuddeTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        BasicText(name, Modifier.weight(1f).alignByBaseline(), style = KuddeType.rowName.copy(color = c.fg))
        if (share != null) BasicText(share, Modifier.padding(start = 12.dp).alignByBaseline(), style = KuddeType.secondary.copy(color = c.dimText))
    }
}

/** A share's bar: 6 dp, the raised track, filled to the share (capped) in its own share's colour. */
@Composable
private fun Bar(percent: Double) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(3.dp)
    val whole = percent.roundToInt().coerceAtLeast(0).toUInt()
    Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(6.dp).clip(shape).background(c.raised).testTag(USAGE_BAR)) {
        val fill = (percent / 100.0).coerceIn(0.0, 1.0).toFloat()
        if (fill > 0f) Box(Modifier.fillMaxWidth(fill).fillMaxHeight().clip(shape).background(shareColor(whole, c)))
    }
}

@Composable
private fun ContextSection(poll: ChatPoll) {
    val c = KuddeTheme.colors
    val used = poll.gaugeUsed ?: return
    val window = poll.gaugeWindow
    val percent = poll.gaugePercent
    Section {
        BasicText(USAGE_CONTEXT, style = heading)
        if (window != null && percent != null) {
            Detail("${tokens(used)} of ${tokens(window)} tokens", "$percent% used")
            Bar(percent.toDouble())
        } else {
            Detail("${tokens(used)} tokens used", null)
            // Why there is no share: no sensor, or a sensor with readings of other sessions only
            // (decisions.md 2026-12-02: with no reading at all, the tokens only).
            when {
                poll.usageNote == UsageNote.SENSOR_OFF -> Line(USAGE_NO_SENSOR_WINDOW, c.muted)
                poll.sensorWindowMissing && poll.usageNote != UsageNote.SENSOR_NO_READING -> Line(USAGE_NO_SESSION_WINDOW, c.muted)
            }
        }
    }
}

@Composable
private fun LimitsSection(poll: ChatPoll, clock: UsageClock) {
    val c = KuddeTheme.colors
    Section {
        BasicText(USAGE_PLAN_LIMITS, style = heading)
        if (poll.limits.isEmpty()) {
            poll.usageNote?.let { BasicText(usageNoteText(it), Modifier.padding(top = 10.dp), style = KuddeType.rowName.copy(color = c.fg)) }
        } else {
            poll.limitsAt?.let { asOfLine(it, clock.now, clock.zone, clock.is24h, clock.locale) }?.let { Line(it, c.muted) }
            for (w in poll.limits) WindowRow(w, usageWindowName(w.minutes, poll.limitsName), clock)
        }
    }
}

/** One window, heard as one line: name, share and reset, or the reset that passed. */
@Composable
private fun WindowRow(w: ChatWindow, name: String, clock: UsageClock) {
    val c = KuddeTheme.colors
    val spoken = windowSpoken(w, name, clock.now, clock.zone, clock.is24h, clock.locale)
    val reset = w.resetsAt
    val passed = reset?.takeIf { it <= clock.now }?.let { resetPassedLine(it, clock.zone, clock.is24h, clock.locale) }
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
        if (passed != null) {
            Detail(name, null)
            Line(passed, c.dimText, Modifier.padding(top = 2.dp))
        } else {
            Detail(name, windowShare(w.usedPercent))
            Bar(w.usedPercent)
            reset?.let { resetLine(it, clock.now, clock.zone, clock.is24h, clock.locale) }?.let { Line(it, c.dimText) }
        }
    }
}
