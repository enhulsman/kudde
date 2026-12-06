package dev.kudde.android.ui.keys

import android.content.res.Resources
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.kudde.android.R
import dev.kudde.android.ui.components.Chevron
import dev.kudde.android.ui.components.ChevronIcon
import dev.kudde.android.ui.components.DialogButton
import dev.kudde.android.ui.components.DialogButtons
import dev.kudde.android.ui.components.DialogNote
import dev.kudde.android.ui.components.DialogText
import dev.kudde.android.ui.components.ErrorText
import dev.kudde.android.ui.components.ModalDialog
import dev.kudde.android.ui.components.ModalPopup
import dev.kudde.android.ui.components.SubScreenTopBar
import dev.kudde.android.ui.components.Toggle
import dev.kudde.android.ui.chat.ChatTextKeysSetting
import dev.kudde.android.ui.terminal.KeyBarPreview
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.LineIconImage
import dev.kudde.android.ui.terminal.MenuPosition
import dev.kudde.android.ui.terminal.TitleBarMenuItem
import dev.kudde.android.ui.terminal.TitleBarMenuPanel
import dev.kudde.android.ui.terminal.keyLabel
import dev.kudde.android.ui.terminal.spokenKey
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeChipShadow
import dev.kudde.android.ui.theme.KuddeColors
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

// The Keys screen (key-bar spec, "A Keys screen arranges the bar"; design D6
// and D8; render keys-screen, design/checkpoints/keys-screen.png). One list:
// the preview of the bar, then each bar row as a header and one list row per
// key (a drag handle, the key and its words, a menu button), the empty target
// for a new row, and the keys to add. Every change goes through KeyBar's
// functions and is kept at once; nothing here reaches a terminal.

// ---- The list and the model --------------------------------------------------

/** One entry of the list's top part, in list order; [key] is the lazy item's key. */
internal sealed interface KeysEntry {
    val key: Any

    data object Preview : KeysEntry {
        override val key: Any get() = "preview"
    }

    /** A bar row's header: zero-based [row] and the places its keys take. */
    data class Header(val row: Int, val places: Int) : KeysEntry {
        override val key: Any get() = "row:$row"
    }

    /** A key of the bar, at zero-based [row] and [index] of [count] keys in that row. */
    data class Key(val id: String, val row: Int, val index: Int, val count: Int) : KeysEntry {
        override val key: Any get() = id
    }

    /** The empty target for a new row, while the bar has fewer than three rows. */
    data object NewRow : KeysEntry {
        override val key: Any get() = "new-row"
    }
}

/** The list's top part for [bar]: the preview, each row's header and keys, then the new-row target. */
internal fun keysEntries(bar: KeyBar): List<KeysEntry> = buildList {
    add(KeysEntry.Preview)
    bar.rows.forEachIndexed { row, keys ->
        add(KeysEntry.Header(row, keys.sumOf(KeyBar::places)))
        keys.forEachIndexed { index, id -> add(KeysEntry.Key(id, row, index, keys.size)) }
    }
    if (bar.rows.size < KeyBar.MAX_ROWS) add(KeysEntry.NewRow)
}

/**
 * One drag step as the list makes it: the entry of [id] is taken out and put
 * back at list index [to] (the library's move), and the model is asked to put
 * the key at the row and place that list position means; the header of a row
 * the drag has emptied means the start of that row. Null when the model
 * refuses, or the place is above the first header or past the list's top part.
 */
internal fun dropAt(bar: KeyBar, id: String, to: Int): KeyBar? {
    val entries = keysEntries(bar).toMutableList()
    val from = entries.indexOfFirst { it is KeysEntry.Key && it.id == id }
    if (from < 0 || to !in entries.indices) return null
    // The header of a row the drag has emptied stands for that row, from above or below.
    (entries[to] as? KeysEntry.Header)?.takeIf { it.places == 0 }?.let { return bar.moveTo(id, it.row, 0) }
    val moving = entries.removeAt(from)
    entries.add(to, moving)
    var row = -1
    var place = 0
    for (entry in entries) {
        when (entry) {
            is KeysEntry.Header -> {
                row = entry.row
                place = 0
            }
            KeysEntry.NewRow -> {
                row = bar.rows.size
                place = 0
            }
            is KeysEntry.Key -> {
                if (entry.id == id) return if (row < 0) null else bar.moveTo(id, row, place)
                place++
            }
            KeysEntry.Preview -> Unit
        }
    }
    return null
}

/** Where [id] sits in [bar]: zero-based row, place, and the row's key count. */
internal fun KeyBar.placeOf(id: String): Triple<Int, Int, Int>? {
    val row = rows.indexOfFirst { id in it }
    if (row < 0) return null
    return Triple(row, rows[row].indexOf(id), rows[row].size)
}

