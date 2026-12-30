package dev.kudde.android.ui.machines

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kudde.android.R
import dev.kudde.android.ui.chat.VerbTheme
import dev.kudde.android.ui.chat.WorkingLineTexts
import dev.kudde.android.ui.chat.verbThemeName
import dev.kudde.android.ui.chat.verbThemeSample
import dev.kudde.android.ui.components.Chevron
import dev.kudde.android.ui.components.ChevronIcon
import dev.kudde.android.ui.components.DialogButton
import dev.kudde.android.ui.components.DialogButtons
import dev.kudde.android.ui.components.DialogText
import dev.kudde.android.ui.components.ModalDialog
import dev.kudde.android.ui.components.OutlineButton
import dev.kudde.android.ui.components.SubScreenTopBar
import dev.kudde.android.ui.components.Toggle
import dev.kudde.android.ui.setup.ChoiceCard
import dev.kudde.android.ui.setup.KeyChoice
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType

// The Machines screen, render 7 (design/checkpoints/7-machines.png; sizes from
// .mcard, .mhead, .mrow, .caption in design/renders/screens.html). Pure: it
// lays out a MachinesUi and calls MachinesActions; MachinesRoute feeds it from
// the hub.
// Render 7's Alerts, Mute alerts and Send test alert rows follow the head
// (and a host-key or phone-key link, which is the more urgent).

/**
 * What the screen can ask for. [onUnlock] and [onTryAgain] go to the hub
 * (hubActions); the host-key, phone-key, Add machine and Remove seams go to
 * MachineFlows; [onExport] and [onImport] open the system file picker
 * (MachinesRoute).
 */
data class MachinesActions(
    val onBack: (() -> Unit)?,
    val onUnlock: () -> Unit,
    val onTryAgain: () -> Unit,
    /** Host key to confirm or compare, by machine name. */
    val onHostKey: (String) -> Unit,
    /** The authorized_keys line with its copy button, for the machine that refused the key. */
    val onAddPhoneKey: (String) -> Unit,
    /** The same line from the "Phone key" row, for any machine. */
    val onPhoneKey: () -> Unit,
    val onAddMachine: () -> Unit,
    val onExport: () -> Unit,
    val onImport: () -> Unit,
    /** The "Theme" row: opens the Theme screen (MachineFlows). */
    val onTheme: () -> Unit = {},
    /** The "Keys" row: opens the Keys screen (MachineFlows). */
    val onKeys: () -> Unit = {},
    /** The "Text contrast" row: switches to the other choice in place. */
    val onTextContrast: () -> Unit = {},
    /** The "Stay connected" row: turns the option on or off in place (MachinesRoute). */
    val onStayConnected: () -> Unit = {},
    /** The "Working line" row: opens its dialog. */
    val onWorkingLine: () -> Unit = {},
    /** A theme tapped in that dialog: saved at once. */
    val onPickWorkingLine: (VerbTheme) -> Unit = {},
    /** The "Your own" text box changed: saved at once. */
    val onWorkingLineWords: (String) -> Unit = {},
    /** The dialog's Done, or a tap on the scrim. */
    val onCloseWorkingLine: () -> Unit = {},
    /** The card's "Remove machine", by machine name: opens the confirm. */
    val onRemove: (String) -> Unit = {},
    /** The confirm's Remove. */
    val onConfirmRemove: () -> Unit = {},
    /** The confirm's Cancel, or a tap on the scrim. */
    val onCancelRemove: () -> Unit = {},
    /** "Network permission is off": this app's page in Android settings (MachinesRoute). */
    val onOpenSettings: () -> Unit = {},
    /** One of a rejected-key card's two choices, by machine name. */
    val onKeyChoice: (String, KeyChoice) -> Unit = { _, _ -> },
    val onChangeAddress: (String) -> Unit = {},
    val onContinueSetup: (String) -> Unit = {},
    /** The Alerts row's button: turn alerts on, try again, or allow notifications (MachinesRoute). */
    val onAlerts: (AlertsButton) -> Unit = {},
    /** "Mute alerts", by machine name, to the new state. */
    val onMute: (String, Boolean) -> Unit = { _, _ -> },
    /** "Send test alert"'s Send, by machine name. */
    val onSendTest: (String) -> Unit = {},
) {
    companion object {
        /** Does nothing; for screenshots and flows not built yet. */
        val Preview = MachinesActions(null, {}, {}, {}, {}, {}, {}, {}, {})
    }
}

