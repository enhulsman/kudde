package dev.kudde.android.ui.spaces

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import dev.kudde.android.R
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import dev.kudde.android.ui.rename.RenameAsk
import dev.kudde.android.ui.rename.RenameDialog
import dev.kudde.android.ui.rename.RenameDialogState
import dev.kudde.android.ui.rename.RenameKind
import dev.kudde.android.ui.rename.RenameMenu
import dev.kudde.android.ui.agents.AgentRow
import dev.kudde.android.ui.agents.AgentsActions
import dev.kudde.android.ui.agents.AgentsEmpty
import dev.kudde.android.ui.agents.EmptyBlock
import dev.kudde.android.ui.agents.HomeSwitch
import dev.kudde.android.ui.agents.MachineNotice
import dev.kudde.android.ui.agents.NeedsYouCard
import dev.kudde.android.ui.agents.NewEntryUi
import dev.kudde.android.ui.agents.NewSheetActions
import dev.kudde.android.ui.agents.NewTerminalSheet
import dev.kudde.android.ui.agents.NoMachineSnack
import dev.kudde.android.ui.agents.OtherRow
import dev.kudde.android.ui.setup.EmptyHome
import dev.kudde.android.ui.setup.LockNoticeCard
import dev.kudde.android.ui.setup.UnfinishedHome
import dev.kudde.android.ui.agents.Ring
import dev.kudde.android.ui.agents.Section
import dev.kudde.android.ui.agents.Spinner
import dev.kudde.android.ui.agents.StartFailed
import dev.kudde.android.ui.agents.StateSlot
import dev.kudde.android.ui.agents.StorageNotice
import dev.kudde.android.ui.agents.TopBar
import dev.kudde.android.ui.agents.slide
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import uniffi.kudde_mobile.AgentAttention

// The Spaces view of the home screen (design D6; renders spaces-dark and
// spaces-light, design/checkpoints/spaces-dark.png, spaces-light.png; sizes
// from .shdr, .tline and .tmap in design/renders/screens.html and
// components.spaceHeader, tabLine and tabMap in design-tokens.json). It shares
// the Agents view's top bar, notices, "New" entry, empty states and rows; only
// the order differs: the desk's. Pure: SpacesUi in, calls out.

/** The view's texts and spoken names from the app's resources (the approved table, task 1.2). */
fun spacesTexts(res: Resources) = SpacesTexts(
    unreadableTabs = { res.getQuantityString(R.plurals.spaces_unreadable_tabs, it.toInt(), it.toInt()) },
    spaceSpeech = { name, counts ->
        buildList {
            add(name)
            if (counts.needsYou > 0) add(res.getString(R.string.spaces_spoken_needs_you, counts.needsYou))
            if (counts.done > 0) add(res.getString(R.string.spaces_spoken_done, counts.done))
            if (counts.working > 0) add(res.getString(R.string.spaces_spoken_working, counts.working))
            if (counts.idle > 0) add(res.getString(R.string.spaces_spoken_idle, counts.idle))
        }.joinToString(", ")
    },
    tabSpeech = { name, terminals, needsYou -> tabMapSpoken(res, name, terminals, needsYou) },
)

/**
 * [state] is the route's, held above the open terminal, so Back from a
 * terminal shows the list where it was left (design D6). [onTab] opens the
 * tab overview of a machine's space at a tab. [needsYou] is the count the
 * switch shows on "Agents". [spin]: the working spinners turn and rows slide
 * into new places over 200 ms; false for reduced motion.
 */
@Composable
fun SpacesScreen(
    ui: SpacesUi,
    clock: State<Long>,
    spin: Boolean,
    actions: AgentsActions,
    onTab: (machine: String, spaceId: String, tabId: String) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    needsYou: Int = 0,
    onHomeView: (spaces: Boolean) -> Unit = {},
    new: NewEntryUi = NewEntryUi(enabled = true),
    newActions: NewSheetActions = NewSheetActions.Preview,
    /** The rename dialog a long press on a tab line or space header opens (rename-from-phone). */
    rename: RenameDialogState = remember { RenameDialogState() },
) {
    val c = KuddeTheme.colors
    Box(modifier.fillMaxSize().background(c.chrome)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopBar(ui.machinesBadge, new.enabled, newActions.onNew, actions.onMachines) {
                HomeSwitch(spaces = true, needsYou = needsYou, onChoose = onHomeView)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state) {
                ui.storageNotice?.let { text -> item(key = "storage") { StorageNotice(text) } }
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
                    AgentsEmpty.NoScreenLock -> item(key = "empty") { LockNoticeCard(actions.onScreenLock) }
                    AgentsEmpty.Unfinished -> item(key = "empty") {
                        UnfinishedHome(ui.unfinished?.machine.orEmpty(), onContinue = { ui.unfinished?.let { actions.onContinueSetup(it.machine) } })
                    }
                    AgentsEmpty.StartFailed -> item(key = "empty") { StartFailed(ui.startError.orEmpty(), actions.onRetry) }
                    else -> Unit
                }
                if (ui.emptyText != null) {
                    item(key = "empty-spaces") {
                        EmptyBlock(stringResource(R.string.spaces_empty_title), stringResource(R.string.spaces_empty_body))
                    }
                }
                for (entry in ui.items) {
                    item(key = entry.key) {
                        val moves = slide(spin)
                        when (entry) {
                            is SpacesItem.MachineHeader -> Section(entry.name, c.muted, null, moves)
                            is SpacesItem.SpaceHeader -> SpaceHeaderRow(entry, spin, moves, rename::open)
                            is SpacesItem.TabLine -> TabLineRow(entry, moves, rename::open) { onTab(entry.machine, entry.spaceId, entry.tab.id) }
                            is SpacesItem.Agent -> {
                                val open = { actions.onOpen(entry.row.key) }
                                if (entry.row.attention == AgentAttention.NEEDS_YOU || entry.row.attention == AgentAttention.ERROR) {
                                    NeedsYouCard(entry.row, clock, open, moves, actions.onShowSheet?.let { { it(entry.row.key) } })
                                } else {
                                    AgentRow(entry.row, clock, spin, open, moves, actions.onShowSheet?.let { { it(entry.row.key) } })
                                }
                            }
                            is SpacesItem.Other -> OtherRow(entry.row, moves, actions.onShowSheet?.let { { it(entry.row.key) } }) {
                                actions.onOpen(entry.row.key)
                            }
                            is SpacesItem.LooseHeader -> Section(stringResource(R.string.spaces_loose), c.dimText, null, moves)
                            is SpacesItem.LayoutNote -> Note(stringResource(R.string.spaces_layout_unreadable), moves)
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height(KuddeSpacing.s24)) }
            }
        }
        if (new.noMachine) NoMachineSnack(newActions.onNoMachineGone)
        new.sheet?.let { NewTerminalSheet(it, newActions) }
        RenameDialog(rename)
    }
}