/** The keys listed under "Keys" when not in the bar; ctrl + letter keys come from their own entry. */
internal val listedKeys: List<String> = KeyBar.offered.filter { !it.startsWith("ctrl:") && !isFunctionKey(it) }
internal val functionKeys: List<String> = (1..12).map { "f$it" }

private fun isFunctionKey(id: String) = id.length in 2..3 && id[0] == 'f' && id.drop(1).all(Char::isDigit)

/**
 * The words beside a key: what it is ("Page up"); for a text key what it types and whether
 * it presses Enter ("Types /clear, then Enter"); the keyboard key's reason to stay.
 */
internal fun keyWords(id: String, bar: KeyBar, res: Resources): String = when (id) {
    KeyBar.KEYBOARD -> res.getString(R.string.keys_keyboard_stays)
    "esc" -> res.getString(R.string.keys_word_esc)
    "arrows" -> res.getString(R.string.keys_word_arrows)
    else -> bar.text(id)?.let { res.getString(if (it.enter) R.string.keys_text_words_enter else R.string.keys_text_words, it.text) }
        ?: spokenKey(id, null, res)
}

/** The key's name as a key row reads it: its spoken name, but plain "Escape" (it interrupts nothing here). */
internal fun keyName(id: String, bar: KeyBar, res: Resources): String =
    if (id == "esc") res.getString(R.string.keys_word_esc) else spokenKey(id, bar.text(id), res)

/** A key row as a screen reader reads it: "Tilde. Row 1, key 9 of 9". */
internal fun keyRowSpoken(id: String, bar: KeyBar, res: Resources): String? {
    val (row, index, count) = bar.placeOf(id) ?: return null
    return res.getString(R.string.keys_row_spoken, keyName(id, bar, res), row + 1, index + 1, count)
}

/** The Machines row's second line: "2 rows, 18 keys"; "1 row, 1 key" for the keyboard key alone. */
fun keysRowDetail(res: Resources, bar: KeyBar): String {
    val rows = bar.rows.size
    val keys = bar.rows.sumOf { it.size }
    return res.getString(
        R.string.machines_keys_detail,
        res.getQuantityString(R.plurals.machines_keys_rows, rows, rows),
        res.getQuantityString(R.plurals.machines_keys_count, keys, keys),
    )
}

/** Why a text key cannot be saved, and under which field: null when it can. */
data class TextKeyError(val onLabel: Boolean, val message: Int)

internal fun textKeyError(label: String, text: String): TextKeyError? {
    val trimmed = label.trim()
    return when {
        trimmed.isEmpty() -> TextKeyError(true, R.string.keys_error_label)
        trimmed.codePointCount(0, trimmed.length) > 6 -> TextKeyError(true, R.string.keys_error_label_long)
        !KeyBar.oneLine(trimmed) -> TextKeyError(true, R.string.keys_error_one_line)
        text.isEmpty() -> TextKeyError(false, R.string.keys_error_text)
        KeyBar.validatedText(1, trimmed, text, false) == null -> TextKeyError(false, R.string.keys_error_one_line)
        else -> null
    }
}

/** The text field keeps at most [max] code points of what is typed or pasted. */
internal fun capCodePoints(text: String, max: Int = MAX_TEXT): String =
    if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))

private const val MAX_TEXT = 200

// ---- State -----------------------------------------------------------------------

/** An open dialog on the Keys screen. */
sealed interface KeysDialog {
    /** Making ([id] null) or editing a text key; the fields as typed. */
    class Text(val id: Int?, label: String = "", text: String = "", enter: Boolean = false) : KeysDialog {
        var label by mutableStateOf(label)
        var text by mutableStateOf(text)
        var enter by mutableStateOf(enter)
        var error by mutableStateOf<TextKeyError?>(null)
    }

    class DeleteText(val id: Int, val label: String, val editing: Text) : KeysDialog

    class Ctrl(letter: String = "") : KeysDialog {
        var letter by mutableStateOf(letter)
    }

    data object Reset : KeysDialog
}

/**
 * What the screen holds besides the stored bar: the bar as it stands during a
 * drag ([draft], with an emptied row kept until the lift), the key being
 * dragged, the key whose menu is open and the open dialog. Screenshots preset it.
 */
@Stable
class KeysScreenState(menu: String? = null, dialog: KeysDialog? = null) {
    var draft by mutableStateOf<KeyBar?>(null)

    /** A move from the menu or an action, shown until the stored bar comes back with it. */
    var echo by mutableStateOf<KeyBar?>(null)
    var dragging by mutableStateOf<String?>(null)
    var menu by mutableStateOf(menu)
    var dialog by mutableStateOf(dialog)
}

// ---- Screen ---------------------------------------------------------------------

