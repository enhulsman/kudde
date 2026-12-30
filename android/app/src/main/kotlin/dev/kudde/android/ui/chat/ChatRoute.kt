package dev.kudde.android.ui.chat

import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.kudde.android.KuddeApp
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.components.rememberScreenReaderOn
import dev.kudde.android.ui.components.rememberStarted
import dev.kudde.android.ui.components.rememberUptimeTicker
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalGrid
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.terminal.TitleMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.kudde_mobile.ChatAnswer
import uniffi.kudde_mobile.ChatChoice
import uniffi.kudde_mobile.ChatSent
import uniffi.kudde_mobile.ChatSessions
import kotlinx.coroutines.withContext
import uniffi.kudde_mobile.ChatInterface
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatTakeBack
import uniffi.kudde_mobile.ChatTakeBackRefusal
import uniffi.kudde_mobile.ChatUpload

// The chat view over the live terminal (issue 17). The terminal route keeps
// a ChatVisit per terminal it shows; the chat's poll loop runs while the chat
// shows, the terminal view's watch while the terminal does (design D5), and
// neither in the background.

/** How long the terminal view waits for an event before its next look at the terminal. */
private const val WATCH_MS = 10_000L

/** What one route told the hub of the usage sheet, and whether its screen is started (main thread). */
private class UsageTeller {
    var seen = false
    var told: Boolean? = null
}

/** One visit to a terminal: its chat in the hub, the state held for it, the switch, the poll lock and read-aloud. */
class ChatVisit(
    val key: AgentKey,
    val chat: ChatInterface?,
    val state: ChatState,
    val switch: ChatSwitch,
    val readAloud: ReadAloud = ReadAloud(open = { null }, languages = { Languages { 0f } }, noVoice = {}),
) {
    /** poll, watch and older all change what the hub holds: one at a time. */
    val lock = Mutex()

    /** The next fresh poll establishes what arrived while the screen was stopped. */
    var awaitingForegroundPoll = false
}

@Composable
fun rememberChatVisit(
    app: KuddeApp,
    key: AgentKey,
    openChat: (AgentKey) -> ChatInterface?,
    openSpeaker: () -> Speaker? = { null },
    languages: () -> Languages = { Languages { 0f } },
): ChatVisit {
    val hub = app.hubHost.hub
    return remember(key, hub) {
        val chat = openChat(key)
        val state = app.chatStates.open(key)
        // What the hub holds is drawn at once; rows read back were dropped on leaving.
        val held = chat?.held()
        state.live.saw(held?.rows.orEmpty(), SystemClock.uptimeMillis(), live = false)
        state.poll = held
        val readAloud = ReadAloud(openSpeaker, languages, noVoice = { state.noVoice = true }, app.chatScope)
        ChatVisit(key, chat, state, ChatSwitch(app.chatView.chat, held), readAloud)
    }
}

/** A pending message the agent shows queued: Claude Code by its log, Codex by its screen. */
private fun queuedBy(poll: ChatPoll, screen: () -> List<String>): (Pending) -> Boolean = when (poll.agent) {
    "codex" -> { p -> codexQueued(p, poll.status, screen()) }
    else -> claudeQueued(poll.queued)
}

/**
 * Polls while the chat shows (after each event of the terminal, 0.5 s while
 * the agent works, a message waits or an answer is due, else 5 s) and watches while the
 * terminal shows, to decide the switch. The current [terminal] supplies
 * Codex's queued messages, the input box and the waiting panel's rows.
 */
