## Context

Agent names come from the terminal's `name`, else its `title` (agent-names
spec). herdr-core 0.1.23 cannot change either after start; the title is
what the agent program sets. Claude Code and Codex each have a `/rename`
command that changes their session title.

## Decisions

### D1. Send the agent's own command

Rename reuses the chat's send path (the same refusals, the same pending
handling), sending `/rename <cleaned title>`. No core or UniFFI change. The
title cleaning is the display cleaning already in `herdr-proto`, applied
before sending so a pasted line break cannot split the command or send a
second line.

### D2. Offered only where it can work

Only for a terminal with agent status, program Claude Code or Codex, and no
`name`: a `name` wins over the title in every list, so a rename there would
show no change. A shell gets nothing: `/rename` typed into a shell runs a
command.

### D3. No wait for confirmation

The dialog closes once the send is accepted. The new title arrives through
the terminal list as any title change does. If the agent ignores the
command (an older version), the title simply stays.

## Risks

- A send while the agent works: Claude Code and Codex queue typed input;
  whether a queued `/rename` runs as a command or is sent to the model as
  text is to be probed (task 1.2) before the build. If it goes to the model,
  Rename is offered only while the agent waits for input.
- Codex's title: whether Codex's thread name reaches the terminal title is
  to be probed (task 1.2); if not, Rename is Claude Code only.