/** The screen fed by the phone's stored bar; every change is stored at once. */
@Composable
fun KeysRoute(setting: KeyBarSetting, chatKeys: ChatTextKeysSetting, onBack: () -> Unit) {
    val bar by setting.bar.collectAsState()
    val showInChat by chatKeys.on.collectAsState()
    KeysScreen(bar, setting::save, onBack, chatKeys = showInChat, onChatKeys = chatKeys::set)
}

// Sizes from the render's .keys-editor rules without a token of their own.
private val caption = KuddeType.sectionHeader.copy(fontSize = 13.sp)
private val words = KuddeType.secondary.copy(lineHeight = 1.35.em)
private val rowText = KuddeType.settingRow
private val TargetSize = 48.dp
private val LiftedShape = RoundedCornerShape(KuddeRadius.row)

/**
 * [bar] is the stored bar and [onChange] stores a new one. [announce] speaks a
 * key's new place after a move (null: the view's announcement); [notify] says
 * the bar is full (null: a toast).
 */
@Composable
fun KeysScreen(
    bar: KeyBar,
    onChange: (KeyBar) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    state: KeysScreenState = remember { KeysScreenState() },
    listState: LazyListState = rememberLazyListState(),
    announce: ((String) -> Unit)? = null,
    notify: ((String) -> Unit)? = null,
    /** "Show text keys in the chat" and its change (compose-shortcuts), the last card of the screen. */
    chatKeys: Boolean = true,
    onChatKeys: (Boolean) -> Unit = {},
) {
    val c = KuddeTheme.colors
    val view = LocalView.current
    val context = LocalContext.current
    val res = context.resources
    val shown = state.draft ?: state.echo ?: bar
    // The stored bar caught up (or changed otherwise): it is what shows.
    LaunchedEffect(bar) { state.echo = null }
    // Handlers outlive the composition that made them (a drag's gesture, a remembered click):
    // they read the bar and the store through these, never a captured copy.
    val current by rememberUpdatedState(shown)
    val stored by rememberUpdatedState(bar)
    val store by rememberUpdatedState(onChange)
    val say: (String) -> Unit = announce ?: { view.announceForAccessibility(it) }
    val full: () -> Unit = {
        val text = res.getString(R.string.keys_full)
        notify?.invoke(text) ?: Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val id = from.key as? String ?: return@rememberReorderableLazyListState
        val next = dropAt(current, id, to.index) ?: return@rememberReorderableLazyListState
        state.draft = next
        // Kept at once, so a drag cut short by a call or a lock leaves the bar as it last showed.
        store(next.endDrag())
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    val entries = keysEntries(shown)
    val dragging = state.dragging
    /** Whether the dragged key may land at list index [index]: the model decides every step. */
    fun accepts(index: Int): Boolean = dragging == null || dropAt(shown, dragging, index) != null

    // A key's new place, said once the list has been laid out with the key in view.
    var speech by remember { mutableStateOf<Speech?>(null) }
    LaunchedEffect(speech) {
        val words = speech ?: return@LaunchedEffect
        withFrameNanos {}
        say(words.text)
        speech = null
    }

    fun act(id: String, action: KeyBarAction) {
        val now = current
        val next = when (action) {
            KeyBarAction.Up -> now.moveUp(id)
            KeyBarAction.Down -> now.moveDown(id)
            is KeyBarAction.ToRow -> now.moveToRow(id, action.row)
            KeyBarAction.NewRow -> now.moveToNewRow(id)
            KeyBarAction.Remove -> now.remove(id)
            KeyBarAction.Edit -> {
                now.text(id)?.let { state.dialog = KeysDialog.Text(it.id, it.label, it.text, it.enter) }
                null
            }
        } ?: return
        if (action != KeyBarAction.Remove) {
            // Shown at once with the scroll that keeps the key in view, in one frame: the key's
            // row stays the same node, so a screen reader's focus stays on it (report 166 M2).
            state.echo = next
            revealAt(listState, now, next, id)
        }
        store(next)
        if (action != KeyBarAction.Remove) {
            next.placeOf(id)?.let { (row, index, count) ->
                speech = Speech(res.getString(R.string.keys_moved_spoken, row + 1, index + 1, count))
            }
        }
    }

    fun add(id: String): Boolean {
        val next = current.add(id)
        if (next == null) {
            full()
            return false
        }
        store(next)
        return true
    }

    Box(modifier.fillMaxSize().background(c.chrome)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            SubScreenTopBar(stringResource(R.string.keys_title), stringResource(R.string.back), onBack)
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(entries, key = { it.key }) { entry ->
                    when (entry) {
                        KeysEntry.Preview -> KeyBarPreview(shown)
                        // A row a drag has just emptied keeps its header as a target, so the
                        // key can go back before the lift (report 166 M3); dropAt reads it as
                        // the row itself. Other headers are passed, not dropped on.
                        is KeysEntry.Header -> if (entry.places == 0) {
                            ReorderableItem(reorder, key = entry.key, enabled = accepts(entries.indexOf(entry))) {
                                RowHeader(entry.row, entry.places)
                            }
                        } else {
                            RowHeader(entry.row, entry.places)
                        }
                        is KeysEntry.Key -> ReorderableItem(reorder, key = entry.id,
                            enabled = entry.id == dragging || accepts(entries.indexOf(entry))) { lifted ->
                            KeyListRow(
                                entry, shown, lifted, res,
                                menuOpen = state.menu == entry.id,
                                onMenu = { state.menu = if (it) entry.id else null },
                                onAction = { act(entry.id, it) },
                                handle = Modifier.draggableHandle(
                                    onDragStarted = {
                                        state.menu = null
                                        state.draft = state.draft ?: stored
                                        state.dragging = entry.id
                                    },
                                    onDragStopped = {
                                        val last = state.draft
                                        state.dragging = null
                                        state.draft = null
                                        // An emptied row goes when the finger lifts, not under it.
                                        if (last != null) store(last.endDrag())
                                    },
                                ),
                            )
                        }
                        KeysEntry.NewRow -> ReorderableItem(reorder, key = entry.key,
                            enabled = accepts(entries.indexOf(entry))) {
                            NewRowTarget(shown.rows.size)
                        }
                    }
                }
                item(key = "add") {
                    AddLists(
                        shown, res,
                        onAdd = ::add,
                        onCtrl = { state.dialog = KeysDialog.Ctrl() },
                        onNewText = { state.dialog = KeysDialog.Text(null) },
                        onReset = { state.dialog = KeysDialog.Reset },
                        chatKeys = chatKeys,
                        onChatKeys = onChatKeys,
                    )
                }
            }
        }
        when (val dialog = state.dialog) {
            is KeysDialog.Text -> TextKeyDialog(dialog, shown, onChange, full) { state.dialog = it }
            is KeysDialog.DeleteText -> ModalDialog(
                stringResource(R.string.keys_delete_title, dialog.label),
                onDismiss = { state.dialog = dialog.editing },
            ) {
                DialogText(stringResource(R.string.keys_delete_body))
                DialogButtons {
                    DialogButton(stringResource(R.string.cancel), { state.dialog = dialog.editing })
                    DialogButton(stringResource(R.string.keys_delete), {
                        current.deleteText(dialog.id)?.let(store)
                        state.dialog = null
                    }, solid = true)
                }
            }
            is KeysDialog.Ctrl -> CtrlDialog(dialog, shown, onAdd = ::add) { state.dialog = null }
            KeysDialog.Reset -> ModalDialog(stringResource(R.string.keys_reset_title), onDismiss = { state.dialog = null }) {
                DialogText(stringResource(R.string.keys_reset_body))
                DialogButtons {
                    DialogButton(stringResource(R.string.cancel), { state.dialog = null })
                    DialogButton(stringResource(R.string.keys_reset_button), {
                        store(current.reset())
                        state.dialog = null
                    }, solid = true)
                }
            }
            null -> Unit
        }
    }
}

