# Answer Codex's questions from the chat (#113)

## Summary for the owner

**Answered** (Ezra, 3 December, via the desk: "yes to all"; the three
picks below stand and the texts are approved):

1. **What the card offers.** My pick: the options, and Codex's own "None of
   the above" with an optional note, answered from the card as a Claude Code
   question is today. The other way: the options only, with "None of the
   above" left to the terminal.
2. **No Skip for Codex.** My pick: a Codex card has no Skip button. Codex
   has no way to decline a question: its Esc stops the whole turn. The
   other way: a "Stop the turn" button that sends Esc, with its own text.
3. **Several questions in one call.** My pick: answered one at a time, the
   way the terminal shows them ("Question 1/2"), each sent after its own
   checks, once a desk probe has shown how Codex steps through them. Until
   that probe, a call with more than one question shows its questions with
   "Open the terminal" only. The other way: always "Open the terminal" for
   such calls.

**What changes for you:** when Codex, in Plan mode, asks you to choose
(for example "Which colour?" with Red and Blue), the chat shows the same
card a Claude Code question gets: the question, its options numbered as in
the terminal, and "None of the above". A tap answers it at the desk after
the same checks as today (same agent, still waiting, the terminal showing
that question). No hook is needed: Codex writes the question into its own
log before it waits. Outside Plan mode Codex does not ask such questions, so
nothing else changes.

**New texts, word for word** (approved 3 December; everything else reuses
the question card's approved texts):

| Where | Text |
|---|---|
| Codex's own last row | None of the above |
| Its note field hint | Add a note (optional) |
| Its button | Send |

## Why

A Codex agent waiting on a choice today shows only "Open the terminal",
though the phone could answer it as it answers Claude Code.

## What the probe showed (report 226; Codex 0.172.0, throwaway agent, 3 December)

- Codex offers `request_user_input` in Plan mode only.
- While it waits, herdr-core reports `blocked` with the kind `question`,
  and refuses a plain send ("typing would answer its dialog").
- The question is in the rollout before Codex waits: a `function_call`
  named `request_user_input` whose `arguments` hold `questions`, each with
  `header`, `id`, `question` and `options` (`label`, `description`). The
  answer is a `function_call_output` with the same `call_id`:
  `{"answers": {"<id>": {"answers": ["Blue"]}}}`; with a note,
  `["None of the above", "user_note: <note>"]`.
- The screen: `Question 1/1 (1 unanswered)`, the question, the options
  numbered from 1 with the pointer `›` on the first, and a last row "None
  of the above" with "Optionally, add details in notes (tab)"; descriptions
  show in a second column.
- Down moves the pointer, Enter submits; Tab on "None of the above" opens a
  note row, and Enter sends the note with it. Esc interrupts the turn.
- Not tried in that probe: several questions in one call, the digit keys.

## What the second probe showed (report 233; Codex 0.173.0, 3 December)

- A call's questions show one at a time in one dialog, `Question k/n (m
  unanswered)`, with ←/→ between them. Enter or a digit on a question that
  is not the last answers it and moves on; Enter on the last sends every
  answer at once, with no review step.
- Sent with a question unanswered, Codex first asks "Submit with
  unanswered questions?" (Proceed, Go back); a skipped question's output is
  an empty list.
- Tab clears a note and leaves the pointer on "None of the above". A long
  description wraps under its column.

## What changes

- The chat reads an open `request_user_input` call (no output yet) from the
  rollout it already follows; that call is the card's record, in place of
  the Claude Code hook's.
- The card shows when the status is `blocked` with the kind `question`, the
  target is unchanged, and the screen shows the call's question and every
  option in order under `Question k/n`.
- An answer presses keys only after the same checks as today, with the
  log's call still open in place of the hook's record; the keys come from a
  fresh read of the pointer's row, never from a count kept on the phone.

## Not in this change

- Codex questions outside Plan mode (Codex does not ask them there).
- A Skip or stop button (pick 2).

## Impact

- `kudde-chat`: parse `request_user_input` calls and outputs from Codex
  rollouts; read Codex's question screen; plan its keys.
- `kudde-mobile`: the card's record and answer checks for a Codex chat.
- Android: the card's "None of the above" row and note; no Skip for Codex.
- Collisions: `chat-approval-requests` (#53) touches the same poll; build
  after it lands.
