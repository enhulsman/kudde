package dev.kudde.android.ui.agents

import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kudde.android.R
import dev.kudde.android.ui.terminal.NameWithMark
import dev.kudde.android.ui.setup.EmptyHome
import dev.kudde.android.ui.setup.LockNoticeCard
import dev.kudde.android.ui.setup.UnfinishedHome
import dev.kudde.android.ui.components.Chevron
import dev.kudde.android.ui.components.ChevronIcon
import dev.kudde.android.ui.components.OutlineButton
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.LineIconImage
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.components.rememberLoop
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import uniffi.kudde_mobile.AgentAttention

// The Agents home, renders 1 and 2 (design/checkpoints/1-home-dark.png,
// 2-home-light.png; sizes from .top, .iconbtn, .notice, .sec, .row, .bar,
// .offline, .card and .st in design/renders/screens.html, and components in
// design-tokens.json). Pure: it lays out an AgentsUi and calls AgentsActions;
// AgentsRoute feeds it from the hub. The empty states and the sheet have no
// render and are drawn from the tokens in the same style.
//
// Ages tick from one shared clock ([clock]); only each age's text reads it, and
// only when its text changes does it redraw, so the list itself does not
// recompose on a tick.

data class AgentsActions(
    val onMachines: () -> Unit,
    val onAddMachine: () -> Unit,
    val onOpen: (AgentKey) -> Unit,
    val onCloseSheet: () -> Unit,
    val onToggleOthers: () -> Unit,
    /** Start the hub again after it failed to start. */
    val onRetry: () -> Unit,
    /** "Continue setup" on a machine whose setup is not finished, by machine name. */
    val onContinueSetup: (String) -> Unit = {},
    /** "New terminal" under "No agents yet". */
    val onNewTerminal: () -> Unit = {},
    /** "Set a screen lock": Android's settings. */
    val onScreenLock: () -> Unit = {},
    val onShowSheet: ((AgentKey) -> Unit)? = null,
) {
    companion object {
        /** Does nothing; for screenshots. */
        val Preview = AgentsActions({}, {}, {}, {}, {}, {})
    }
}

// Render 1's sizes without a token of their own.
private val tagStyle = KuddeType.secondary.copy(fontSize = 11.5.sp)
private val ProgressWidth = 150.dp
internal val StateSlot = 18.dp

/** The row's mark: 20 dp (components.agentRow). */
private val MarkSize = 20.dp

/** The card's mark: render 1 draws it at the icon's own 1em, 16 dp (`.ic` is sized only in `.row`). */
private val CardMarkSize = 16.dp

/**
 * [spin]: the working spinner turns (900 ms a turn); false draws it still, as
 * with reduced motion, and leaves rows unanimated when they change section.
 */
@Composable
fun AgentsScreen(
    ui: AgentsUi,
    othersExpanded: Boolean,
    sheet: AgentSheetUi?,
    clock: State<Long>,
    spin: Boolean,
    actions: AgentsActions,
    modifier: Modifier = Modifier,
    new: NewEntryUi = NewEntryUi(enabled = true),
    newActions: NewSheetActions = NewSheetActions.Preview,
    /** The top bar's switch to the Spaces view (true) or back (false). */
    onHomeView: (spaces: Boolean) -> Unit = {},
) {
    val c = KuddeTheme.colors
    Box(modifier.fillMaxSize().background(c.chrome)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopBar(ui.machinesBadge, new.enabled, newActions.onNew, actions.onMachines) {
                HomeSwitch(spaces = false, needsYou = 0, onChoose = onHomeView)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                ui.storageNotice?.let { text ->
                    item(key = "storage") { StorageNotice(text) }
                }
                val unfinished = ui.setupNotices.map { it.machine }.toSet()
                for (notice in ui.notices) {
                    if (notice.machine in unfinished) continue
                    item(key = "notice/${notice.machine}") { MachineNotice(notice, actions.onMachines) }
                }
                for (notice in ui.setupNotices) {
                    item(key = "setup/${notice.machine}") { MachineNotice(notice) { actions.onContinueSetup(notice.machine) } }
                }
                when (ui.empty) {
                    AgentsEmpty.NoMachines -> item(key = "empty") { EmptyHome(actions.onAddMachine) }
                    AgentsEmpty.NoAgents -> item(key = "empty") { NoAgents(ui.emptyAction, actions.onNewTerminal) }
                    AgentsEmpty.NoScreenLock -> item(key = "empty") { LockNoticeCard(actions.onScreenLock) }
                    AgentsEmpty.Unfinished -> item(key = "empty") {
                        UnfinishedHome(ui.unfinished?.machine.orEmpty(), keyRefused = ui.unfinished?.keyRefused == true, onContinue = { ui.unfinished?.let { actions.onContinueSetup(it.machine) } })
                    }
                    AgentsEmpty.StartFailed -> item(key = "empty") { StartFailed(ui.startError.orEmpty(), actions.onRetry) }
                    null -> Unit
                }
                agentSections(ui, clock, spin, actions)
                if (ui.others.isNotEmpty()) {
                    item(key = "section/others") {
                        Section(
                            stringResource(R.string.agents_other),
                            c.dimText,
                            ui.others.size,
                            slide(spin),
                            expanded = othersExpanded,
                            onToggle = actions.onToggleOthers,
                        )
                    }
                    if (othersExpanded) {
                        for (other in ui.others) {
                            item(key = "other/${other.key.machine}/${other.key.address}") {
                                OtherRow(other, slide(spin), actions.onShowSheet?.let { { it(other.key) } }) { actions.onOpen(other.key) }
                            }
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height(KuddeSpacing.s24)) }
            }
        }
        sheet?.let { AgentSheet(it, clock, actions.onCloseSheet) }
        if (new.noMachine) NoMachineSnack(newActions.onNoMachineGone)
        new.sheet?.let { NewTerminalSheet(it, newActions) }
    }
}