// ---- The bar as a list ------------------------------------------------------------

/** A bar row's header (.keys-row-header): "Row 1" with "7 of 9 places" at its end; a heading. */
@Composable
private fun RowHeader(row: Int, places: Int, modifier: Modifier = Modifier) {
    val c = KuddeTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { heading() }
            .padding(start = 20.dp, end = 20.dp, top = KuddeSpacing.s14, bottom = KuddeSpacing.s8),
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s8),
        verticalAlignment = Alignment.Bottom,
    ) {
        BasicText(stringResource(R.string.keys_row_header, row + 1), Modifier.weight(1f), style = caption.copy(color = c.muted))
        BasicText(stringResource(R.string.keys_row_places, places), style = caption.copy(color = c.muted))
    }
}

/**
 * One key of the bar (.keys-edit-row): the handle, the key in the terminal
 * type and its words, the menu button. One screen reader stop: its name and
 * place, with the menu's items as its actions; handle and button are silent.
 */
@Composable
private fun KeyListRow(
    entry: KeysEntry.Key,
    bar: KeyBar,
    lifted: Boolean,
    res: Resources,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onAction: (KeyBarAction) -> Unit,
    handle: Modifier,
) {
    val c = KuddeTheme.colors
    val id = entry.id
    val items = bar.actions(id).map { action -> actionLabel(action, res) to action }
    val spoken = keyRowSpoken(id, bar, res).orEmpty()
    Row(
        Modifier
            .padding(horizontal = if (lifted) 10.dp else KuddeLayout.screenPaddingX)
            .fillMaxWidth()
            .then(
                if (lifted) {
                    Modifier.dropShadow(LiftedShape, KuddeChipShadow).background(c.raised, LiftedShape)
                        .border(KuddeBorder.thin, c.border, LiftedShape)
                } else {
                    Modifier.cardSegment(first = entry.index == 0, last = entry.index == entry.count - 1, c)
                },
            )
            .heightIn(min = TargetSize)
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                customActions = items.map { (label, action) ->
                    CustomAccessibilityAction(label) {
                        onAction(action)
                        true
                    }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(TargetSize).testTag("handle:$id").then(handle),
            contentAlignment = Alignment.Center,
        ) { Grip(c.dim) }
        KeyDisplay(
            id, keyWords(id, bar, res), bar,
            Modifier.weight(1f).padding(vertical = KuddeSpacing.s8, horizontal = KuddeSpacing.s4),
            silent = true,
        )
        Box {
            var tip by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .size(TargetSize)
                    .clip(RoundedCornerShape(KuddeRadius.button))
                    .background(if (menuOpen) c.selected else Color.Transparent)
                    .testTag("menu:$id")
                    // A tap, not a semantics click: the row's actions are the reader's way in.
                    // A long press shows the button's tooltip while the finger stays.
                    .pointerInput(id) {
                        detectTapGestures(
                            onPress = {
                                tryAwaitRelease()
                                tip = false
                            },
                            onLongPress = { tip = true },
                            onTap = { onMenu(true) },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) { LineIconImage(LineIcon.More, if (menuOpen) c.fg else c.muted, 22.dp) }
            if (tip && !menuOpen) {
                val name = bar.text(id)?.label ?: keyName(id, bar, res)
                Tooltip(stringResource(R.string.keys_menu_button, name))
            }
            if (menuOpen) {
                val density = LocalDensity.current
                val position = remember(density) { KeyMenuPosition(density) }
                ModalPopup(popupPositionProvider = position, onDismissRequest = { onMenu(false) }, shadowRoom = MenuShadowRoom) {
                    TitleBarMenuPanel(items.map { (label, action) -> TitleBarMenuItem(label, null, onClick = { onAction(action) }) }) { item ->
                        onMenu(false)
                        item.onClick()
                    }
                }
            }
        }
    }
}

/** Words to say once the list shows the moved key; a new one each time, the same words included. */
private class Speech(val text: String)

/**
 * Keeps [id] in view across a move from [before] to [after]: when its new slot (just after
 * the entry before it) would not lie wholly in the viewport, the list is asked to put that
 * entry at its top on the next layout, the one that shows the move.
 */
private fun revealAt(list: LazyListState, before: KeyBar, after: KeyBar, id: String) {
    val entries = keysEntries(after)
    val index = entries.indexOfFirst { it is KeysEntry.Key && it.id == id }
    if (index < 1) return
    val info = list.layoutInfo
    val items = info.visibleItemsInfo
    val self = items.firstOrNull { it.key == id }
    val prev = items.firstOrNull { it.key == entries[index - 1].key }
    val fits = self != null && prev != null && prev.offset >= info.viewportStartOffset && run {
        // Leaving a place above the entry before it, the key's own height closes up first.
        val end = prev.offset + prev.size + if (self.index > prev.index) self.size else 0
        end <= info.viewportEndOffset
    }
    if (!fits) list.requestScrollToItem(index - 1)
}

/**
 * The key menu's place: under its button as the title bar's menu ([MenuPosition]), above
 * the button when there is no room below, and always inside the window (report 166 M1).
 */
private class KeyMenuPosition(private val density: Density) : PopupPositionProvider {
    private val under = MenuPosition(density)

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val placed = under.calculatePosition(anchorBounds, windowSize, layoutDirection, popupContentSize)
        with(density) {
            val room = MenuShadowRoom.roundToPx()
            val panel = popupContentSize.height - 2 * room
            val gap = 6.dp.roundToPx()
            val top = if (placed.y + room + panel <= windowSize.height) placed.y + room else anchorBounds.top - gap - panel
            val kept = top.coerceIn(0, (windowSize.height - panel).coerceAtLeast(0))
            return IntOffset(placed.x, kept - room)
        }
    }
}

