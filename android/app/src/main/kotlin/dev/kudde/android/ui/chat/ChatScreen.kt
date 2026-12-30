package dev.kudde.android.ui.chat

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.kudde.android.R
import dev.kudde.android.ui.keys.TextKey
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kudde.android.ui.changes.changesMenuItem
import dev.kudde.android.ui.rename.RenameAsk
import dev.kudde.android.ui.rename.RenameDialog
import dev.kudde.android.ui.rename.RenameDialogState
import dev.kudde.android.ui.rename.RenameKind
import dev.kudde.android.ui.rename.renameMenuItem
import dev.kudde.android.ui.terminal.muteMenuItem
import dev.kudde.android.ui.terminal.TitleBarMenuState
import dev.kudde.android.ui.terminal.TitleMap
import dev.kudde.android.ui.terminal.ViewSwitchIcon
import dev.kudde.android.ui.components.Chevron
import dev.kudde.android.ui.components.ChevronIcon
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.LineIconImage
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.terminal.TitleBar
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.Spinner
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import uniffi.kudde_mobile.ChatCall
import uniffi.kudde_mobile.ChatChoice
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSession

// The chat view over the terminal (spec "The chat shows the conversation as
// the agents' apps do" and the requirements after it). [now] reads uptime ms,
// ticked by the route while something waits, fixed in screenshot tests; it is
// read only inside derivedStateOf, so a tick recomposes only what it changes;
// [animate] false (reduced motion, screenshots) holds the working line still.

const val LOOKING = "Looking for the conversation…"
const val NO_CONVERSATION = "No conversation found for this agent"
const val NO_MESSAGES = "No messages yet."
const val DEGRADED = "Some parts of this conversation aren't shown"
const val BROKEN = "This conversation can't be read any more"
const val EXITED = "The agent has exited"
const val NOT_ARRIVED = "Not in the conversation yet"
const val SHOW_TERMINAL = "Show the terminal"

