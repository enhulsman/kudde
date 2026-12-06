package dev.kudde.android.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kudde.android.R
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.LineIconImage
import dev.kudde.android.ui.terminal.TitleBarMenuItem
import dev.kudde.android.ui.theme.KuddeScrim
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatSession
import uniffi.kudde_mobile.ChatSessions

// Switching an agent's session from the chat (session-switch; spec "An
// agent's session can be switched from the chat"). The title bar's menu
// offers "Switch session" while a log is shown; it can be picked only while
// the agent waits. The sheet lists the agent's other sessions in the folder
// (the hub reads them on the desk); a pick makes the agent itself resume the
// session, and the chat follows as after a resume at the desk. The message
// box is never touched. Texts approved by the owner on 3 December.

const val SWITCH_SESSION = "Switch session"
const val SWITCH_WHEN = "When the agent is not working"
const val SESSIONS_TITLE = "Sessions in this folder"
const val NO_SESSIONS = "No other sessions in this folder"
const val UNTITLED_SESSION = "Untitled session"

fun sessionsFailed(reason: String) = "Could not read the sessions: $reason"

/**
 * "Switch session" can be picked: the agent is not working and no message
 * of the person's is queued or on its way (one that never arrived waits for
 * nobody).
 */
fun switchEnabled(poll: ChatPoll?, pending: List<Pending>, now: Long): Boolean {
    return poll != null && poll.status != "working" && !switchHasQueue(poll, pending, now)
}

internal fun switchHasQueue(poll: ChatPoll?, pending: List<Pending>, now: Long): Boolean =
    poll?.queued?.isNotEmpty() == true ||
        pending.any { it.state(now) == PendingState.Queued || it.state(now) == PendingState.Sending }

/** The menu offers it while the chat shows an agent's log (Claude Code or Codex) and the agent runs. */
fun switchOffered(poll: ChatPoll?): Boolean =
    poll != null && poll.connected && poll.found == ChatFound.FOUND && !poll.exited && poll.agent in setOf("claude", "codex")

/** The menu's "Switch session", dimmed with its note while the agent works; null when not offered. */
fun switchMenuItem(poll: ChatPoll?, pending: List<Pending>, now: Long, onClick: () -> Unit): TitleBarMenuItem? {
    if (!switchOffered(poll)) return null
    val enabled = switchEnabled(poll, pending, now)
    return TitleBarMenuItem(SWITCH_SESSION, LineIcon.History, onClick = onClick, enabled = enabled, note = if (enabled) null else SWITCH_WHEN)
}

/** A row's text: its title, else its first message on one line, else "Untitled session". */
fun sessionLabel(s: ChatSession): String {
    fun line(t: String) = t.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    return line(s.title).ifEmpty { line(s.first) }.ifEmpty { UNTITLED_SESSION }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** When a session was last written, in the phone's [zone]: "14:02" today, "Yesterday", "28 Nov", "28 Nov 2025" another year. */
fun sessionWhen(modified: ULong, nowMs: Long, zone: ZoneId): String {
    if (modified == 0uL || modified > Long.MAX_VALUE.toULong()) return ""
    val at: ZonedDateTime = try {
        Instant.ofEpochSecond(modified.toLong()).atZone(zone)
    } catch (_: DateTimeException) {
        return ""
    }
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val day = at.toLocalDate()
    return when {
        day == today -> clock.format(at)
        day == today.minusDays(1) -> "Yesterday"
        day.year == today.year -> dayMonth.format(at)
        else -> dayMonthYear.format(at)
    }
}

/** The sessions sheet: open, and the list once it came (null while it loads). */
class SessionSheet {
    var open by mutableStateOf(false)
        private set
    var listed by mutableStateOf<ChatSessions?>(null)
        private set

    /** The wall clock when it opened, for the rows' times. */
    var openedAt = 0L
        private set
    var zone: ZoneId = ZoneId.systemDefault()
    var revision = 0
        private set

    /** Opens it, loading; the token names this opening's list for [took]. */
    fun show(nowMs: Long): Int {
        open = true
        listed = null
        openedAt = nowMs
        return ++revision
    }

    /** The list for opening [token]; false (and dropped) when the sheet closed or opened again since. */
    fun took(token: Int, got: ChatSessions): Boolean {
        if (!open || token != revision) return false
        listed = got
        return true
    }

    fun close() {
        open = false
        listed = null
        revision++
    }
}

/** The sheet over the chat: the title, then a row per session, or why there is none. A pick closes it. */
@Composable
internal fun SessionsSheet(sheet: SessionSheet, onPick: (ChatSession, ULong) -> Unit) {
    val c = KuddeTheme.colors
    val maxH = LocalConfiguration.current.screenHeightDp.dp * 0.62f
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(KuddeScrim).clickable(remember { MutableInteractionSource() }, null, onClick = sheet::close))
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxH)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(sheetColor())
                .clickable(remember { MutableInteractionSource() }, null) {},
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(c.dim))
            }
            val closeLabel = stringResource(R.string.sheet_close)
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Box(
                    Modifier.align(Alignment.CenterStart).size(44.dp).clip(CircleShape)
                        .clickable(role = Role.Button, onClick = sheet::close).semantics { contentDescription = closeLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIconImage(LineIcon.Close, c.fg, 22.dp)
                }
                BasicText(
                    SESSIONS_TITLE,
                    style = KuddeType.settingRow.copy(color = c.fg, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 52.dp),
                )
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                when (val got = sheet.listed) {
                    null -> Spacer(Modifier.height(56.dp))
                    is ChatSessions.Failed -> Said(sessionsFailed(got.reason))
                    is ChatSessions.Listed ->
                        if (got.sessions.isEmpty()) Said(NO_SESSIONS)
                        else for (s in got.sessions) SessionRow(s, sheet) {
                            if (sheet.open && sheet.listed === got) {
                                sheet.close()
                                onPick(s, got.opening)
                            }
                        }
                }
                Spacer(Modifier.navigationBarsPadding().height(16.dp))
            }
        }
    }
}

@Composable
private fun Said(text: String) {
    BasicText(
        text,
        style = KuddeType.body.copy(color = KuddeTheme.colors.dimText),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

/** One session: its text on one line, when it was last written at the right. */
@Composable
private fun SessionRow(s: ChatSession, sheet: SessionSheet, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BasicText(
            sessionLabel(s),
            style = KuddeType.body.copy(color = c.fg),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        BasicText(sessionWhen(s.modified, sheet.openedAt, sheet.zone), style = KuddeType.secondary.copy(color = c.dimText))
    }
}
