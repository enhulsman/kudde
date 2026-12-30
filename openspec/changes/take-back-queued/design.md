## Context

The chat shows "Queued" for a Claude Code message while its log holds an
`enqueue` record with its text and no `remove`. Sends go through
herdr-core (`terminal.send`, guarded by status); single keys through
`terminal.keys`. The screen can be read at any time.

## Decisions

### D1. The sequence, each step checked

1. Check: the agent is the same process and session the message went to;
   the log holds it queued; the screen's input box reads "Press up to edit
   queued messages". If the box holds other text, the second note shows
   and nothing is pressed.
2. Press Up.
3. Read what came back, up to 1 s: a `popAll` record gives the queued
   text; a `remove` record means the agent took it in first. Read the
   desk box on the screen either way.
4. Clear the desk box: Ctrl+U, then Backspace and Ctrl+U once per further
   line the box shows (the queued text, or an older prompt Up recalled).
5. Read the screen: the box must be empty. If not, the note "Could not
   take it back cleanly..." shows and nothing more is pressed.
6. With `popAll`: put the returned text (without the desk's wrapping)
   before the phone's draft, one per line. With `remove` or no record:
   the note "The agent already took it in"; nothing goes into the phone's
   box.

Measured on the desk (proposal): 0.14 s for one message, 0.20 s for two,
0.07 s for clearing a recalled older prompt.

### D2. Text that was not in the record

If the desk box shows more lines than the `popAll` text (someone typed at
the desk meanwhile), only the lines the phone knows are not cleared
blindly: the phone clears what Up brought back, step 5 finds text left,
and it stops with the note. No guess.

Check 249 (3 December) tightened D1 and D2 without new texts: step 1 also
checks the screen shows the very messages the log holds queued, under
exactly the hint, and every key call goes only after a check that the
process (pid and start) and session are still the ones checked first.
Step 4 clears only what the box provably holds from Up: exactly the
`popAll` texts, or, without `popAll`, an older prompt under a "History"
border. Anything else (a word or line typed at the desk, text Up brought
back whose record came late, a box that never showed the popped text) is
left untouched and ends with the second note. Each `popAll` or `remove`
record accounts for its own message. When the fresh read before Up finds
the agent took the message in, the first note shows and nothing is
pressed. On the phone, no Enter and no send goes during a take-back, no
Enter goes afterwards for a message a take-back left at the desk, and
equal texts are matched once per queue entry.

Check 251 (3 December), again without new texts: the box is compared
with what Up brought back exactly, only padding at a line's end aside; a
paste placeholder counts only when its size is the text's; queued messages
on screen match exactly, or by their start only where the screen cut them
with "…"; a `popAll` naming no queued message is dropped, one naming
several gives each back on its own, and a record in a reply after the
second is late. An older prompt under a "History" border is cleared only
when it is exactly one of the person's prompts the log holds (the approved
"agent was faster" scenario stays; one the log does not hold is left with
the second note). The process baseline is the one the phone's send went
to, where the phone sent to this session. A queue gone from the screen
before Up reads the log once more: taken in shows the first note. On the
phone, a take-back that ends with either note stops the automatic Enter
for every pending message with the same text.

The phone sitting (10 to 30 December) changed three things. Claude Code
2.1.358 draws its working line between the queue and the input box, so the
screen check read an empty queue and refused without a note: the queue now
ends at its own hint line, wherever the working line is, and entries above
the known ones count only when they are the log's last prompts in order. A
message pulled back at the desk (Up there, a `popAll` in the log) now loses
its bubble on the phone, where it stayed on "Sending…"; records read with
the first look at a log are history and move nothing. And the phone never
presses Enter for a Claude Code message once shown queued: found in the box
again, someone put it there to edit.

Known limits, no extra handling:

- A queued message whose text, or first paragraph, repeats the log's last
  prompt can let Up go before its own record is read; the text then stays
  in the desk's box and nothing is cleared.
- A pull at the desk is missed, and its bubble stays, when the log grew by
  more than 2 MB since the phone last read it, or for a slash command when
  the terminal detaches during that very read.
- A photo sent without text can lose its bubble to a desk pull of a
  one-line message holding a "/" while the photo is still on its way.
- Text typed at the desk in the short time between the box read and the
  clearing keys is cleared with it (and an appended space at a line's end
  is never visible on the screen).
- A queued message containing "ctrl+enter to send now" is read as the
  queue's own line, so the screen check may count it wrongly.
- When the clearing keys land but their reply, or the confirming screen
  read, fails, the text is gone from the desk and not in the phone's
  draft; the second note shows.
- The key call names no process: a check of the process and session goes
  right before each one, and a change in between is not caught.

### D3. The look

A queued Claude Code bubble is drawn dimmed. The newest queued bubble has
a small cancel button (× icon) on its right; tapping it takes all queued
messages back. From the tap to the answer the × is the working spinner, as
the owner saw no sign that his tap had landed. Its TalkBack label reads "Take back" or "Take back all
<n>". Tapping the bubble itself does nothing new, so a stray tap never
takes a message back.

## Risks

- The queue key and record names belong to Claude Code and may change:
  tests pin the 2.1.334 shapes; an unknown shape leaves "Take back" out.
- Between step 1 and step 2 the agent may take the message in; then Up
  recalls an older prompt into the desk box. Step 4 clears it and step 5
  checks, so nothing is left at the desk (measured 0.07 s).
- The phone's link adds its round trip to each of about four calls; the
  phone check measures the whole take-back.