@Composable
fun ChatScreen(
    header: TerminalHeader,
    actions: TerminalActions,
    poll: ChatPoll?,
    state: ChatState,
    images: ChatImageSource,
    now: () -> Long,
    onTerminal: () -> Unit,
    onPick: () -> Unit,
    onSend: () -> Unit,
    onOlder: () -> Unit = {},
    animate: Boolean = true,
    /** The phone's "Working line" setting: whose words the working line shows. */
    verbTheme: VerbTheme = VerbTheme.Default,
    /** The "Your own" words, for [VerbTheme.Own]. */
    ownWords: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    /** Opens the Changes screen, the title bar menu's item; null leaves it out. */
    onChanges: (() -> Unit)? = null,
    /** "Mute alerts" (true) or "Unmute alerts" (false), the menu's item after Changes; null leaves it out. */
    onMute: ((Boolean) -> Unit)? = null,
    /** The open terminal's place in its tab, for the title bar's map; null shows none. */
    map: TitleMap? = null,
    /** A tap on the title bar's map: opens the tab overview. */
    onMap: (() -> Unit)? = null,
    /** Whether the title bar's menu is open. */
    menuState: TitleBarMenuState = remember { TitleBarMenuState() },
    /** The title bar's hint (task 4.8): shown over the messages' top while the bar has a map and it is due. */
    hint: dev.kudde.android.ui.hint.TitleBarHintSetting? = null,
    /** A tap on the question card: the hub answers it. */
    onAnswer: (ChatChoice) -> Unit = {},
    /** The own-words field takes the focus when it opens; false in still screenshots (a focused cursor blinks forever). */
    focusOther: Boolean = true,
    /** The person's text keys, drawn as one row above the message box (compose-shortcuts); none: no row. */
    textKeys: List<TextKey> = emptyList(),
    /** Brings a file the agent sent into the cache (sent-files); none in screenshots. */
    sent: SentFiles = SentFiles.None,
    /** Read answers aloud: the menu item and the bar above the message box; null leaves both out. */
    readAloud: ReadAloudControls? = null,
    /** A tap in the message box (read-aloud stops). */
    onBoxTap: () -> Unit = {},
    /** The pane the terminal sits in, renamable from the title bar's menu; null: no Rename. */
    paneRename: RenameAsk? = null,
    /** The rename dialog that Rename opens. */
    rename: RenameDialogState = remember { RenameDialogState() },
    /** "Switch session" in the title bar's menu: opens the sheet and asks for the list; null leaves it out. */
    onSessions: (() -> Unit)? = null,
    /** A session picked in the sheet: the hub resumes it. */
    onSwitchSession: (ChatSession, ULong) -> Unit = { _, _ -> },
    /** The cancel button on the newest queued Claude Code bubble: takes every queued message back. */
    onTakeBack: () -> Unit = {},
    /** The terminal's screen copy is live: the waiting line's rows show only then (waiting-rows D3). */
    screenAttachment: Any? = standaloneWaitScreen,
    /** The agent whose chat this is: the title fades only when it changes (issue 97). */
    subject: AgentKey? = null,
    /** The agent's machine, named under the usage sheet's title. */
    machine: String? = null,
    /** The usage sheet's clock; null reads the phone's, ticking once a minute (tests and goldens fix it). */
    usageClock: UsageClock? = null,
) {
    val c = KuddeTheme.colors
    // An exited agent's conversation stays, read-only (its lookup reads None).
    val found = !chatLooking(poll) && poll != null && (poll.found == ChatFound.FOUND || poll.found == ChatFound.EMPTY || poll.exited)
    val broken = poll?.health is ChatHealth.Broken
    val files = rememberSentActions(sent, state)
    // The usage sheet (a tap on the ring) is modal: the chat behind it is not read while it shows.
    val usage = poll?.takeIf { state.usageOpen && gaugeSpoken(it.gaugeUsed, it.gaugeWindow, it.gaugePercent) != null }
    Box(modifier.fillMaxSize().background(c.bg)) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                .then(if (usage != null) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            // The gauge keeps its place (spaces spec), as a ring (usage-gauge); it gives way first where the bar is narrow.
            val gauge = poll?.takeIf { gaugeSpoken(it.gaugeUsed, it.gaugeWindow, it.gaugePercent) != null }
            TitleBar(
                header, actions, subject,
                map = map, onMap = onMap,
                gauge = gauge?.let { p -> @Composable { ContextRing(p.gaugeUsed, p.gaugeWindow, p.gaugePercent) { state.usageOpen = true } } },
                switch = { ViewSwitchIcon(toChat = false, onTerminal) },
                menu = listOfNotNull(
                    onChanges?.let(::changesMenuItem),
                    readAloud?.let { readAloudMenuItem(it.on, it.onToggle) },
                    onMute?.let { muteMenuItem(header.muted, it) },
                    onSessions?.let { open -> switchMenuItem(poll, state.pending, now(), open) },
                    paneRename?.let { ask -> renameMenuItem(RenameKind.Pane) { rename.open(ask) } },
                ),
                menuState = menuState,
            )
            if (found && poll?.health == ChatHealth.Degraded) Strip(DEGRADED)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    chatLooking(poll) -> Centered(LOOKING)
                    !found -> Centered(NO_CONVERSATION, onTerminal)
                    else -> Messages(poll, state, images, now, animate, onOlder, onTerminal, files, verbTheme, ownWords, onTakeBack, screenAttachment)
                }
                if (hint != null && map != null) {
                    dev.kudde.android.ui.hint.TitleBarHintCard(
                        visible = !hint.seen,
                        onClose = hint::close,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    )
                }
            }
            if (found && readAloud?.speaking == true) ReadingBar(readAloud.onStop)
            if (state.noVoice) Bottom(NO_VOICE, null)
            when {
                !found -> Unit
                broken -> Bottom(BROKEN, onTerminal)
                poll?.exited == true -> Bottom(EXITED, null)
                else -> {
                    val q = poll?.question
                    // A card takes the message box's place: no box and no keyboard while it waits
                    // (the draft stays in the state); a keyboard already open closes.
                    val keyboard = LocalSoftwareKeyboardController.current
                    val focus = LocalFocusManager.current
                    LaunchedEffect(q != null) {
                        if (q != null) {
                            focus.clearFocus()
                            keyboard?.hide()
                        }
                    }
                    if (q != null) {
                        // As tall as its content, at most half the screen (a taller card scrolls
                        // inside it); the messages take the rest, so the card sits on the bottom.
                        val half = LocalConfiguration.current.screenHeightDp.dp / 2
                        QuestionCard(q, state.card, onAnswer, onTerminal, Modifier.heightIn(max = half), focusOther)
                    } else {
                        state.refusal?.let { r -> Bottom(r.text, if (r.terminal) onTerminal else null) }
                        MessageBox(state, onPick, onSend, onBoxTap, textKeys)
                    }
                }
            }
        }
        val rows = poll?.rows.orEmpty()
        sheetCalls(rows, state.sheet)?.let { calls -> ToolSheet(calls, state, images) }
        if (usage != null) UsageSheet(usage, machine, usageClock ?: rememberUsageClock()) { state.usageOpen = false }
        state.card.preview?.let { o ->
            val q = poll?.question
            val ask = q?.questions?.getOrNull(state.card.at)
            val i = ask?.options?.indexOf(o) ?: -1
            // The note and "Choose this" only where the dialog takes them: a single-choice question.
            val choose = ask != null && !ask.multi && ask.answerable && i >= 0
            PreviewSheet(
                o,
                note = if (choose) state.card.note else null,
                onNote = { state.card.note = it },
                enabled = !state.card.busy,
                onChoose = {
                    val choice = chooseThis(i, state.card.note)
                    state.card.preview = null
                    // Kept until Send answers in a call with a review step (D11), sent at once otherwise.
                    if (q != null && hasReview(q)) {
                        state.card.keep(choice)
                    } else if (state.card.start(choice, q)) {
                        onAnswer(choice)
                    }
                },
                onClose = { state.card.preview = null },
            )
        }
        if (state.sessions.open) SessionsSheet(state.sessions, onSwitchSession)
        state.viewer?.let { v ->
            ImageViewer(
                v.image, viewerImages(rows, v), images, onShow = { state.viewer = v.copy(image = it) },
                top = { key -> sentFileIn(rows, v.row, key)?.let { f -> SaveButton(f.name, { files.save(f) }, onDark = true) } },
            ) { state.viewer = null }
        }
        when (val o = state.files.opened) {
            is Opened.Player -> SentPlayer(o.file.name, o.path, onSave = { files.save(o.file) }, onClose = { state.files.opened = null })
            is Opened.Markdown -> SentMarkdownView(o.file.name, o.text, onSave = { files.save(o.file) }, onBack = { state.files.opened = null })
            null -> Unit
        }
        // Above the message box, and over a full-screen file when one is open.
        state.files.notice?.let { n ->
            SentNoticeBar(
                n, onSave = files.save, onDone = { if (state.files.notice === n) state.files.notice = null },
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 84.dp),
            )
        }
        RenameDialog(rename)
    }
}