private fun LazyListScope.agentSections(ui: AgentsUi, clock: State<Long>, spin: Boolean, actions: AgentsActions) {
    fun section(id: String, label: Int, color: @Composable () -> Color, rows: List<AgentRowUi>, card: Boolean) {
        if (rows.isEmpty()) return
        item(key = "section/$id") {
            Section(stringResource(label), color(), rows.size, slide(spin))
        }
        for (r in rows) {
            item(key = "agent/${r.key.machine}/${r.key.address}") {
                val open = { actions.onOpen(r.key) }
                val showSheet = actions.onShowSheet?.let { { it(r.key) } }
                if (card) NeedsYouCard(r, clock, open, slide(spin), showSheet) else AgentRow(r, clock, spin, open, slide(spin), showSheet)
            }
        }
    }
    section("needs", R.string.agents_needs_you, { KuddeTheme.colors.blocked }, ui.needsYou, card = true)
    section("done", R.string.agents_done, { KuddeTheme.colors.done }, ui.done, card = false)
    section("working", R.string.agents_working, { KuddeTheme.colors.working }, ui.working, card = false)
    section("idle", R.string.agents_idle, { KuddeTheme.colors.dimText }, ui.idle, card = false)
}

/** An agent moving between sections slides into place over 200 ms (motion tokens); never with reduced motion. */
internal fun LazyItemScope.slide(spin: Boolean): Modifier =
    if (spin) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = tween(200)) else Modifier

@Composable
internal fun TopBar(badge: Boolean, newEnabled: Boolean, onNew: () -> Unit, onMachines: () -> Unit, title: @Composable RowScope.() -> Unit) {
    val c = KuddeTheme.colors
    val label = stringResource(R.string.machines_title)
    val newLabel = stringResource(R.string.new_button)
    val noMachine = stringResource(R.string.new_no_machine)
    Row(
        Modifier
            .fillMaxWidth()
            .height(KuddeLayout.topBarHeight)
            .padding(start = KuddeSpacing.s20, end = KuddeSpacing.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f)) { title() }
        // Render 12: dimmed with nothing connected, and a tap still says why.
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(KuddeRadius.button))
                .clickable(role = Role.Button, onClick = onNew)
                .semantics {
                    contentDescription = newLabel
                    if (!newEnabled) stateDescription = noMachine
                },
            contentAlignment = Alignment.Center,
        ) {
            LineIconImage(LineIcon.Plus, c.muted, 22.dp, Modifier.alpha(if (newEnabled) 1f else 0.38f))
        }
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(KuddeRadius.button))
                .clickable(role = Role.Button, onClick = onMachines)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            ServerIcon(c.muted)
            if (badge) {
                // .iconbtn .badge: 8 dp, 11 dp from the top and right, ringed in idle on chrome.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 11.dp, end = 11.dp)
                        .size(8.dp)
                        .background(c.chrome, CircleShape)
                        .border(1.5.dp, c.idle, CircleShape),
                )
            }
        }
    }
}

