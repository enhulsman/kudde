//! Codex's multiple-choice question, `request_user_input`, answered from
//! the chat (codex-questions design D1 to D4): the call as the rollout holds
//! it, what the terminal's screen says about it, and the keys that answer
//! one question of it. No I/O: the hub makes the calls.
//!
//! Codex 0.172.0 and 0.173.0 as the desk probes found them (reports 226
//! and 233): one dialog per call, its questions one at a time under a
//! `Question k/n` line, each option a numbered row, then "None of the
//! above", whose notes Tab opens.

use crate::question::{Choice, Question, Shape};
use serde_json::Value;

/// The tool's name in the rollout.
pub const TOOL: &str = "request_user_input";

/// The row Codex adds under every question's options.
pub const NONE_ROW: &str = "None of the above";

/// The step Codex shows when Enter on the last question leaves one
/// unanswered (report 233).
const CONFIRM: &str = "Submit with unanswered questions?";

/// The pointer on the focused row.
const POINTER: char = '\u{203A}';

/// Questions per call the card takes (D1).
const MAX_QUESTIONS: usize = 3;

/// The call's `arguments` string as the card may show it (D1): one to
/// three questions, each with an `id`, its text and at least one option
/// with a label. Unknown fields are ignored.
pub fn read_arguments(args: &str) -> Shape {
    let Ok(v) = serde_json::from_str::<Value>(args) else {
        return Shape::Unreadable { texts: vec![] };
    };
    let list = v["questions"].as_array();
    let texts = || {
        list.into_iter()
            .flatten()
            .filter_map(|q| q["question"].as_str().map(str::to_owned))
            .collect::<Vec<_>>()
    };
    let Some(list) = list.filter(|l| !l.is_empty() && l.len() <= MAX_QUESTIONS) else {
        return Shape::Unreadable { texts: texts() };
    };
    let mut out = Vec::new();
    for q in list {
        let id = q["id"].as_str().filter(|s| !s.is_empty());
        let (Some(_), Some(text), Some(options)) =
            (id, q["question"].as_str(), q["options"].as_array())
        else {
            return Shape::Unreadable { texts: texts() };
        };
        if options.is_empty() {
            return Shape::Unreadable { texts: texts() };
        }
        let mut choices = Vec::new();
        for o in options {
            let Some(label) = o["label"].as_str().filter(|l| !l.trim().is_empty()) else {
                return Shape::Unreadable { texts: texts() };
            };
            choices.push(Choice {
                label: label.to_owned(),
                description: o["description"].as_str().unwrap_or("").to_owned(),
                preview: None,
            });
        }
        out.push(Question {
            text: text.to_owned(),
            header: q["header"].as_str().unwrap_or("").to_owned(),
            multi: false,
            options: choices,
        });
    }
    Shape::Readable(out)
}

/// Where the dialog is, as the screen shows it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum At {
    /// On this question (0-based) of the call; the pointer's row (0-based,
    /// the "None of the above" row last), none when it is on no numbered
    /// row (the notes field).
    Question { step: usize, pointer: Option<usize> },
    /// Codex asks to submit with questions unanswered.
    Confirm,
    /// No dialog of this call shows.
    Gone,
}

/// `Question k/n`, with or without ` (m unanswered)`: (k, n).
fn question_line(line: &str) -> Option<(usize, usize)> {
    let rest = line.trim().strip_prefix("Question ")?;
    let (count, tail) = rest.split_once(' ').unwrap_or((rest, ""));
    let tail = tail.trim();
    let unanswered = tail
        .strip_prefix('(')
        .and_then(|t| t.strip_suffix(" unanswered)"));
    if !tail.is_empty() && unanswered.is_none_or(|m| m.parse::<usize>().is_err()) {
        return None;
    }
    let (k, n) = count.split_once('/')?;
    Some((k.parse().ok()?, n.parse().ok()?))
}

/// A numbered row: its pointer, number and text after `n. `.
fn numbered(line: &str) -> Option<(bool, usize, &str)> {
    let t = line.trim_start();
    let (pointed, t) = match t.strip_prefix(POINTER) {
        Some(r) => (true, r.trim_start()),
        None => (false, t),
    };
    let digits = t.chars().take_while(char::is_ascii_digit).count();
    let rest = t[digits..].strip_prefix(". ")?;
    Some((pointed, t[..digits].parse().ok()?, rest))
}

