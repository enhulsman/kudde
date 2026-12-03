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
the newest 20 session files by modification time and prints, per file, the
id, the time, a title record if present, and the first user message cut
to 200 bytes. No file is read past its first 64 KiB, except title records,
found by a bounded scan of the file's last 64 KiB (Codex: see D3). The phone parses this as
untrusted text, like every other desk call.

### D2. Resume by the agent's own command

The phone sends `/resume <id>` and Enter through the chat's existing send,
with its status guard (idle), so a turn that started meanwhile refuses it.
The phone never edits the session file or starts a process.

### D3. Codex

Codex rollouts record their folder in the first record. The listing reads
it to keep the same-folder rule. If `/resume <id>` is not taken inline by
Codex (task 1.2), Codex has no switch in this change.

A Codex rollout keeps no title, and its first user message sits some 170 to
235 KiB in, after the instructions Codex writes first, so a 64 KiB read
would leave every row "Untitled session". The title is therefore the
session's last whole entry (`thread_name`) in `session_index.jsonl` in the
Codex home, of which the last 1 MiB is read; without one, the first message
is looked for in the rollout's first 512 KiB, about twice the largest
offset seen, which bounds a listing at 10 MiB read.

## Risks

- A session id the agent no longer knows (deleted between list and pick):
  the agent shows its own error; the chat stays on the current session.
- Large project folders: bounded by D1 (20 files, fixed read sizes).
