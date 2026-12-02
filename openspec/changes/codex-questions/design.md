# Design: answer Codex's questions from the chat

## Context

The question card (chat-view, "A pending question shows as a card") answers
Claude Code's `AskUserQuestion` from a hook record checked against the
screen. Codex 0.172 has its own tool, `request_user_input`, offered in Plan
mode only (report 226). Its call is written to the rollout before the
dialog shows, so the rollout the chat already follows can stand in for the
hook's record.

## D1. The record is the open call in the rollout

The card's record for a Codex chat is the last `function_call` named
`request_user_input` in the shown thread's rollout with no
`function_call_output` for its `call_id`. Its `arguments` string is parsed
as JSON; any shape the parser cannot read (no questions, more than three,
an option with no label, a missing `id`) is unreadable and gives the card's
"Open the terminal" form. Unknown fields are ignored. A call that has an
output is answered; the card does not show for it.

## D2. The screen must show the call

The dialog is read from its last `Question k/n` line down, never from the
chat above it. The card shows only when the screen shows question k's text
and every option as its numbered row in the call's order, then the "None of
the above" row (box-drawing characters and runs of spaces folded, as for
Claude Code). The second column holds the option's description; a cut or
wrapped description does not decide (only labels and the question must
match), so a narrow terminal still shows the card.

## D3. Keys

Before each step, as today: `terminal.get` shows the same agent, process,
process start and session, and `blocked` with the kind `question`; the
rollout's call is still open; the screen shows the call's question k and
its options, and the pointer `›` on one row. The keys are then computed
from that read: Down presses from the pointer's row to the chosen row, and
Enter, all in one `terminal.keys` call. "None of the above" with a note:
Down presses to its row, Tab, the note as text, Enter, in one call after
the same checks; with no note, Enter on the row. After the keys the screen
is read again, and the rollout's output for the call confirms the answer.
If the digit keys turn out to select a row (task 1.2), a digit replaces the
Down presses, as for Claude Code, since it does not depend on the pointer.

## D4. Several questions (pick 3)

The probe saw one question per call. Until a probe shows how Codex steps
through two or three (`Question 2/3`, whether Enter moves on, whether a
review step exists), such a call shows its questions with "Open the
terminal". The probe's result decides whether the existing review-step
flow ("The phone keeps the answers until Send") applies.

## D5. No Skip

Codex has no decline: Esc interrupts the turn (its own hint line). The
Codex card therefore has no Skip button (pick 2).

## Risks

- Codex changes the tool's shape or screen. The parser fails closed to
  "Open the terminal"; the screen check refuses a changed dialog.
- The pointer moves between the read and the keys (someone at the desk).
  The keys are one call computed from a read taken just before; a moved
  pointer sends the wrong row only if the desk moves it in that instant,
  the same window the Claude Code card accepts for digit keys. The digit
  keys, if they work, close it.
