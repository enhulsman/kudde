package dev.kudde.android.ui.chat

import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatTakeBackRefusal

// Taking queued messages back from a Claude Code agent (take-back-queued,
// design D3; chat-view "Queued messages can be taken back from a Claude
// Code agent"). Pure: the route calls the hub, the state applies the outcome.

/** The note when the agent took the message in before Up arrived. */
const val ALREADY_TAKEN = "The agent already took it in"

/** The note when the desk box did not read empty after clearing. */
const val NOT_CLEAN = "Could not take it back cleanly. Check the agent's box at the desk."

/** How strongly a queued Claude Code bubble is dimmed. */
const val QUEUED_ALPHA = 0.55f

/** The cancel button's TalkBack label: one queued message, or how many it takes back. */
fun takeBackLabel(n: Int): String = if (n == 1) "Take back" else "Take back all $n"

/**
 * The messages Claude Code holds queued, oldest first: each drawn dimmed, the
 * newest with the cancel button. None for Codex (pick 1).
 */
fun takeBackable(agent: String?, pending: List<Pending>): List<Pending> =
    if (agent == "claude") pending.filter { it.queued } else emptyList()

/** A refusal shown as a send's refusal is; null where no existing text fits (nothing shows). */
fun takeBackRefusal(r: ChatTakeBackRefusal): Refusal? = when (r) {
    ChatTakeBackRefusal.Waiting -> refusalOf(ChatRefusal.Waiting)
    ChatTakeBackRefusal.Exited -> refusalOf(ChatRefusal.Exited)
    ChatTakeBackRefusal.Changed -> refusalOf(ChatRefusal.Changed)
    is ChatTakeBackRefusal.Failed -> refusalOf(ChatRefusal.Failed(r.reason))
    // Never offered (Codex), or the queue or its hint already gone: the next poll shows what became of it.
    ChatTakeBackRefusal.NotClaude, ChatTakeBackRefusal.NotQueued, ChatTakeBackRefusal.NotOnScreen -> null
}
