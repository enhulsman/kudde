# Take a queued message back (#47)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **Claude Code only.** My pick: only Claude Code agents. Codex takes a
   message sent while it works into the running turn at its next step,
   usually within a second (spike 2.8), so there is nothing left to take
   back. The other way: also for Codex, once a Codex version keeps such
   messages in a queue (not checked tonight).
2. **All queued messages at once.** My pick: tapping a "Queued" bubble
   offers "Take back", or "Take back all 3" when three are queued, and
   takes every queued message back in their order. Claude Code itself only
   takes its queue back as a whole (its Up key returns all of them; checked
   tonight). The other way: take all back and send the others again at
   once, which retypes messages you did not touch.
3. **A draft already in the box.** My pick: the messages taken back go
   before your draft, each on its own line, so nothing is lost and you
   edit from there. The other way: only offer "Take back" while the box is
   empty.

**What changes for you:** a message you sent while Claude Code works shows
"Queued". Tap it, choose "Take back", and it disappears from the agent's
queue at the desk and comes back into the phone's message box to edit or
delete. If the agent took it in just before, the bubble turns into the
conversation as usual and a short note says so.

**New texts, word for word** (`TEXT PENDING` until approved):

| Where | Text |
|---|---|
| Menu on a Queued bubble (and TalkBack action) | Take back |
| Same, several queued | Take back all <n> |
| Note, the agent was faster | The agent already took it in |
| Note, the desk box did not clear | Could not take it back cleanly. Check the agent's box at the desk. |

## Why

A message sent while the agent works can be wrong by the time the turn
ends, and today the only way to stop it is at the desk.

## What the probe showed (Claude Code 2.1.334, throwaway agent, tonight)

- A message sent during a long command shows above the box as
  "Queued · ctrl+enter to send now", the box reads "Press up to edit
  queued messages", and the log gets an `enqueue` record with its text.
- One Up key moves every queued message into the agent's own input box,
  one per line, and the log gets a `popAll` record. The agent does not send
  it when the turn ends; it waits in the box.
- Ctrl+U clears the box's last line only; Backspace then Ctrl+U clears the
  line before. Two queued messages were cleared with Ctrl+U, Backspace,
  Ctrl+U.
- If the agent reaches a step before the message is taken back, it takes
  it in (`remove` with reason `absorbed_mid_turn`), in the probe 2 s after
  sending when the command went to the background.

## What changes

- A take-back sends Up to the agent, confirms the `popAll` record for the
  queued text, clears the desk box line by line, checks on the screen that
  it is empty, and puts the text into the phone's box.
- The phone presses Up only while the screen shows "Press up to edit queued
  messages" (the desk box is empty and a queue exists) and the log still
  holds the message as queued. Up on an empty box with no queue would bring
  back an older prompt instead.

## Not in this change

- Codex (pick 1). Taking back a single message out of several (pick 2).
- Attachments: a photo sent with a queued message is already on the desk;
  its placeholder comes back in the text as the agent shows it.

## Impact

- `kudde-chat`: read `popAll` records; the take-back sequence and its
  checks. `kudde-mobile`: a UniFFI call with its outcome.
- Android: the bubble's menu and TalkBack action, the notes, the draft.
- Collisions: `desktop-chat` moves the send and pending core (task 2.4);
  #41, #40 and #71 share the send path.