private val MenuShadowRoom = 24.dp

/** The tooltip (Texts: "Move or remove %s"): the menu's popover, above its button, inside the window. */
@Composable
private fun Tooltip(text: String) {
    val c = KuddeTheme.colors
    val density = LocalDensity.current
    val shape = RoundedCornerShape(KuddeRadius.button)
    val position = remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val gap = with(density) { 6.dp.roundToPx() }
                val x = (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                val above = anchorBounds.top - gap - popupContentSize.height
                val y = if (above >= 0) above else anchorBounds.bottom + gap
                return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
            }
        }
    }
    Popup(popupPositionProvider = position, properties = PopupProperties(focusable = false)) {
        BasicText(
            text,
            Modifier
                .widthIn(max = 280.dp)
                .clip(shape)
                .background(c.popover)
                .border(KuddeBorder.thin, c.border, shape)
                .padding(horizontal = KuddeSpacing.s12, vertical = KuddeSpacing.s8),
            style = KuddeType.secondary.copy(color = c.fg),
        )
    }
}

private fun actionLabel(action: KeyBarAction, res: Resources): String = when (action) {
    KeyBarAction.Up -> res.getString(R.string.keys_move_up)
    KeyBarAction.Down -> res.getString(R.string.keys_move_down)
    is KeyBarAction.ToRow -> res.getString(R.string.keys_move_to_row, action.row + 1)
    KeyBarAction.NewRow -> res.getString(R.string.keys_move_new_row)
    KeyBarAction.Remove -> res.getString(R.string.keys_remove)
    KeyBarAction.Edit -> res.getString(R.string.keys_edit)
}