/** A worded pill in the chat's body ("Show the terminal", "Dismiss"); the title bar's switch is an icon (ViewSwitchIcon). */
@Composable
fun ViewSwitch(label: String, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    BasicText(
        label,
        style = KuddeType.pill.copy(color = c.fg),
        modifier = Modifier.clip(RoundedCornerShape(KuddeRadius.chip)).background(c.raised).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** A line under the title bar. */
@Composable
private fun Strip(text: String) {
    val c = KuddeTheme.colors
    BasicText(
        text,
        style = KuddeType.secondary.copy(color = c.dimText, textAlign = TextAlign.Center),
        modifier = Modifier.fillMaxWidth().background(c.chrome).padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun Centered(text: String, onTerminal: (() -> Unit)? = null) {
    val c = KuddeTheme.colors
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(text, style = KuddeType.body.copy(color = c.dimText, textAlign = TextAlign.Center))
        if (onTerminal != null) ViewSwitch(SHOW_TERMINAL, onTerminal)
    }
}

/** A line above the message box, or in its place: why, and the way to the terminal where it helps. */
@Composable
private fun Bottom(text: String, onTerminal: (() -> Unit)?) {
    val c = KuddeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText(text, style = KuddeType.secondary.copy(color = c.fg), modifier = Modifier.weight(1f))
        if (onTerminal != null) ViewSwitch(SHOW_TERMINAL, onTerminal)
    }
}

/** Read answers aloud, while it speaks: "Reading aloud" with "Stop", above the message box. */
@Composable
private fun ReadingBar(onStop: () -> Unit) {
    val c = KuddeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText(READING_ALOUD, style = KuddeType.secondary.copy(color = c.fg), modifier = Modifier.weight(1f))
        ViewSwitch(STOP_READING, onStop)
    }
}

@Composable
private fun Messages(
    poll: ChatPoll,
    state: ChatState,
    images: ChatImageSource,
    now: () -> Long,
    animate: Boolean,
    onOlder: () -> Unit,
    onTerminal: () -> Unit,
    files: SentActions,
    verbTheme: VerbTheme = VerbTheme.Default,
    ownWords: List<String> = emptyList(),
    onTakeBack: () -> Unit = {},
    screenAttachment: Any?,
) {
    // The list indexes these rows (kept places, following the bottom): the drawn ones, not the poll's.
    val rows = remember(poll.rows, poll.question) { shownRows(poll.rows, poll.question) }
    val pending = state.pending
    if (rows.isEmpty() && pending.isEmpty()) {
        // The recent part may hold no message (one huge record): read further back.
        LaunchedEffect(poll.cut, state.olderLoads) { if (poll.cut && !state.loadingOlder) onOlder() }
        return Centered(if (poll.cut) "Loading earlier messages…" else NO_MESSAGES)
    }
    // Back from the terminal view or another agent: the place it was left at (design D12).
    val start = remember { state.startAt(rows) }
    val list = remember { start?.let { LazyListState(it.first, it.second) } ?: LazyListState() }
    val shownRows by rememberUpdatedState(rows)
    // After the card's send: the row of its call, once the card is gone and the line is done.
    val landKey = if (state.card.landOnLine && poll.question == null) landingRow(rows, state.card.landPast) else null
    LaunchedEffect(state.card.sending) { if (state.card.sending) state.card.landPast = latestQuestionRow(poll.rows) }
    DisposableEffect(list) {
        onDispose { state.keep(shownRows, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
    }
    // Follow the bottom unless the person scrolled up; back at the bottom, follow again.
    // Only their own drag and the fling after it count: the app's scroll to the end
    // passes a moment with more below, which turned following off mid-turn.
    val dragged = list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(list) {
        var byPerson = false
        snapshotFlow { Triple(dragged.value, list.isScrollInProgress, list.canScrollForward) }.collect { (drag, moving, more) ->
            if (drag) byPerson = true
            state.stick = nextStick(state.stick, byPerson, more)
            if (!drag && !moving) byPerson = false
        }
    }
    // The keyboard opening shrinks the list: keep the bottom in view.
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.viewportSize.height }.collect { if (state.stick) list.toEnd() }
    }
    // A row growing at the bottom (the waiting line, an answer's next block) pushes
    // the end out of view with no new row: follow it unless the person is scrolling.
    LaunchedEffect(list) {
        snapshotFlow { list.canScrollForward }.collect { more -> if (more && state.stick && !list.isScrollInProgress) list.toEnd() }
    }
    val live = !poll.exited && poll.health !is ChatHealth.Broken
    val working by remember(live, poll.status, pending) { derivedStateOf { live && busy(poll.status, pending, now(), state.turnEnd) } }
    var settled by remember { mutableStateOf(start != null) }
    LaunchedEffect(rows.lastOrNull()?.key, pending.size) {
        if (state.stick || !settled) list.toEnd()
        settled = true
    }
    // Opening a tool's detail or an image puts it in front of everything: the keyboard closes first.
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun front(open: () -> Unit) {
        keyboard?.hide()
        focus.clearFocus()
        open()
    }
    // The top row in view reads the part before it, back to the start.
    // Not "index 0 in view": a row with nothing to show has no height and never counts as visible.
    val atTop by remember { derivedStateOf { !list.canScrollBackward } }
    // Keyed on the loads as well: while the top stays in view (a short list), each load asks for the next.
    LaunchedEffect(atTop, poll.cut, settled, state.olderLoads) { if (atTop && poll.cut && settled && !state.loadingOlder) onOlder() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The waiting line's rows take at most this share of the chat's height (waiting-rows).
        val rowsMax = maxHeight * WAIT_ROWS_HEIGHT
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(rows, key = { it.key }) { row ->
                Arrives(state.live.since(row.key), animate) { RowContent(row, state, images, working, animate, row.key == landKey, ::front, files) }
            }
            // Claude Code's queue: each bubble dimmed, the newest with the button that takes all back (take-back-queued D3).
            val queued = takeBackable(poll.agent, pending)
            items(pending, key = { "pending ${it.id}" }) { p ->
                val back = if (p.id == queued.lastOrNull()?.id) TakeBack(takeBackLabel(queued.size), !state.takingBack, animate, onTakeBack) else null
                PendingBubble(
                    p, now, onTerminal, onDismiss = { state.drop(p.id) }, onDismissWait = { state.update(p.id) { it.dismissWait() } },
                    dimmed = queued.any { it.id == p.id }, takeBack = back,
                    rows = if (screenAttachment != null && p.waitAttachment === screenAttachment) p.waitRows else emptyList(), rowsMax = rowsMax,
                )
            }
            // For the whole turn, thinking or running a command alike, until the turn ends.
            if (working) item(key = "working") { WorkingLine(now, animate, theme = verbTheme, own = ownWords) }
        }
        if (poll.problem.isNotEmpty()) Chip(poll.problem, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        if (state.loadingOlder) Chip("Loading earlier messages…", Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
    }
}

/** One row of the conversation; [front] closes the keyboard before a sheet or the viewer opens. */
@Composable
private fun RowContent(row: ChatRow, state: ChatState, images: ChatImageSource, working: Boolean, animate: Boolean, land: Boolean = false, front: (() -> Unit) -> Unit, files: SentActions) {
    when (row.kind) {
        "user" -> UserBubble(row, images) { key -> front { state.viewer = Viewer(row.key, key) } }
        "said" -> Copyable(row.text) { Said(row.text) }
        // A note Claude Code writes while it works: the agent's own words, a step quieter, as its terminal shows them.
        "update" -> Copyable(row.text) { MdText(inline(row.text), KuddeType.body.copy(color = KuddeTheme.colors.dimText)) }
        "agent" -> AgentCard(row)
        // Files the agent sent: its caption as an answer, then the files.
        "files" -> SentItem(row, state.files, images, files) { Copyable(row.text) { Said(row.text) } }
        "tools" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolLine(
                row.calls, live = shimmers(row.calls, working), animate,
                land = land, onLanded = { state.card.landOnLine = false },
            ) { front { state.openTools(row) } }
            val shots = row.calls.flatMap { it.images }
            if (shots.isNotEmpty()) Thumbs(shots, images, end = false) { key -> front { state.viewer = Viewer(row.key, key) } }
        }
        else -> Note(row.text)
    }
}

/**
 * A row that arrived while the chat was open ([since], design D9) fades in
 * and is revealed from its top, as if typed, ending [FADE_MS] after it was
 * seen. History, and still screens ([animate] false), show at once. Only the
 * drawing changes: the row takes its full height at once, so following the
 * bottom is not thrown off.
 */
@Composable
private fun Arrives(since: Long?, animate: Boolean, content: @Composable () -> Unit) {
    val left = remember(since) { if (animate) fadeLeftMs(since, SystemClock.uptimeMillis()) else 0L }
    if (left <= 0L) return content()
    val shown = remember(since) { Animatable(1f - left.toFloat() / FADE_MS) }
    LaunchedEffect(since) { shown.animateTo(1f, tween(left.toInt(), easing = LinearOutSlowInEasing)) }
    Box(
        Modifier.graphicsLayer { alpha = shown.value }
            .drawWithContent { clipRect(bottom = size.height * shown.value) { this@drawWithContent.drawContent() } },
    ) { content() }
}

@Composable
private fun Chip(text: String, modifier: Modifier) {
    val c = KuddeTheme.colors
    BasicText(
        text,
        style = KuddeType.secondary.copy(color = c.fg),
        modifier = modifier.clip(RoundedCornerShape(KuddeRadius.chip)).background(c.raised).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** The very end: the last item's bottom, also when it is taller than the list (a long answer). */
private suspend fun LazyListState.toEnd() {
    val last = layoutInfo.totalItemsCount - 1
    if (last < 0) return
    scrollToItem(last)
    // scrollToItem shows an item's top; the rest of a tall one stays below. Scrolling stops at the end.
    scrollBy(1_000_000f)
}

private val BUBBLE = RoundedCornerShape(18.dp)
private val BUBBLE_MAX: Dp = 320.dp

/** The cancel button on the newest queued bubble: its TalkBack label, whether it takes a tap (else a take-back runs), whether its spinner turns, and the tap. */
private class TakeBack(val label: String, val enabled: Boolean, val animate: Boolean, val onClick: () -> Unit)

/** The cancel button's slot: a 40 dp target, as the message box's buttons. */
private val TAKE_BACK_SLOT: Dp = 40.dp

/**
 * A message on its way: dimmed until the log holds it, with what it waits on.
 * A message Claude Code holds queued is [dimmed] further; the newest of them
 * carries the cancel button ([takeBack]) on its right, and the older ones keep
 * its place so the queue's bubbles line up. The bubble itself takes no tap.
 */
@Composable
private fun PendingBubble(
    p: Pending,
    now: () -> Long,
    onTerminal: () -> Unit,
    onDismiss: () -> Unit,
    onDismissWait: () -> Unit,
    dimmed: Boolean = false,
    takeBack: TakeBack? = null,
    /** The terminal's bottom rows under the waiting line; empty while the screen copy is not live. */
    rows: List<WaitRow> = emptyList(),
    rowsMax: Dp = Dp.Infinity,
) {
    val c = KuddeTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val text = listOfNotNull(
            p.text.trim().takeIf { it.isNotEmpty() },
            if (p.images == 1) "1 image" else if (p.images > 1) "${p.images} images" else null,
        ).joinToString("\n")
        val bubble = Modifier.widthIn(max = BUBBLE_MAX).clip(BUBBLE).background(c.raised).padding(horizontal = 14.dp, vertical = 10.dp)
        if (dimmed) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(text, style = KuddeType.body.copy(color = c.dimText), modifier = Modifier.weight(1f, fill = false).alpha(QUEUED_ALPHA).then(bubble))
                if (takeBack != null) TakeBackButton(takeBack) else Box(Modifier.size(TAKE_BACK_SLOT))
            }
        } else {
            BasicText(text, style = KuddeType.body.copy(color = c.dimText), modifier = bubble)
        }
        val shown by remember(p) { derivedStateOf { p.state(now()) } }
        val waits by remember(p) { derivedStateOf { p.showsWait(now()) } }
        when (shown) {
            PendingState.Sending -> Status("Sending…")
            PendingState.Queued -> Status("Queued")
            PendingState.NotArrived -> {
                Status(NOT_ARRIVED)
                Actions(onTerminal, onDismiss)
            }
            PendingState.Sent -> Status(SENT_TO_TERMINAL)
        }
        if (waits) {
            BasicText(p.waitingText, style = KuddeType.secondary.copy(color = c.dimText, textAlign = TextAlign.End), modifier = Modifier.widthIn(max = BUBBLE_MAX))
            Actions(onTerminal, onDismissWait)
            if (rows.isNotEmpty()) WaitRows(rows, rowsMax)
        }
    }
}

