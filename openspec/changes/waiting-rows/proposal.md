# The terminal's bottom rows while a command waits (#39)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **Look, don't answer.** My pick: the rows are shown only; the dialog is
   still answered in the terminal (the waiting line's button stays). The
   other way: arrow, Enter and Esc keys under the rows to answer from the
   chat. That sends keys into a dialog the phone only sees a copy of, which
   is the risk #112 exists for, so it waits for that.
2. **How much, and how wide.** My pick: up to the last 16 rows of the
   terminal, blank rows at the bottom left out, at most 45% of the chat's
   height (taller scrolls, starting at the bottom). Rows keep the desk's
   width and are not wrapped, so a dialog's box lines stay straight; a row
   wider than the phone scrolls sideways, all rows together. The other way:
   shrink the text until the desk width fits (at 120 columns that is too
   small to read on a phone).
3. **Plain or coloured.** My pick: plain text in the terminal's font, in the
   chat's text colours. Claude Code's pickers mark the chosen line with a
   pointer (❯), which plain text keeps; Codex's marks are checked in the
   build's screenshots. The other way: the
   terminal's own colours and highlight, drawn like the terminal view (more
   work, and a highlighted row is the only cue some dialogs give).

**What changes for you:** send `/model` from the chat and, where the chat
says "Waiting for the terminal: /model may have opened a dialog there.", the
dialog's rows now show under that line, live, as the terminal draws them.
You can read the choices, then tap through to the terminal to answer, or
answer at the desk. When the dialog closes, the rows go with the line.

## Why

The waiting line says a dialog may be open but not what it asks. Switching
to the terminal to read it, and back, is the step this saves.

## What changes

- While the waiting line shows, a panel under it shows the terminal's last
  rows from the screen the chat already reads for that line (no new desk
  read; the screen is watched at the desk's size while the chat shows).
- The panel follows the screen as it changes and goes when the line ends.
- When the screen copy is not live (the connection dropped), the panel is
  hidden and the waiting line shows as today.

## Texts

None new: the panel sits under the existing waiting line, its buttons and
texts unchanged. TalkBack reads the panel's rows as text.

## Not in this change

- Answering from the chat (pick 1).
- Showing the rows for a dialog opened at the desk: the chat does not know
  of it (the existing known limit).

## Impact

- Android chat only: the waiting line's drawing and the screen text it
  already receives. No Rust or UniFFI change.
- Collisions: #112 (keys to a question dialog) and the question card share
  the bottom of the chat; `desktop-chat` moves the wait decision to shared
  Rust but not its drawing.