@Composable
fun ChatPolling(visit: ChatVisit, app: KuddeApp, terminal: () -> TerminalSession) {
    val chat = visit.chat ?: return
    val state = visit.state
    val switch = visit.switch
    val showing = switch.chat
    // Host lifetime: answers are heard on arrival even while a cover shows.
    val readerOn by rememberUpdatedState(rememberScreenReaderOn())
    val view = LocalView.current
    // The question card: its arrival, a step change and a refusal, each heard once.
    LaunchedEffect(visit, state.poll?.question, state.card.problem, state.card.at) {
        val heard = state.cardHeard.next(state.poll?.question, state.card.problem?.text, state.card.at)
        if (readerOn) heard.forEach(view::announceForAccessibility)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(visit, showing, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (showing && event == Lifecycle.Event.ON_STOP) {
                visit.awaitingForegroundPoll = true
                visit.readAloud.stop()
            }
        }
        lifecycle.addObserver(observer)
        if (showing) app.chatStates.shown = visit.key
        onDispose {
            lifecycle.removeObserver(observer)
            if (app.chatStates.shown == visit.key) app.chatStates.shown = null
        }
    }
    LaunchedEffect(visit, showing, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var event = false
            try {
                while (switch.chat == showing) {
                    val attachment = terminal().attachmentId
                    val p = visit.lock.withLock { withContext(Dispatchers.IO) { if (showing) chat.poll(event) else chat.watch(event) } }
                    val now = SystemClock.uptimeMillis()
                    val before = state.poll
                    // Before anything below can suspend (the take-back lock, enterAgain): the rows are drawn from it.
                    state.poll = p
                    // The grid to press Enter again against, once the rest of this poll is followed; its
                    // screen is read only under the lock (a take-back changes the desk box meanwhile).
                    var againGrid: TerminalGrid? = null
                    if (showing) {
                        val session = terminal()
                        // A poll that crossed a detach cannot decide a wait for the next attachment.
                        val status = if (session.attachmentId === attachment) p.status else ""
                        val attached = session.liveAttachment?.takeIf { status.isNotEmpty() }
                        val grid = session.grid
                        val lines by lazy { (0 until grid.rows).map(grid::rowText) }
                        state.pending = followPending(state.pending, p.rows, status, now, state.newPulls(p.pulled), queuedBy(p) {
                            if (attached == null) emptyList() else lines
                        })
                        if (attached != null && state.pending.isNotEmpty()) {
                            if (state.pending.any { it.waitOpen }) {
                                state.sawScreen(p.agent, lines, now, attached) { grid.waitRows(lines) }
                            }
                            againGrid = grid
                        }
                        val replaced = p.generation != before?.generation
                        val live = !replaced && p.generation != null && !visit.awaitingForegroundPoll
                        state.live.saw(p.rows, now, live)
                        if (replaced && before?.generation != null) visit.readAloud.stop()
                        if (live) {
                            val heard = state.announced.next(p.rows, state.live)
                            if (readerOn) visit.readAloud.announce(heard) { text ->
                                if (readerOn) view.announceForAccessibility(text)
                            }
                            visit.readAloud.next(p.rows, state.live)
                        } else {
                            visit.readAloud.history(p.rows)
                        }
                        if (p.refreshed) visit.awaitingForegroundPoll = false
                    } else {
                        state.live.saw(p.rows, now, live = false)
                    }
                    state.turnEnd = nextTurnEnd(state.turnEnd, before?.status, before?.rows.orEmpty(), p.status, p.rows, now)
                    if (showing) state.card.follow(p.question)
                    switch.onPoll(p)
                    // Last, because it can suspend (a take-back holds the lock): the card, the live rows
                    // and the turn end above must not wait on it. Under the lock, decided and pressed
                    // never in the middle of a take-back.
                    againGrid?.let { grid ->
                        visit.lock.withLock {
                            val lines = (0 until grid.rows).map(grid::rowText)
                            if (state.enterAgain(p.agent, lines, now, canSend = p.canSend && !p.exited) != null) {
                                withContext(Dispatchers.IO) { chat.enterAgain() }
                            }
                        }
                    }
                    if (switch.chat != showing) break
                    // An answer on its way or just arrived: the next step shows soon.
                    val wait = when {
                        !showing -> WATCH_MS
                        state.card.busy -> 500L
                        else -> pollMs(p.status, state.pending, now, state.turnEnd)
                    }
                    event = withContext(Dispatchers.IO) { chat.waitChange(wait.toUInt()) }
                }
            } finally {
                // Off screen: no reads, and its return reads only what is new (design D12).
                if (showing) chat.leave()
            }
        }
    }
}

