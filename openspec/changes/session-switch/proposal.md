# Switch an agent's session from the chat (#40)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **Only while the agent waits.** My pick: "Switch session" can be picked
   only while the agent is not working and no message of yours is queued;
   while it works the item shows, dimmed, with "When the agent is not
   working" under it. A switch mid-turn would queue the command behind the
   turn (Claude Code) or interrupt it (Codex). The other way: allow it
   always and let the agent handle it as the terminal would.
2. **Which sessions, and how they look.** My pick: the agent's sessions
   from the same folder only (not child folders, as `/resume` itself does),
   newest first, up to 20, the current one left out. Each row shows the
   session's title if it has one (from `/rename`), else its first message
   on one line, and when it was last written ("14:02", "Yesterday",
   "28 Nov"). The other way: include child folders, or show more.
3. **The draft.** My pick: the text in the message box stays where it is,
   with the terminal, and is there after the switch. The other way: clear
   it on a switch.

**What changes for you:** in a chat, the title-bar menu gets "Switch
session". It opens a list of that agent's recent sessions in the folder;
tapping one makes the agent itself resume it (the phone types `/resume`
with the session's id, as you would at the desk), and the chat follows to
that conversation as it does today after a resume at the desk.

**New texts, word for word** (approved as written, 3 December):

| Where | Text |
|---|---|
| Title-bar menu | Switch session |
| Under it, while the agent works | When the agent is not working |
| Sheet title | Sessions in this folder |
| Sheet, none found | No other sessions in this folder |
| A row without a title or message | Untitled session |
| Sheet, the list could not be read | Could not read the sessions: <reason> |
| Sheet failure reasons | not connected, the session has no log yet, the output was cut, it took too long, the log is gone, unexpected output |
| Sheet, the desk call failed | the desk did not answer |
| Switch refused | Not a session, Not connected |
| Row dates | 14:02, Yesterday, 28 Nov, 28 Nov 2025 |

## Why

Switching to an earlier session now means leaving the chat for the
terminal and using `/resume` there.

## What changes

- A desk call lists the agent's sessions for the terminal's folder:
  Claude Code's `~/.claude/projects/<folder>/*.jsonl`, Codex's rollouts
  whose recorded folder is the same. It checks candidate headers to find
  the newest 20 matching sessions, then reads bounded windows for titles
  and first messages.
- Picking one sends `/resume <session id>` to the agent through the
  chat's normal guarded send. Claude Code 2.1.334 takes the id there
  (checked: `/resume [session ID or search term]`). Codex 0.172.0 has
  `/resume`; whether it takes an id inline is not yet checked (task 1.2):
  if it does not, Codex agents get no "Switch session".
- The chat already follows a resume made at the desk (chat-view spec, "/clear
  and new sessions are followed"), so nothing new is needed to show the
  resumed conversation.

## Not in this change

- Starting a new session (`/clear`, `/new`): already sendable as text.
- Sessions of another agent program, or of an agent that has exited
  (#42 is about reopening after exit).

## Impact

- `kudde-chat`: the listing call and its parser; `kudde-mobile`: a
  UniFFI call returning the list.
- Android: the menu item, the sheet, the send.
- Collisions: #44 adds "Rename" to the same title-bar menu; #41 and #47
  share the send path and the queue; `desktop-chat` moves the send core.
