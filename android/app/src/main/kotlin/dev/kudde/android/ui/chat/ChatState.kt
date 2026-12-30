package dev.kudde.android.ui.chat

import android.content.ComponentCallbacks2
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kudde.android.ui.agents.AgentKey
import kotlinx.coroutines.sync.Mutex
import uniffi.kudde_mobile.ChatCall
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatPull
import uniffi.kudde_mobile.ChatTakeBack
import uniffi.kudde_mobile.ChatWindow
import uniffi.kudde_mobile.UsageNote
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** An image open full screen: the row it belongs to (its swipe set) and the image. */
data class Viewer(val row: String, val image: String)

/** A message on its way out: its bubble, the draft it came from, the text to type and the photos to upload. */
class Outgoing(val pending: Pending, val draft: String, val typed: String, val attached: List<Attachment>)

/** Why a send typed nothing, and whether a button to the terminal helps. */
data class Refusal(val text: String, val terminal: Boolean)

fun refusalOf(r: ChatRefusal): Refusal = when (r) {
    ChatRefusal.Waiting -> Refusal("The agent is waiting for you in the terminal", terminal = true)
    ChatRefusal.Exited -> Refusal("The agent has exited", terminal = false)
    ChatRefusal.Changed -> Refusal("This is a different session now", terminal = true)
    is ChatRefusal.Failed -> Refusal(r.reason, terminal = false)
}

/**
 * What one terminal's chat holds besides the poll: the draft, attached photos
 * and pending messages (spec "A draft is kept for each terminal while the app
 * runs"), and where the person is in it. Sheets and the viewer point at rows
 * by key, so they follow a row as the log grows and is read back.
 */
class ChatState {
    private var lastPoll by mutableStateOf<ChatPoll?>(null)
    private var conversation: Pair<String, String>? = null

    /** The last poll: drawn at once when the chat comes back (design D12). */
    var poll: ChatPoll?
        get() = lastPoll
        set(value) {
            val next = value?.conversationId?.let { value.agent to it }
            if (next != null) {
                if (conversation != null && conversation != next) {
                    // The chat-view spec keeps the /clear bubble in the new conversation.
                    pending = pending.mapNotNull { message ->
                        when {
                            !message.slash -> message
                            message.text.trim() == "/clear" -> message.dismissWait()
                            else -> null
                        }
                    }
                }
                conversation = next
            }
            lastPoll = value
        }
    var draft by mutableStateOf("")
    var attached by mutableStateOf<List<Attachment>>(emptyList())
    private var pendingNow by mutableStateOf<List<Pending>>(emptyList())

    /** Setting it ends the dialog refusal once no slash command's wait is open. */
    var pending: List<Pending>
        get() = pendingNow
        set(value) {
            pendingNow = value
            if (refusal?.text == DIALOG_FIRST && value.none { it.waitOpen }) refusal = null
        }
    var refusal by mutableStateOf<Refusal?>(null)
    var noVoice by mutableStateOf(false)

    /** The turn whose answer is still to be read: the working line stays meanwhile. */
    var turnEnd by mutableStateOf<TurnEnd?>(null)

    /** The tool row whose sheet is open, and the call shown in detail. */
    var sheet by mutableStateOf<String?>(null)
    var detail by mutableStateOf<Int?>(null)
    var viewer by mutableStateOf<Viewer?>(null)

    /** Files the agent sent: each one's fetch, what is open full screen, the notice (sent-files). */
    val files = SentFileStates()

    /** Follow new rows at the bottom; off once the person scrolls up. */
    var stick by mutableStateOf(true)
    var loadingOlder by mutableStateOf(false)

    /** Read-backs finished, so a top still in view asks for the next part. */
    var olderLoads by mutableIntStateOf(0)
    /** Whether the usage sheet is open (a tap on the ring). */
    var usageOpen by mutableStateOf(false)

    /** The sheet shows: open, over a chat with a gauge to show it from. */
    val usageShows: Boolean
        get() = usageOpen && poll?.let { gaugeSpoken(it.gaugeUsed, it.gaugeWindow, it.gaugePercent) } != null

    /** The hub hears the sheet's changes one at a time, in order (ChatRoute). */
    val usageTold = Mutex()

    /** The question card's taps and field, and what TalkBack heard of it. */
    val card = QuestionCard()

    /** The "Switch session" sheet (session-switch). */
    val sessions = SessionSheet()
    val cardHeard = CardHeard()
    val live = LiveRows()
    val announced = Announced()
    private var ids = 0L

    /** Where the chat was left: the first row in view and how far it was scrolled; null at the bottom. */
    private var topKey: String? = null
    private var topOffset = 0

