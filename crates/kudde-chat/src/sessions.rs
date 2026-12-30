//! The agent's other sessions in the current session's folder, for "Switch
//! session" (session-switch design D1, D3). The phone runs [`SCRIPT`] on the
//! desk through `machine.exec` and reads what it prints as untrusted text.
//!
//! `sh -c SCRIPT sh <claude|codex> <current log> <current session id>`:
//!
//! Claude Code logs are checked against the project folder. Codex rollouts
//! are filtered by their recorded folder and id before the row count is
//! applied. The desk reads the index tail once and charges all Codex reads
//! to one byte budget. See session-switch D1–D3.

use crate::Agent;

/// The most sessions listed, the current one not counted.
pub const MAX: usize = 20;

/// How far into a Codex rollout its first user message is looked for.
pub const CODEX_FIRST_READ: usize = 512 * 1024;

/// Run on the desk as `sh -c SCRIPT sh <agent> <current log> <session id>`.
pub const SCRIPT: &str = include_str!("sessions.sh");

// The latest year we display is 9999. Treat wider desk values as unknown.
const MAX_MODIFIED: u64 = 253_402_300_799;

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
    /// The listing exhausted its read budget.
    Cut,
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
            "cut" => return Some(Listing::Cut),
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
                        modified: if modified <= MAX_MODIFIED {
                            modified
                        } else {
                            0
                        },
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

/// A canonical lowercase UUID, as written by both agents.
pub fn is_session_id(s: &str) -> bool {
    s.len() == 36
        && s.bytes().enumerate().all(|(i, b)| match i {
            8 | 13 | 18 | 23 => b == b'-',
            _ => b.is_ascii_digit() || (b'a'..=b'f').contains(&b),
        })
}

/// The text the phone types to switch to session `id`; none for anything
/// that is not a session id.
pub fn resume(id: &str) -> Option<String> {
    is_session_id(id).then(|| format!("/resume {id}"))
}

/// Strip the transport's paste or send wrapper after the script has
/// selected a user message.
fn persons(text: &str) -> Option<String> {
    let unwrapped = crate::unwrap_sent(text);
    // The byte cutoff can leave the opening transport tag without its end.
    let first = unwrapped
        .strip_prefix("<pasted_content id=\"")
        .or_else(|| unwrapped.strip_prefix("<hc from=\""))
        .and_then(|tag| tag.split_once("\">"))
        .map_or(unwrapped.as_str(), |(_, body)| body);
    Some(one_line(first)).filter(|t| !t.is_empty())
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
