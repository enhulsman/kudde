//! Muting one agent session (mute-session design D1-D3): the terminal label
//! `kudde.mute` names the muted agent's process by its id and start time
//! (field 22 of `/proc/<pid>/stat`), or by its id alone when the phone could
//! not read the start. The desk's alert sender skips alerts and "cleared"
//! pushes while the label matches the terminal's foreground process; the phone
//! leaves the agent out of its counts and marks its row. A label that does not
//! parse, or names another process, mutes nothing, so a stale one is harmless.

use serde_json::{Value, json};

/// The terminal label that holds the muted process.
pub const LABEL: &str = "kudde.mute";

/// The process a `kudde.mute` label names.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Mute {
    pub pid: i64,
    /// The process start time; None when the phone could not read it.
    pub start: Option<u64>,
}

/// The label's value: `<pid>:<start>`, or `<pid>` without a start.
pub fn value(pid: i64, start: Option<u64>) -> String {
    match start {
        Some(start) => format!("{pid}:{start}"),
        None => pid.to_string(),
    }
}

/// ASCII digits only: no sign, no space, nothing else `parse` would take.
fn digits(s: &str) -> Option<&str> {
    (!s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())).then_some(s)
}

/// A label's value as a process; None for anything else (empty, words, a
/// sign, a missing part, a third part, a pid of 0).
pub fn parse(value: &str) -> Option<Mute> {
    let (pid, start) = match value.split_once(':') {
        Some((pid, start)) => (pid, Some(start)),
        None => (value, None),
    };
    let pid: i64 = digits(pid)?.parse().ok().filter(|p| *p > 0)?;
    let start = match start {
        Some(s) => Some(digits(s)?.parse().ok()?),
        None => None,
    };
    Some(Mute { pid, start })
}

/// The `kudde.mute` label of a terminal record, parsed.
pub fn label_of(terminal: &Value) -> Option<Mute> {
    terminal.get("labels")?.get(LABEL)?.as_str().and_then(parse)
}

/// The terminal's foreground process id, as the core reports it.
pub fn foreground_pid(terminal: &Value) -> Option<i64> {
    terminal.pointer("/foreground/pid").and_then(Value::as_i64)
}

/// Whether the label matches the foreground process: the same id and, when
/// the label holds a start, the start `start_of` reads for that id. A start
/// that cannot be read does not match.
pub fn matches(terminal: &Value, start_of: impl Fn(i64) -> Option<u64>) -> bool {
    let (Some(mute), Some(pid)) = (label_of(terminal), foreground_pid(terminal)) else {
        return false;
    };
    mute.pid == pid && mute.start.is_none_or(|s| start_of(pid) == Some(s))
}

/// The phone's view, which has no start time in the terminal list: the
/// label's process id is the foreground process's.
pub fn matches_pid(terminal: &Value) -> bool {
    label_of(terminal)
        .zip(foreground_pid(terminal))
        .is_some_and(|(mute, pid)| mute.pid == pid)
}

/// `terminal.label` parameters that mute `address` for this process.
pub fn set_params(address: &str, pid: i64, start: Option<u64>) -> Value {
    json!({"terminal": address, "labels": { LABEL: value(pid, start) }})
}

/// `terminal.label` parameters that remove the label (`key=` removes one).
pub fn clear_params(address: &str) -> Value {
    json!({"terminal": address, "labels": { LABEL: "" }})
}

/// A process's start time on this machine (field 22 of `/proc/<pid>/stat`),
/// as the chat's lookup reads it; None when it is gone or unreadable.
pub fn proc_start(pid: i64) -> Option<u64> {
    if pid <= 0 {
        return None;
    }
    let stat = std::fs::read_to_string(format!("/proc/{pid}/stat")).ok()?;
    // The name in parentheses may hold spaces and ")": the fields follow the last ")".
    let (_, after) = stat.rsplit_once(") ")?;
    after.split(' ').nth(19)?.parse().ok()
}