// Render 7's sizes without a token of their own: the card row's second line
// and the "This phone" caption (12.5 sp).
private val rowDetail = KuddeType.secondary.copy(fontSize = 12.5.sp)
private val caption = KuddeType.sectionHeader.copy(fontSize = 12.5.sp)

@Composable
fun MachinesScreen(ui: MachinesUi, actions: MachinesActions, modifier: Modifier = Modifier) {
    val c = KuddeTheme.colors
    Box(modifier.fillMaxSize().background(c.chrome)) {
        MachinesList(ui, actions)
        ui.removing?.let { name ->
            ModalDialog(stringResource(R.string.remove_title, name), onDismiss = actions.onCancelRemove) {
                DialogText(stringResource(R.string.remove_body))
                DialogButtons {
                    DialogButton(stringResource(R.string.cancel), actions.onCancelRemove)
                    DialogButton(stringResource(R.string.remove_confirm), actions.onConfirmRemove, solid = true)
                }
            }
        }
        if (ui.workingLineOpen) {
            // System Back closes the dialog in place, as the Remove dialog does (check 225 M3).
            BackHandler(onBack = actions.onCloseWorkingLine)
            WorkingLineDialog(ui.workingLine, ui.workingLineWords, actions)
        }
    }
}

@Composable
private fun MachinesList(ui: MachinesUi, actions: MachinesActions) {
    val c = KuddeTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        SubScreenTopBar(stringResource(R.string.machines_title), stringResource(R.string.back), actions.onBack)
        ui.notice?.let { Notice(it) }
        ui.error?.let { Notice(it, error = true, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (ui.machines.isEmpty()) {
            BasicText(
                stringResource(R.string.machines_empty),
                Modifier.padding(start = 20.dp, end = 20.dp, top = KuddeSpacing.s8, bottom = KuddeSpacing.s20),
                style = KuddeType.body.copy(color = c.muted),
            )
        }
        for (machine in ui.machines) {
            MachineCard(machine, actions)
        }
        OutlineButton(
            stringResource(R.string.machines_add),
            actions.onAddMachine,
            Modifier
                .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, top = KuddeSpacing.s2)
                .fillMaxWidth(),
        )
        BasicText(
            stringResource(R.string.machines_this_phone),
            Modifier.padding(start = 32.dp, end = 32.dp, top = 22.dp, bottom = KuddeSpacing.s8),
            style = caption.copy(color = c.dimText),
        )
        Card {
            CardRow(
                stringResource(R.string.machines_phone_key),
                ui.phoneKeyDetail,
                first = true,
                // Render 7 draws this row without a chevron; the owner asked for one (it opens the line).
                onClick = actions.onPhoneKey,
            )
            // Renders 24 to 27: after Phone key, naming the chosen themes; the detail wraps, never cut.
            ui.themeDetail?.let { detail ->
                CardRow(stringResource(R.string.machines_theme), detail, onClick = actions.onTheme)
            }
            // key-bar-editor D8: a plain row with a chevron after Theme, counting the bar's rows and keys.
            ui.keysDetail?.let { detail ->
                CardRow(stringResource(R.string.machines_keys), detail, onClick = actions.onKeys)
            }
            // Switch rows (owner, 2026-11-13; render 7 drew them as plain rows): the whole row toggles, as Mute alerts does.
            CardRow(
                stringResource(R.string.machines_text_contrast),
                ui.textContrastDetail,
                chevron = false,
                toggled = ui.textContrastHigher,
                trailing = { Toggle(ui.textContrastHigher) },
                onClick = actions.onTextContrast,
            )
            CardRow(
                stringResource(R.string.machines_stay_connected),
                ui.stayConnectedDetail,
                chevron = false,
                toggled = ui.stayConnectedOn,
                trailing = { Toggle(ui.stayConnectedOn) },
                onClick = actions.onStayConnected,
            )
            // A pasted phrase can be thousands of characters long (check 237 M1).
            CardRow(WorkingLineTexts.ROW, ui.workingLineDetail, detailMaxLines = 2, onClick = actions.onWorkingLine)
            // Shown even with no machines (the spec makes export unconditional), but dim and inert until one exists.
            CardRow(
                stringResource(R.string.machines_export),
                ui.exportDetail,
                onClick = actions.onExport.takeIf { ui.canExport },
                enabled = ui.canExport,
            )
            // Always shown: it matters most on a fresh install's empty list.
            CardRow(
                stringResource(R.string.machines_import),
                stringResource(R.string.machines_import_detail),
                onClick = actions.onImport,
            )
        }
        // Announced by screen readers: it answers the picker the person just closed.
        ui.transfer?.let { Notice(it.text, error = it.isError, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        Spacer(Modifier.height(KuddeSpacing.s24))
    }
}

/** A line on the hover background; [error] draws the text in the error colour (error = blocked). */
@Composable
private fun Notice(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    val c = KuddeTheme.colors
    BasicText(
        text,
        modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = 10.dp)
            .fillMaxWidth()
            .background(c.hover, RoundedCornerShape(KuddeRadius.notice))
            .padding(horizontal = KuddeSpacing.s12, vertical = 9.dp),
        style = KuddeType.secondary.copy(color = if (error) c.blocked else c.muted),
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.machineCard)
    Column(
        Modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = KuddeSpacing.s14)
            .fillMaxWidth()
            .clip(shape)
            .background(c.popover)
            .border(KuddeBorder.thin, c.border, shape)
            // A CSS border takes room; a Compose border is drawn over the content.
            .padding(KuddeBorder.thin),
        content = content,
    )
}

