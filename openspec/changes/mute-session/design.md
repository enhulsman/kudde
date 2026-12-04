## Context

A push from the desk carries the machine, the terminal's address, a name,
the state and the kind; nothing about which process or session. The phone's
chat already identifies an agent session by its process id, the process
start time (read from `/proc/<pid>/stat`) and the session file (send
target, kudde-chat `send.rs`). herdr-core 0.1.23 keeps free-form labels on a
terminal (`terminal.label`), which every client sees and nothing interprets.

## Decisions

### D1. The mute lives on the desk, as a label

`kudde.mute=<pid>:<start>`. Shared by every phone and read by the alert
sender, which already watches the terminal list. A label that does not parse
or names another process mutes nothing, so a stale label is harmless.

### D2. Matching on the desk

The alert sender reads the foreground agent's pid and start time the same
way the chat's lookup does, and skips alerts and "cleared" pushes for a
match. A muted agent's earlier alert is removed by the phone that muted it;
other phones keep theirs until opened (a known limit unless a "cleared" is
sent once on mute). The phone matches the label on PID alone. A replacement
that reuses the PID with a different start time appears muted and stays out
of the counts until its label is cleared. The hub checks the process and the
current label before it writes, but `terminal.label` takes no condition, so
the write can land just after a change. A mute then names a process that is
gone (alerts never match it); an Unmute can clear a mute another phone wrote
in that moment.

### D3. The phone

The terminal list carries the label; the menu item writes it with the
process the chat lookup found; counts and the mark read it.

## Risks

- A process id reused after a restart with the same start second: not
  realistic on one terminal; recorded.
- Without the chat lookup (a terminal whose log is not found), the phone
  has no start time; then the label holds the pid only and the sender
  matches on pid alone.