/**
 * The home's view switch (components.homeSwitch, renders spaces-dark and
 * spaces-light): the top bar's title as two words, "Agents" and "Spaces", in
 * the screen title's type, 18 dp apart; the chosen one in the text colour and
 * spoken "<word>, selected", the other dim. While Spaces shows and [needsYou]
 * agents need the person, "Agents" carries the count in the needs-you colour,
 * as a section header does. Each word is a touch target of at least 48 dp.
 */
@Composable
fun HomeSwitch(spaces: Boolean, needsYou: Int, onChoose: (spaces: Boolean) -> Unit) {
    val c = KuddeTheme.colors
    val selected = stringResource(R.string.home_selected)
    @Composable
    fun Word(text: String, chosen: Boolean, count: Int?, onClick: () -> Unit) {
        // The touch target centres the words; inside it they share a baseline.
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) { if (chosen) stateDescription = selected },
            contentAlignment = Alignment.CenterStart,
        ) { Row {
            BasicText(text, Modifier.alignByBaseline(), style = KuddeType.screenTitle.copy(color = if (chosen) c.fg else c.dimText), maxLines = 1)
            if (count != null) {
                BasicText(
                    count.toString(),
                    Modifier.alignByBaseline().padding(start = KuddeSpacing.s6),
                    style = KuddeType.sectionHeader.copy(color = c.blocked, letterSpacing = 0.sp),
                    maxLines = 1,
                )
            }
        } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Word(stringResource(R.string.agents_title), !spaces, if (spaces && needsYou > 0) needsYou else null) { onChoose(false) }
        Word(stringResource(R.string.home_spaces), spaces, null) { onChoose(true) }
    }
}

/** herdr-app's server icon (design/renders/icons/server.svg): two racks, stroke 1.5 on 24. */
@Composable
private fun ServerIcon(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        val stroke = Stroke(width = 1.5f * u)
        for (top in listOf(4f, 13f)) {
            drawRoundRect(color, Offset(3.5f * u, top * u), Size(17f * u, 7f * u), CornerRadius(2f * u), style = stroke)
        }
    }
}

/** A storage problem from the hub, on the hover background like a notice. */
@Composable
internal fun StorageNotice(text: String) {
    val c = KuddeTheme.colors
    BasicText(
        text,
        Modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = KuddeSpacing.s4)
            .fillMaxWidth()
            .background(c.hover, RoundedCornerShape(KuddeRadius.notice))
            .padding(horizontal = KuddeSpacing.s12, vertical = 9.dp),
        style = KuddeType.secondary.copy(color = c.muted),
    )
}

/** components.machineNotice: "server unreachable · last connected 2h ago", leading to Machines. */
@Composable
internal fun MachineNotice(notice: NoticeUi, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.notice)
    Row(
        Modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = KuddeSpacing.s4)
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(c.hover)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = KuddeSpacing.s12, vertical = KuddeSpacing.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s10),
    ) {
        Ring()
        BasicText(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.fg)) { append(notice.machine) }
                append(" ")
                append(notice.text)
            },
            Modifier.weight(1f),
            style = KuddeType.secondary.copy(color = c.muted),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ChevronIcon(Chevron.Right, 14.dp, c.muted)
    }
}

/** The idle mark: a 9 dp ring, 1.5 dp, in idle. */
@Composable
internal fun Ring() {
    Box(Modifier.size(9.dp).border(1.5.dp, KuddeTheme.colors.idle, CircleShape))
}

