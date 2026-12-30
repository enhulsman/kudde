//! Which log belongs to a terminal. The phone runs [`SCRIPT`] on the desk
//! through `machine.exec` with the terminal's foreground pid, and decides from
//! what it prints.
//!
//! - Claude Code writes `~/.claude/sessions/<pid>.json` for each running
//!   process with its current `sessionId` (it follows /clear, --resume,
//!   --continue and --fork-session) and `procStart` (the process start time,
//!   field 22 of /proc/<pid>/stat), and removes it on a clean exit. The log is
//!   `~/.claude/projects/<folder>/<sessionId>.jsonl`. Since 2.1.341 the file
//!   also holds `formerNames`, the names it had before, each with the
//!   `sessionId` it belonged to: only the top-level key is the session.
//! - Codex holds its rollout file and a per-thread lock file open while it
//!   runs; after /new it also keeps the old thread's files open, and /resume
//!   touches the resumed thread's lock without writing to its rollout.
//!   A rollout's first record identifies subagent threads, which are excluded
//!   along with their locks.

/// `sh -c SCRIPT sh <pid> [claude|codex]`: one fact per line (see
/// [`parse_probe`]), `end` last. With an agent named, only what that agent's
/// lookup needs leaves the desk.
///
/// - `name <comm>` and `procstart <n>` (field 22 of /proc/<pid>/stat).
/// - Claude: `session <id>` and `sessionstart <n>`, the pid file's top-level
///   keys read by the JSON grammar (`session ?` when it is not one well-formed
///   object with exactly one top-level id; nothing else of it is sent), and
///   `log <path>` for each log of that session.
/// - Codex: `rollout <mtime> <path>` for each rollout held open whose first
///   record is a main thread's session header, and `lock <mtime> <path>` for
///   each lock of a thread whose rollout is such a header. A header is read
///   by its grammar from at most 1 MiB and must be one whole line with a
///   non-empty string source: a subagent's, an unfinished, an oversized, a
///   malformed or an unrecognised header excludes its thread, rollout and lock
///   alike, and none of its paths or ids are printed. A lock whose rollout is
///   not held open is printed only when no rollout of that thread is on disk
///   (/new before its first message); one rollout on disk is classified as
///   above and printed with its lock when main.
/// - Paths holding a newline are never printed (a line is one fact); other
///   bytes, backslashes included, go out as they are.
pub const SCRIPT: &str = concat!(
    r#"p=$1; a=$2
nl='
'
jw='"#,
    json_awk!(),
    r#"'
n=$(cat /proc/$p/comm 2>/dev/null) || { echo "name ?"; echo end; exit 0; }
printf 'name %s\n' "$n"
printf 'procstart %s\n' "$(sed 's/.*) //' /proc/$p/stat | cut -d' ' -f20)"
f=$HOME/.claude/sessions/$p.json
if [ "$a" != codex ] && [ -r "$f" ]; then
  # The top-level keys only, read by the JSON grammar: since 2.1.341 the file
  # also lists the sessions it named before (formerNames), each with its own
  # sessionId, after the current one on the same line.
  r=$(head -c 1048576 "$f" | tr '\000\n' '\001 ' | LC_ALL=C awk "$jw"'
  {
    if (!jwalk($0) || JN["sessionId"] != 1) { print "? "; exit }
    s=J["sessionId"]; t=J["procStart"]
    if (s !~ /^"[A-Za-z0-9-]+"$/) { print "? "; exit }
    if (t ~ /^"[0-9]+"$/) t=substr(t,2,length(t)-2)
    if (JN["procStart"] != 1 || t !~ /^[0-9]+$/) t=""
    print substr(s,2,length(s)-2) " " t
    exit
  }
  END { if (!NR) print "? " }')
  sid=${r%% *}; st=${r#* }
  [ "$sid" = '?' ] && sid=
  if [ -n "$sid" ]; then
    printf 'session %s\n' "$sid"
    [ -n "$st" ] && printf 'sessionstart %s\n' "$st"
    for l in "$HOME"/.claude/projects/*/"$sid".jsonl; do
      case $l in *"$nl"*) continue;; esac
      [ -e "$l" ] && printf 'log %s\n' "$l"
    done
  else
    echo 'session ?'
  fi
fi
[ "$a" = claude ] && { echo end; exit 0; }
kind() {
  [ "$(head -c 1048576 "$1" 2>/dev/null | head -n 1 | tail -c 1 | od -An -c | tr -d ' ')" = '\n' ] || { echo unknown; return; }
  # A NUL becomes 0x01, which strok refuses, before awk can split or pass it
  # (review 158).
  head -c 1048576 "$1" | tr '\000' '\001' | head -n 1 | LC_ALL=C awk "$jw"'
  # Main only on a clean parse with a non-empty string source (review 133);
  # a source object holding a subagent key is a subagent; all else unknown.
  # A key tail projects, named twice, is unknown as tail refuses it (review 158).
  {
    sp="payload" SUBSEP "source"; ok=jwalk($0); t=J["type"]
    if (!ok || JN["type"] != 1 || JN["payload"] != 1 || JN[sp] != 1) print "unknown"
    else if (JN["timestamp"] > 1 || JN["payload" SUBSEP "cwd"] > 1 || JN["payload" SUBSEP "cli_version"] > 1) print "unknown"
    else if (t !~ /^"/ || unesc(substr(t,2,length(t)-2)) != "session_meta" || BAD) print "unknown"
    else if (J[sp] == "{") print ((sp SUBSEP "subagent") in J) ? "subagent" : "unknown"
    else if (J[sp] ~ /^"/ && unesc(substr(J[sp],2,length(J[sp])-2)) != "" && !BAD) print "main"
    else print "unknown"
    exit
  }'
}
last36() { b=${1##*/}; b=${b%.*}; i=${b%????????????????????????????????????}; [ "$i" = "$b" ] && return 1; printf '%s' "${b#"$i"}"; }
ex=' '; mn=' '; rl=''; lk=''
for q in $p $(pgrep -P $p 2>/dev/null); do
  for d in /proc/$q/fd/*; do
    t=$(readlink "$d" 2>/dev/null) || continue
    case $t in
      */sessions/*/rollout-*.jsonl)
        id=$(last36 "$t") || continue
        k=unknown
        case $t in *"$nl"*) ;; *) k=$(kind "$t");; esac
        if [ "$k" = main ]; then rl="${rl}rollout $(stat -c %Y "$t" 2>/dev/null || echo 0) $t$nl"; mn="$mn$id "
        else ex="$ex$id "; fi;;
      */thread-writer-locks/*.lock)
        case $t in *"$nl"*) continue;; esac
        lk="$lk$(stat -c %Y "$t" 2>/dev/null || echo 0) $t$nl";;
    esac
  done
done
printf '%s' "$rl"
printf '%s' "$lk" | while IFS= read -r l; do
  id=$(last36 "$l") || continue
  case $ex in *" $id "*) continue;; esac
  case $mn in *" $id "*) printf 'lock %s\n' "$l"; continue;; esac
  # A lock whose rollout was not seen open needs evidence (review 133): after
  # /new a thread has no rollout until its first message, so none on disk
  # admits the lock (an empty chat); one on disk had its descriptor missed and
  # is classified here; several, or a search that fails, admit nothing.
  case $id in *[!0-9A-Fa-f-]*) continue;; esac
  h=${l#* }; h=${h%/thread-writer-locks/*}
  # The trailing slash follows a linked sessions/ (review 143); a search
  # that cannot run decides nothing.
  [ -d "$h/sessions/" ] || continue
  r=$(find "$h/sessions/" -name "rollout-*$id.jsonl" 2>/dev/null) || continue
  case $r in
    '') printf 'lock %s\n' "$l";;
    *"$nl"*) ;;
    *) [ "$(kind "$r")" = main ] && printf 'rollout %s %s\nlock %s\n' "$(stat -c %Y "$r" 2>/dev/null || echo 0)" "$r" "$l";;
  esac
done
echo end
"#
);

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Probe {
    /// The foreground process's name (`claude`, `codex`, `zsh`).
    pub name: String,
    pub proc_start: Option<u64>,
    /// The Claude pid file's session id; `?` when it holds no usable one.
    pub claude_session: Option<String>,
    /// The Claude pid file's process start.
    pub claude_start: Option<u64>,
    pub claude_logs: Vec<String>,
    /// Codex rollouts of main threads and the locks of threads not excluded,
    /// held open, with their mtime.
    pub codex_open: Vec<(String, u64)>,
    /// The desk's answer reached its end mark: nothing was cut off.
    pub complete: bool,
}

pub fn parse_probe(out: &str) -> Probe {
    let mut p = Probe::default();
    for line in out.lines() {
        let (k, v) = line.split_once(' ').unwrap_or((line, ""));
        match k {
            "name" => p.name = v.trim().to_owned(),
            "procstart" => p.proc_start = v.trim().parse().ok(),
            "session" => p.claude_session = Some(v.trim().to_owned()),
            "sessionstart" => p.claude_start = v.trim().parse().ok(),
            "log" => p.claude_logs.push(v.to_owned()),
            "rollout" | "lock" => {
                let suffix = if k == "rollout" { ".jsonl" } else { ".lock" };
                if let Some((m, path)) = v.split_once(' ').filter(|(_, p)| p.ends_with(suffix)) {
                    let entry = (path.to_owned(), m.parse().unwrap_or(0));
                    if !p.codex_open.contains(&entry) {
                        p.codex_open.push(entry);
                    }
                }
            }
            "end" => p.complete = true,
            _ => {}
        }
    }
    p
}

/// What the lookup found for a terminal (spec: the lookup's four results).
#[derive(Clone, Debug, PartialEq)]
pub enum Lookup {
    /// The agent's log exists and is read.
    Found { path: String, session: String },
    /// The session is known but has no log yet (before its first message).
    Empty { session: String },
    /// An agent is in front but its session is not known: why.
    Missed(&'static str),
    /// No agent in front.
    None,
}

pub fn decide(p: &Probe) -> Lookup {
    match p.name.as_str() {
        "claude" => decide_for(crate::Agent::Claude, p),
        "codex" => decide_for(crate::Agent::Codex, p),
        _ => Lookup::None,
    }
}

/// The lookup for a terminal: `agent` is [`agent_in_front`] of its
/// foreground process, `out` what [`SCRIPT`] printed (none when the desk did
/// not answer).
pub fn lookup(agent: Option<crate::Agent>, out: Option<&str>) -> Lookup {
    let Some(agent) = agent else {
        return Lookup::None;
    };
    match out {
        Some(out) => decide_for(agent, &parse_probe(out)),
        None => Lookup::Missed("the desk did not answer"),
    }
}

/// The agent a foreground process is, by its name, or for an install that
/// `node` runs (npm, nvm) by the script in its arguments. Node names its
/// main thread, so the name may read `MainThread`: its first argument says
/// it is node.
pub fn agent_in_front(name: &str, argv: &[&str]) -> Option<crate::Agent> {
    let by_name = |n: &str| match n {
        "claude" => Some(crate::Agent::Claude),
        "codex" => Some(crate::Agent::Codex),
        _ => None,
    };
    if let Some(a) = by_name(name) {
        return Some(a);
    }
    let base = |a: &str| a.rsplit('/').next().unwrap_or(a).to_owned();
    if name != "node" && argv.first().map(|a| base(a)).as_deref() != Some("node") {
        return None;
    }
    argv.iter().skip(1).take(2).find_map(|arg| {
        let b = base(arg);
        by_name(b.trim_end_matches(".js")).or_else(|| {
            if arg.contains("@anthropic-ai/claude-code") {
                Some(crate::Agent::Claude)
            } else if arg.contains("@openai/codex") {
                Some(crate::Agent::Codex)
            } else {
                None
            }
        })
    })
}

/// Empty turns Missed once the agent's first turn ended and its log still
/// does not exist: a misread session id shows the terminal, not an empty
/// chat for good. A new session (another id) is Empty again until its own
/// first turn ends.
#[derive(Clone, Debug, Default)]
pub struct EmptyGuard {
    ended: Option<String>,
}

impl EmptyGuard {
    /// The agent's turn ended (working, then done or idle) while the lookup
    /// read `now`.
    pub fn turn_ended(&mut self, now: &Lookup) {
        if let Lookup::Empty { session } = now {
            self.ended = Some(session.clone());
        }
    }

    /// A lookup's result as the chat takes it.
    pub fn apply(&self, l: Lookup) -> Lookup {
        match &l {
            Lookup::Empty { session } if self.ended.as_ref() == Some(session) => {
                Lookup::Missed("no log after the first turn")
            }
            _ => l,
        }
    }
}

/// [`decide`] for an agent already known by other means (a launcher-wrapped
/// install runs as `node`, so its process name says nothing).
pub fn decide_for(agent: crate::Agent, p: &Probe) -> Lookup {
    // Review 118: an answer cut off before its end mark may lack the line that
    // excluded a thread, so it decides nothing.
    if !p.complete {
        return Lookup::Missed("the lookup was cut short");
    }
    match agent {
        crate::Agent::Claude => claude(p),
        crate::Agent::Codex => codex(p),
    }
}

fn claude(p: &Probe) -> Lookup {
    let Some(session) = p.claude_session.as_deref() else {
        return Lookup::Missed("no session file");
    };
    if session.is_empty() || session == "?" {
        return Lookup::Missed("session file unreadable");
    }
    // The desk reads procStart as Claude Code writes it: a string ("756754") or a number.
    if p.claude_start.is_none() || p.claude_start != p.proc_start {
        return Lookup::Missed("process start differs");
    }
    match p.claude_logs.as_slice() {
        [] => Lookup::Empty {
            session: session.to_owned(),
        },
        [one] => Lookup::Found {
            path: one.clone(),
            session: session.to_owned(),
        },
        _ => Lookup::Missed("several logs"),
    }
}

/// The thread id at the end of a rollout or lock file name.
fn thread_id(path: &str) -> Option<&str> {
    let name = path.rsplit('/').next()?;
    let stem = name
        .strip_suffix(".jsonl")
        .or_else(|| name.strip_suffix(".lock"))?;
    (stem.len() >= 36).then(|| &stem[stem.len() - 36..])
}

fn codex(p: &Probe) -> Lookup {
    // Each open thread with the last time it was touched: its rollout is written
    // as it works, its lock is taken by /new and touched by /resume (which
    // writes nothing to the resumed rollout until the next message).
    let mut threads: Vec<(&str, u64, Option<&str>)> = Vec::new();
    for (path, m) in &p.codex_open {
        let Some(id) = thread_id(path) else { continue };
        let rollout = path.ends_with(".jsonl").then_some(path.as_str());
        match threads.iter_mut().find(|t| t.0 == id) {
            Some(t) => {
                t.1 = t.1.max(*m);
                t.2 = t.2.or(rollout);
            }
            None => threads.push((id, *m, rollout)),
        }
    }
    let Some(newest) = threads.iter().map(|t| t.1).max() else {
        return Lookup::Missed("no rollout open");
    };
    let front: Vec<_> = threads.iter().filter(|t| t.1 == newest).collect();
    let pick = match front.as_slice() {
        [one] => *one,
        // Times are whole seconds. A thread with no rollout yet, newer than the
        // others, is a /new taken after the old thread's last write; any other
        // tie could be either thread in front.
        tied => match tied.iter().max_by_key(|t| t.0) {
            Some(t) if t.2.is_none() && tied.iter().filter(|t| t.2.is_none()).count() == 1 => *t,
            _ => return Lookup::Missed("two Codex sessions open, touched in the same second"),
        },
    };
    match pick.2 {
        Some(path) => Lookup::Found {
            path: path.to_owned(),
            session: pick.0.to_owned(),
        },
        None => Lookup::Empty {
            session: pick.0.to_owned(),
        },
    }
}
