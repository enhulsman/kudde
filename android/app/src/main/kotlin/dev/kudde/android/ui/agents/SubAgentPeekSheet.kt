package dev.kudde.android.ui.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.kudde.android.R
import dev.kudde.android.ui.agent.AgentPorts
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.terminal.terminalTheme
import dev.kudde.android.ui.terminal.WatchOnlyTerminal
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeScrim
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType

@Composable
internal fun BoxScope.SubAgentPeek(
    child: SubAgentUi,
    childLive: Boolean?,
    ports: AgentPorts,
    onClose: () -> Unit,
) {
    val main = LocalContext.current.mainExecutor
    val theme = KuddeTheme.colors.terminalTheme()
    var session by remember(child.key, main, theme) { mutableStateOf(TerminalSession(child.key, main, theme)) }
    // Only a fresh list without the child ends the peek. A stream close
    // (observer.ended) is not that: the child may run on, and a start retries.
    // A confirmed end holds for the peek's lifetime (review 147): a later
    // unknown list, the machine away, does not bring the child back.
    var gone by remember(child.key) { mutableStateOf(false) }
    val ended = gone || childLive == false
    SideEffect { if (ended) gone = true }
    val presentOnStart by rememberUpdatedState(!ended)
    LifecycleStartEffect(child.key, main, ports, theme) {
        if (presentOnStart) {
            val lastFrame = session.grid.toFullFrameOrNull()
            session = TerminalSession(child.key, main, theme).also { observer ->
                lastFrame?.let(observer::showCached)
                // Observe attaches use the desktop grid. The phone size is never sent.
                ports.openTerminal(child.key, 80u, 24u, lead = false, observer.listener, theme)?.let(observer::attach)
            }
        }
        val observer = session
        onStopOrDispose { observer.close() }
    }
    val observer = session
    LaunchedEffect(observer, ended) {
        if (ended) {
            observer.markEnded()
            observer.close()
        }
    }
    SubAgentPeekSheet(child, observer, ended = ended, onClose = onClose)
}

@Composable
internal fun BoxScope.SubAgentPeekSheet(
    child: SubAgentUi,
    session: TerminalSession,
    ended: Boolean,
    onClose: () -> Unit,
) {
    val c = KuddeTheme.colors
    val close = stringResource(R.string.sheet_close)
    // A keyboard lands on the sheet itself: it has nothing to press, and Back closes it.
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(child.key, input.inputMode) {
        if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
    }
    Box(
        Modifier.matchParentSize().background(KuddeScrim)
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
            .semantics { hideFromAccessibility() },
    )
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        var full by remember(child.key) { mutableStateOf(false) }
        var dragPx by remember(child.key) { mutableFloatStateOf(0f) }
        val density = LocalDensity.current
        val fullPx = constraints.maxHeight.toFloat()
        val halfPx = fullPx / 2
        val anchor = if (full) fullPx else halfPx
        val height = (anchor - dragPx).coerceIn(halfPx, fullPx)
        val flingThreshold = with(density) { 400.dp.toPx() }

        Column(
            Modifier.fillMaxWidth().height(with(density) { height.toDp() })
                .clip(RoundedCornerShape(topStart = KuddeRadius.sheetTop, topEnd = KuddeRadius.sheetTop))
                .background(c.popover)
                .semantics {
                    paneTitle = child.name
                    dismiss(close) { onClose(); true }
                }
                .focusRequester(focus)
                .focusTarget()
                .navigationBarsPadding(),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .draggable(
                        state = rememberDraggableState { delta ->
                            dragPx = (dragPx + delta).coerceIn(anchor - fullPx, anchor - halfPx)
                        },
                        orientation = Orientation.Vertical,
                        onDragStopped = { velocity ->
                            full = when {
                                velocity < -flingThreshold -> true
                                velocity > flingThreshold -> false
                                else -> anchor - dragPx > (fullPx + halfPx) / 2
                            }
                            dragPx = 0f
                        },
                    )
                    .semantics {
                        if (full) collapse { full = false; true } else expand { full = true; true }
                    },
            ) {
                Box(
                    Modifier.padding(top = 10.dp, bottom = 6.dp).align(Alignment.CenterHorizontally)
                        .size(36.dp, 4.dp).background(c.input, RoundedCornerShape(2.dp)),
                )
                BasicText(
                    child.name,
                    Modifier.padding(horizontal = KuddeSpacing.s20, vertical = KuddeSpacing.s8)
                        .semantics { heading() },
                    style = KuddeType.sheetTitle.copy(color = c.fg),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                WatchOnlyTerminal(session, ended)
            }
        }
    }
}
