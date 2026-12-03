//! Taking a queued Claude Code message back (take-back-queued design D1,
//! D2). No I/O: [`TakeBack`] says what to do next ([`Do`]) and is told what
//! came of it; the hub makes the calls.
//!
//! As the desk probes found it (Claude Code 2.1.334 and 2.1.335): while
//! messages wait in the queue, the input box reads [`HINT`]. One Up moves the
//! whole queue into the box, one message per line, and the log gets one
//! `popAll` record per message, oldest first. If the agent took the queue in
//! first (a `remove` record), Up on the empty box recalls an older prompt
//! instead. Ctrl+U clears the box's last line; Backspace then Ctrl+U the line
//! before it.

use crate::unwrap_sent;
use serde_json::Value;
use std::time::Duration;

/// What Claude Code's input box reads while messages wait in its queue.
pub const HINT: &str = "Press up to edit queued messages";

/// How long the log is read for a `popAll` or `remove` record after Up.
pub const RECORD_WAIT: Duration = Duration::from_secs(1);
/// How long the screen may take to show what keys did.
pub const SETTLE: Duration = Duration::from_secs(1);
/// The wait between two reads of the log or the screen.
pub const GAP: Duration = Duration::from_millis(50);

/// The agent's input box on the screen.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum InputBox {
    Empty,
    /// Empty, reading [`HINT`]: messages wait in the queue.
    Queued,
    /// Text, one entry per line the box shows (prompt and indent taken off).
    Text(Vec<String>),
}

/// A line of the box's top or bottom border: a rule, which may carry a
/// label such as "History 2/3".
fn is_rule(line: &str) -> bool {
    let t = line.trim();
    t.starts_with("──") || t.ends_with("──")
}

/// The input box: the lines between the screen's last two rules, the first
/// after the prompt sign. Messages waiting in the queue show above the top
/// rule with a prompt sign of their own, so they are never read as the box.
/// None when the screen shows no box of that shape (a dialog, a shell).
pub fn input_box(screen: &str) -> Option<InputBox> {
    let lines: Vec<&str> = screen.lines().collect();
    let rules: Vec<usize> = (0..lines.len()).filter(|&i| is_rule(lines[i])).collect();
    let [.., top, bottom] = rules[..] else {
        return None;
    };
    let inside = &lines[top + 1..bottom];
    let first = inside.first()?.trim_start();
    let first = first
        .strip_prefix('❯')
        .or_else(|| first.strip_prefix('>'))?;
    let texts: Vec<String> = std::iter::once(first)
        .chain(inside[1..].iter().copied())
        .map(|l| l.trim().to_owned())
        .collect();
    if texts.len() == 1 && texts[0].starts_with(HINT) {
        return Some(InputBox::Queued);
    }
    if texts.iter().all(String::is_empty) {
        return Some(InputBox::Empty);
    }
    Some(InputBox::Text(texts))
}

/// A `queue-operation` record of Claude Code's log.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum QueueOp {
    /// A message queued while the agent works; its text as the log holds it.
    Enqueue(Option<String>),
    /// The oldest taken in (no text).
    Dequeue,
    /// This text taken in (`absorbed_mid_turn`).
    Remove(String),
    /// Up moved the queue into the input box: one record per message.
    PopAll(String),
}

/// The queue operation a log record is, if it is one.
pub fn queue_op(v: &Value) -> Option<QueueOp> {
    if v["type"] != "queue-operation" {
        return None;
    }
    let text = v["content"].as_str().map(str::to_owned);
    match v["operation"].as_str()? {
        "enqueue" => Some(QueueOp::Enqueue(text)),
        "dequeue" => Some(QueueOp::Dequeue),
        "remove" => text.map(QueueOp::Remove),
        "popAll" => Some(QueueOp::PopAll(text.unwrap_or_default())),
        _ => None,
    }
}

/// The queue operations among a log's lines, in order.
pub fn queue_ops(log: &str) -> Vec<QueueOp> {
    log.lines()
        .filter_map(|l| serde_json::from_str::<Value>(l).ok())
        .filter_map(|v| queue_op(&v))
        .collect()
}

/// The keys that clear an input box of `lines` lines, in one call: Ctrl+U,
/// then Backspace and Ctrl+U per further line. Extra presses on an empty box
/// change nothing.
pub fn clear_keys(lines: usize) -> Vec<String> {
    let mut keys = vec!["ctrl+u".to_string()];
    for _ in 1..lines {
        keys.push("backspace".into());
        keys.push("ctrl+u".into());
    }
    keys
}