/// The row's text is `label`, alone or with a description in a second
/// column (two spaces or more after it).
fn row_is(text: &str, label: &str) -> bool {
    text.strip_prefix(label)
        .is_some_and(|r| r.trim_end().is_empty() || r.starts_with("  "))
}

/// The dialog of `qs` on `screen`, read from its last `Question k/n` line
/// down (D2): question k's text, then each option as its numbered row in
/// the call's order, then the "None of the above" row; a wrapped
/// description between them is passed over, another numbered row is not.
pub fn at(screen: &str, qs: &[Question]) -> At {
    let lines: Vec<&str> = screen.lines().collect();
    let last = lines.iter().rposition(|l| question_line(l).is_some());
    let from = last.unwrap_or(0);
    if lines[from..].iter().any(|l| l.trim() == CONFIRM) {
        return At::Confirm;
    }
    let Some(last) = last else {
        return At::Gone;
    };
    let (k, n) = question_line(lines[last]).unwrap();
    if n != qs.len() || k == 0 || k > n {
        return At::Gone;
    }
    let q = &qs[k - 1];
    let body = &lines[last + 1..];
    let Some(first_row) = body.iter().position(|l| numbered(l).is_some()) else {
        return At::Gone;
    };
    let text = body[..first_row].join("\n");
    if crate::question::fold(&text) != crate::question::fold(&q.text) {
        return At::Gone;
    }
    let labels: Vec<&str> = q
        .options
        .iter()
        .map(|o| o.label.as_str())
        .chain([NONE_ROW])
        .collect();
    let mut pointer = None;
    let mut next = 0;
    for l in &body[first_row..] {
        if next == labels.len() {
            break;
        }
        let Some((pointed, number, rest)) = numbered(l) else {
            continue;
        };
        if number != next + 1 || !row_is(rest, labels[next]) {
            return At::Gone;
        }
        if pointed {
            pointer = Some(next);
        }
        next += 1;
    }
    if next < labels.len() {
        return At::Gone;
    }
    At::Question {
        step: k - 1,
        pointer,
    }
}

/// The notes field of "None of the above" is open: `› Add notes` shows
/// under the last `Question k/n` line.
pub fn notes_open(screen: &str) -> bool {
    let lines: Vec<&str> = screen.lines().collect();
    let from = lines.iter().rposition(|l| question_line(l).is_some());
    from.is_some_and(|f| {
        lines[f..].iter().any(|l| {
            l.trim_start()
                .strip_prefix(POINTER)
                .is_some_and(|r| r.trim() == "Add notes")
        })
    })
}

/// What a tap on the card answers.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Pick {
    /// The option at this index (0-based).
    Option(usize),
    /// "None of the above", with a note when it holds more than spaces.
    None(String),
}

/// One answer's keys (D3): one `terminal.keys` call, then, for a note, the
/// note typed with its Enter once the screen shows the notes field open.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Plan {
    pub keys: Vec<String>,
    pub note: Option<String>,
}

/// The keys that give `pick` to question `step` of `qs` with the pointer on
/// row `pointer` (0-based, the "None of the above" row last). On a question
/// that is not the call's last, an option in rows 1 to 9 is its digit,
/// which answers and moves on whatever the pointer (report 233); otherwise
/// Up or Down presses from the pointer to the row, then Enter, or Tab to
/// open the notes. None when the pick does not fit the question, or a note
/// holds a line break (its Enter would send early).
pub fn plan(qs: &[Question], step: usize, pointer: usize, pick: &Pick) -> Option<Plan> {
    let q = qs.get(step)?;
    let n = q.options.len();
    if pointer > n {
        return None;
    }
    let last = step + 1 == qs.len();
    let moves = |row: usize| -> Vec<String> {
        let key = if row > pointer { "down" } else { "up" };
        vec![key.to_owned(); row.abs_diff(pointer)]
    };
    match pick {
        Pick::Option(i) if *i >= n => None,
        Pick::Option(i) if !last && *i < 9 => Some(Plan {
            keys: vec![(i + 1).to_string()],
            note: None,
        }),
        Pick::Option(i) => {
            let mut keys = moves(*i);
            keys.push("enter".into());
            Some(Plan { keys, note: None })
        }
        Pick::None(note) if note.contains(['\n', '\r']) => None,
        Pick::None(note) => {
            let mut keys = moves(n);
            let note = note.trim();
            if note.is_empty() {
                keys.push("enter".into());
                Some(Plan { keys, note: None })
            } else {
                keys.push("tab".into());
                Some(Plan {
                    keys,
                    note: Some(note.to_owned()),
                })
            }
        }
    }
}
