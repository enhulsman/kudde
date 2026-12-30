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
    let (top, bottom) = box_rules(&lines)?;
    let inside = &lines[top + 1..bottom];
    let first = inside.first()?.trim_start();
    let first = first
        .strip_prefix('❯')
        .or_else(|| first.strip_prefix('>'))?;
    // The text as drawn: after the sign and its space, further lines after
    // their indent; only the padding at a line's end is not the text's.
    let first = first.strip_prefix([' ', '\u{a0}']).unwrap_or(first);
    let indent = |l: &'_ str| -> String {
        let l = l.strip_prefix(' ').unwrap_or(l);
        l.strip_prefix(' ').unwrap_or(l).to_owned()
    };
    let texts: Vec<String> = std::iter::once(first.to_owned())
        .chain(inside[1..].iter().map(|l| indent(l)))
        .map(|l| l.trim_end().to_owned())
        .collect();
    // Exactly the hint: text the owner typed that only begins like it is text.
    if texts.len() == 1 && texts[0] == HINT {
        return Some(InputBox::Queued);
    }
    if texts.iter().all(String::is_empty) {
        return Some(InputBox::Empty);
    }
    Some(InputBox::Text(texts))
}

/// The rules of the screen's input box: its top and bottom border.
fn box_rules(lines: &[&str]) -> Option<(usize, usize)> {
    let rules: Vec<usize> = (0..lines.len()).filter(|&i| is_rule(lines[i])).collect();
    match rules[..] {
        [.., top, bottom] => Some((top, bottom)),
        _ => None,
    }
}

/// The line under the queued messages that says how to send them now.
const QUEUE_LINE: &str = "ctrl+enter to send now";

/// The queue's own line: "Queued · ctrl+enter to send now", from 2.1.358 on
/// after a "⎿".
fn is_queue_line(line: &str) -> bool {
    let t = line.trim();
    let t = t.strip_prefix('⎿').map_or(t, str::trim_start);
    t.starts_with("Queued") && t.ends_with(QUEUE_LINE)
}

/// The queued messages the screen shows above the input box, oldest first:
/// each after a prompt sign of its own, a wrapped one with its indented
/// further lines joined by a space. They end at the queue's own line, which
/// Claude Code 2.1.358 draws above the working line; without that line, at
/// the box. The conversation above them (an answer, a tool line) ends the
/// block; a prompt just taken in may stand right above them and is read
/// along ([`shows_queue`] tells it apart). Empty when none.
pub fn queue_shown(screen: &str) -> Vec<String> {
    entries(screen).into_iter().map(|e| e.whole).collect()
}

/// A prompt-signed entry above the box.
struct Entry {
    /// Its lines up to the first blank one.
    head: String,
    /// All its lines, up to the next prompt sign.
    whole: String,
}

fn entries(screen: &str) -> Vec<Entry> {
    let lines: Vec<&str> = screen.lines().collect();
    let Some((top, _)) = box_rules(&lines) else {
        return Vec::new();
    };
    // Up from the box: prompt lines, their indented further lines, blank
    // lines and the queue's own line.
    let end = match (0..top).rev().find(|&i| is_queue_line(lines[i])) {
        // A prompt sign under it: not a queue this shape knows.
        Some(i)
            if lines[i..top]
                .iter()
                .any(|l| l.trim_start().starts_with('❯')) =>
        {
            return Vec::new();
        }
        Some(i) => i + 1,
        None => top,
    };
    let mut from = end;
    while from > 0 {
        let l = lines[from - 1];
        let t = l.trim_start();
        let part = t.is_empty()
            || t.contains(QUEUE_LINE)
            || t.starts_with('❯')
            || (l.starts_with(' ') && !t.starts_with('⎿'));
        if !part {
            break;
        }
        from -= 1;
    }
    let mut shown: Vec<Entry> = Vec::new();
    let mut blank = false;
    for l in &lines[from..end] {
        let t = l.trim();
        if t.is_empty() || t.contains(QUEUE_LINE) {
            blank = true;
            continue;
        }
        if let Some(rest) = t.strip_prefix('❯') {
            let t = rest.trim().to_owned();
            blank = false;
            shown.push(Entry {
                head: t.clone(),
                whole: t,
            });
        } else if let Some(last) = shown.last_mut() {
            last.whole.push(' ');
            last.whole.push_str(t);
            if !blank {
                last.head.push(' ');
                last.head.push_str(t);
            }
        }
    }
    shown
}