@Composable
private fun MachineCard(machine: MachineCardUi, actions: MachinesActions) {
    val c = KuddeTheme.colors
    Card {
        Row(
            Modifier.padding(start = KuddeSpacing.s16, end = KuddeSpacing.s16, top = KuddeSpacing.s14, bottom = KuddeSpacing.s12),
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.align(Alignment.Top).padding(top = 9.dp)) { Mark(machine.mark) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BasicText(machine.name, style = KuddeType.machineName.copy(color = c.fg))
                StatusLine(machine)
                val reach = machine.reach
                if (reach != null) {
                    BasicText(
                        reach.reason,
                        style = KuddeType.secondary.copy(color = c.dimText),
                        maxLines = if (reach.showFullReason) Int.MAX_VALUE else 3,
                    )
                    reach.recovery?.let { BasicText(it, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 3) }
                } else {
                    machine.detail?.let {
                        BasicText(it, style = KuddeType.secondary.copy(color = c.dimText), maxLines = 3)
                    }
                }
            }
            when (machine.button) {
                CardButton.Unlock -> OutlineButton(stringResource(R.string.action_unlock), actions.onUnlock, compact = true)
                CardButton.TryAgain -> OutlineButton(stringResource(R.string.action_try_again), actions.onTryAgain, compact = true)
                CardButton.OpenSettings -> OutlineButton(stringResource(R.string.action_open_settings), actions.onOpenSettings, compact = true)
                null -> Unit
            }
        }
        machine.keyChoices?.let { choices ->
            Column(
                Modifier.fillMaxWidth().padding(start = KuddeSpacing.s16, end = KuddeSpacing.s16, top = KuddeSpacing.s12, bottom = KuddeSpacing.s12),
                verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
            ) {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(choices.title, style = KuddeType.rowName.copy(color = c.fg))
                    BasicText(choices.detail, style = KuddeType.secondary.copy(color = c.dimText))
                }
                ChoiceCard(stringResource(R.string.r_choice_password), choices.passwordText, filled = true, enabled = true) {
                    actions.onKeyChoice(machine.name, KeyChoice.PASSWORD)
                }
                ChoiceCard(stringResource(R.string.r_choice_manual), choices.manualText, filled = false, enabled = true) {
                    actions.onKeyChoice(machine.name, KeyChoice.MANUAL)
                }
                BasicText(choices.note, style = KuddeType.secondary.copy(color = c.dimText))
            }
        }
        machine.link?.let { link ->
            CardRow(link.label, link.detail) {
                when (link.kind) {
                    CardLink.CheckHostKey, CardLink.CompareHostKeys -> actions.onHostKey(machine.name)
                    CardLink.AddPhoneKey -> actions.onAddPhoneKey(machine.name)
                    CardLink.ChangeAddress -> actions.onChangeAddress(machine.name)
                    CardLink.ContinueSetup -> actions.onContinueSetup(machine.name)
                }
            }
        }
        machine.alerts?.let { row ->
            CardRow(stringResource(R.string.alerts_row), row.detail, chevron = false, trailing = {
                row.button?.let { button ->
                    val label = when (button) {
                        AlertsButton.TurnOn -> R.string.alerts_turn_on
                        AlertsButton.TryAgain -> R.string.action_try_again
                        AlertsButton.Allow -> R.string.alerts_allow
                    }
                    OutlineButton(stringResource(label), { actions.onAlerts(button) }, compact = true)
                }
            })
        }
        machine.mute?.let { muted ->
            CardRow(
                stringResource(R.string.alerts_mute),
                stringResource(R.string.alerts_mute_detail),
                chevron = false,
                toggled = muted,
                trailing = { Toggle(muted) },
                onClick = { actions.onMute(machine.name, !muted) },
            )
        }
        machine.test?.let { test ->
            CardRow(stringResource(R.string.alerts_test), test.detail, chevron = false, trailing = {
                OutlineButton(stringResource(R.string.alerts_test_send), { actions.onSendTest(machine.name) }, compact = true)
            })
        }
        // Last on the card; opens a confirm, so no chevron.
        CardRow(stringResource(R.string.machines_remove), null, chevron = false) { actions.onRemove(machine.name) }
    }
}