/**
 * `.shdr` (components.spaceHeader): the space's name in 16/500, its most
 * urgent state's mark at the right in the row's 18 dp slot; spoken as its
 * name and each state's count. A count of unreadable tabs follows under it.
 * A long press offers Rename where the space can be renamed ([onRename]).
 */
@Composable
private fun SpaceHeaderRow(item: SpacesItem.SpaceHeader, spin: Boolean, modifier: Modifier, onRename: (RenameAsk) -> Unit) {
    val c = KuddeTheme.colors
    val menu = remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val ask = item.rename
    Column(modifier.padding(horizontal = KuddeLayout.listPaddingX).fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(
                    if (ask == null) Modifier
                    else Modifier.pointerInput(ask) {
                        detectTapGestures(onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menu.value = true
                        })
                    },
                )
                .clearAndSetSemantics {
                    contentDescription = item.spokenText
                    heading()
                    if (ask != null) onLongClick { menu.value = true; true }
                }
                .padding(start = KuddeLayout.rowPaddingX, end = KuddeLayout.rowPaddingX, top = KuddeSpacing.s6),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            BasicText(
                item.name,
                Modifier.weight(1f),
                style = KuddeType.rowName.copy(color = c.fg, fontWeight = FontWeight.W500),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(Modifier.width(StateSlot), contentAlignment = Alignment.Center) {
                when (item.attention) {
                    AgentAttention.NEEDS_YOU, AgentAttention.ERROR -> Box(Modifier.size(9.dp).background(c.blocked, CircleShape))
                    AgentAttention.DONE -> Box(Modifier.size(9.dp).background(c.done, CircleShape))
                    AgentAttention.WORKING -> Spinner(spin)
                    AgentAttention.IDLE -> Ring()
                    null -> Unit
                }
            }
        }
        // In the column, not the row: a child of the row would take its 12 dp gap while the menu shows.
        if (ask != null) RenameMenu(menu, RenameKind.Space) { onRename(ask) }
        item.unreadableText?.let {
            BasicText(
                it,
                Modifier.padding(start = KuddeLayout.rowPaddingX, end = KuddeLayout.rowPaddingX, bottom = KuddeSpacing.s4),
                style = KuddeType.secondary.copy(color = c.dimText),
            )
        }
    }
}

/**
 * `.tline` (components.tabLine): the tab's map at the rows' mark position,
 * then its name in the secondary type, muted; a tap opens the tab overview.
 * Spoken as the map's name ("Tab main, 3 terminals, 1 needs you"). A long
 * press offers Rename where the tab can be renamed ([onRename]).
 */
@Composable
private fun TabLineRow(item: SpacesItem.TabLine, modifier: Modifier, onRename: (RenameAsk) -> Unit, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    val menu = remember { mutableStateOf(false) }
    val ask = item.rename
    val longPress: (() -> Unit)? = ask?.let { { menu.value = true } }
    // The menu beside the row, not in it: a child of the row would take its 12 dp gap while it shows.
    Box(modifier.padding(horizontal = KuddeLayout.listPaddingX).fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(KuddeRadius.row))
                .combinedClickable(role = Role.Button, onLongClick = longPress, onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = item.spokenText
                    role = Role.Button
                    onClick { onClick(); true }
                    if (longPress != null) onLongClick { longPress(); true }
                }
                .padding(horizontal = KuddeLayout.rowPaddingX),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            TabMap(item.cells)
            BasicText(item.tab.name, style = KuddeType.secondary.copy(color = c.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ask != null) RenameMenu(menu, RenameKind.Tab) { onRename(ask) }
    }
}

/** "Layout could not be read": a machine whose document is not a layout. */
@Composable
private fun Note(text: String, modifier: Modifier) {
    BasicText(
        text,
        modifier.padding(horizontal = KuddeLayout.listPaddingX + KuddeLayout.rowPaddingX, vertical = KuddeSpacing.s8),
        style = KuddeType.secondary.copy(color = KuddeTheme.colors.dimText),
    )
}
