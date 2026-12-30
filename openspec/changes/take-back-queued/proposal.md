# Take a queued message back (#47)

## Summary for the owner

**Answered 3 December** ("sounds fine as specified for now", with a
different look and two conditions): Claude Code only (pick 1); taken-back
text goes before the draft (pick 3); no menu: a queued message shows
dimmed until it is sent, with a small cancel button on its right; only if
a take-back is near-instant (about a second or less); when the phone
pressed Up at the wrong moment it cleans the desk box itself; nothing
beyond these checks, rarer cases are known limits.

**Measured** (Claude Code 2.1.335, throwaway agent on the desk, 3
December; times from the Up key to the desk box cleared and confirmed
empty, measured on the desk):

| Case | Runs | Time |
|---|---|---|
| One queued message | 5 | 0.14 s each (the `popAll` record after 0.10 s) |
| Two queued messages | 2 | 0.20 s each |
| The agent took it in just before (a `remove` record) | 2 | seen after 0.04 to 0.06 s; nothing else pressed |
| Up brought back an older prompt; cleared and checked | 3 | 0.07 s each |

The phone adds its link to the desk for each of about four calls (Up,
the log, the clearing keys, the screen), so on the phone a take-back
should land well under a second on a home or office network. That is an
estimate; the phone check (task 3.4) measures it, and the build stops if
it is clearly slower.

**Mine, for your read: several queued messages.** Claude Code gives its
queue back only as a whole. So every queued bubble is dimmed, and only the
newest one carries the cancel button; one tap takes all of them back, in
order, one per line. TalkBack names how many ("Take back all 2"). A
button on each bubble that took back the others too would surprise; a
button that took back only one is not something Claude Code allows.

**What changes for you:** a message you send while Claude Code works shows
dimmed, with a small cancel button on its right, until the agent takes it.
Tap the button and the message leaves the agent's queue at the desk and
comes back into the phone's box, before anything you had typed. If the
agent took it in a moment before, the bubble turns into the conversation
as usual and a short note says so; anything Up brought back at the desk is
cleared by the phone. Codex messages look as today.

**Texts, word for word** (new or changed with the button; `TEXT PENDING`
until approved):

| Where | Text |
|---|---|
| Cancel button, TalkBack, one queued | Take back |
| Cancel button, TalkBack, several queued | Take back all <n> |
| Note, the agent was faster | The agent already took it in |
| Note, the desk box still holds text after clearing (for example typed at the desk) | Could not take it back cleanly. Check the agent's box at the desk. |

The button shows an × icon and no words. The dimmed bubble keeps the
existing "Queued" for TalkBack.

## Why

A message sent while the agent works can be wrong by the time the turn
ends, and today the only way to stop it is at the desk.

## What the probes showed (Claude Code 2.1.334 and 2.1.335)

- A message sent during a long command shows above the box as
  "Queued · ctrl+enter to send now", the box reads "Press up to edit
  queued messages", and the log gets a `queue-operation` record
  `enqueue` with its text.
- One Up key moves every queued message into the agent's own input box,
  one per line, and the log gets `popAll`. The agent does not send it when
  the turn ends; it waits in the box.
- Ctrl+U clears the box's last line; Backspace then Ctrl+U clears the line
  before.
- If the agent reaches a step first, it takes the message in (`remove`).
  Up on an empty box with no queue brings back an older prompt from the
  agent's history (the box's top border then reads "History k/n").

## What changes

- A take-back checks the screen shows "Press up to edit queued messages",
  presses Up, reads what came back (the log's `popAll`, else the box),
  clears the desk box line by line, checks on the screen that it is empty,
  and puts the queued text into the phone's box. An older prompt that Up
  brought back instead is cleared the same way and never reaches the
  phone's box.
- The bubble: dimmed while queued; the newest queued bubble has the cancel
  button.

## Known limits (no extra handling)

- Codex (pick 1). Taking back one message out of several (Claude Code
  gives its queue back whole).
- Text typed at the desk while the phone takes back: the note asks to
  check the desk; the phone does not guess what to delete.
- Claude Code may change its queue key or records: tests pin today's
  shapes; an unknown shape shows no cancel button.
- A photo sent with a queued message is already on the desk; its
  placeholder comes back in the text as the agent shows it.
- A slow link makes each of the four calls slower; the times above are the
  desk's share.

## Impact

- `kudde-chat`: read `popAll` and `remove` records; the take-back sequence
  and its checks. `kudde-mobile`: a UniFFI call with its outcome.
- Android: the dimmed bubble, the cancel button and its TalkBack label,
  the notes, the draft.
- Collisions: `desktop-chat` moves the send and pending core (task 2.4);
  #41, #40 and #71 share the send path.
