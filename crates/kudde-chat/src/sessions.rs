//! The agent's other sessions in the current session's folder, for "Switch
//! session" (session-switch design D1, D3). The phone runs [`SCRIPT`] on the
//! desk through `machine.exec` and reads what it prints as untrusted text.
//!
//! `sh -c SCRIPT sh <claude|codex> <current log> <current session id>`:
//!
//! - Claude Code: the `<id>.jsonl` files beside the current log, newest
//!   first by modification time. A file whose name is not a session id is
//!   passed over (subagent folders, other files, hostile names).
//! - Codex: the rollouts under the `sessions` folder that holds the current
//!   one, newest first; of the newest [`CODEX_SCAN`], those whose first
//!   record names the same folder (`cwd`) as the current rollout's. Codex
//!   keeps no title in the rollout: the title is the session's last whole
//!   entry in `session_index.jsonl` in the Codex home (the folder holding
//!   `sessions`), of which the last 1 MiB is read. Without one, the first
//!   message is looked for in the rollout's first [`CODEX_FIRST_READ`]
//!   bytes, as Codex writes its instructions before it.
//!
//! Only the newest [`MAX`] sessions other than the current one are read; a
//! Claude Code log not past its first 64 KiB, except its last 64 KiB for its
//! title (`custom-title`, written by `/rename`, again over the session).
//! Prints per session `session <id> <mtime>`, then `title <text>` and up to
//! five `first <text>` candidates for the first message: raw JSON string
//! content, cut to 200 bytes, which [`parse`] decodes. Ends with `end`;
//! `missing` when the current log is gone.

use crate::Agent;

/// The most sessions listed, the current one not counted.
pub const MAX: usize = 20;

/// The most Codex rollouts whose first record is read for its folder.
pub const CODEX_SCAN: usize = 200;

/// How far into a Codex rollout its first user message is looked for: the
/// script's `far`. Codex writes some 170 to 235 KiB of instructions first.
pub const CODEX_FIRST_READ: usize = 512 * 1024;