/**
 * The key in the terminal type (an icon for keyboard, compose and arrows),
 * then its words. A screen reader hears the words only, unless [readLabel]
 * (a text key's own label); a [silent] one is read by its row instead.
 */
@Composable
private fun KeyDisplay(
    id: String,
    line: String,
    bar: KeyBar,
    modifier: Modifier = Modifier,
    readLabel: Boolean = false,
    silent: Boolean = false,
) {
    val c = KuddeTheme.colors
    val scale = LocalDensity.current.fontScale
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.widthIn(min = 48.dp * scale).then(if (readLabel && !silent) Modifier else Modifier.clearAndSetSemantics {}),
            contentAlignment = Alignment.CenterStart,
        ) {
            val icon = when (id) {
                KeyBar.KEYBOARD -> LineIcon.Keyboard
                "compose" -> LineIcon.Pen
                "arrows" -> LineIcon.Arrows
                else -> null
            }
            if (icon != null) {
                LineIconImage(icon, c.fg, 18.dp)
            } else {
                BasicText(keyLabel(id, bar.text(id)), style = KuddeType.keysRow.copy(color = c.fg))
            }
        }
        BasicText(line, Modifier.weight(1f).then(if (silent) Modifier.clearAndSetSemantics {} else Modifier), style = words.copy(color = c.muted))
    }
}

/** The six-dot grip (render's gripIcon, 24-unit viewBox), 24 dp, in the dim colour. */
@Composable
private fun Grip(color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        for (x in listOf(9f, 15f)) for (y in listOf(5f, 12f, 19f)) {
            drawCircle(color, radius = 1.5f * unit, center = Offset(x * unit, y * unit))
        }
    }
}

/**
 * Machines' card (.mcard) drawn piece by piece: each key row is one lazy item,
 * so each draws its part of the card's fill and border, the first and last
 * with the card's round corners, and a divider above every row but the first.
 */
private fun Modifier.cardSegment(first: Boolean, last: Boolean, c: KuddeColors): Modifier = drawBehind {
    val radius = KuddeRadius.machineCard.toPx()
    val stroke = KuddeBorder.thin.toPx()
    val reach = radius * 2 + stroke
    val top = if (first) 0f else -reach
    val bottom = if (last) size.height else size.height + reach
    clipRect {
        drawRoundRect(c.popover, Offset(0f, top), Size(size.width, bottom - top), CornerRadius(radius))
        drawRoundRect(
            c.border, Offset(stroke / 2, top + stroke / 2), Size(size.width - stroke, bottom - top - stroke),
            CornerRadius(radius - stroke / 2), style = Stroke(stroke),
        )
        if (!first) drawRect(c.border, Offset.Zero, Size(size.width, stroke))
    }
}

/** The empty target for the next row (.keys-target): its header, and its line, in a dashed border. */
@Composable
private fun NewRowTarget(row: Int) {
    val c = KuddeTheme.colors
    val shape = KuddeRadius.machineCard
    Column(
        Modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = KuddeSpacing.s14)
            .fillMaxWidth()
            .drawBehind {
                val stroke = KuddeBorder.thin.toPx()
                drawRoundRect(
                    c.border, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke),
                    CornerRadius(shape.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * stroke, 3 * stroke))),
                )
            }
            .padding(horizontal = KuddeSpacing.s16, vertical = KuddeSpacing.s12),
        verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s6),
    ) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s8),
        ) {
            BasicText(stringResource(R.string.keys_row_header, row + 1), Modifier.weight(1f), style = caption.copy(color = c.muted))
            BasicText(stringResource(R.string.keys_row_places, 0), style = caption.copy(color = c.muted))
        }
        BasicText(stringResource(R.string.keys_new_row), style = caption.copy(fontWeight = KuddeType.secondary.fontWeight, color = c.muted))
    }
}