@Composable
private fun Mark(mark: StatusMark) {
    val c = KuddeTheme.colors
    val dot = Modifier.size(9.dp).clip(CircleShape)
    when (mark) {
        StatusMark.Connected -> Box(dot.background(c.connected))
        StatusMark.Ring -> Box(dot.border(1.5.dp, c.idle, CircleShape))
    }
}

@Composable
private fun StatusLine(machine: MachineCardUi) {
    val c = KuddeTheme.colors
    val text = buildAnnotatedString {
        machine.status.forEachIndexed { i, segment ->
            if (i > 0) append(machine.separator)
            val colour = when (segment.tone) {
                Tone.Muted -> c.muted
                Tone.Warning -> c.working
            }
            withStyle(SpanStyle(color = colour)) { append(segment.text) }
        }
    }
    BasicText(text, style = KuddeType.secondary.copy(color = c.muted))
}

/**
 * A row in a card: label over a dim second line, a chevron when it leads
 * somewhere unless [chevron] says otherwise. A row not [enabled] draws its
 * label in the dim text colour too, and screen readers hear it as disabled.
 */
@Composable
private fun CardRow(
    label: String,
    detail: String?,
    first: Boolean = false,
    /** Null: a chevron exactly when [onClick] is set. */
    chevron: Boolean? = null,
    enabled: Boolean = true,
    /** A switch row: the whole row toggles and screen readers hear its state. */
    toggled: Boolean? = null,
    /** At the row's end: a button or a toggle. */
    trailing: (@Composable () -> Unit)? = null,
    /** The detail's lines at most, the rest cut with an ellipsis. */
    detailMaxLines: Int = Int.MAX_VALUE,
    onClick: (() -> Unit)? = null,
) {
    val c = KuddeTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().height(KuddeBorder.thin).background(c.border))
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    when {
                        onClick == null -> Modifier
                        toggled != null -> Modifier
                            .clickable(role = Role.Switch, onClick = onClick)
                            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(toggled) }
                        else -> Modifier.clickable(role = Role.Button, onClick = onClick)
                    },
                )
                .then(if (enabled) Modifier else Modifier.semantics(mergeDescendants = true) { disabled() })
                .padding(horizontal = KuddeSpacing.s16, vertical = KuddeSpacing.s12),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s2)) {
                BasicText(label, style = KuddeType.settingRow.copy(color = if (enabled) c.fg else c.dimText))
                detail?.let {
                    BasicText(it, style = rowDetail.copy(color = c.dimText), overflow = TextOverflow.Ellipsis, maxLines = detailMaxLines)
                }
            }
            trailing?.invoke()
            if (chevron ?: (onClick != null)) ChevronIcon(Chevron.Right, 14.dp, c.fg)
        }
    }
}