/// What the hub does next.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Do {
    /// Read the screen, after waiting this long.
    Screen {
        after: Duration,
    },
    /// Press these keys in one call.
    Keys(Vec<String>),
    /// Read the log's new lines, after waiting this long.
    Log {
        after: Duration,
    },
    Done(Outcome),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Outcome {
    /// The queued messages from the `popAll` records, oldest first, without
    /// the desk's wrapping; the desk box was read empty.
    Returned(Vec<String>),
    /// A `remove` record, or no record within [`RECORD_WAIT`]: the agent took
    /// it in. Whatever Up brought into the box was cleared and read empty.
    AlreadyTaken,
    /// The box held other text before Up, held text after clearing, or a
    /// step after Up failed. Nothing more is pressed.
    Unclean,
    /// Nothing known queued: nothing read or pressed.
    NotQueued,
    /// The box does not read [`HINT`] (or there is no box): nothing pressed.
    NotOnScreen,
    /// The screen could not be read before Up: nothing pressed.
    Failed(String),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Stage {
    /// The screen must show the hint before Up.
    Check,
    Up,
    /// Reading the log for what Up did.
    Records,
    /// Reading the box Up filled.
    Box,
    Clear,
    /// The box must read empty.
    Confirm,
    Done,
}

/// One take-back, step by step (design D1). Each step's failure ends it;
/// after Up, an end never presses another key.
pub struct TakeBack {
    stage: Stage,
    /// Messages known queued: the `popAll` and `remove` records to wait for.
    expected: usize,
    popped: Vec<String>,
    removed: usize,
    /// When the stage that waits on the desk began.
    since: Duration,
}

impl TakeBack {
    /// A take-back of the `queued` messages the log holds; the first step.
    pub fn new(queued: usize) -> (Self, Do) {
        let mut tb = TakeBack {
            stage: Stage::Check,
            expected: queued,
            popped: Vec::new(),
            removed: 0,
            since: Duration::ZERO,
        };
        let first = if queued == 0 {
            tb.done(Outcome::NotQueued)
        } else {
            Do::Screen {
                after: Duration::ZERO,
            }
        };
        (tb, first)
    }

    fn done(&mut self, o: Outcome) -> Do {
        self.stage = Stage::Done;
        Do::Done(o)
    }

    /// A screen read, `now` on the caller's clock.
    pub fn screen(&mut self, got: Result<&str, String>, now: Duration) -> Do {
        let settled = now.saturating_sub(self.since) >= SETTLE;
        let again = Do::Screen { after: GAP };
        match self.stage {
            Stage::Check => match got.map(input_box) {
                Err(e) => self.done(Outcome::Failed(e)),
                Ok(Some(InputBox::Queued)) => {
                    self.stage = Stage::Up;
                    Do::Keys(vec!["up".into()])
                }
                Ok(Some(InputBox::Text(_))) => self.done(Outcome::Unclean),
                Ok(_) => self.done(Outcome::NotOnScreen),
            },
            Stage::Box => match got.map(input_box) {
                Err(_) => self.done(Outcome::Unclean),
                Ok(Some(InputBox::Text(lines))) => {
                    self.stage = Stage::Clear;
                    Do::Keys(clear_keys(self.lines_to_clear(&lines)))
                }
                // Up recalled nothing, or the redraw lags: looked at again
                // until it settles, so a late recalled prompt is not left.
                Ok(Some(InputBox::Empty)) if settled => {
                    let o = self.outcome();
                    self.done(o)
                }
                // The hint still showing: Up never landed.
                Ok(_) if settled => self.done(Outcome::Unclean),
                Ok(_) => again,
            },
            Stage::Confirm => match got.map(input_box) {
                Err(_) => self.done(Outcome::Unclean),
                Ok(Some(InputBox::Empty)) => {
                    let o = self.outcome();
                    self.done(o)
                }
                Ok(_) if settled => self.done(Outcome::Unclean),
                Ok(_) => again,
            },
            _ => self.done(Outcome::Unclean),
        }
    }

    /// The reply to the last keys: false when they may not have arrived.
    pub fn keys(&mut self, ok: bool, now: Duration) -> Do {
        if !ok {
            return self.done(Outcome::Unclean);
        }
        self.since = now;
        match self.stage {
            Stage::Up => {
                self.stage = Stage::Records;
                Do::Log {
                    after: Duration::ZERO,
                }
            }
            Stage::Clear => {
                self.stage = Stage::Confirm;
                Do::Screen {
                    after: Duration::ZERO,
                }
            }
            _ => self.done(Outcome::Unclean),
        }
    }

    /// The log's lines written since the last read (from where the log was
    /// read before the check).
    pub fn log(&mut self, got: Result<&str, String>, now: Duration) -> Do {
        if self.stage != Stage::Records {
            return self.done(Outcome::Unclean);
        }
        let Ok(text) = got else {
            return self.done(Outcome::Unclean);
        };
        for op in queue_ops(text) {
            match op {
                QueueOp::PopAll(t) => self.popped.push(t),
                QueueOp::Remove(_) => self.removed += 1,
                // Queued after the check: Up takes it along.
                QueueOp::Enqueue(_) => self.expected += 1,
                QueueOp::Dequeue => self.removed += 1,
            }
        }
        let all = self.popped.len() + self.removed >= self.expected;
        if all || now.saturating_sub(self.since) >= RECORD_WAIT {
            self.stage = Stage::Box;
            self.since = now;
            return Do::Screen {
                after: Duration::ZERO,
            };
        }
        Do::Log { after: GAP }
    }

    /// How many lines to clear (design D2). With `popAll`: the lines the box
    /// shows when they are that text (a long line wraps), else the text's
    /// own lines, so text typed at the desk meanwhile is not cleared blindly.
    /// Without: every line the box shows (an older prompt Up recalled).
    fn lines_to_clear(&self, shown: &[String]) -> usize {
        if self.popped.is_empty() {
            return shown.len();
        }
        let flat = |s: &str| s.chars().filter(|c| !c.is_whitespace()).collect::<String>();
        let shown_flat = flat(&shown.concat());
        let raw = flat(&self.popped.concat());
        let own = flat(
            &self
                .popped
                .iter()
                .map(|t| unwrap_sent(t))
                .collect::<String>(),
        );
        if shown_flat == raw || shown_flat == own {
            return shown.len();
        }
        self.popped
            .iter()
            .map(|t| t.split('\n').count().max(1))
            .sum()
    }

    fn outcome(&self) -> Outcome {
        let texts: Vec<String> = self
            .popped
            .iter()
            .map(|t| unwrap_sent(t))
            .filter(|t| !t.is_empty())
            .collect();
        if texts.is_empty() {
            Outcome::AlreadyTaken
        } else {
            Outcome::Returned(texts)
        }
    }
}
