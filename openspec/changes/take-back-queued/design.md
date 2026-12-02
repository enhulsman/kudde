## Context

The chat shows "Queued" for a Claude Code message while its log holds an
`enqueue` record with its text and no `remove`. Sends go through
herdr-core (`terminal.send`, guarded by status); single keys through
`terminal.keys`. The screen can be read at any time.

## Decisions

### D1. The sequence, each step checked

1. Check: the agent is the same process and session the message went to;
   the log holds it queued; the screen's input box reads "Press up to edit
   queued messages".
2. Press Up.
3. Wait (up to 2 s) for a `popAll` record. Its text is what came back.
   If a `remove` with `absorbed_mid_turn` came first: "The agent already
   took it in"; nothing else is pressed.
4. Clear the desk box: Ctrl+U, then Backspace and Ctrl+U once per further
   line of the returned text.
5. Read the screen: the input box must be empty. If not, the note "Could
   not take it back cleanly..." shows and nothing more is pressed.
6. Put the returned text (the queued messages, without the desk's own
   wrapping) before the phone's draft, one per line.

### D2. Text that was not in the record

If the desk box shows more than the `popAll` text (someone typed at the
desk meanwhile), step 5 fails and the phone stops. No guess.

## Risks

- The queue key and record names belong to Claude Code and may change:
  tests pin the 2.1.334 shapes; an unknown shape leaves "Take back" out.
- Between step 1 and step 2 the agent may take the message in and the box
  may stay as checked; then Up recalls an older prompt into the desk box.
  Step 3 sees no `popAll`, step 4 does not run, and the note asks to check
  the desk. Recorded as a known limit unless a later Claude Code reports
  its queue in the status.
