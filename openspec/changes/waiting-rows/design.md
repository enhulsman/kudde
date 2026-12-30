## Context

The chat already reads the terminal's screen text (a list of rows at the
desk's size) to decide when the waiting line shows and ends (chat-view,
"Slash and shell commands are sent as typed"). The terminal session is
watched at desk size while the chat shows, so the text is live without a
new read; a read with positive history is forbidden (it could scroll
another viewer) and is not needed.

## Decisions

### D1. Reuse the screen text the wait already reads

The panel is drawn from the same rows the wait decision used, so what it
shows and whether the line shows can never disagree. Bottom blank rows are
dropped, then the last 16 kept.

### D2. Plain monospaced text, no wrap

A dialog's box lines need straight columns, so rows are not wrapped; one
horizontal scroll state moves all rows. The terminal font and the chat's
dim text colour; no cell colours (pick 3).

### D3. Live only

When the session reports the screen is not live (disconnected or
reconnecting), the panel is hidden rather than showing a stale copy that
looks current.

## Known limits

- A screen-only change at the desk reaches the panel on the next chat poll.
  While the chat is idle, that can take about 5 seconds.
- A switch or resume to another conversation in the same terminal ends the
  pending command once the chat's lookup reports the new conversation.
  Until then, one poll can show the new conversation's picker rows under
  the old command.
- A failed read and a reply without a status both give an empty status, so
  the waiting line keeps waiting through either until a status returns or
  Dismiss is tapped.
- A wide glyph in the second-to-last column: the panel sizes the row to the
  glyph's drawn end, so the last cell adds no sideways extent.
- While a status arrives with no usable live frame (just after a
  reattach), a queued Codex message can lose its Queued label until the
  next usable screen read.
- Every state the core reports starts a new screen identity, the phone's
  own resize included, so the rows hide until the next wait decision after
  it.

## Risks

- Claude Code dialogs that mark the choice only by highlight (no pointer)
  read as unmarked in plain text; pick 3's other way covers it.
- Height on a small phone with the keyboard open: 45% of the remaining
  chat height can be a few rows; the panel scrolls and starts at the
  bottom, where dialogs put their choices.