// ---- Keys to add -----------------------------------------------------------------

@Composable
private fun AddLists(
    bar: KeyBar,
    res: Resources,
    onAdd: (String) -> Boolean,
    onCtrl: () -> Unit,
    onNewText: () -> Unit,
    onReset: () -> Unit,
    chatKeys: Boolean,
    onChatKeys: (Boolean) -> Unit,
) {
    val c = KuddeTheme.colors
    val inBar = bar.rows.flatten().toSet()
    Column {
        BasicText(
            stringResource(R.string.keys_add),
            Modifier.semantics { heading() }.padding(start = 20.dp, end = 20.dp, top = KuddeSpacing.s14, bottom = KuddeSpacing.s8),
            style = KuddeType.screenTitle.copy(color = c.fg, letterSpacing = 0.sp),
        )
        AddCaption(stringResource(R.string.keys_group_keys))
        AddCard {
            listedKeys.filter { it !in inBar }.forEachIndexed { i, id ->
                AddRow(first = i == 0, onClick = { onAdd(id) }) { KeyDisplay(id, keyWords(id, bar, res), bar, Modifier.weight(1f)) }
            }
            AddRow(first = listedKeys.all { it in inBar }, onClick = onCtrl) { RowLabel(stringResource(R.string.keys_ctrl_letter), Modifier.weight(1f)) }
        }
        val functions = functionKeys.filter { it !in inBar }
        if (functions.isNotEmpty()) {
            AddCaption(stringResource(R.string.keys_group_function))
            AddCard {
                functions.forEachIndexed { i, id ->
                    AddRow(first = i == 0, onClick = { onAdd(id) }) { KeyDisplay(id, keyWords(id, bar, res), bar, Modifier.weight(1f)) }
                }
            }
        }
        AddCaption(stringResource(R.string.keys_group_text))
        AddCard {
            val saved = bar.texts.filter { it.keyId !in inBar }
            saved.forEachIndexed { i, text ->
                AddRow(first = i == 0, onClick = { onAdd(text.keyId) }) {
                    KeyDisplay(text.keyId, text.text, bar, Modifier.weight(1f), readLabel = true)
                }
            }
            val atLimit = bar.texts.size >= KeyBar.MAX_TEXTS
            AddRow(first = saved.isEmpty(), onClick = onNewText.takeUnless { atLimit }) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s2)) {
                    RowLabel(stringResource(R.string.keys_new_text), dim = atLimit)
                    if (atLimit) BasicText(stringResource(R.string.keys_text_limit), style = words.copy(color = c.dimText))
                }
            }
        }
        AddCard {
            AddRow(first = true, onClick = onReset) { RowLabel(stringResource(R.string.keys_reset), Modifier.weight(1f)) }
        }
        AddCard { ChatKeysSwitch(chatKeys, onChatKeys) }
        Spacer(Modifier.height(KuddeSpacing.s24))
    }
}

/**
 * "Show text keys in the chat" with its detail line (render chatTextKeySetting):
 * the whole row toggles, and a screen reader hears it as a switch with its state.
 */
@Composable
private fun ChatKeysSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = KuddeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TargetSize)
            .clickable(role = Role.Switch) { onChange(!on) }
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(on) }
            .padding(horizontal = KuddeSpacing.s16, vertical = KuddeSpacing.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s2)) {
            RowLabel(stringResource(R.string.keys_chat_switch))
            BasicText(stringResource(R.string.keys_chat_switch_detail), style = words.copy(color = c.muted))
        }
        Toggle(on)
    }
}

@Composable
private fun AddCaption(text: String) {
    BasicText(
        text,
        Modifier.semantics { heading() }.padding(start = 20.dp, end = 20.dp, top = KuddeSpacing.s14, bottom = KuddeSpacing.s8),
        style = caption.copy(color = KuddeTheme.colors.muted),
    )
}

@Composable
private fun AddCard(content: @Composable ColumnScope.() -> Unit) {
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
private fun RowLabel(text: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    val c = KuddeTheme.colors
    BasicText(text, modifier, style = rowText.copy(color = if (dim) c.dimText else c.fg))
}

/**
 * A row of the add lists (.keys-add .mrow): the whole row is the target, a
 * chevron at its end. Without [onClick] it is unavailable: dim, no chevron,
 * heard as disabled.
 */
@Composable
private fun AddRow(first: Boolean, onClick: (() -> Unit)?, content: @Composable RowScope.() -> Unit) {
    val c = KuddeTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().height(KuddeBorder.thin).background(c.border))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TargetSize)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier.semantics(mergeDescendants = true) { disabled() }
                    },
                )
                .padding(horizontal = KuddeSpacing.s16, vertical = KuddeSpacing.s8),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            content()
            if (onClick != null) ChevronIcon(Chevron.Right, 14.dp, c.muted)
        }
    }
}