/** A small × in a circle, the working spinner while the take-back runs; TalkBack reads [TakeBack.label]. */
@Composable
private fun TakeBackButton(b: TakeBack) {
    val c = KuddeTheme.colors
    Box(
        Modifier.size(TAKE_BACK_SLOT).clip(CircleShape).clickable(enabled = b.enabled, role = Role.Button, onClick = b.onClick)
            .semantics { contentDescription = b.label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.raised), contentAlignment = Alignment.Center) {
            // The tap shows at once: the desk takes about half a second.
            if (b.enabled) LineIconImage(LineIcon.Close, c.fg, 16.dp) else Spinner(b.animate)
        }
    }
}

@Composable
private fun Status(text: String) {
    BasicText(text, style = KuddeType.secondary.copy(color = KuddeTheme.colors.dimText))
}

@Composable
private fun Actions(onTerminal: () -> Unit, onDismiss: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ViewSwitch("Dismiss", onDismiss)
        ViewSwitch(SHOW_TERMINAL, onTerminal)
    }
}

@Composable
private fun UserBubble(row: ChatRow, images: ChatImageSource, onOpen: (String) -> Unit) {
    val c = KuddeTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (row.images.isNotEmpty()) Thumbs(row.images, images, end = true, onOpen = onOpen)
        if (row.text.isNotEmpty()) {
            Copyable(row.text, end = true) {
                BasicText(
                    row.text,
                    style = KuddeType.body.copy(color = c.fg),
                    modifier = Modifier.widthIn(max = BUBBLE_MAX).clip(BUBBLE).background(c.raised).padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** The message's text is selectable as usual; a small Copy under it copies all of it. */
@Composable
internal fun Copyable(text: String, end: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        SelectionContainer { content() }
        CopyButton(text, Modifier.padding(8.dp))
    }
}

@Composable
private fun CopyButton(text: String, padding: Modifier, tint: Color = KuddeTheme.colors.dimText, size: Dp = 16.dp) {
    val context = LocalContext.current
    CopyIcon(
        Modifier.clip(RoundedCornerShape(KuddeRadius.chip)).clickable {
            copySensitive(context, text)
            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        }.then(padding),
        tint, size,
    )
}

/** Lucide's copy icon, as the app's other line icons. */
@Composable
internal fun CopyIcon(modifier: Modifier = Modifier, tint: Color = KuddeTheme.colors.dimText, size: Dp = 16.dp) {
    LineIconImage(LineIcon.Copy, tint, size, modifier.semantics { contentDescription = "Copy" })
}

/** A subagent's report or another session's message, folded after a few blocks. */
@Composable
private fun AgentCard(row: ChatRow) {
    val c = KuddeTheme.colors
    var open by remember(row.key) { mutableStateOf(false) }
    val long = markdownBlocks(row.text).size > 3 || row.text.length > 400
    Copyable(row.text) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(KuddeRadius.row)).border(1.dp, c.border, RoundedCornerShape(KuddeRadius.row))
                .clickable(enabled = long) { open = !open }.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText("Agent · ${row.from}", style = KuddeType.secondary.copy(color = c.dimText), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Said(row.text, maxBlocks = if (long && !open) 3 else Int.MAX_VALUE)
            if (long) BasicText(if (open) "Show less" else "Show all", style = KuddeType.secondary.copy(color = c.fg, fontWeight = FontWeight.Medium))
        }
    }
}

@Composable
internal fun Said(text: String, maxBlocks: Int = Int.MAX_VALUE) {
    MdBlocks(markdownBlocks(text).take(maxBlocks), KuddeTheme.colors.fg)
}

@Composable
private fun MdBlocks(blocks: List<MdBlock>, fg: Color) {
    val c = KuddeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) {
            when (b) {
                is MdBlock.Heading -> MdText(inline(b.text), KuddeType.body.copy(color = fg, fontWeight = FontWeight.SemiBold))
                is MdBlock.Para -> MdText(inline(b.text), KuddeType.body.copy(color = fg))
                is MdBlock.Item -> Row(Modifier.padding(start = (12 * b.depth).dp)) {
                    BasicText(b.marker, style = KuddeType.body.copy(color = fg), modifier = Modifier.widthIn(min = 18.dp).padding(end = 4.dp))
                    MdText(inline(b.text), KuddeType.body.copy(color = fg))
                }
                is MdBlock.Code -> CodeBlock(b.text)
                is MdBlock.Table -> MdTable(b)
                // A bar down the left and the text a step quieter, as Claude's apps draw a quote.
                is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(c.border, RoundedCornerShape(2.dp)))
                    Box(Modifier.padding(start = 12.dp)) { MdBlocks(b.blocks, c.muted) }
                }
            }
        }
    }
}