    /** The chat leaves the screen with [firstIndex] the first item in view (pending bubbles follow the rows). */
    fun keep(rows: List<ChatRow>, firstIndex: Int, firstOffset: Int) {
        topKey = if (stick) null else rows.getOrNull(firstIndex)?.key
        topOffset = firstOffset
    }

    /**
     * Where the list starts on return: the row it was left at, wherever the
     * rows dropped on leaving moved it; null for the bottom, which follows
     * new rows again (the row is gone, or it was left at the bottom).
     */
    fun startAt(rows: List<ChatRow>): Pair<Int, Int>? {
        val at = topKey?.let { k -> rows.indexOfFirst { it.key == k } }?.takeIf { it >= 0 }
        if (at == null) {
            stick = true
            return null
        }
        return at to topOffset
    }

    /** A tap on a folded line: one call opens straight to its detail. */
    fun openTools(row: ChatRow) {
        sheet = row.key
        detail = if (row.calls.size == 1) 0 else null
    }

    /** Back in the sheet: to the list, or closed when there is only one call. */
    fun closeDetail(calls: List<ChatCall>) {
        if (calls.size <= 1) sheet = null
        detail = null
    }

    /**
     * A text key in the chat's row: its text goes at the end of the draft,
     * after one space unless the draft is empty or ends in a space or a line
     * break. Nothing is sent and no Enter is added; the refusal, pending
     * messages and the keyboard stay as they are.
     */
    fun addText(text: String) {
        draft = withText(draft, text)
    }

    fun closeSheet() {
        sheet = null
        detail = null
    }

    /** A message went out: shown at once, the chat follows the bottom again. */
    fun sent(text: String, images: Int, rows: List<ChatRow>, status: String, now: Long): Pending {
        val p = pendingFor(++ids, text, images, rows, status, now)
        pending = pending + p
        stick = true
        refusal = null
        return p
    }

    /**
     * The send button: the draft and photos leave the box as a pending
     * bubble, to be typed as [Outgoing.typed]. Null when there is nothing to
     * send, or while a slash command's waiting line refuses sends (the draft
     * stays and the refusal says so). While a question card shows there is
     * no message box at all (chat-questions).
     */
    fun send(rows: List<ChatRow>, status: String, now: Long): Outgoing? {
        val text = draft
        if (text.isBlank() && attached.isEmpty()) return null
        // Its paste could land in the desk box between Up and the clearing keys: the draft stays.
        if (takingBack) return null
        sendRefusal(pending, now)?.let {
            refusal = Refusal(it, terminal = true)
            return null
        }
        val out = Outgoing(sent(text, attached.size, rows, status, now), text, typedText(text), attached)
        draft = ""
        attached = emptyList()
        return out
    }

    /** Nothing was typed: the bubble goes, the draft and photos come back (with anything typed meanwhile), and why shows. */
    fun refused(out: Outgoing, r: ChatRefusal) {
        drop(out.pending.id)
        draft = listOf(out.draft, draft).filter { it.isNotBlank() }.joinToString("\n")
        attached = out.attached + attached
        refusal = refusalOf(r)
    }

    /** `terminal.send` took it ([sure]), or may have (no answer in time). */
    fun typed(id: Long, now: Long, sure: Boolean = true) = update(id) { it.typed(now, sure) }

    /**
     * The message the agent's input box still holds 1.5 s after it was typed
     * ([lines]: the terminal's screen), with no row for it: Enter is pressed
     * once more for it, once. Its id, or null.
     */
    fun enterAgain(agent: String, lines: List<String>, now: Long, canSend: Boolean): Long? {
        // Not into a dialog, a shell or another session: the send's own checks. Nor into a take-back.
        if (!canSend || takingBack) return null
        // Claude Code queues only what was entered: in the box again, an Up at the desk put it there to edit.
        val due = pending.filterNot { agent == "claude" && it.wasQueued }
        val p = due.firstOrNull { it.needsEnter(now, boxHolds(agent, lines, it.text, it.images)) } ?: return null
        update(p.id) { it.enteredAgain() }
        return p.id
    }

    /** The terminal's screen read at [now]: a slash command's wait ends at a free input box. */
    fun sawScreen(
        agent: String,
        lines: List<String>,
        now: Long,
        attachment: Any = standaloneWaitScreen,
        rows: () -> List<WaitRow> = { bottomRows(lines).map { WaitRow(it) } },
    ) {
        val visible by lazy(rows)
        val seen = pending.map { it.boxSeen(agent, lines, now, attachment) { visible } }
        if (seen != pending) pending = seen
    }

