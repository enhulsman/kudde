# Read answers aloud, reply by dictation (#29)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **A mode, not a button.** My pick: "Read answers aloud" in the chat's
   title-bar menu turns on a mode for that chat. It reads the last answer
   at once, then each new answer as it arrives, until you turn it off or
   leave the chat. This is the "spoken back-and-forth on the go" you
   described for 1.x on 2026-11-17. The other way: a one-off "Read the last
   answer" each time.
2. **What is read.** My pick: the answer's words only, with formatting
   marks dropped; a code block is said as "Code, 12 lines" and a table as
   "Table", not read out; a link is read by its text. Tool calls, your own
   messages and the agent's thinking are never read. The other way: read
   code blocks too.
3. **Dictation.** My pick: nothing new; the phone keyboard's microphone
   already works in the message box. Speech stops the moment you tap the
   message box, so the microphone does not hear the agent. The other way:
   a microphone button of our own that sends when you stop talking, which
   needs the microphone permission (a new permission for kudde).

**What changes for you:** open a chat, choose "Read answers aloud", put
the phone down: each answer is spoken in the phone's own voice and speed,
music ducks under it. A bar above the message box reads "Reading aloud"
with "Stop" while it speaks. Tap the box and dictate the reply.

**New texts, word for word** (`TEXT PENDING` until approved):

| Where | Text |
|---|---|
| Title-bar menu (checked while on) | Read answers aloud |
| Bar above the message box, while speaking | Reading aloud |
| Its button | Stop |
| Spoken for a code block | Code, <n> lines (1: Code, 1 line) |
| Spoken for a table | Table |
| Note, no speech engine on the phone | No voice for reading aloud on this phone |

## Why

Following an agent away from the desk means reading the screen; with this,
a back-and-forth works by ear.

## What changes

- Android's text-to-speech reads the chat's "said" rows: the same rows the
  chat already picks as new answers for TalkBack (`Announced` in
  `ChatRows.kt`), as plain text from the chat's Markdown.
- While the mode is on, TalkBack's own announcement of new answers is left
  out, so nothing is said twice.
- Audio: a transient, ducking audio focus while speaking; another app
  taking focus (a call) stops it.

## Not in this change

- Reading while the chat is not on screen (in the background, or with the
  screen locked from another screen). Whether the chat keeps receiving
  answers with the screen locked while it is open is checked in task 1.2;
  if not, the mode speaks only while the screen is on.
- Our own microphone button (pick 3).

## Impact

- Android only; no Rust or UniFFI change.
- `ui/chat`: the menu item, the bar, a plain-text form of an answer, a
  speaker around Android's `TextToSpeech`.
- Collisions: #38 and #39 change the chat screen's lower part; the
  accessibility spec's "the chat announces new answers" gains an exception.
