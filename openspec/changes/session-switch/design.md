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
64 KiB for title records. A first message that starts in the last 200 bytes
of those 64 KiB shows cut short. The phone parses the response as untrusted
text.

### D2. Resume by the agent's own command

The phone sends `/resume <id>` and Enter through the chat's existing send,
with its status guard (idle), so a turn that started meanwhile refuses it.
For a done agent, herdr-core has no matching guard, so the phone reads the
terminal status again immediately before sending. A turn can still start
between that read and the write, a known limit shared by every chat send
to a done agent.
The phone never edits the session file or starts a process.
A pick is tied to the connection its list came from. After a reconnect, a
pick from the open sheet is refused with "Not a session"; the person opens
the sheet again.

### D3. Codex

Codex rollouts record their folder in the first record. The listing reads
it to keep the same-folder rule. If `/resume <id>` is not taken inline by
Codex (task 1.2), Codex has no switch in this change.

A Codex rollout keeps no title, and its first user message sits some 170 to
235 KiB in, after the instructions Codex writes first, so a 64 KiB read
would leave every row "Untitled session". The title is therefore the
session's last whole entry (`thread_name`) in `session_index.jsonl` in the
Codex home, of which the last 1 MiB is read once per listing. Without a title,
the first message is looked for in the rollout's first 512 KiB. A message
that starts there but whose 200-byte excerpt runs past the read is read on
to the end of its excerpt (at most 256 bytes more). The desk
charges the index, all candidate headers and message reads to one 10 MiB
budget. If the budget runs out before the listing is determined, the
sheet reads "Could not read the sessions: the output was cut". An excerpt
the budget cuts counts as not determined.

### Known limits

These are accepted for this change. Closing the first needs a change to the
desk protocol.

- The session in the terminal can change on the desk between the phone's
  last lookup and `terminal.send`. That call has no session precondition,
  so `/resume` can reach the new session. Separately, the opening records
  the process id but not its start time, so a reused process id running the
  same session cannot be told apart.
- A valid pick from a second sheet can be refused when the first sheet's
  list call reaches the hub after the second's. The person opens the sheet
  again.
- Leaving, or opening the sheet again, after `terminal.send` has gone out
  cannot take it back: the desk may still type the command, and the chat
  does not count it as sent.
- The listing follows symlinks in the parent folders of the session
  folders. It accepts a Claude Code log that records no folder. A folder
  name written in a different but equivalent JSON spelling can leave a
  session out, plain ASCII names included (`"/work/api"` written as
  `"\/work\/api"`). A session folder that is itself a symlink lists no
  other sessions.
- Records are matched in the spelling the agents write. A metadata key
  written with an escaped character (in `type`, `payload`, `id` or `cwd`)
  is not recognised, and a Claude Code title record with a field whose
  value is an object or a list is passed over: the session is then left
  out, listed without its title, or (a Claude Code log whose `cwd` key is
  escaped) taken as a log that records no folder. None of the logs
  checked use such spellings.
- The first message is taken from a Claude Code text block only when the
  block starts `{"type":"text","text":"`, as Claude Code writes it, with no
  other key or space before the text. A user record that also holds a
  tool result is passed over, text block included. A wrapper whose
  opening `<` is written as an escape is not recognised as a wrapper and
  can become the label. A raw DEL character in a block before the
  person's text ends the search in that record.
- A Codex title whose 200-byte excerpt ends in a split escaped surrogate
  pair (an emoji written as two escapes) keeps the title, which the phone
  then shows as "Untitled session" without falling back to the first
  message. The agents write such characters as UTF-8, not as escapes.
- A Codex rollout that grows while it is listed can show the start of its
  first message as the label: its size is read before its first read, and
  a record appended in between that crosses the read's end is taken as
  whole.
- A checked file replaced by a FIFO between its check and its read can be
  read as empty and listed untitled. A current log whose parent folder
  cannot be searched is reported as "the log is gone".
- A kill that cannot be caught (SIGKILL) leaves the script's temporary
  folder behind.
- The listing needs GNU coreutils and findutils and an awk that reads
  NUL-separated records (gawk and mawk do; BusyBox awk does not); on other
  desks the sheet reads "Could not read the sessions: unexpected output".
  The script ends the list with a check record (a backslash and a
  newline) and fails the listing unless the awk wrote it back escaped as
  the last line, with as many lines as records. That checks the count and
  the last record, not each earlier one: an awk that swapped or repeated
  earlier records would pass. None of the awks checked does.

## Risks

- A session id the agent no longer knows (deleted between list and pick):
  the agent shows its own error; the chat stays on the current session.
- Large project folders: row and byte bounds are described in D1 and D3.