/** components.sectionHeader: 40 dp, the state's word in its colour, the count in dim. */
@Composable
internal fun Section(
    label: String,
    color: Color,
    count: Int?,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    onToggle: (() -> Unit)? = null,
) {
    val c = KuddeTheme.colors
    Row(
        modifier
            .padding(horizontal = KuddeLayout.listPaddingX)
            .fillMaxWidth()
            .height(KuddeLayout.sectionHeaderHeight)
            .then(
                if (onToggle != null) {
                    Modifier
                        .clip(RoundedCornerShape(KuddeRadius.row))
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { stateDescription = if (expanded == true) "expanded" else "collapsed" }
                } else {
                    Modifier
                },
            )
            .padding(start = KuddeLayout.rowPaddingX, end = KuddeLayout.rowPaddingX, top = KuddeSpacing.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BasicText(label, style = KuddeType.sectionHeader.copy(color = color))
        count?.let { BasicText(it.toString(), style = KuddeType.sectionHeader.copy(color = c.dimText)) }
        if (expanded != null) {
            Spacer(Modifier.weight(1f))
            ChevronIcon(if (expanded) Chevron.Down else Chevron.Right, 14.dp, c.dimText)
        }
    }
}

/** The signature card (components.needsYouCard): 3 dp red left edge, the kind above the request. */
@Composable
internal fun NeedsYouCard(row: AgentRowUi, clock: State<Long>, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.card)
    Column(
        modifier
            .padding(start = KuddeLayout.listPaddingX, end = KuddeLayout.listPaddingX, top = KuddeSpacing.s4, bottom = KuddeSpacing.s8)
            .fillMaxWidth()
            .clip(shape)
            .cardEdge(c.popover, c.border, c.blocked)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics(mergeDescendants = true) { stateDescription = row.label }
            // The CSS borders take room: 3 left, 1 elsewhere, then padding 12 14 13 13.
            .padding(start = 3.dp + 13.dp, top = 1.dp + 12.dp, end = 1.dp + 14.dp, bottom = 1.dp + 13.dp),
        verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s10),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12)) {
            ProgramMark(row.icon, size = CardMarkSize)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                NameWithMark(row.name, row.muted, KuddeType.rowName.copy(color = c.fg), c.muted)
                BasicText(row.lineTwo, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            row.asOf?.let { Tag(it) }
            Age(row.sinceMs, clock)
        }
        // The card's state already reads the kind and request; the ask box would say them again.
        Ask(row.requestKind, row.request, Modifier.clearAndSetSemantics {})
    }
}

/** The ask box: canvas, radius 9, padding 9 11; kind (cardKind, blocked) over msg (cardMsg, termFg). */
@Composable
fun Ask(kind: String?, request: String?, modifier: Modifier = Modifier) {
    if (kind == null && request == null) return
    val c = KuddeTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .background(c.canvas, RoundedCornerShape(KuddeRadius.askBox))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        kind?.let { BasicText(it, style = KuddeType.cardKind.copy(color = c.blocked)) }
        request?.let { BasicText(it, style = KuddeType.cardMsg.copy(color = c.termFg), maxLines = 4, overflow = TextOverflow.Ellipsis) }
    }
}

/**
 * Draws `.card`'s borders: popover under a 1 dp border all round, with the
 * left edge 3 dp in [edge] curving into the corners as CSS draws it.
 */
private fun Modifier.cardEdge(fill: Color, border: Color, edge: Color): Modifier = drawBehind {
    val r = KuddeRadius.card.toPx()
    val one = 1.dp.toPx()
    val left = KuddeBorder.signature.toPx()
    drawRoundRect(fill, cornerRadius = CornerRadius(r))
    drawRoundRect(border, cornerRadius = CornerRadius(r))
    drawRoundRect(fill, Offset(one, one), Size(size.width - 2 * one, size.height - 2 * one), CornerRadius(r - one))
    val outer = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
    val inner = Path().apply {
        addRoundRect(
            RoundRect(
                left, one, size.width - one, size.height - one,
                topLeftCornerRadius = CornerRadius(r - left, r - one),
                bottomLeftCornerRadius = CornerRadius(r - left, r - one),
                topRightCornerRadius = CornerRadius(r - one),
                bottomRightCornerRadius = CornerRadius(r - one),
            ),
        )
    }
    val ring = Path().apply { op(outer, inner, PathOperation.Difference) }
    clipRect(right = r) { drawPath(ring, edge) }
}

/** components.agentRow: mark, name over "folder · machine" (and a progress bar), age, state mark. */
@Composable
internal fun AgentRow(row: AgentRowUi, clock: State<Long>, spin: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    val c = KuddeTheme.colors
    ListRow(onClick, onLongClick, row.label, modifier) {
        ProgramMark(row.icon, size = MarkSize)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            NameWithMark(
                row.name,
                row.muted,
                KuddeType.rowName.copy(color = if (row.attention == AgentAttention.IDLE) c.muted else c.fg),
                c.muted,
            )
            BasicText(row.lineTwo, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 1, overflow = TextOverflow.Ellipsis)
            row.progress?.let { ProgressBar(it) }
        }
        row.asOf?.let { Tag(it) }
        Age(row.sinceMs, clock)
        Box(Modifier.width(StateSlot), contentAlignment = Alignment.Center) {
            when (row.attention) {
                AgentAttention.WORKING -> Spinner(spin)
                AgentAttention.DONE -> Box(Modifier.size(9.dp).background(c.done, CircleShape))
                else -> Ring()
            }
        }
    }
}