/**
 * Text with inline code: each [CODE_TAG] range gets its box drawn behind the
 * text, line by line, so a selection highlight still shows on top of it.
 */
@Composable
private fun MdText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) {
    val box = KuddeTheme.colors.raised
    val codes = remember(text) { text.getStringAnnotations(CODE_TAG, 0, text.length) }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        text, style = style, onTextLayout = { layout = it },
        modifier = if (codes.isEmpty()) modifier else modifier.drawBehind {
            val l = layout ?: return@drawBehind
            val pad = 2.dp.toPx()
            val r = CornerRadius(4.dp.toPx())
            for (b in codeBoxes(l, codes)) drawRoundRect(box, Offset(b.left - pad, b.top), Size(b.width + 2 * pad, b.height), r)
        },
    )
}

@Composable
private fun ToolLine(calls: List<ChatCall>, live: Boolean, animate: Boolean, land: Boolean = false, onLanded: () -> Unit = {}, onOpen: () -> Unit) {
    val c = KuddeTheme.colors
    // A question's quiet line can take the focus after the card's send.
    val question = calls.singleOrNull()?.name == QUESTION_TOOL
    val target = remember { FocusRequester() }
    LaunchedEffect(land) {
        if (land) {
            runCatching { target.requestFocus() }
            onLanded()
        }
    }
    val focus = if (question) Modifier.focusRequester(target).focusable() else Modifier
    Row(Modifier.then(focus).clip(RoundedCornerShape(KuddeRadius.row)).clickable(onClick = onOpen).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // While it runs, a light sweeps over it, as the desk's agent shows a running command.
        BasicText(
            toolLine(calls),
            style = KuddeType.settingRow.copy(color = c.dimText),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).shimmer(live, c.fg, animate),
        )
        ChevronIcon(Chevron.Right, 16.dp, c.dimText)
    }
}

