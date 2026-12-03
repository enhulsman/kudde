# Read answers aloud, reply by dictation (#29)

## Summary for the owner

**Decided 2026-12-03 16:13:** a mode in the chat's title-bar menu, the
answer's words only, dictation through the phone keyboard's microphone,
and the five texts below marked approved. One change: tables are read out.

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **How a table is read.** My pick: "Table, 3 rows", then each row as
   one sentence, each cell after its column name as the table writes it:
   "Name: website, Status: running." An empty cell is skipped. Long tables are read whole; Stop
   ends them. Only the opening "Table, <n> rows" is new wording.
2. **Which language the voice speaks.** My pick: each answer is checked
   for its language on the phone (Android's own language detection, no
   new library). Dutch answers get a Dutch voice, everything else an
   English voice, whatever language the phone is set to. When an answer
   is too short to tell, or no Dutch voice is installed, it is English.
   The fixed phrases ("Code, 12 lines", "Table, 3 rows") stay English,
   spoken in the answer's voice. The other way: always the phone's own
   language, which reads English answers with a Dutch accent if the phone
   is set to Dutch.

**What changes for you:** open a chat, choose "Read answers aloud", put
the phone down: each answer is spoken at the phone's own speed, in English
or Dutch to match the answer, music ducks under it. A bar above the
message box reads "Reading aloud" with "Stop" while it speaks. Tap the
box and dictate the reply.

**Texts, word for word** (`TEXT PENDING` until approved):

| Where | Text | State |
|---|---|---|
| Title-bar menu (checked while on) | Read answers aloud | approved |
| Bar above the message box, while speaking | Reading aloud | approved |
| Its button | Stop | approved |
| Spoken for a code block | Code, <n> lines (1: Code, 1 line) | approved |
| Note, no speech engine on the phone | No voice for reading aloud on this phone | approved |
| Spoken before a table's rows | Table, <n> rows (1: Table, 1 row) | TEXT PENDING |

The approved "Table" is replaced by the table's rows.

## Why

Following an agent away from the desk means reading the screen; with this,
a back-and-forth works by ear.

## What changes

- Android's text-to-speech reads the chat's "said" rows: the same rows the
  chat already picks as new answers for TalkBack (`Announced` in
  `ChatRows.kt`), as plain text from the chat's Markdown, tables read row
  by row.
- Each answer's language is detected on the phone; Dutch answers get a
  Dutch voice, all others an English voice.
- While the mode is on, TalkBack's own announcement of new answers is left
  out, so nothing is said twice.
- Audio: a transient, ducking audio focus while speaking; another app
  taking focus (a call) stops it.

## Not in this change

- Reading while the chat is not on screen (in the background, or with the
  screen locked from another screen). Whether the chat keeps receiving
  answers with the screen locked while it is open is checked in task 1.2;
  if not, the mode speaks only while the screen is on.
- Our own microphone button; the keyboard's microphone covers dictation.
  A Kudde microphone with its own transcription is drafted as a separate
  issue.
- Voices in languages other than English and Dutch.

## Impact

- Android only; no Rust or UniFFI change.
- `ui/chat`: the menu item, the bar, a plain-text form of an answer, a
  speaker around Android's `TextToSpeech`, a language pick per answer.
- Collisions: #38 and #39 change the chat screen's lower part; the
  accessibility spec's "the chat announces new answers" gains an exception.
