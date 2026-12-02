# Mute one agent session (#18)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **Shared or this phone only.** My pick: shared, kept on the desk as a
   label on the terminal, so every phone stops alerting for that agent and
   the desk's alert sender skips it. The reason: an alert reaches the phone
   in the background carrying only the terminal's address, so a mute kept
   on one phone cannot tell the muted agent from a new one started later in
   the same terminal; the desk can. The desk app ignores the label, so
   nothing changes on the desk's screen. The other way: this phone only,
   which needs the desk to add the agent's identity to every alert (a
   change to the alert sender either way).
2. **When it ends.** My pick: with the agent's process. The label names the
   process (its id and start time); a new agent in the same terminal is a
   new process and alerts normally, and a restarted Claude Code session
   counts as new. Unmute ends it sooner. The other way: with the session
   (a resumed session stays muted), which needs the session's identity read
   on the desk for every alert.
3. **Where and how it shows.** My pick: "Mute alerts" in the terminal
   screen's title-bar menu (it reads "Unmute alerts" while muted), and a
   small crossed-bell mark after the agent's name in the Agents list and the
   terminal screen's title. An alert already shown for it is removed at
   once. The other way: a long press on the row in the Agents list.

**What changes for you:** open an agent you never talk to (an orchestrator,
an agent stuck in a loop), choose "Mute alerts" in its menu, and it stops
alerting on every phone and stops counting in Stay connected's notification.
Its row keeps a crossed bell. Start a new agent in that terminal and it
alerts as usual.

## Why

Some agents need nothing from you but still alert and count. Muting a whole
machine (today's "Mute alerts" in Machines) is too wide.

## What changes

- A terminal label `kudde.mute` holding the muted agent's process id and
  start time, set and cleared from the phone through herdr-core's
  `terminal.label`.
- The desk's alert sender (`kudde-push`) sends no alert, and no "cleared",
  for a terminal whose label matches its current agent process.
- The phone leaves a muted agent out of Stay connected's counts and removes
  its shown alert; the Agents list and the terminal title show the mark.

## Texts

New texts, for approval (`TEXT PENDING` until approved).

| Where | Text |
|---|---|
| Title-bar menu | Mute alerts / Unmute alerts |
| TalkBack, after the agent's name | muted |

The crossed bell is a new line icon in the existing set.

## Not in this change

- Muting a plain terminal (a shell): it does not alert.
- A mute that outlives the agent's process (pick 2).

## Impact

- `kudde-push`: read the label, compare with the terminal's process.
- `herdr-proto` / `kudde-mobile`: set and clear the label; expose it in the
  terminal list (UniFFI field).
- Android: the menu item, the mark, the counts, removing a shown alert.
- Collisions: #44 adds "Rename" to the same menu; #70 changes how alerts
  are addressed, not what is sent.
