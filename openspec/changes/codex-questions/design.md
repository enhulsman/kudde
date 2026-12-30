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

Fix round (3 December, check 241): on the desk the tail fails closed. Once
a record's envelope names a `function_call`, only the exact question shape
(`type`, optional `status` and `id`, `name` `request_user_input`, then
`arguments`) crosses, whole; once it names a `function_call_output`, only a
header with its string `call_id` (after `type` and an optional `id`)
crosses; any other layout is dropped before it is sent. The header window
is 400 bytes (the real call's name and output's `call_id` end past byte
200); a record over the read limit is classified by its own first 400
bytes, so an oversized output still closes its call. Before the keys the
card is bound to the process it was first shown for (pid and process
start from the poll's lookup), the rollout must be read through to its
last complete record without a failed read, and call `id` must be the open
call; a newer call asking the same words is not this card's.

Fix round (3 December, check 243): the call or output type counts once its
closing quote is read, whatever follows it (a space before `,` or `}`
included). A call or output dropped in another layout leaves a `drop` line
at its offset, and a record too large to read its `skip` line; past either,
no earlier question stays open. The card needs a concrete process start
from the lookup. Before the keys, a reread whose cursor lies past the
file's end fails, and a read that moves no further counts as the end only
when the script reports a last record still being written (`partial`,
judged from the byte at the size taken, not the file's current last byte).
A failed header read of an oversized record leaves the cursor at it.

Build note (3 December; its 200-byte header is superseded by the 400-byte
window above): the rollout tail drops every `function_call` and
`function_call_output` record twice over, in the desk-side awk (`hidden()`,
`crates/kudde-chat/src/tail.rs`) and in `parse_chunk`, to save bytes, so as
built the chat never sees the call. The tail must pass a `function_call`
whose header (first 200 bytes) names `"name":"request_user_input"` (both
probe rollouts hold it there, after `type`, `status` and `id`), and each
`function_call_output` as a short header with its `call_id` only (as
`custom_tool_call` already is), never its output text.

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
Down presses to its row and Tab in one call after the same checks; once
the screen shows the notes field open (`› Add notes`), the note is typed
with its Enter (`terminal.send`, as for a Claude Code note: a keys call
carries key names, not text, build note 3 December); a note with a line
break is refused, its Enter would send early. With no note, Enter on the
row. After the keys, on a question that is not the last, the screen read
again confirms the answer (D4); on the last the dialog closes, and the
rollout's output for the call confirms it.
The digit keys (report 233) pick a row and move on to the next question;
on the last question they were not tried. So on a question that is not
the last, an option is the digit of its row (with nine options or fewer),
which does not depend on the pointer; on the last question, and for "None
of the above", the Down presses as above.

## D4. Several questions (pick 3, report 233)

Codex shows a call's questions one at a time in one dialog, `Question k/n
(m unanswered)`; Enter or a digit on a question that is not the last
answers it and moves to the next, and Enter on the last sends every answer
at once, with no review step. The card follows the dialog: it shows the
question the screen's `Question k/n` line names, and a tap answers that
question after D3's checks. On a question that is not the last, the answer
counts as arrived when the screen then shows `Question k+1/n` (the rollout
holds no output until the last); on the last, when the rollout holds the
call's output. The phone keeps no answers of its own, so the Claude Code
review step ("The phone keeps the answers until Send") does not apply; a
question answered at the desk is simply not the one the screen names.
Answering in order, the card never meets Codex's "Submit with unanswered
questions?" confirmation; when the screen shows it (someone at the desk
skipped a question), the card shows "Open the terminal". Enter after a
note on a question that is not the last was not probed: the screen check
after the keys decides, as for every step.

## D5. No Skip

Codex has no decline: Esc interrupts the turn (its own hint line). The
Codex card therefore has no Skip button (pick 2).

## Risks

- Codex changes the tool's shape or screen. The parser fails closed to
  "Open the terminal"; the screen check refuses a changed dialog.
- Known limit (check 243): the desk matches the question shape as a
  prefix. A record that repeats `name` or `arguments` after the allowed
  question fields (duplicate keys, which JSON allows but no Codex writes)
  crosses whole, later arguments included.
- Known limit (check 241): a record whose envelope deviates from the
  canonical key order crosses whole for Rust's structural pass.
- The pointer moves between the read and the keys (someone at the desk).
  The keys are one call computed from a read taken just before; a moved
  pointer sends the wrong row only if the desk moves it in that instant,
  the same window the Claude Code card accepts for digit keys. The digit
  keys close it for every question but the last.