/**
 * The "Working line" dialog: the note, one radio row per theme with its first
 * three words beneath, and Done. A tap on a theme saves it at once (the row
 * behind follows); Done or the scrim closes the dialog.
 */
@Composable
private fun WorkingLineDialog(chosen: VerbTheme, words: List<String>, actions: MachinesActions) {
    // The text box's text as typed, kept while the dialog is open, also
    // across a switch to another choice and back (check 237 L3).
    var draft by remember { mutableStateOf(words.joinToString("\n")) }
    ModalDialog(WorkingLineTexts.DIALOG_TITLE, onDismiss = actions.onCloseWorkingLine) {
        DialogText(WorkingLineTexts.DIALOG_NOTE)
        Column(Modifier.selectableGroup()) {
            for (theme in VerbTheme.entries) ThemeChoice(theme, words, theme == chosen) { actions.onPickWorkingLine(theme) }
        }
        if (chosen == VerbTheme.Own) {
            OwnWordsBox(draft) {
                draft = it
                actions.onWorkingLineWords(it)
            }
        }
        DialogButtons {
            DialogButton(WorkingLineTexts.DONE, actions.onCloseWorkingLine, solid = true)
        }
    }
}

/** A radio row: the theme's name over its sample, the chosen one on the selected background. */
@Composable
private fun ThemeChoice(theme: VerbTheme, own: List<String>, selected: Boolean, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.row)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .then(if (selected) Modifier.background(c.selected) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = KuddeSpacing.s12, vertical = KuddeSpacing.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
    ) {
        Box(
            Modifier
                .size(18.dp)
                .border(if (selected) 5.dp else 1.5.dp, if (selected) c.fg else c.input, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s2)) {
            BasicText(verbThemeName(theme), style = KuddeType.rowName.copy(color = c.fg))
            BasicText(verbThemeSample(theme, own), style = rowDetail.copy(color = c.dimText), overflow = TextOverflow.Ellipsis, maxLines = 2)
        }
    }
}

/**
 * "Your own" words: a text box, one phrase per line, pasting many at once
 * included. The dialog keeps [text] as typed while it is open; each change
 * saves [ownWords] of it at once.
 */
@Composable
private fun OwnWordsBox(text: String, onWords: (String) -> Unit) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.field)
    val style = KuddeType.rowName.copy(color = c.fg)
    Column(verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s4)) {
        BasicTextField(
            value = text,
            onValueChange = onWords,
            textStyle = style,
            cursorBrush = SolidColor(c.fg),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = 160.dp)
                .clip(shape)
                .background(c.hover)
                .border(KuddeBorder.thin, c.border, shape)
                .semantics { contentDescription = WorkingLineTexts.OWN_LABEL },
            decorationBox = { inner ->
                Box(Modifier.padding(horizontal = KuddeSpacing.s12, vertical = KuddeSpacing.s8)) {
                    if (text.isEmpty()) BasicText(WorkingLineTexts.OWN_LABEL, style = style.copy(color = c.dimText))
                    inner()
                }
            },
        )
        BasicText(WorkingLineTexts.OWN_NOTE, style = rowDetail.copy(color = c.dimText))
    }
}