/// No apostrophes inside: the awk programs are single-quoted shell.
pub const SCRIPT: &str = r#"a=$1; cur=$2; sid=$3; max=20; scan=200; head=65536; far=524288; ix=1048576
[ -r "$cur" ] || { echo missing; exit 0; }
LC_ALL=C; export LC_ALL
# A session id: 36 hex digits and dashes.
isid() {
  case $1 in *[!0-9a-f-]*|'') return 1;; esac
  [ ${#1} -eq 36 ]
}
# The raw JSON string after the key $2 in the first record of file $1.
firstkey() {
  head -c $head "$1" | head -n 1 | awk -v key="$2" '
    { i = index($0, key); if (!i) exit
      s = substr($0, i + length(key), 4096)
      for (j = 1; j <= length(s); j++) {
        c = substr(s, j, 1)
        if (c == "\\") { j++; continue }
        if (c == "\"") { print substr(s, 1, j - 1); exit }
      } }'
}
# The first message candidates in the first $2 bytes of file $1.
firsts() {
  head -c $2 "$1" | awk -v a="$a" '
    a == "claude" && index($0, "\"type\":\"user\"") && !index($0, "\"isMeta\":true") && !index($0, "\"isSidechain\":true") && !index($0, "\"type\":\"tool_result\"") {
      k = "\"message\":{\"role\":\"user\",\"content\":"
      m = index($0, k); if (!m) next
      r = substr($0, m + length(k))
      if (substr(r, 1, 1) == "\"") t = substr(r, 2, 200)
      else { k = "{\"type\":\"text\",\"text\":\""; i = index(r, k); if (!i) next; t = substr(r, i + length(k), 200) }
      print "first " t; if (++n == 5) exit
    }
    a == "codex" && index($0, "\"item\":{\"type\":\"UserMessage\"") {
      r = substr($0, index($0, "\"item\":{\"type\":\"UserMessage\""))
      i = index(r, "\"content\":["); if (!i) next
      r = substr(r, i); k = "\"text\":\""; i = index(r, k); if (!i) next
      print "first " substr(r, i + length(k), 200); if (++n == 5) exit
    }'
}
# The last title record of a Claude Code log $1: its last 64 KiB, else its first.
title() {
  prog='BEGIN { k = "{\"type\":\"custom-title\",\"customTitle\":\"" } index($0, k) == 1 { t = substr($0, length(k) + 1, 200) } END { if (t != "") print "title " t }'
  t=$(tail -c $head "$1" | awk "$prog")
  [ -n "$t" ] || t=$(head -c $head "$1" | awk "$prog")
  [ -z "$t" ] || printf '%s\n' "$t"
}
# The thread name of Codex session $1: its last whole entry in the last
# $ix bytes of the session index, as Codex writes it (id first).
ctitle() {
  [ -f "$idx" ] || return 0
  k="{\"id\":\"$1\",\"thread_name\":\""
  tail -c $ix "$idx" | grep -F "$k" | awk -v k="$k" '
    index($0, k) == 1 && substr($0, length($0)) == "}" {
      r = substr($0, length(k) + 1, 4096)
      for (j = 1; j <= length(r); j++) {
        c = substr(r, j, 1)
        if (c == "\\") { j++; continue }
        if (c == "\"") { t = substr(r, 1, j - 1); break }
      } }
    END { if (t != "") print "title " substr(t, 1, 200) }'
}
one() {
  echo "session $2 $(stat -c %Y "$1" 2>/dev/null || echo 0)"
  if [ "$a" = claude ]; then
    title "$1"
    firsts "$1" $head
  else
    t=$(ctitle "$2")
    if [ -n "$t" ]; then printf '%s\n' "$t"; else firsts "$1" $far; fi
  fi
}
n=0
if [ "$a" = claude ]; then
  dir=${cur%/*}
  ls -t "$dir" 2>/dev/null | while IFS= read -r f; do
    id=${f%.jsonl}
    [ "$id.jsonl" = "$f" ] && isid "$id" && [ "$id" != "$sid" ] && [ -f "$dir/$f" ] || continue
    one "$dir/$f" "$id"
    n=$((n + 1)); [ $n -lt $max ] || break
  done
elif [ "$a" = codex ]; then
  case $cur in */sessions/*) ;; *) echo end; exit 0;; esac
  root=${cur%/sessions/*}/sessions
  idx=${cur%/sessions/*}/session_index.jsonl
  want=$(firstkey "$cur" '"cwd":"')
  find "$root" -type f -name 'rollout-*.jsonl' -printf '%T@ %p\n' 2>/dev/null | sort -rn | head -n $scan | while IFS= read -r l; do
    f=${l#* }
    b=${f##*/}; id=${b%.jsonl}; id=${id#"${id%????????????????????????????????????}"}
    case $b in rollout-*-"$id".jsonl) ;; *) continue;; esac
    isid "$id" && [ "$id" != "$sid" ] && [ -f "$f" ] || continue
    [ -n "$want" ] && [ "$(firstkey "$f" '"cwd":"')" = "$want" ] || continue
    one "$f" "$id"
    n=$((n + 1)); [ $n -lt $max ] || break
  done
fi
echo end
"#;

/// One session the sheet lists.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Session {
    pub id: String,
    /// When its file was last written, in seconds since the epoch.
    pub modified: u64,
    /// Its title (Claude Code's `/rename`), on one line.
    pub title: Option<String>,
    /// The person's first message, on one line.
    pub first: Option<String>,
}

/// What the script printed.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Listing {
    /// Newest first, at most [`MAX`].
    Sessions(Vec<Session>),
    /// The current log is gone.
    Missing,
}

/// The script's first argument for `agent`.
pub fn agent_arg(agent: Agent) -> &'static str {
    match agent {
        Agent::Claude => "claude",
        Agent::Codex => "codex",
    }
}