    fun update(id: Long, change: (Pending) -> Pending) {
        pending = pending.map { if (it.id == id) change(it) else it }
    }

    fun drop(id: Long) {
        pending = pending.filterNot { it.id == id }
    }

    /** A take-back is on its way to the desk: the cancel button does nothing meanwhile. */
    var takingBack by mutableStateOf(false)

    /** The serial of the last pull followed. */
    private var lastPull = 0uL

    /** The texts an Up at the desk moved into the agent's box since the last poll. */
    fun newPulls(pulls: List<ChatPull>): List<String> {
        val fresh = pulls.filter { it.serial > lastPull }
        lastPull = maxOf(lastPull, fresh.maxOfOrNull { it.serial } ?: 0uL)
        return fresh.map { it.text }
    }

    /** The cancel button: false while a take-back already runs, or a send is still on its way (its paste could land mid-way). */
    fun takeBackStarted(): Boolean {
        if (takingBack || pending.any { it.typedAt == null }) return false
        takingBack = true
        return true
    }

    /** The queued messages, and any other with the same text: the desk box may hold that text now (check 251). */
    private fun holdBack() {
        val texts = pending.filter { it.queued }.map { it.text.trim() }.toSet()
        pending = pending.map { if (it.queued || it.text.trim() in texts) it.copy(heldBack = true) else it }
    }

    /** What the desk answered a take-back (take-back-queued D1, D3). */
    fun tookBack(result: ChatTakeBack) {
        takingBack = false
        when (result) {
            // Back in the box, oldest first, one per line, before anything typed meanwhile; their bubbles go.
            // Each returned text takes one queued bubble, oldest first: an equal text still sending stays.
            is ChatTakeBack.Returned -> {
                val left = result.messages.toMutableList()
                pending = pending.filterNot { it.queued && it.takeOne(left) }
                // One queued since the last poll came back as well: typed, not shown queued yet.
                pending = pending.filterNot { it.typedAt != null && it.takeOne(left) }
                draft = (result.messages + draft).filter { it.isNotBlank() }.joinToString("\n")
                refusal = null
            }
            // The bubble turns into the conversation as usual; nothing comes into the box. Keys went to the
            // desk either way: what its box holds is the person's, so no Enter from the phone for these.
            ChatTakeBack.AlreadyTaken -> {
                holdBack()
                refusal = Refusal(ALREADY_TAKEN, terminal = false)
            }
            ChatTakeBack.Unclean -> {
                holdBack()
                refusal = Refusal(NOT_CLEAN, terminal = false)
            }
            is ChatTakeBack.Refused -> takeBackRefusal(result.refusal)?.let { refusal = it }
        }
    }
}

/** [draft] with [text] at its end, one space between them where the draft does not end in whitespace. */
fun withText(draft: String, text: String): String =
    if (draft.isEmpty() || draft.last().isWhitespace()) draft + text else "$draft $text"

/**
 * Each terminal's [ChatState] for the app's run (design D12), never written
 * to storage: the 8 viewed last, as the hub holds their chats. Main thread.
 */
class ChatStates(private val max: Int = 8) {
    private val held = LinkedHashMap<AgentKey, ChatState>(16, 0.75f, true)

    /** The terminal whose chat is on screen, kept by [trim]. */
    var shown: AgentKey? = null

    fun open(key: AgentKey): ChatState {
        val s = held.getOrPut(key) { ChatState() }
        while (held.size > max) held.remove(held.keys.first())
        return s
    }

    /** Android asked to free memory: every held chat but the one on screen goes. */
    fun trim() {
        held.keys.retainAll(setOfNotNull(shown))
    }
}

