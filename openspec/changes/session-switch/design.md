## Context

The chat locates an agent's live log through a desk probe (`kudde-chat`
`locate.rs`): Claude Code's `~/.claude/sessions/<pid>.json` names the
session, whose log is `~/.claude/projects/<folder>/<id>.jsonl`; Codex's open
rollout is found through its process. When the session in front changes,
the chat looks the log up again and shows the new conversation. Sends go
through herdr-core's guarded `terminal.send`.

## Decisions

### D1. Listing on the desk, bounded

One exec call, with the folder of the current log as its argument, lists
the newest 20 matching session files by modification time and prints the
id and time per file, plus title and message excerpts of up to 200 bytes.
Folder checks may read candidate headers before a row counts toward the limit.
Claude Code reads the first 64 KiB for the folder and message, and the last
64 KiB for title records. The phone parses the response as untrusted text.

### D2. Resume by the agent's own command

The phone sends `/resume <id>` and Enter through the chat's existing send,
with its status guard (idle), so a turn that started meanwhile refuses it.
For a done agent, herdr-core has no matching guard, so the phone reads the
terminal status again immediately before sending. A turn can still start
between that read and the write, a known limit shared by every chat send
to a done agent.
The phone never edits the session file or starts a process.

### D3. Codex

Codex rollouts record their folder in the first record. The listing reads
it to keep the same-folder rule. If `/resume <id>` is not taken inline by
Codex (task 1.2), Codex has no switch in this change.

A Codex rollout keeps no title, and its first user message sits some 170 to
235 KiB in, after the instructions Codex writes first, so a 64 KiB read
would leave every row "Untitled session". The title is therefore the
session's last whole entry (`thread_name`) in `session_index.jsonl` in the
Codex home, of which the last 1 MiB is read once per listing. Without a title,
the first message is looked for in the rollout's first 512 KiB. The desk
charges the index, all candidate headers and message reads to one 10 MiB
budget. If the budget runs out before the listing is determined, the
sheet reads "Could not read the sessions: the output was cut".

## Risks

- A session id the agent no longer knows (deleted between list and pick):
  the agent shows its own error; the chat stays on the current session.
- Large project folders: row and byte bounds are described in D1 and D3.