/// The words, one space apart: how the queue above the box draws a text
/// (its line breaks and wraps as spaces).
fn words(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// The further lines a paste placeholder ("[Pasted text #1 +2 lines]")
/// stands for; none for any other text.
fn placeholder(s: &str) -> Option<usize> {
    let rest = s.trim().strip_prefix("[Pasted text #")?;
    let (n, rest) = rest.split_once(' ')?;
    if n.is_empty() || !n.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let rest = rest.strip_prefix('+')?;
    let rest = rest
        .strip_suffix(" lines]")
        .or_else(|| rest.strip_suffix(" line]"))?;
    rest.parse().ok()
}

/// A placeholder of the same size as `text`: as many further lines.
fn placeholder_for(shown: &str, text: &str) -> bool {
    let further = text.matches('\n').count();
    further > 0 && placeholder(shown) == Some(further)
}

/// Whether the box's `lines` (padding at their ends off) draw exactly
/// `text`: each break between two lines is a line break of the text, or a
/// wrap (nothing, or the spaces the wrap left at the line's end, and never
/// onto an empty line). Only spaces at the very end may be missing.
fn draws(lines: &[String], text: &str) -> bool {
    let pad = |s: &str| s.chars().all(|c| c == ' ' || c == '\t');
    let mut at: Vec<usize> = vec![0];
    for (i, line) in lines.iter().enumerate() {
        let last = i + 1 == lines.len();
        let mut next: Vec<usize> = Vec::new();
        for &p in &at {
            let Some(after) = text[p..].strip_prefix(line.as_str()) else {
                continue;
            };
            let end = p + line.len();
            if last {
                if pad(after) {
                    return true;
                }
                continue;
            }
            let spaces = after.len() - after.trim_start_matches([' ', '\t']).len();
            if text[end + spaces..].starts_with('\n') {
                next.push(end + spaces + 1);
            }
            if !lines[i + 1].is_empty() {
                next.push(end);
                next.push(end + spaces);
            }
        }
        next.sort_unstable();
        next.dedup();
        if next.is_empty() {
            return false;
        }
        at = next;
    }
    false
}

/// A queued message as the screen shows it, without the desk's wrapping
/// (also an opening tag whose end the screen cut off).
fn shown_text(s: &str) -> String {
    let t = unwrap_sent(s);
    match t
        .strip_prefix("<hc from=\"")
        .and_then(|r| r.find("\">").map(|i| &r[i + 2..]))
    {
        Some(rest) => rest.trim_end_matches("</hc>").trim().to_owned(),
        None => t,
    }
}

/// The screen shows `queued` (the log's texts, oldest first) and nothing
/// else queued: one entry per message, in order, each exactly its text, its
/// start where the screen visibly cut it ("…"), or a paste placeholder of
/// its size. Entries above them count as conversation only when they are
/// exactly the last of `prompts`, in order: the person's messages the log
/// holds as taken in.
pub fn shows_queue(screen: &str, queued: &[String], prompts: &[String]) -> bool {
    let shown = entries(screen);
    let Some(above) = shown.len().checked_sub(queued.len()) else {
        return false;
    };
    let Some(first) = prompts.len().checked_sub(above) else {
        return false;
    };
    // After a blank line, a tool line whose bullet blinks off may trail a
    // prompt taken in: its head is the prompt then.
    let taken_in = |(e, p): (&Entry, &String)| {
        let p = words(&unwrap_sent(p));
        let is = |s: &str| !p.is_empty() && words(&shown_text(s)) == p;
        is(&e.head) || is(&e.whole)
    };
    shown[..above].iter().zip(&prompts[first..]).all(taken_in)
        && shown[above..].iter().zip(queued).all(|(e, q)| {
            let q = unwrap_sent(q);
            let (s, m) = (words(&shown_text(&e.whole)), words(&q));
            // Exactly the text, or its start where the screen cut it with
            // an ellipsis, or a paste placeholder of its size.
            let cut = s.strip_suffix('…').map(str::trim_end);
            !s.is_empty()
                && (s == m
                    || cut.is_some_and(|c| !c.is_empty() && m.starts_with(c))
                    || placeholder_for(&s, &q))
        })
}

/// The box's top border reads "History": Up recalled an older prompt.
pub fn recalled(screen: &str) -> bool {
    let lines: Vec<&str> = screen.lines().collect();
    box_rules(&lines).is_some_and(|(top, _)| lines[top].contains("History"))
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

/// The queued entries (texts without the desk's wrapping, oldest first) a
/// `popAll` record's text `t` accounts for: the first entry that is `t`, else
/// the oldest entries whose lines `t` joins (one record holding several).
/// None when it names none: a record never empties a queue it does not name.
pub fn popped_entries(queue: &[String], t: &str) -> Option<std::ops::Range<usize>> {
    let t = unwrap_sent(t);
    if let Some(i) = queue.iter().position(|q| *q == t) {
        return Some(i..i + 1);
    }
    let mut joined = String::new();
    for (k, q) in queue.iter().enumerate() {
        if k > 0 {
            joined.push('\n');
        }
        joined.push_str(q);
        if k > 0 && joined == t {
            return Some(0..k + 1);
        }
        if joined.len() >= t.len() {
            break;
        }
    }
    None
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
    /// No `popAll` record: the agent took it in (a `remove`, or no record
    /// within [`RECORD_WAIT`] and nothing of it in the box). An older prompt
    /// Up recalled (under a "History" border) was cleared and read empty.
    AlreadyTaken,
    /// The box held other text before Up, held more after Up than Up
    /// provably brought back (or what it brought never showed), held text
    /// after clearing, or a step after Up failed. Nothing more is pressed;
    /// whatever the box holds stays at the desk.
    Unclean,
    /// Nothing known queued: nothing read or pressed.
    NotQueued,
    /// The box does not read exactly [`HINT`] under the queued messages the
    /// log holds (or there is no box): nothing pressed.
    NotOnScreen,
    /// The screen could not be read before Up: nothing pressed.
    Failed(String),
}

/// One queued message a `popAll` record gave back.
#[derive(Clone, Debug)]
struct Popped {
    /// The message as the log held it queued (without the desk's wrapping):
    /// what goes back to the phone.
    own: String,
    /// How the box may show it: the record's own text as well, wrapping and
    /// all, when the record names this message alone.
    raw: Option<String>,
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
    /// The texts the log holds queued (without the desk's wrapping), oldest
    /// first: what the screen must show before Up.
    queued: Vec<String>,
    /// Of those, the ones no record has accounted for yet: each `popAll`,
    /// `remove` or `dequeue` takes its own.
    waiting: Vec<String>,
    /// What the `popAll` records gave back, one per queued message.
    popped: Vec<Popped>,
    /// The person's prompts the log holds: what Up may recall instead.
    prompts: Vec<String>,
    /// When the stage that waits on the desk began.
    since: Duration,
}

impl TakeBack {
    /// A take-back of the `queued` messages the log holds (texts as the
    /// chat reads them, oldest first); the first step.
    pub fn new(queued: Vec<String>) -> (Self, Do) {
        let none = queued.is_empty();
        let mut tb = TakeBack {
            stage: Stage::Check,
            waiting: queued.clone(),
            queued,
            popped: Vec::new(),
            prompts: Vec::new(),
            since: Duration::ZERO,
        };
        let first = if none {
            tb.done(Outcome::NotQueued)
        } else {
            Do::Screen {
                after: Duration::ZERO,
            }
        };
        (tb, first)
    }

    /// The person's prompts the log holds: an older prompt Up recalls is
    /// cleared only when the box shows exactly one of them, and one shown
    /// right above the queue is not taken for a queued message.
    pub fn recalls(&mut self, prompts: Vec<String>) {
        self.prompts = prompts;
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
            Stage::Check => match got {
                Err(e) => self.done(Outcome::Failed(e)),
                Ok(s) => match input_box(s) {
                    // The message itself, not a count: the queue the log
                    // holds, under exactly the hint.
                    Some(InputBox::Queued) if shows_queue(s, &self.queued, &self.prompts) => {
                        self.stage = Stage::Up;
                        Do::Keys(vec!["up".into()])
                    }
                    Some(InputBox::Text(_)) => self.done(Outcome::Unclean),
                    _ => self.done(Outcome::NotOnScreen),
                },
            },
            Stage::Box => match got {
                Err(_) => self.done(Outcome::Unclean),
                Ok(s) => match input_box(s) {
                    Some(InputBox::Text(lines)) => match self.ours(&lines, recalled(s)) {
                        Some(n) => {
                            self.stage = Stage::Clear;
                            Do::Keys(clear_keys(n))
                        }
                        // Not provably only what Up brought back: a redraw
                        // may lag, else it stays at the desk untouched.
                        None if settled => self.done(Outcome::Unclean),
                        None => again,
                    },
                    // Up recalled nothing, or the redraw lags: looked at
                    // again until it settles, so a late prompt is not left.
                    // With `popAll` the box must show the text first: one
                    // returned unseen could still appear at the desk.
                    Some(InputBox::Empty) if settled => {
                        if self.popped.is_empty() {
                            self.done(Outcome::AlreadyTaken)
                        } else {
                            self.done(Outcome::Unclean)
                        }
                    }
                    // The hint still showing: Up never landed.
                    _ if settled => self.done(Outcome::Unclean),
                    _ => again,
                },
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
        // A reply after the second is late, whenever its read began: its
        // records count for nothing (the box then shows what stays).
        if now.saturating_sub(self.since) >= RECORD_WAIT {
            self.stage = Stage::Box;
            self.since = now;
            return Do::Screen {
                after: Duration::ZERO,
            };
        }
        // Each record accounts for its own message, as the parser reads them.
        fn take(waiting: &mut Vec<String>, t: &str) {
            let t = unwrap_sent(t);
            if let Some(i) = waiting.iter().position(|w| *w == t) {
                waiting.remove(i);
            }
        }
        for op in queue_ops(text) {
            match op {
                // One text back per message it names; a record naming none
                // is dropped.
                QueueOp::PopAll(t) => {
                    if let Some(r) = popped_entries(&self.waiting, &t) {
                        let one = r.len() == 1;
                        for own in self.waiting.drain(r) {
                            let raw = one.then(|| t.clone());
                            self.popped.push(Popped { own, raw });
                        }
                    }
                }
                QueueOp::Remove(t) => take(&mut self.waiting, &t),
                // Queued after the check: Up takes it along.
                QueueOp::Enqueue(t) => self.waiting.push(unwrap_sent(&t.unwrap_or_default())),
                QueueOp::Dequeue => {
                    if !self.waiting.is_empty() {
                        self.waiting.remove(0);
                    }
                }
            }
        }
        let all = self.waiting.is_empty();
        if all || now.saturating_sub(self.since) >= RECORD_WAIT {
            self.stage = Stage::Box;
            self.since = now;
            return Do::Screen {
                after: Duration::ZERO,
            };
        }
        Do::Log { after: GAP }
    }

    /// How many lines to clear when the box provably holds only what Up
    /// brought back (design D1, D2; checks 249 and 251); none otherwise, and
    /// then no key goes. With `popAll`: the box draws exactly those texts,
    /// one after the other on lines of their own (only padding at a line's
    /// end aside), or a paste placeholder of a text's size. Without: an older
    /// prompt Up recalled, under a "History" border, drawn exactly as one of
    /// the person's prompts the log holds.
    fn ours(&self, shown: &[String], recalled: bool) -> Option<usize> {
        if self.popped.is_empty() {
            let known = recalled && self.prompts.iter().any(|p| draws(shown, p));
            return known.then_some(shown.len());
        }
        if recalled || !holds(shown, &self.popped) {
            return None;
        }
        // A placeholder stands for more lines than it shows: extra presses on
        // a box holding only Up's text, or none, change nothing else.
        let own_lines: usize = self
            .popped
            .iter()
            .map(|p| p.own.split('\n').count().max(1))
            .sum();
        Some(shown.len().max(own_lines))
    }

    fn outcome(&self) -> Outcome {
        let texts: Vec<String> = self
            .popped
            .iter()
            .map(|p| p.own.clone())
            .filter(|t| !t.is_empty())
            .collect();
        if texts.is_empty() {
            Outcome::AlreadyTaken
        } else {
            Outcome::Returned(texts)
        }
    }
}

/// The box's `lines` hold exactly the `popped` messages in order, each on
/// lines of its own: drawn as its text (the record's or the log's) or as a
/// paste placeholder of its size.
fn holds(lines: &[String], popped: &[Popped]) -> bool {
    let Some((p, rest)) = popped.split_first() else {
        return lines.is_empty();
    };
    if lines.first().is_some_and(|l| placeholder_for(l, &p.own)) && holds(&lines[1..], rest) {
        return true;
    }
    (1..=lines.len()).any(|k| {
        let mine = &lines[..k];
        (draws(mine, &p.own) || p.raw.as_deref().is_some_and(|r| draws(mine, r)))
            && holds(&lines[k..], rest)
    })
}
