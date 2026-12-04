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

Three more known limits, all narrow races on one person's desk (Codex 281):

- A start the phone or the sender has not read yet matches any start. A
  handled record kept with the PID alone (or one saved before records named
  the process) is taken for a replacement that reuses the PID, with the same
  state and turn, until a start is read; that one alert is lost.
- A phone that showed a mute before its chat lookup read the start sends
  Unmute (or Mute) with the PID alone. If another process reused the PID and
  another phone muted it, the stale tap clears (or rewrites) that newer
  label.
- The sender looks at the terminal list once per chunk of events. A block or
  finish and the Unmute in the same chunk are seen only unmuted, so that
  muted turn alerts after the delay. Looking per event would undo the
  labels-before-replay order that keeps a new phone from a muted alert.

### D3. The phone

The terminal list carries the label; the menu item writes it with the
process the chat lookup found; counts and the mark read it.

## Risks

- A process id reused after a restart with the same start second: not
  realistic on one terminal; recorded.
- Without the chat lookup (a terminal whose log is not found), the phone
  has no start time; then the label holds the pid only and the sender
  matches on pid alone.
