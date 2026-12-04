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

## Known limit

A screen-only change at the desk reaches the panel on the next chat poll.
While the chat is idle, that can take about 5 seconds.

## Risks

- Claude Code dialogs that mark the choice only by highlight (no pointer)
  read as unmarked in plain text; pick 3's other way covers it.
- Height on a small phone with the keyboard open: 45% of the remaining
  chat height can be a few rows; the panel scrolls and starts at the
  bottom, where dialogs put their choices.
