package dev.kudde.android.ui.rename

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import dev.kudde.android.R
import dev.kudde.android.ui.chat.NOT_CONNECTED
import dev.kudde.android.ui.components.DialogButton
import dev.kudde.android.ui.components.DialogButtons
import dev.kudde.android.ui.components.DialogNote
import dev.kudde.android.ui.components.ErrorText
import dev.kudde.android.ui.components.ModalDialog
import dev.kudde.android.ui.components.ModalPopup
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.TitleBarMenuItem
import dev.kudde.android.ui.terminal.TitleBarMenuPanel
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import kotlinx.coroutines.launch

// The rename menus and dialog (rename-from-phone, #44; the approved texts in
// proposal.md "Texts, word for word"): "Rename" in the title bar's menu for a
// terminal in a pane and in a long press's menu on a tab or space, each spoken
// as its dialog's title; the dialog per kind, drawn in the screen's own
// composition as the other dialogs are.

/** The dialog's title, which is also how TalkBack reads the menu item: "Rename pane", "Rename tab", "Rename space". */
@Composable
fun renameTitle(kind: RenameKind): String = stringResource(
    when (kind) {
        RenameKind.Pane -> R.string.rename_pane
        RenameKind.Tab -> R.string.rename_tab
        RenameKind.Space -> R.string.rename_space
    },
)

/** What an empty name means for [kind]. */
@Composable
private fun renameNote(kind: RenameKind): String = stringResource(
    when (kind) {
        RenameKind.Pane -> R.string.rename_note_pane
        RenameKind.Tab -> R.string.rename_note_tab
        RenameKind.Space -> R.string.rename_note_space
    },
)

/** "Rename" as a menu item, read as the dialog it opens ([renameTitle]). */
@Composable
fun renameMenuItem(kind: RenameKind, onClick: () -> Unit) =
    TitleBarMenuItem(stringResource(R.string.rename), LineIcon.Pen, spoken = renameTitle(kind), onClick = onClick)

/**
 * The long press's menu on a tab or space: one item, "Rename" ([renameMenuItem]),
 * in its own window under the pressed row, as the title bar's menu is drawn.
 * Place it inside the row: the row is its anchor. A tap outside and Back close it.
 */
@Composable
fun RenameMenu(open: MutableState<Boolean>, kind: RenameKind, onRename: () -> Unit) {
    if (!open.value) return
    val density = LocalDensity.current
    val position = remember(density) { UnderRow(density) }
    val item = renameMenuItem(kind) {
        open.value = false
        onRename()
    }
    ModalPopup(popupPositionProvider = position, onDismissRequest = { open.value = false }, shadowRoom = ShadowRoom) {
        TitleBarMenuPanel(listOf(item)) { it.onClick() }
    }
}

/** The room the panel's shadow takes around it, as in the title bar's menu. */
private val ShadowRoom = 24.dp

/** Where the menu's window puts it: [underRow] less the shadow's room around the panel. */
private class UnderRow(private val density: Density) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val room = with(density) { ShadowRoom.roundToPx() }
        val panel = IntSize(popupContentSize.width - 2 * room, popupContentSize.height - 2 * room)
        val at = underRow(anchorBounds, windowSize, panel, density)
        return IntOffset(at.x - room, at.y - room)
    }
}

/**
 * The long press's menu panel's top left: 16 dp in from the row's left edge, 4 dp under
 * the row, or 4 dp above it when there is no room below; kept inside the window's width.
 */
internal fun underRow(anchor: IntRect, window: IntSize, panel: IntSize, density: Density): IntOffset = with(density) {
    val gap = 4.dp.roundToPx()
    val x = (anchor.left + 16.dp.roundToPx()).coerceIn(0, (window.width - panel.width).coerceAtLeast(0))
    val below = anchor.bottom + gap
    val y = if (below + panel.height <= window.height) below else anchor.top - gap - panel.height
    IntOffset(x, y)
}

/**
 * The rename dialog of [state], while it is open: its title per kind, the
 * field with the current name filled in, the note on an empty name, the
 * problem's text after a refused rename, Cancel and Rename. Rename is disabled
 * while the cleaned text equals the current name; an empty name is allowed.
 */
@Composable
fun RenameDialog(state: RenameDialogState) {
    val ask = state.ask ?: return
    val c = KuddeTheme.colors
    val scope = rememberCoroutineScope()
    val title = renameTitle(ask.kind)
    BackHandler(onBack = state::close)
    val submit: () -> Unit = { if (state.canRename) scope.launch { state.submit() } }
    ModalDialog(title, onDismiss = state::close) {
        val focus = remember { FocusRequester() }
        val shape = RoundedCornerShape(KuddeRadius.field)
        val fieldText = KuddeType.body.copy(fontSize = 16.sp, lineHeight = 1.45.em, color = c.fg)
        BasicTextField(
            state.text, { state.text = it },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = title },
            enabled = !state.busy,
            textStyle = fieldText,
            singleLine = true,
            cursorBrush = SolidColor(c.fg),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().background(c.canvas, shape)
                        .border(KuddeBorder.thin, c.input, shape)
                        .padding(KuddeBorder.thin).padding(horizontal = KuddeSpacing.s14, vertical = KuddeSpacing.s12),
                ) { inner() }
            },
        )
        if (state.focusField) LaunchedEffect(ask) { focus.requestFocus() }
        DialogNote(renameNote(ask.kind))
        state.problem?.let { problem ->
            ErrorText(
                when (problem) {
                    RenameProblem.DeskKeptChanging -> stringResource(R.string.rename_desk_kept_changing)
                    RenameProblem.NotConnected -> NOT_CONNECTED
                },
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        DialogButtons {
            DialogButton(stringResource(R.string.cancel), state::close)
            DialogButton(stringResource(R.string.rename), submit, solid = true, enabled = state.canRename)
        }
    }
}