@Composable
private fun Note(text: String) {
    BasicText(text, style = KuddeType.secondary.copy(color = KuddeTheme.colors.dimText, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun MessageBox(state: ChatState, onPick: () -> Unit, onSend: () -> Unit, onTap: () -> Unit, textKeys: List<TextKey> = emptyList()) {
    val c = KuddeTheme.colors
    // A tap in the box (to type or dictate) stops read-aloud; focus covers a tap that only focuses.
    val taps = remember { MutableInteractionSource() }
    val tapped by rememberUpdatedState(onTap)
    LaunchedEffect(taps) {
        taps.interactions.collect { if (it is PressInteraction.Press || it is FocusInteraction.Focus) tapped() }
    }
    // With text keys, the keys and the box sit on the chrome band (render chat-text-keys,
    // .chat-render-compose); without, the chat looks as it always did.
    Column(Modifier.fillMaxWidth().then(if (textKeys.isNotEmpty()) Modifier.background(c.chrome) else Modifier)) {
        if (state.attached.isNotEmpty()) {
            Box(Modifier.padding(top = 8.dp)) { AttachedRow(state.attached) { a -> state.attached = state.attached - a } }
        }
        // Directly above the box (render chat-text-keys); a tap only adds to this terminal's draft.
        if (textKeys.isNotEmpty()) TextKeysRow(textKeys) { state.addText(it.text) }
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = if (textKeys.isEmpty()) 12.dp else 4.dp)
                .clip(RoundedCornerShape(24.dp)).background(c.raised).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onPick).semantics { contentDescription = "Attach photos" }, contentAlignment = Alignment.Center) {
                BasicText("+", style = KuddeType.terminalTitle.copy(color = c.fg))
            }
            Box(Modifier.weight(1f).padding(start = 6.dp, top = 8.dp, bottom = 8.dp)) {
                if (state.draft.isEmpty()) BasicText("Message", style = KuddeType.body.copy(color = c.dimText))
                BasicTextField(
                    state.draft, { state.draft = it },
                    textStyle = KuddeType.body.copy(color = c.fg),
                    cursorBrush = SolidColor(c.fg),
                    maxLines = 6,
                    interactionSource = taps,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val ready = state.draft.isNotBlank() || state.attached.isNotEmpty()
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (ready) c.solid else c.hover)
                    .clickable(enabled = ready, onClick = onSend).semantics { contentDescription = "Send" },
                contentAlignment = Alignment.Center,
            ) {
                BasicText("↑", style = KuddeType.terminalTitle.copy(color = if (ready) c.solidFg else c.dimText))
            }
        }
    }
}