/** A terminal that never reported status: no age and no state mark. */
@Composable
internal fun OtherRow(row: OtherRowUi, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    ListRow(onClick, onLongClick, null, modifier) {
        ProgramMark(row.icon, size = MarkSize)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText(row.name, style = KuddeType.rowName.copy(color = c.fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(row.lineTwo, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        row.asOf?.let { Tag(it) }
    }
}

@Composable
private fun ListRow(onClick: () -> Unit, onLongClick: (() -> Unit)?, state: String?, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .padding(horizontal = KuddeLayout.listPaddingX)
            .fillMaxWidth()
            .heightIn(min = KuddeLayout.rowMinHeight)
            .clip(RoundedCornerShape(KuddeRadius.row))
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics(mergeDescendants = true) { state?.let { stateDescription = it } }
            .padding(horizontal = KuddeLayout.rowPaddingX, vertical = KuddeSpacing.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        content = content,
    )
}

/** `.bar`: 150 x 3, radius 2, border colour behind the working colour. */
@Composable
private fun ProgressBar(fraction: Float) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(2.dp)
    Box(
        Modifier
            .padding(top = KuddeSpacing.s4)
            .width(ProgressWidth)
            .height(3.dp)
            .clip(shape)
            .background(c.border),
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(c.working))
    }
}

/** `.offline`, here "as of 14:05": 11.5 sp dim in a 1 dp border, radius 5. */
@Composable
fun Tag(text: String) {
    val c = KuddeTheme.colors
    BasicText(
        text,
        Modifier
            .border(KuddeBorder.thin, c.border, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        style = tagStyle.copy(color = c.dimText),
        maxLines = 1,
    )
}

/**
 * The state's age ("3m"), from [clock]. Only this text reads the clock, through
 * a derived state, so a tick redraws it only when the text changes.
 */
@Composable
fun Age(sinceMs: Long?, clock: State<Long>) {
    if (sinceMs == null) return
    val res = LocalContext.current.resources
    val text by remember(sinceMs, clock, res) { derivedStateOf { ageText(clock.value - sinceMs, res) } }
    BasicText(text, style = KuddeType.secondary.copy(color = KuddeTheme.colors.dimText), maxLines = 1)
}

/** Tags the spinner for tests. */
const val SPINNER_TAG = "spinner"

/** The working spinner (animations.spinner): a 24% ring with a quarter arc, 15 dp, 3.2 on 24, one turn per 900 ms. */
@Composable
internal fun Spinner(spin: Boolean) {
    val turn by rememberLoop(spin, periodMs = 900, still = 0f)
    SpinnerRing { turn }
}

/**
 * The spinner's ring, [turn] (0 to 1) of the way round. The turn is drawn, not
 * a turned layer: a layer's rotation counts as a layout change, and with an
 * accessibility service on, each one made Compose walk the whole screen.
 */
@Composable
internal fun SpinnerRing(turn: () -> Float) {
    val color = KuddeTheme.colors.working
    // Its own layer, so a step redraws the ring alone, not the row around it.
    Canvas(Modifier.size(15.dp).graphicsLayer().testTag(SPINNER_TAG)) {
        val u = size.width / 24f
        val stroke = 3.2f * u
        val radius = 9.4f * u
        drawCircle(color.copy(alpha = color.alpha * 0.24f), radius, style = Stroke(stroke))
        drawArc(
            color,
            startAngle = -90f + turn() * 360f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(2 * radius, 2 * radius),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

/** The hub could not start: the reason as the Machines screen gives it, and Try again (no signed-off render). */
@Composable
internal fun StartFailed(reason: String, onRetry: () -> Unit) {
    EmptyBlock(stringResource(R.string.agents_start_failed_title), reason) {
        OutlineButton(stringResource(R.string.action_try_again), onRetry, Modifier.fillMaxWidth())
    }
}

@Composable
private fun NoAgents(action: String?, onAction: () -> Unit) {
    EmptyBlock(
        stringResource(R.string.agents_empty_agents_title),
        stringResource(R.string.agents_empty_agents_body),
        action?.let { label -> { OutlineButton(label, onAction, Modifier.fillMaxWidth()) } },
    )
}

@Composable
internal fun EmptyBlock(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    val c = KuddeTheme.colors
    Column(
        Modifier
            .padding(horizontal = KuddeLayout.screenPaddingX)
            .padding(top = KuddeSpacing.s12, bottom = KuddeSpacing.s8)
            .fillMaxWidth()
            .padding(horizontal = KuddeSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s6),
    ) {
        BasicText(title, style = KuddeType.machineName.copy(color = c.fg))
        BasicText(body, style = KuddeType.body.copy(color = c.muted))
        action?.let {
            Spacer(Modifier.height(KuddeSpacing.s10))
            it()
        }
    }
}