/** Android asks to free memory: not the plain move to the background, which every return would pay for. */
fun trimsChats(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

/** The calls of the open sheet's row; null when that row is gone. */
fun sheetCalls(rows: List<ChatRow>, key: String?): List<ChatCall>? =
    key?.let { k -> rows.firstOrNull { it.key == k }?.calls?.takeIf { it.isNotEmpty() } }

/** Token counts: "900", "223k" (nearest thousand), "1M", "1.5M". */
internal fun tokens(n: ULong): String {
    if (n < 1000u) return "$n"
    val k = (n + 500u) / 1000u
    if (k < 1000u) return "${k}k"
    val tenths = (n.toLong() + 50_000L) / 100_000L
    return if (tenths % 10L == 0L) "${tenths / 10L}M" else "${tenths / 10L}.${tenths % 10L}M"
}

/** The ring's spoken value: "Context, 47% used", "Context, 283k tokens used"; null without tokens. */
fun gaugeSpoken(used: ULong?, window: ULong?, percent: UInt?): String? = when {
    used == null -> null
    window != null && percent != null -> "Context, $percent% used"
    else -> "Context, ${tokens(used)} tokens used"
}

/** A window's name from its length: "5 hours", "Week", "<n> hours" below a day, "<n> days" from a day; "Window" without a length. */
fun windowName(minutes: UInt?): String = when {
    minutes == null -> "Window"
    minutes == 300u -> "5 hours"
    minutes == 10_080u -> "Week"
    minutes in 60u..119u -> "1 hour"
    minutes < 1_440u -> "${maxOf(1u, minutes / 60u)} hours"
    minutes < 2_880u -> "1 day"
    else -> "${minutes / 1_440u} days"
}

/** A window's share: "41% used", rounded to whole percents. */
fun windowShare(usedPercent: Double): String = "${usedPercent.roundToInt()}% used"

/** [at] on [zone]'s calendar; null when java.time cannot represent it (a reset of Long.MAX_VALUE). */
private fun zoned(at: Long, zone: ZoneId): ZonedDateTime? =
    try { Instant.ofEpochSecond(at).atZone(zone) } catch (_: DateTimeException) { null }

private fun clock(at: Long, zone: ZoneId, is24h: Boolean, locale: Locale): String? =
    zoned(at, zone)?.let { DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a", locale).format(it) }

/** "<time>" on the day of [now], "<day> <time>" on another; null when [at] cannot be represented. */
private fun dayClock(at: Long, now: Long, zone: ZoneId, is24h: Boolean, locale: Locale): String? {
    val t = zoned(at, zone) ?: return null
    val time = clock(at, zone, is24h, locale) ?: return null
    val today = zoned(now, zone)?.toLocalDate()
    return if (t.toLocalDate() == today) time else "${DateTimeFormatter.ofPattern("EEE", locale).format(t)} $time"
}

/** "Resets 15:00" today, "Resets Tue 07:00" on a later day; null for a reset that cannot be shown (the row then has no reset line). */
fun resetLine(resetsAt: Long, now: Long, zone: ZoneId, is24h: Boolean, locale: Locale = Locale.getDefault()): String? =
    dayClock(resetsAt, now, zone, is24h, locale)?.let { "Resets $it" }

/** A reading older than 15 minutes: "As of 14:02" ("As of Tue 14:02" on another day); null while fresh. */
fun asOfLine(at: Long, now: Long, zone: ZoneId, is24h: Boolean, locale: Locale = Locale.getDefault()): String? =
    // Both times showable and in order before the age is taken, so it cannot wrap (check 194).
    if (zoned(now, zone) == null || at > now || now - at <= 15 * 60) null
    else dayClock(at, now, zone, is24h, locale)?.let { "As of $it" }

/** A window whose reset has passed: "Reset at 15:00, no reading since"; null for a time that cannot be shown. */
fun resetPassedLine(resetsAt: Long, zone: ZoneId, is24h: Boolean, locale: Locale = Locale.getDefault()): String? =
    clock(resetsAt, zone, is24h, locale)?.let { "Reset at $it, no reading since" }

/** A window row heard as one line: "5 hours, 41% used, resets at 15:00". A reset that cannot be shown is left out. */
fun windowSpoken(w: ChatWindow, name: String, now: Long, zone: ZoneId, is24h: Boolean, locale: Locale = Locale.getDefault()): String {
    val reset = w.resetsAt
    val share = "$name, ${windowShare(w.usedPercent)}"
    if (reset == null) return share
    return if (reset <= now) {
        resetPassedLine(reset, zone, is24h, locale)?.let { "$name, ${it.replaceFirstChar { c -> c.lowercase() }}" } ?: share
    } else {
        dayClock(reset, now, zone, is24h, locale)?.let { "$share, resets at $it" } ?: share
    }
}

/** Why the sheet has no limits to show. */
fun usageNoteText(note: UsageNote): String = when (note) {
    UsageNote.CODEX_NOT_YET -> "Codex has not reported its limits yet."
    UsageNote.SENSOR_OFF -> "Claude Code shares its limits only with its status line. Run kudde-push usage on at the machine to see them here."
    UsageNote.SENSOR_NO_LIMITS -> "This Claude Code does not report its limits to its status line."
    UsageNote.SENSOR_NO_READING -> "No reading yet. It comes when Claude Code draws its status line, unless this project sets its own."
}

/** The gauge's tap detail: "223k of 475k tokens", "283k tokens used". */
fun gaugeDetail(used: ULong?, window: ULong?): String? = when {
    used == null -> null
    window != null -> "${tokens(used)} of ${tokens(window)} tokens"
    else -> "${tokens(used)} tokens used"
}