/// What [`SCRIPT`] printed; none when the output is not the script's (cut,
/// or something else answered).
pub fn parse(out: &str) -> Option<Listing> {
    let mut lines = out.lines().map(|l| l.trim_end_matches('\r'));
    let mut sessions: Vec<Session> = Vec::new();
    // Whether the last `session` line was taken: facts after a dropped one
    // belong to nobody.
    let mut open = false;
    let mut ended = false;
    for line in lines.by_ref() {
        let (k, v) = line.split_once(' ').unwrap_or((line, ""));
        match k {
            "missing" if sessions.is_empty() && !open => return Some(Listing::Missing),
            "end" => {
                ended = true;
                break;
            }
            "session" => {
                let mut parts = v.split_whitespace();
                let (id, time) = (parts.next().unwrap_or(""), parts.next().unwrap_or(""));
                open = false;
                if let (true, Ok(modified)) = (is_session_id(id), time.parse::<u64>())
                    && !sessions.iter().any(|s| s.id == id)
                {
                    sessions.push(Session {
                        id: id.to_owned(),
                        modified,
                        title: None,
                        first: None,
                    });
                    open = true;
                }
            }
            "title" if open => {
                let s = sessions.last_mut()?;
                s.title = Some(one_line(&decode(v))).filter(|t| !t.is_empty());
            }
            "first" if open => {
                let s = sessions.last_mut()?;
                if s.first.is_none() {
                    s.first = persons(&decode(v));
                }
            }
            _ => {}
        }
    }
    if !ended {
        return None;
    }
    sessions.sort_by_key(|s| std::cmp::Reverse(s.modified));
    sessions.truncate(MAX);
    Some(Listing::Sessions(sessions))
}

/// A session id as both agents write it: 36 characters of lowercase hex
/// digits and dashes.
pub fn is_session_id(s: &str) -> bool {
    s.len() == 36
        && s.bytes()
            .all(|b| b == b'-' || b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}

/// The text the phone types to switch to session `id`; none for anything
/// that is not a session id.
pub fn resume(id: &str) -> Option<String> {
    is_session_id(id).then(|| format!("/resume {id}"))
}

/// The person's own first message from a candidate: none for what the
/// agent wrapped (a command, its output, a notification) or an interrupt.
fn persons(text: &str) -> Option<String> {
    let t = crate::unwrap_sent(text);
    let t = t.trim();
    if t.is_empty() || t.starts_with('<') || t.starts_with("[Request interrupted") {
        return None;
    }
    Some(one_line(t)).filter(|t| !t.is_empty())
}

/// Whitespace runs as one space, control characters left out, trimmed.
fn one_line(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut space = false;
    for c in s.chars() {
        if c.is_whitespace() {
            space = !out.is_empty();
        } else if !c.is_control() && c != '\u{fffd}' {
            if space {
                out.push(' ');
                space = false;
            }
            out.push(c);
        }
    }
    out
}

/// The content of a JSON string as the script printed it: up to its closing
/// quote, or to its end when the cut came first; an escape or character the
/// cut split is left out.
fn decode(raw: &str) -> String {
    let mut out = String::new();
    let mut it = raw.chars();
    let hex4 = |it: &mut std::str::Chars| -> Option<u32> {
        let mut v = 0;
        for _ in 0..4 {
            v = v * 16 + it.next()?.to_digit(16)?;
        }
        Some(v)
    };
    while let Some(c) = it.next() {
        match c {
            '"' => break,
            '\\' => {
                let Some(e) = it.next() else { break };
                match e {
                    'n' | 'r' | 't' => out.push(' '),
                    'b' | 'f' => {}
                    'u' => {
                        let Some(u) = hex4(&mut it) else { break };
                        if (0xd800..0xdc00).contains(&u) {
                            // A surrogate pair: the low half follows as \uXXXX.
                            if it.next() != Some('\\') || it.next() != Some('u') {
                                break;
                            }
                            let Some(lo) = hex4(&mut it) else { break };
                            if let Some(ch) = (0xdc00..0xe000)
                                .contains(&lo)
                                .then(|| 0x10000 + ((u - 0xd800) << 10) + (lo - 0xdc00))
                                .and_then(char::from_u32)
                            {
                                out.push(ch);
                            }
                        } else if let Some(ch) = char::from_u32(u) {
                            out.push(ch);
                        }
                    }
                    other => out.push(other),
                }
            }
            c => out.push(c),
        }
    }
    out
}