/**
 * The person's text keys (compose-shortcuts): one line that scrolls sideways
 * and never wraps, each key a 48 dp target around a face drawn as the
 * terminal bar's keys are (raised, the key corner, its type). A tap calls
 * [onKey] only: nothing is sent, no Enter is pressed, the focus and so the
 * keyboard stay as they are. A key is read as its spoken name alone.
 */
@Composable
private fun TextKeysRow(keys: List<TextKey>, onKey: (TextKey) -> Unit) {
    val c = KuddeTheme.colors
    Row(
        // Fixed 12 dp margins the keys scroll under (render .chat-shortcuts: margin 0 12px).
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (key in keys) {
            val spoken = stringResource(R.string.chat_text_key, key.label, key.text)
            val touch = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clickable(interactionSource = touch, indication = null, role = Role.Button) { onKey(key) }
                    .semantics { contentDescription = spoken }
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(KuddeRadius.key))
                        .background(c.raised)
                        .indication(touch, LocalIndication.current)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        key.label,
                        // The spoken name says it; read the label too and it is heard twice.
                        modifier = Modifier.clearAndSetSemantics {},
                        style = KuddeType.keysRow.copy(color = c.fg),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** A code block: wraps, with a copy button. */
@Composable
private fun CodeBlock(text: String) {
    val c = KuddeTheme.colors
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(KuddeRadius.row)).background(c.canvas)) {
        BasicText(text, style = KuddeType.cardMsg.copy(color = c.termFg), modifier = Modifier.fillMaxWidth().padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 40.dp))
        Box(Modifier.align(Alignment.TopEnd)) { CopyButton(text, Modifier.padding(10.dp)) }
    }
}

/** A Markdown table: columns sized to their text, scrolled sideways when wide. */
@Composable
private fun MdTable(t: MdBlock.Table) {
    val c = KuddeTheme.colors
    val n = t.header.size
    val widths = (0 until n).map { col ->
        val longest = (listOf(t.header) + t.rows).maxOf { it.getOrNull(col)?.length ?: 0 }
        (longest * 9 + 28).coerceIn(56, 220).dp
    }
    Column(
        Modifier.horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(KuddeRadius.row))
            .border(1.dp, c.border, RoundedCornerShape(KuddeRadius.row)),
    ) {
        for ((r, cellsRow) in (listOf(t.header) + t.rows).withIndex()) {
            Row(Modifier.background(if (r == 0) c.raised else c.bg)) {
                for (col in 0 until n) {
                    MdText(
                        inline(cellsRow.getOrElse(col) { "" }),
                        KuddeType.secondary.copy(color = c.fg, fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal),
                        modifier = Modifier.width(widths[col]).padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}