/** The chat over the terminal, while [ChatVisit.switch] shows it. */
@Composable
fun ChatRoute(
    visit: ChatVisit,
    app: KuddeApp,
    header: TerminalHeader,
    actions: TerminalActions,
    onChanges: (() -> Unit)? = null,
    onMute: ((Boolean) -> Unit)? = null,
    map: TitleMap? = null,
    onMap: (() -> Unit)? = null,
    hint: dev.kudde.android.ui.hint.TitleBarHintSetting? = null,
    paneRename: dev.kudde.android.ui.rename.RenameAsk? = null,
    rename: dev.kudde.android.ui.rename.RenameDialogState = remember { dev.kudde.android.ui.rename.RenameDialogState() },
    active: Boolean = true,
    /** The current painted terminal attachment, if any. */
    screenAttachment: Any?,
    onTerminal: () -> Unit,
) {
    val context = LocalContext.current
    val state = visit.state
    val scope = rememberCoroutineScope()
    val cancelSessionSwitch = {
        state.sessions.close()
        visit.chat?.cancelSessionSwitch()
        Unit
    }
    DisposableEffect(visit, active) {
        onDispose { if (active) cancelSessionSwitch() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { cancelSessionSwitch() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        app.chatScope.launch {
            val picked = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, uri -> runCatching { prepareAttachment(context, uri, i) }.getOrNull() }
            }
            if (picked.size < uris.size) Toast.makeText(context, "Some photos couldn't be read", Toast.LENGTH_LONG).show()
            state.attached = state.attached + picked
        }
    }
    // Files the agent sent come into the app's cache folder, which Android may clear (sent-files, design 8).
    val sent = remember(visit, context) {
        val dir = java.io.File(context.cacheDir, "sent-files").path
        SentFiles(visit.chat?.let { chat -> SentFetch { f, progress -> chat.sentFile(dir, f, progress) } })
    }
    // A sent image's thumbnail and viewer go through the same fetch and cache as its Save.
    val images = remember(visit, sent) {
        DeskImages(
            fetch = { key ->
                if (key.startsWith(SENT_KEY)) sentFileOf(state.poll?.rows.orEmpty(), key)?.let { sent.imageBytes(it, state.files) }
                else visit.chat?.image(key)
            },
        )
    }
    // Leaving the chat ends read-aloud: off when it is opened again (D1).
    val readAloud = visit.readAloud
    DisposableEffect(visit) { onDispose { readAloud.turnOff() } }
    val motion = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    // Loops run only on a started screen: with the screen off they kept the main thread busy.
    val animate = motion && rememberStarted()
    // The clock for pending messages and the working line, ticking only while something waits.
    val waiting = state.pending.isNotEmpty() || state.poll?.status == "working" || state.turnEnd != null
    val clock = rememberUptimeTicker(waiting, everyMs = 250)
    val now = remember(clock) { { clock.value } }
    val verbTheme by app.verbTheme.theme.collectAsState()
    val ownWords by app.verbTheme.words.collectAsState()
    BackHandler(enabled = state.files.opened != null || state.viewer != null || state.sheet != null || state.card.preview != null || state.sessions.open) {
        when {
            state.files.opened != null -> state.files.opened = null
            state.viewer != null -> state.viewer = null
            state.sessions.open -> state.sessions.close()
            state.card.preview != null -> state.card.preview = null
            state.detail != null -> state.closeDetail(sheetCalls(state.poll?.rows.orEmpty(), state.sheet).orEmpty())
            else -> state.closeSheet()
        }
    }
    // The stored text keys and the Keys screen's switch: an edit there shows here on return.
    val bar by app.keyBar.bar.collectAsState()
    val keysOn by app.chatKeys.on.collectAsState()
    val textKeys = remember(bar, keysOn) { chatTextKeys(bar, keysOn) }
    // The hub reads the plan limits on the sheet's opening and while it is seen (design D1,
    // review 206): the sheet shows and this route is on a started screen. Leaving the chat
    // closes the sheet; a stop (the background, a rotation) only tells the hub, and the sheet
    // stays for the return or the rebuilt route. Each change reaches the hub on the app's scope,
    // which a route that goes cannot cancel, one at a time and as what is seen when it is
    // told, so an older call cannot undo a newer one. A route tells it first, whatever came before.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val usage = remember(visit) { UsageTeller() }
    val tellUsage = remember(visit) {
        {
            visit.chat?.let { chat ->
                app.chatScope.launch {
                    state.usageTold.withLock {
                        val open = state.usageShows && usage.seen
                        if (usage.told != open) {
                            usage.told = open
                            withContext(Dispatchers.IO) { chat.setUsageOpen(open) }
                        }
                    }
                }
            }
            Unit
        }
    }
    LaunchedEffect(visit, state.usageShows) { tellUsage() }
    // The view left the chat for the terminal (a tap, or a first poll with no conversation,
    // check 215): the sheet goes with the chat, though the stack stops it before it goes.
    val showing = visit.switch.chat
    LaunchedEffect(visit, showing) { if (!showing) state.usageOpen = false }
    DisposableEffect(visit, lifecycle) {
        // Added to a started screen, it hears ON_START at once.
        val seen = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> usage.seen = true
                Lifecycle.Event.ON_STOP -> usage.seen = false
                else -> return@LifecycleEventObserver
            }
            tellUsage()
        }
        lifecycle.addObserver(seen)
        onDispose {
            lifecycle.removeObserver(seen)
            usage.seen = false
            // Gone from a started screen or from the chat view: the person left the chat, and the
            // sheet goes with it. Only a screen being rebuilt (a rotation) keeps the sheet.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !visit.switch.chat) state.usageOpen = false
            tellUsage()
        }
    }
    ChatScreen(
        header = header,
        subject = visit.key,
        actions = actions,
        poll = state.poll,
        state = state,
        textKeys = textKeys,
        images = images,
        now = now,
        onTerminal = onTerminal,
        onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onSend = {
            val poll = state.poll
            val out = state.send(poll?.rows.orEmpty(), poll?.status.orEmpty(), SystemClock.uptimeMillis())
            val chat = visit.chat
            if (out != null) {
                if (chat == null) {
                    state.refused(out, ChatRefusal.Failed("Not connected"))
                } else {
                    app.chatScope.launch {
                        val ups = out.attached.map { ChatUpload(it.name, it.bytes) }
                        when (val sent = withContext(Dispatchers.IO) { chat.sendWithImages(out.typed, ups) }) {
                            is ChatSent.Refused -> state.refused(out, sent.refusal)
                            ChatSent.Typed -> state.typed(out.pending.id, SystemClock.uptimeMillis(), sure = true)
                            ChatSent.Unsure -> state.typed(out.pending.id, SystemClock.uptimeMillis(), sure = false)
                        }
                    }
                }
            }
        },
        onOlder = {
            val chat = visit.chat
            if (chat != null && !state.loadingOlder) {
                scope.launch {
                    state.loadingOlder = true
                    try {
                        val older = visit.lock.withLock { withContext(Dispatchers.IO) { chat.older() } }
                        state.live.saw(older.rows, SystemClock.uptimeMillis(), live = false)
                        visit.readAloud.history(older.rows)
                        val before = state.poll
                        state.poll = if (before != null) older.copy(status = before.status, canSend = before.canSend, question = before.question) else older
                    } finally {
                        state.loadingOlder = false
                        state.olderLoads++
                    }
                }
            }
        },
        onTakeBack = {
            // One at a time; the hub call blocks and reads the log: off the main thread, under the poll's lock.
            if (state.takeBackStarted()) {
                val chat = visit.chat
                app.chatScope.launch {
                    try {
                        val back = if (chat == null) {
                            ChatTakeBack.Refused(ChatTakeBackRefusal.Failed("Not connected"))
                        } else {
                            visit.lock.withLock { withContext(Dispatchers.IO) { chat.takeBack() } }
                        }
                        state.tookBack(back)
                    } finally {
                        state.takingBack = false
                    }
                }
            }
        },
        animate = animate,
        verbTheme = verbTheme,
        ownWords = ownWords,
        sent = sent,
        readAloud = ReadAloudControls(
            on = readAloud.on,
            speaking = readAloud.speaking,
            onToggle = {
                state.noVoice = false
                readAloud.toggle(state.poll?.rows.orEmpty())
            },
            onStop = readAloud::stop,
        ),
        onBoxTap = { if (readAloud.speaking) readAloud.stop() },
        onSessions = {
            val token = state.sessions.show(System.currentTimeMillis())
            val chat = visit.chat
            if (chat == null) {
                state.sessions.took(token, ChatSessions.Failed("not connected"))
            } else {
                scope.launch {
                    val got = withContext(Dispatchers.IO) { chat.sessions() }
                    state.sessions.took(token, got)
                }
            }
        },
        onSwitchSession = { s, opening ->
            val chat = visit.chat
            when {
                chat == null -> state.refusal = refusalOf(ChatRefusal.Failed("Not connected"))
                switchHasQueue(state.poll, state.pending, SystemClock.uptimeMillis()) ->
                    state.refusal = refusalOf(ChatRefusal.Waiting)
                else -> {
                    val token = state.sessions.revision
                    scope.launch {
                        val sent = withContext(Dispatchers.IO) { chat.switchSession(s.id, opening) }
                        if (state.sessions.revision == token) {
                            state.refusal = if (sent is ChatSent.Refused) refusalOf(sent.refusal) else null
                        }
                    }
                }
            }
        },
        onChanges = onChanges,
        onMute = onMute,
        map = map,
        onMap = onMap,
        hint = hint,
        paneRename = paneRename,
        rename = rename,
        screenAttachment = screenAttachment,
        machine = visit.key.machine,
        onAnswer = { choice ->
            // The card has started the step (QuestionCard.start) for the call and step it was
            // tapped on, never the latest poll's (5.4 review); the hub checks and sends it.
            val key = state.card.sentFor
            val chat = visit.chat
            if (key == null || chat == null) {
                state.card.finished(ChatAnswer.NotConnected)
            } else {
                // Skip declines at once; Send answers sends the kept answers (D11), from the first
                // not yet typed; an answer at once (a call without a review step) is a send of one.
                // A Codex answer is always one step (codex-questions D4).
                val answers = state.card.toSend(choice)
                val from = if (choice is ChatChoice.Submit) state.card.sent.toUInt() else 0u
                app.chatScope.launch {
                    // Under the poll's lock: the answer reads the log too.
                    val a = visit.lock.withLock {
                        withContext(Dispatchers.IO) {
                            if (answers == null) chat.answerQuestion(key.first, key.second, choice) else chat.sendAnswers(key.first, answers, from)
                        }
                    }
                    state.card.finished(a, key)
                }
            }
        },
    )
}