// ---- Dialogs ---------------------------------------------------------------------

@Composable
private fun TextKeyDialog(
    dialog: KeysDialog.Text,
    bar: KeyBar,
    onChange: (KeyBar) -> Unit,
    full: () -> Unit,
    onDialog: (KeysDialog?) -> Unit,
) {
    val c = KuddeTheme.colors
    val res = LocalContext.current.resources
    val error = dialog.error
    ModalDialog(stringResource(R.string.keys_text_title), onDismiss = { onDialog(null) }) {
        DialogField(
            stringResource(R.string.keys_label), dialog.label,
            onValue = {
                dialog.label = it
                dialog.error = null
            },
            error = error?.takeIf { it.onLabel }?.let { res.getString(it.message) },
        )
        DialogField(
            stringResource(R.string.keys_text_to_type), dialog.text,
            onValue = {
                dialog.text = capCodePoints(it)
                dialog.error = null
            },
            error = error?.takeUnless { it.onLabel }?.let { res.getString(it.message) },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TargetSize)
                .clickable(role = Role.Switch) { dialog.enter = !dialog.enter }
                .semantics(mergeDescendants = true) { toggleableState = ToggleableState(dialog.enter) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(stringResource(R.string.keys_press_enter), Modifier.weight(1f), style = KuddeType.body.copy(color = c.fg))
            Toggle(dialog.enter)
        }
        DialogNote(stringResource(R.string.keys_plain_text_note))
        DialogButtons {
            val editing = dialog.id
            if (editing != null) {
                DialogButton(stringResource(R.string.keys_delete), {
                    onDialog(KeysDialog.DeleteText(editing, bar.texts.first { it.id == editing }.label, dialog))
                })
            }
            DialogButton(stringResource(R.string.cancel), { onDialog(null) })
            DialogButton(stringResource(R.string.keys_save), {
                val problem = textKeyError(dialog.label, dialog.text)
                if (problem != null) {
                    dialog.error = problem
                    return@DialogButton
                }
                val saved = bar.saveText(editing, dialog.label, dialog.text, dialog.enter) ?: return@DialogButton
                if (editing != null) {
                    onChange(saved)
                } else {
                    // A new key goes into the bar too, where there is room; it is kept either way.
                    val made = saved.texts.first { new -> bar.texts.none { it.id == new.id } }
                    val placed = saved.add(made.keyId)
                    onChange(placed ?: saved)
                    if (placed == null) full()
                }
                onDialog(null)
            }, solid = true)
        }
    }
}

@Composable
private fun CtrlDialog(dialog: KeysDialog.Ctrl, bar: KeyBar, onAdd: (String) -> Boolean, onClose: () -> Unit) {
    // One ASCII letter once trimmed, a capital as its letter (the key shows `^R`); nothing
    // that only lowercases to one, as the Kelvin sign does to k (report 166 L5).
    val id = KeyBar.ctrlId(dialog.letter.trim().let { if (it.length == 1 && it[0] in 'A'..'Z') it.lowercase() else it })
    val already = id != null && bar.rows.any { id in it }
    ModalDialog(stringResource(R.string.keys_ctrl_letter), onDismiss = onClose) {
        DialogField(
            stringResource(R.string.keys_letter), dialog.letter,
            onValue = { dialog.letter = it },
            error = if (already) stringResource(R.string.keys_already) else null,
        )
        DialogButtons {
            DialogButton(stringResource(R.string.cancel), onClose)
            DialogButton(
                stringResource(R.string.keys_add_button),
                { if (id != null && !already && onAdd(id)) onClose() },
                solid = true,
                enabled = id != null && !already,
            )
        }
    }
}

/** The add-machine screen's field: its label, the field on the canvas colour, an error under it. */
@Composable
private fun DialogField(label: String, value: String, onValue: (String) -> Unit, error: String?) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.field)
    val fieldText = KuddeType.body.copy(fontSize = 16.sp, lineHeight = 1.45.em)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(label, style = KuddeType.body.copy(color = c.muted))
        BasicTextField(
            value, onValue,
            Modifier.fillMaxWidth().semantics { if (error != null) error(error) },
            textStyle = fieldText.copy(color = c.fg),
            singleLine = true,
            cursorBrush = SolidColor(c.fg),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().background(c.canvas, shape)
                        .border(KuddeBorder.thin, if (error != null) c.blocked else c.input, shape)
                        .padding(KuddeBorder.thin).padding(horizontal = KuddeSpacing.s14, vertical = KuddeSpacing.s12),
                ) { inner() }
            },
        )
        error?.let { ErrorText(it) }
    }
}
