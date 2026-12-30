package dev.kudde.android.ui.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.derivedStateOf
import dev.kudde.android.R
import dev.kudde.android.ui.components.OutlineButton
import dev.kudde.android.ui.machines.agoText
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeScrim
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType

// The read-only agent sheet (M1 pick 1b; no signed-off render). Drawn as
// render 5's sheet (.scrim, .sheet, .handle: popover, 22 dp top corners) with
// the terminal title bar's state pill (.pill) and the needs-you card's ask box.
// It lives in the screen's composition so the sub-agent peek can cover it.

private val rowLabel = KuddeType.secondary
private val rowValue = KuddeType.settingRow

@Composable
fun BoxScope.AgentSheet(
    sheet: AgentSheetUi,
    clock: State<Long>,
    onClose: () -> Unit,
    onPeek: (SubAgentUi) -> Unit = {},
    covered: Boolean = false,
) {
    val c = KuddeTheme.colors
    val input = LocalInputModeManager.current
    val sheetFocus = remember { FocusRequester() }
    val rowFocus = remember { mutableMapOf<AgentKey, FocusRequester>() }
    // The row whose peek is open, however it was opened: a keyboard may take over before it closes.
    var peekedFrom by remember { mutableStateOf<AgentKey?>(null) }
    // Also when a keyboard comes into use with the sheet already open: the
    // covered list cannot be entered, so focus must start here.
    LaunchedEffect(covered, input.inputMode) {
        if (covered) return@LaunchedEffect
        // A row that left the sheet meanwhile (given a pane) has nothing to focus.
        rowFocus.keys.retainAll(sheet.subAgents.map { it.key }.toSet())
        val row = peekedFrom?.let(rowFocus::get)
        peekedFrom = null
        if (input.inputMode == InputMode.Keyboard) {
            // A row that cannot take focus (not laid out, or it left) falls back to the sheet.
            val moved = row?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: false
            if (!moved) sheetFocus.requestFocus()
        }
    }
    Box(
        Modifier
            .matchParentSize()
            .background(KuddeScrim)
            // Not a keyboard stop: Back and Close close the sheet.
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
            .semantics { hideFromAccessibility() },
    )
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .focusRequester(sheetFocus)
            .focusGroup()
            .fillMaxWidth()
            .background(c.popover, RoundedCornerShape(topStart = KuddeRadius.sheetTop, topEnd = KuddeRadius.sheetTop))
            // Taps on the sheet are not taps on the scrim.
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .semantics { paneTitle = sheet.name }
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Box(
            Modifier
                .padding(top = 10.dp, bottom = 6.dp)
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .background(c.input, RoundedCornerShape(2.dp)),
        )
        Row(
            Modifier.padding(start = KuddeSpacing.s20, end = KuddeSpacing.s16, top = KuddeSpacing.s4, bottom = KuddeSpacing.s14),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            ProgramMark(sheet.icon, size = 22.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BasicText(sheet.name, style = KuddeType.sheetTitle.copy(color = c.fg), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText(sheet.lineTwo, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StatePill(sheet.state, sheet.tone)
        }
        if (sheet.requestKind != null || sheet.request != null) {
            Ask(sheet.requestKind, sheet.request, Modifier.padding(start = KuddeSpacing.s16, end = KuddeSpacing.s16, bottom = KuddeSpacing.s8))
        }
        Column(Modifier.padding(horizontal = KuddeSpacing.s20)) {
            Detail(stringResource(R.string.sheet_machine), first = true) { Value(sheet.machine) }
            Detail(stringResource(R.string.sheet_folder)) { Value(sheet.folder) }
            if (sheet.sinceMs != null || sheet.asOf != null) {
                Detail(stringResource(R.string.sheet_changed)) {
                    sheet.asOf?.let { Tag(it) }
                    sheet.sinceMs?.let { Ago(it, clock) }
                }
            }
        }
        if (sheet.subAgents.isNotEmpty()) {
            Column(Modifier.padding(horizontal = KuddeSpacing.s20)) {
                BasicText(
                    stringResource(R.string.sheet_sub_agents),
                    Modifier.padding(top = KuddeSpacing.s14, bottom = KuddeSpacing.s4).semantics { heading() },
                    style = KuddeType.sectionHeader.copy(color = c.dimText),
                )
                for (child in sheet.subAgents) {
                    val format = if (child.working) R.string.sheet_sub_agent_working else R.string.sheet_sub_agent_idle
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .focusRequester(rowFocus.getOrPut(child.key) { FocusRequester() })
                            .clickable(role = Role.Button) {
                                peekedFrom = child.key
                                onPeek(child)
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicText(stringResource(format, child.name), style = rowValue.copy(color = c.fg))
                    }
                }
            }
        }
        OutlineButton(
            stringResource(R.string.sheet_close),
            onClose,
            Modifier
                .padding(start = KuddeSpacing.s16, end = KuddeSpacing.s16, top = KuddeSpacing.s14, bottom = KuddeSpacing.s16)
                .fillMaxWidth(),
        )
    }
}

/** `.pill`: 22 dp, radius 6, 12.5/600 in the state's colour on 15% of it; none without a state. */
@Composable
fun StatePill(text: String, tone: SheetTone) {
    val c = KuddeTheme.colors
    val color: Color = when (tone) {
        SheetTone.NeedsYou -> c.blocked
        SheetTone.Done -> c.done
        SheetTone.Working -> c.working
        SheetTone.Idle -> c.dimText
        SheetTone.None -> c.dimText
    }
    Box(
        Modifier
            .heightIn(min = 22.dp)
            .background(color.copy(alpha = color.alpha * 0.15f), RoundedCornerShape(KuddeRadius.pill))
            .padding(horizontal = KuddeSpacing.s8, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = KuddeType.pill.copy(color = color), maxLines = 1)
    }
}

/** A label on the left, its value on the right, rows divided by a 1 dp border. */
@Composable
private fun Detail(label: String, first: Boolean = false, value: @Composable () -> Unit) {
    val c = KuddeTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().height(KuddeBorder.thin).background(c.border))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s8),
        ) {
            BasicText(label, Modifier.weight(1f), style = rowLabel.copy(color = c.dimText))
            value()
        }
    }
}

@Composable
private fun Value(text: String) {
    BasicText(text, style = rowValue.copy(color = KuddeTheme.colors.fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** "3m ago", ticking from the shared clock like the list's ages. */
@Composable
private fun Ago(sinceMs: Long, clock: State<Long>) {
    val res = LocalContext.current.resources
    val text by remember(sinceMs, clock, res) { derivedStateOf { agoText(clock.value - sinceMs, res) } }
    BasicText(text, style = rowValue.copy(color = KuddeTheme.colors.fg), maxLines = 1)
}
