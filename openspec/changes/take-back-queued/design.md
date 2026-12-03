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

### D3. The look

A queued Claude Code bubble is drawn dimmed. The newest queued bubble has
a small cancel button (× icon) on its right; tapping it takes all queued
messages back. Its TalkBack label reads "Take back" or "Take back all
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
