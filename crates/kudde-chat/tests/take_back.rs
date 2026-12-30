//! Taking a queued message back from Claude Code (take-back-queued, task
//! 2.1): the queue records as probed on 2.1.335, the input box as the screen
//! shows it, and the step sequence against a fake terminal (design D1, D2).
//! Each failing step stops; Up is never pressed without the screen check; an
//! older prompt Up recalled is cleared and checked, never returned as text.

use kudde_chat::take_back::{
    self, Do, GAP, HINT, InputBox, Outcome, QueueOp, RECORD_WAIT, SETTLE, TakeBack,
};
use kudde_chat::{Agent, Parser, unwrap_sent};
use std::time::Duration;

// ---- records

/// A `queue-operation` record in the shape Claude Code 2.1.335 writes.
fn record(op: &str, content: Option<&str>) -> String {
    let mut v = serde_json::json!({
        "type": "queue-operation", "operation": op,
        "timestamp": "2026-12-03T10:00:00.000Z", "sessionId": "s"
    });
    if let Some(c) = content {
        v["content"] = c.into();
    }
    if op == "remove" {
        v["reason"] = "absorbed_mid_turn".into();
        v["commandUuid"] = "u".into();
        v["deliveryId"] = "d".into();
    }
    v.to_string()
}

#[test]
fn queue_records_of_the_probed_shapes() {
    let log = [
        record("enqueue", Some("Run the tests")),
        record("dequeue", None),
        record("enqueue", Some("Check the docs")),
        record("remove", Some("Check the docs")),
        r#"{"type":"user","message":{"role":"user","content":"hi"}}"#.into(),
        "not json".into(),
        record("enqueue", Some("first")),
        record("enqueue", Some("second")),
        // Two queued come back as two records, one per message, in order.
        record("popAll", Some("first")),
        record("popAll", Some("second")),
    ]
    .join("\n");
    assert_eq!(
        take_back::queue_ops(&log),
        [
            QueueOp::Enqueue(Some("Run the tests".into())),
            QueueOp::Dequeue,
            QueueOp::Enqueue(Some("Check the docs".into())),
            QueueOp::Remove("Check the docs".into()),
            QueueOp::Enqueue(Some("first".into())),
            QueueOp::Enqueue(Some("second".into())),
            QueueOp::PopAll("first".into()),
            QueueOp::PopAll("second".into()),
        ]
    );
}

#[test]
fn a_pop_all_per_message_empties_the_parsers_queue() {
    let mut p = Parser::new(Agent::Claude);
    for l in [
        record("enqueue", Some("first")),
        record("enqueue", Some("second")),
    ] {
        p.feed(&format!("{l}\n"));
    }
    // Each record takes its own message: one popAll leaves the other queued.
    p.feed(&format!("{}\n", record("popAll", Some("first"))));
    assert_eq!(p.queued(), ["second"]);
    p.feed(&format!("{}\n", record("popAll", Some("second"))));
    assert!(p.queued().is_empty());
}

#[test]
fn a_pop_all_names_its_own_entries_only() {
    let q = |v: &[&str]| v.iter().map(|s| s.to_string()).collect::<Vec<_>>();
    let queue = q(&["first", "second", "third"]);
    assert_eq!(take_back::popped_entries(&queue, "second"), Some(1..2));
    assert_eq!(
        take_back::popped_entries(&queue, "first\nsecond"),
        Some(0..2)
    );
    assert_eq!(take_back::popped_entries(&queue, "other"), None);
    assert_eq!(take_back::popped_entries(&queue, "first\nthird"), None);
}

#[test]
fn a_pop_all_or_remove_of_a_text_not_queued_leaves_the_queue() {
    let mut p = Parser::new(Agent::Claude);
    p.feed(&format!("{}\n", record("enqueue", Some("first"))));
    p.feed(&format!("{}\n", record("remove", Some("other"))));
    p.feed(&format!("{}\n", record("popAll", Some("other"))));
    assert_eq!(p.queued(), ["first"]);
}

// ---- the input box

const BOX_RULE: &str = "────────────────────────────────────────";
const FOOTER: &str = "  ⏵⏵ accept edits on (shift+tab to cycle)";

fn screen_with(above: &[&str], top: &str, inside: &[&str]) -> String {
    let mut s: Vec<String> = vec!["● Running the build".into(), "  ⎿  Running…".into()];
    s.extend(above.iter().map(|l| l.to_string()));
    s.push(top.into());
    s.extend(inside.iter().map(|l| l.to_string()));
    s.push(BOX_RULE.into());
    s.push(FOOTER.into());
    s.join("\n") + "\n"
}

#[test]
fn the_box_is_read_between_the_last_two_rules() {
    // Queued messages show above the box after a prompt sign of their own.
    let s = screen_with(
        &["❯ Run the tests", "  Queued · ctrl+enter to send now"],
        BOX_RULE,
        &["❯ first line", "  second line"],
    );
    assert_eq!(
        take_back::input_box(&s),
        Some(InputBox::Text(vec![
            "first line".into(),
            "second line".into()
        ]))
    );
}

#[test]
fn an_empty_box_and_the_queue_hint() {
    let s = screen_with(&["❯ Run the tests"], BOX_RULE, &["❯ "]);
    assert_eq!(take_back::input_box(&s), Some(InputBox::Empty));
    let s = screen_with(&["❯ Run the tests"], BOX_RULE, &["❯\u{a0}"]);
    assert_eq!(take_back::input_box(&s), Some(InputBox::Empty));
    let hint = format!("❯ {HINT}");
    let s = screen_with(&["❯ Run the tests"], BOX_RULE, &[&hint]);
    assert_eq!(take_back::input_box(&s), Some(InputBox::Queued));
}

#[test]
fn text_that_only_begins_like_the_hint_is_text() {
    let typed = format!("❯ {HINT} later");
    let s = screen_with(&["❯ Run the tests"], BOX_RULE, &[&typed]);
    assert_eq!(
        take_back::input_box(&s),
        Some(InputBox::Text(vec![format!("{HINT} later")]))
    );
}

#[test]
fn the_queued_messages_are_read_above_the_box() {
    let s = screen_with(
        &[
            "❯ Run the tests",
            "❯ Check the docs and then the",
            "  changelog",
            "  Queued · ctrl+enter to send now",
        ],
        BOX_RULE,
        &[&format!("❯ {HINT}")],
    );
    assert_eq!(
        take_back::queue_shown(&s),
        vec![
            "Run the tests".to_string(),
            "Check the docs and then the changelog".to_string()
        ]
    );
    // The conversation above (an answer, a tool line) is not the queue.
    let s = screen_with(&[], BOX_RULE, &["❯ "]);
    assert!(take_back::queue_shown(&s).is_empty());
}

#[test]
fn a_recalled_prompt_shows_a_history_border() {
    let s = screen_with(
        &[],
        "──────────────────────────── History 2/3 ──",
        &["❯ Explain the build"],
    );
    assert!(take_back::recalled(&s));
    assert!(!take_back::recalled(&screen_with(
        &[],
        BOX_RULE,
        &["❯ Explain the build"]
    )));
}

#[test]
fn a_screen_without_the_box_has_none() {
    let dialog = "╭────────────╮\n│ ❯ 1. Yes   │\n│   2. No    │\n╰────────────╯\n";
    assert_eq!(take_back::input_box(dialog), None);
    assert_eq!(take_back::input_box(&format!("{BOX_RULE}\n❯ \n")), None);
    assert_eq!(take_back::input_box(""), None);
}

#[test]
fn a_recalled_prompt_under_a_history_border_is_text() {
    let s = screen_with(
        &[],
        "──────────────────────────── History 2/3 ──",
        &["❯ Explain the build"],
    );
    assert_eq!(
        take_back::input_box(&s),
        Some(InputBox::Text(vec!["Explain the build".into()]))
    );
}

#[test]
fn clear_keys_press_ctrl_u_then_backspace_and_ctrl_u_per_further_line() {
    assert_eq!(take_back::clear_keys(1), ["ctrl+u"]);
    assert_eq!(
        take_back::clear_keys(3),
        ["ctrl+u", "backspace", "ctrl+u", "backspace", "ctrl+u"]
    );
    assert_eq!(take_back::clear_keys(0), ["ctrl+u"]);
}

// ---- the fake terminal

const WIDTH: usize = 40;

/// Claude Code's input box and queue as the desk probes found them: Up on
/// an empty box with a queue moves the whole queue into the box, one per
/// line, and writes a `popAll` record per message; Up on an empty box with
/// no queue recalls the newest older prompt; Ctrl+U clears the last line,
/// Backspace takes the character (or line break) before the cursor.
#[derive(Default)]
struct Desk {
    queue: Vec<String>,
    history: Vec<String>,
    input: String,
    recalled: bool,
    log: Vec<String>,
    read: usize,
    events: Vec<String>,
    /// Screen reads left that still show the screen before the last keys.
    stale: Option<(String, usize)>,
    /// The person's prompts the log holds (what Up may recall from them).
    prompts: Vec<String>,
    // How this run goes wrong.
    agent_first: bool,
    typed_after_up: Option<String>,
    /// Typed at the desk after Up on the same line as what Up brought back.
    typed_same_line: Option<String>,
    paste_shows: Option<String>,
    /// Log reads that find nothing yet before the records show.
    hold_reads: usize,
    /// How many `popAll` records Up writes (all when none).
    pop_records: Option<usize>,
    /// Records Up writes before its `popAll` records.
    before_pop: Vec<String>,
    /// Screen reads after Up that still show an empty box (a late redraw).
    blank_after_up: usize,
    no_record: bool,
    split_records: bool,
    up_ignored: bool,
    ctrl_u_ignored: bool,
    lag: usize,
    fail_screen: bool,
    fail_up: bool,
    fail_clear: bool,
    fail_log: bool,
}

impl Desk {
    fn queued(texts: &[&str]) -> Desk {
        Desk {
            queue: texts.iter().map(|t| t.to_string()).collect(),
            history: vec!["Explain the build".into()],
            prompts: vec!["Explain the build".into()],
            ..Desk::default()
        }
    }

    fn box_lines(&self) -> Vec<String> {
        if self.input.is_empty() {
            let first = if self.queue.is_empty() {
                "❯ ".to_string()
            } else {
                format!("❯ {HINT}")
            };
            return vec![first];
        }
        let mut out = Vec::new();
        for line in self.input.split('\n') {
            let chars: Vec<char> = line.chars().collect();
            let mut parts: Vec<String> = chars
                .chunks(WIDTH - 2)
                .map(|c| c.iter().collect())
                .collect();
            if parts.is_empty() {
                parts.push(String::new());
            }
            for p in parts {
                let sign = if out.is_empty() { "❯ " } else { "  " };
                out.push(format!("{sign}{p}"));
            }
        }
        out
    }

    fn render(&self) -> String {
        let mut s: Vec<String> = vec!["● Running the build".into(), "  ⎿  Running…".into()];
        for q in &self.queue {
            for (i, l) in q.lines().enumerate() {
                s.push(format!("{}{l}", if i == 0 { "❯ " } else { "  " }));
            }
        }
        if !self.queue.is_empty() {
            s.push("  Queued · ctrl+enter to send now".into());
        }
        s.push(if self.recalled {
            "──────────────────────────── History 1/1 ──".into()
        } else {
            BOX_RULE.into()
        });
        s.extend(self.box_lines());
        s.push(BOX_RULE.into());
        s.push(FOOTER.into());
        s.join("\n") + "\n"
    }

    fn screen(&mut self) -> Result<String, String> {
        if self.fail_screen {
            self.events.push("screen failed".into());
            return Err("The screen could not be read".into());
        }
        let shown = match self.stale.take() {
            Some((s, n)) => {
                if n > 1 {
                    self.stale = Some((s.clone(), n - 1));
                }
                s
            }
            None => self.render(),
        };
        let what = match take_back::input_box(&shown) {
            Some(InputBox::Queued) => "screen hint",
            Some(InputBox::Empty) => "screen empty",
            Some(InputBox::Text(_)) => "screen text",
            None => "screen none",
        };
        self.events.push(what.into());
        Ok(shown)
    }

    fn press(&mut self, keys: &[String]) -> bool {
        self.events.push(format!("keys {}", keys.join(",")));
        let up = keys == ["up"];
        if (up && self.fail_up) || (!up && self.fail_clear) {
            return false;
        }
        if self.lag > 0 {
            self.stale = Some((self.render(), self.lag));
        }
        if up && self.blank_after_up > 0 {
            let mut blank = Desk::default();
            blank.history.clear();
            self.stale = Some((blank.render(), self.blank_after_up));
        }
        for k in keys {
            match k.as_str() {
                "up" => self.up(),
                "ctrl+u" if !self.ctrl_u_ignored => {
                    let keep = self.input.rfind('\n').map_or(0, |i| i + 1);
                    self.input.truncate(keep);
                }
                "backspace" => {
                    self.input.pop();
                }
                _ => {}
            }
            if self.input.is_empty() {
                self.recalled = false;
            }
        }
        true
    }

    fn up(&mut self) {
        if self.agent_first {
            for q in std::mem::take(&mut self.queue) {
                self.log.push(record("remove", Some(&q)));
            }
        }
        if self.up_ignored || !self.input.is_empty() {
            return;
        }
        if !self.queue.is_empty() {
            let popped = std::mem::take(&mut self.queue);
            self.log.extend(self.before_pop.clone());
            if !self.no_record {
                let n = self.pop_records.unwrap_or(popped.len());
                for q in popped.iter().take(n) {
                    self.log.push(record("popAll", Some(q)));
                }
            }
            self.input = match &self.paste_shows {
                Some(shown) => shown.clone(),
                None => popped.join("\n"),
            };
        } else if let Some(older) = self.history.last() {
            self.input = older.clone();
            self.recalled = true;
        }
        if let Some(t) = &self.typed_after_up {
            self.input = if self.input.is_empty() {
                t.clone()
            } else {
                format!("{}\n{t}", self.input)
            };
        }
        if let Some(t) = &self.typed_same_line {
            self.input.push_str(t);
        }
    }

    fn read_log(&mut self) -> Result<String, String> {
        self.events.push("log".into());
        if self.fail_log {
            return Err("Couldn't read the log".into());
        }
        if self.hold_reads > 0 {
            self.hold_reads -= 1;
            return Ok(String::new());
        }
        let end = if self.split_records {
            (self.read + 1).min(self.log.len())
        } else {
            self.log.len()
        };
        let text: String = self.log[self.read..end]
            .iter()
            .map(|l| format!("{l}\n"))
            .collect();
        self.read = end;
        Ok(text)
    }

    fn keys_pressed(&self) -> Vec<String> {
        self.events
            .iter()
            .filter_map(|e| e.strip_prefix("keys "))
            .map(str::to_owned)
            .collect()
    }

    /// Up went only right after a screen read that showed the hint.
    fn assert_up_after_hint(&self) {
        for (i, e) in self.events.iter().enumerate() {
            if e == "keys up" {
                assert!(
                    i > 0 && self.events[i - 1] == "screen hint",
                    "Up without the screen check: {:?}",
                    self.events
                );
            }
        }
    }
}

/// Runs the sequence against `desk` with `queued` the messages the log
/// holds queued (as the chat reads them); the outcome and the time it took
/// on the fake clock.
fn run_with(desk: &mut Desk, queued: &[&str]) -> (Outcome, Duration) {
    let queued = queued.iter().map(|q| q.to_string()).collect();
    let (mut tb, mut next) = TakeBack::new(queued);
    tb.recalls(desk.prompts.clone());
    // Each call takes this long at the desk.
    let call = Duration::from_millis(10);
    let mut now = Duration::ZERO;
    for _ in 0..1000 {
        next = match next {
            Do::Done(o) => {
                desk.assert_up_after_hint();
                return (o, now);
            }
            Do::Screen { after } => {
                now += after + call;
                let got = desk.screen();
                tb.screen(got.as_deref().map_err(Clone::clone), now)
            }
            Do::Keys(keys) => {
                now += call;
                let ok = desk.press(&keys);
                tb.keys(ok, now)
            }
            Do::Log { after } => {
                now += after + call;
                let got = desk.read_log();
                tb.log(got.as_deref().map_err(Clone::clone), now)
            }
        };
    }
    panic!("the sequence never ended: {:?}", desk.events);
}

/// As [run_with], the log holding what the desk holds queued.
fn run(desk: &mut Desk) -> (Outcome, Duration) {
    let queued: Vec<String> = desk.queue.iter().map(|q| unwrap_sent(q)).collect();
    let queued: Vec<&str> = queued.iter().map(String::as_str).collect();
    run_with(desk, &queued)
}

fn keys(list: &[&[&str]]) -> Vec<String> {
    list.iter().map(|k| k.join(",")).collect()
}

// ---- the sequence

#[test]
fn one_queued_message_comes_back_and_the_desk_box_is_empty() {
    let mut desk = Desk::queued(&["Run the tests"]);
    let (got, took) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
    assert!(desk.queue.is_empty());
    assert_eq!(desk.input, "");
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    // The record came at once: no waiting out the second.
    assert!(took < Duration::from_millis(300), "{took:?}");
}

#[test]
fn three_queued_come_back_in_order_with_one_clearing_call() {
    let mut desk = Desk::queued(&["first", "second", "third"]);
    let (got, _) = run(&mut desk);
    assert_eq!(
        got,
        Outcome::Returned(vec!["first".into(), "second".into(), "third".into()])
    );
    assert_eq!(desk.input, "");
    assert_eq!(
        desk.keys_pressed(),
        keys(&[
            &["up"],
            &["ctrl+u", "backspace", "ctrl+u", "backspace", "ctrl+u"]
        ])
    );
}

#[test]
fn the_agent_was_faster_and_the_older_prompt_up_recalled_is_cleared() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.agent_first = true;
    desk.history = vec!["Explain the build\nand the tests".into()];
    desk.prompts = desk.history.clone();
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::AlreadyTaken);
    assert_eq!(desk.input, "", "the recalled prompt is cleared");
    assert_eq!(
        desk.keys_pressed(),
        keys(&[&["up"], &["ctrl+u", "backspace", "ctrl+u"]])
    );
    // Checked empty after the clearing keys.
    assert_eq!(desk.events.last().unwrap(), "screen empty");
}

#[test]
fn the_agent_was_faster_and_up_recalled_nothing() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.agent_first = true;
    desk.history.clear();
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::AlreadyTaken);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
}

#[test]
fn a_message_up_brought_back_without_its_record_stays_at_the_desk() {
    // Check 249: Up popped the queue but no record came within the second.
    // The box holds the message under no History border: it is not an older
    // prompt, so it is neither cleared (that lost it) nor called taken in.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.no_record = true;
    let (got, took) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.input, "Run the tests", "left at the desk, not lost");
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert!(took >= RECORD_WAIT, "{took:?}");
}

#[test]
fn a_pop_all_record_later_than_the_second_leaves_the_message_at_the_desk() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.hold_reads = 1000;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.input, "Run the tests");
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
}

#[test]
fn a_box_still_blank_after_a_pop_all_is_unclean_never_returned() {
    // Check 249: the record came, the redraw did not. Returning the text
    // without clearing would let the late redraw show it at the desk too.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.blank_after_up = 1000;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "Run the tests");
}

#[test]
fn a_remove_of_another_text_does_not_end_the_wait_for_the_pop_all() {
    // Check 249: only a record of a queued text counts for it.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.before_pop = vec![record("remove", Some("Something else"))];
    desk.split_records = true;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
    assert_eq!(desk.input, "");
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
}

#[test]
fn a_pop_all_for_only_some_of_the_queue_clears_nothing() {
    // Check 249: popAll(first) alone does not account for "second", and the
    // box holds both: not provably only what the records name.
    let mut desk = Desk::queued(&["first", "second"]);
    desk.pop_records = Some(1);
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "first\nsecond");
}

#[test]
fn a_screen_showing_another_queued_message_presses_nothing() {
    // Check 249: the log holds "Run the tests"; the desk shows "Check the
    // docs" queued under the same hint. Up is for the message, not a count.
    let mut desk = Desk::queued(&["Check the docs"]);
    let (got, _) = run_with(&mut desk, &["Run the tests"]);
    assert_eq!(got, Outcome::NotOnScreen);
    assert!(desk.keys_pressed().is_empty());
    assert_eq!(desk.queue, ["Check the docs"]);
}

#[test]
fn a_screen_showing_more_queued_than_the_log_presses_nothing() {
    let mut desk = Desk::queued(&["Run the tests", "Check the docs"]);
    let (got, _) = run_with(&mut desk, &["Run the tests"]);
    assert_eq!(got, Outcome::NotOnScreen);
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn a_box_holding_text_that_begins_like_the_hint_presses_nothing() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.input = format!("{HINT} later");
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert!(desk.keys_pressed().is_empty());
    assert_eq!(desk.input, format!("{HINT} later"));
}

#[test]
fn a_tagged_message_is_recognised_on_screen() {
    let mut desk = Desk::queued(&["<hc from=\"t1\">Run the tests</hc>"]);
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
}

#[test]
fn nothing_is_pressed_when_the_box_holds_other_text() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.input = "typed at the desk".into();
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert!(desk.keys_pressed().is_empty());
    assert_eq!(desk.queue, ["Run the tests"]);
}

#[test]
fn nothing_is_pressed_without_the_hint() {
    // The log still said queued, but the desk's box no longer reads the hint.
    let mut desk = Desk::queued(&[]);
    let (got, _) = run_with(&mut desk, &["Run the tests"]);
    assert_eq!(got, Outcome::NotOnScreen);
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn nothing_is_pressed_without_a_box_on_screen() {
    let (mut tb, first) = TakeBack::new(vec!["Run the tests".into()]);
    assert_eq!(
        first,
        Do::Screen {
            after: Duration::ZERO
        }
    );
    let dialog = "│ Allow this edit to notes.md? │\n│ ❯ 1. Yes │\n│ 2. No │\n";
    assert_eq!(
        tb.screen(Ok(dialog), Duration::ZERO),
        Do::Done(Outcome::NotOnScreen)
    );
}

#[test]
fn nothing_is_read_or_pressed_with_nothing_queued() {
    let (_, first) = TakeBack::new(vec![]);
    assert_eq!(first, Do::Done(Outcome::NotQueued));
}

#[test]
fn an_unreadable_screen_before_up_presses_nothing() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_screen = true;
    let (got, _) = run(&mut desk);
    assert!(matches!(got, Outcome::Failed(_)), "{got:?}");
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn an_up_that_may_not_have_arrived_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_up = true;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.events.last().unwrap(), "keys up");
}

#[test]
fn a_failed_log_read_after_up_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_log = true;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.events.last().unwrap(), "log");
}

#[test]
fn an_unreadable_screen_after_up_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    let (mut tb, _) = TakeBack::new(vec!["Run the tests".into()]);
    let s = desk.screen().unwrap();
    assert_eq!(
        tb.screen(Ok(&s), Duration::ZERO),
        Do::Keys(vec!["up".into()])
    );
    assert!(matches!(tb.keys(true, Duration::ZERO), Do::Log { .. }));
    desk.press(&["up".into()]);
    let log = desk.read_log().unwrap();
    assert!(matches!(
        tb.log(Ok(&log), Duration::ZERO),
        Do::Screen { .. }
    ));
    assert_eq!(
        tb.screen(Err("gone".into()), Duration::ZERO),
        Do::Done(Outcome::Unclean)
    );
}

#[test]
fn text_typed_at_the_desk_meanwhile_is_not_cleared_blindly() {
    // Check 249: the box holds more than Up provably brought back, so no
    // clearing key goes; the owner's note survives exactly as typed.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.typed_after_up = Some("my own note".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "Run the tests\nmy own note");
}

#[test]
fn text_typed_on_the_same_line_is_not_cleared_nor_returned() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.typed_same_line = Some(" and the docs".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "Run the tests and the docs");
}

#[test]
fn text_in_the_box_with_no_pop_all_and_no_history_border_is_left() {
    // The agent took the message in, Up recalled nothing, and the owner
    // typed: no History border, so it is not an older prompt Up recalled.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.agent_first = true;
    desk.history.clear();
    desk.typed_after_up = Some("my own note".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "my own note");
}

#[test]
fn a_clearing_call_that_fails_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_clear = true;
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    assert_eq!(desk.events.last().unwrap(), "keys ctrl+u");
}

#[test]
fn a_box_that_does_not_empty_is_unclean_and_never_cleared_twice() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.ctrl_u_ignored = true;
    let (got, took) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    // It looked again for a lagging redraw, within bounds.
    assert!(took >= SETTLE && took < SETTLE * 3, "{took:?}");
}

#[test]
fn a_lagging_redraw_is_waited_for() {
    let mut desk = Desk::queued(&["Run the tests", "Check the docs"]);
    desk.lag = 2;
    let (got, _) = run(&mut desk);
    assert_eq!(
        got,
        Outcome::Returned(vec!["Run the tests".into(), "Check the docs".into()])
    );
    assert_eq!(desk.input, "");
    assert_eq!(
        desk.keys_pressed(),
        keys(&[&["up"], &["ctrl+u", "backspace", "ctrl+u"]])
    );
}

#[test]
fn records_that_reach_the_log_one_read_apart_are_all_taken() {
    let mut desk = Desk::queued(&["first", "second", "third"]);
    desk.split_records = true;
    let (got, _) = run(&mut desk);
    assert_eq!(
        got,
        Outcome::Returned(vec!["first".into(), "second".into(), "third".into()])
    );
    assert!(desk.events.iter().filter(|e| *e == "log").count() >= 3);
}

#[test]
fn an_up_that_never_lands_is_unclean_after_waiting() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.up_ignored = true;
    let (got, took) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.queue, ["Run the tests"]);
    assert!(took < RECORD_WAIT + SETTLE * 2, "{took:?}");
}

#[test]
fn a_long_paste_shown_as_one_line_is_cleared_by_its_lines() {
    let text = "Run the tests\nthen the linter\nthen report";
    let mut desk = Desk::queued(&[text]);
    desk.paste_shows = Some("[Pasted text #1 +2 lines]".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec![text.into()]));
    assert_eq!(desk.input, "");
    assert_eq!(
        desk.keys_pressed(),
        keys(&[
            &["up"],
            &["ctrl+u", "backspace", "ctrl+u", "backspace", "ctrl+u"]
        ])
    );
}

#[test]
fn a_wrapped_message_is_cleared_by_the_lines_the_box_shows() {
    let text = "Run the whole test suite and then tell me which ones fail";
    let mut desk = Desk::queued(&[text]);
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec![text.into()]));
    assert_eq!(
        desk.keys_pressed(),
        keys(&[&["up"], &["ctrl+u", "backspace", "ctrl+u"]])
    );
}

#[test]
fn the_desk_wrapping_is_taken_off_the_returned_text() {
    let mut desk = Desk::queued(&["<hc from=\"t1\">Run the tests</hc>"]);
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
    assert_eq!(desk.input, "");
}

#[test]
fn the_log_is_read_again_until_the_record_comes_within_the_second() {
    let (mut tb, _) = TakeBack::new(vec!["Run the tests".into()]);
    let hint = screen_with(&["❯ Run the tests"], BOX_RULE, &[&format!("❯ {HINT}")]);
    assert_eq!(
        tb.screen(Ok(&hint), Duration::ZERO),
        Do::Keys(vec!["up".into()])
    );
    assert_eq!(
        tb.keys(true, Duration::ZERO),
        Do::Log {
            after: Duration::ZERO
        }
    );
    // Nothing yet: read again after a gap.
    assert_eq!(
        tb.log(Ok(""), Duration::from_millis(100)),
        Do::Log { after: GAP }
    );
    let pop = record("popAll", Some("Run the tests")) + "\n";
    assert_eq!(
        tb.log(Ok(&pop), Duration::from_millis(400)),
        Do::Screen {
            after: Duration::ZERO
        }
    );
}

// ---- check 251

#[test]
fn a_line_break_typed_after_what_up_brought_back_is_not_cleared() {
    // White space is not stripped: an empty further line is the owner's.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.typed_same_line = Some("\n".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "Run the tests\n");
}

#[test]
fn a_space_typed_inside_a_wrapped_line_is_not_cleared() {
    let text = "Run the whole test suite and then tell me which ones fail";
    let mut desk = Desk::queued(&[text]);
    desk.typed_same_line = Some(" x".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.input, format!("{text} x"));
}

#[test]
fn a_paste_placeholder_of_another_size_is_not_cleared() {
    let text = "Run the tests\nthen the linter\nthen report";
    let mut desk = Desk::queued(&[text]);
    desk.paste_shows = Some("[Pasted text #1 +5 lines]".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
}

#[test]
fn a_recalled_prompt_the_log_does_not_hold_is_not_cleared() {
    // A History border alone proves nothing: only a prompt of this session,
    // shown exactly, is what Up recalled.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.agent_first = true;
    desk.prompts.clear();
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.input, "Explain the build");
}

#[test]
fn a_recalled_prompt_with_text_typed_after_it_is_not_cleared() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.agent_first = true;
    desk.typed_same_line = Some(" now".into());
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.input, "Explain the build now");
}

#[test]
fn a_shorter_message_queued_on_screen_does_not_authorise_up() {
    let mut desk = Desk::queued(&["Run"]);
    let (got, _) = run_with(&mut desk, &["Run the tests"]);
    assert_eq!(got, Outcome::NotOnScreen);
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn only_a_visibly_cut_message_matches_its_start() {
    let hint = format!("❯ {HINT}");
    let q = vec!["Run the tests".to_string()];
    let cut = screen_with(&["❯ Run the te…"], BOX_RULE, &[&hint]);
    assert!(take_back::shows_queue(&cut, &q, &[]));
    let short = screen_with(&["❯ Run the te"], BOX_RULE, &[&hint]);
    assert!(!take_back::shows_queue(&short, &q, &[]));
    let whole = screen_with(&["❯ Run the tests"], BOX_RULE, &[&hint]);
    assert!(take_back::shows_queue(&whole, &q, &[]));
}

#[test]
fn a_pop_all_of_a_text_not_queued_is_dropped() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.before_pop = vec![record("popAll", Some("Something else"))];
    let (got, _) = run(&mut desk);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
    assert_eq!(desk.input, "");
}

#[test]
fn a_record_in_a_reply_after_the_second_is_late() {
    // The read began in time, its reply came after: the popAll is late, so
    // what the box holds is not provably Up's and stays at the desk.
    let (mut tb, _) = TakeBack::new(vec!["Run the tests".into()]);
    let hint = screen_with(&["❯ Run the tests"], BOX_RULE, &[&format!("❯ {HINT}")]);
    assert_eq!(
        tb.screen(Ok(&hint), Duration::ZERO),
        Do::Keys(vec!["up".into()])
    );
    tb.keys(true, Duration::ZERO);
    let pop = record("popAll", Some("Run the tests")) + "\n";
    let late = RECORD_WAIT + Duration::from_millis(1);
    assert_eq!(
        tb.log(Ok(&pop), late),
        Do::Screen {
            after: Duration::ZERO
        }
    );
    let boxed = screen_with(&[], BOX_RULE, &["❯ Run the tests"]);
    let mut now = late;
    let got = loop {
        now += GAP;
        match tb.screen(Ok(&boxed), now) {
            Do::Screen { .. } => continue,
            other => break other,
        }
    };
    assert_eq!(got, Do::Done(Outcome::Unclean));
}

#[test]
fn a_joined_pop_all_returns_one_text_per_message() {
    let mut desk = Desk::queued(&["first", "second"]);
    desk.no_record = true;
    desk.before_pop = vec![record("popAll", Some("first\nsecond"))];
    let (got, _) = run(&mut desk);
    assert_eq!(
        got,
        Outcome::Returned(vec!["first".into(), "second".into()])
    );
    assert_eq!(desk.input, "");
}

// ---- Claude Code 2.1.358: the queue above the working line

/// The screen as 2.1.358 draws it (probed on the desk, 30 December): the
/// messages apart by blank lines, the queue's line after a "⎿", then the
/// working line, then the box.
fn screen_2_1_358(above: &[&str], queued: &[&str], inside: &str) -> String {
    let mut s: Vec<String> = above.iter().map(|l| l.to_string()).collect();
    for q in queued {
        s.push(String::new());
        for (i, l) in q.lines().enumerate() {
            s.push(format!("{}{l}", if i == 0 { "❯ " } else { "  " }));
        }
    }
    if !queued.is_empty() {
        s.push("  ⎿  Queued · ctrl+enter to send now".into());
    }
    s.extend(["", "", "✽ Stacking blocks… (23s · ↓ 187 tokens)", ""].map(String::from));
    s.extend([
        BOX_RULE.into(),
        inside.into(),
        BOX_RULE.into(),
        FOOTER.into(),
    ]);
    s.join("\n") + "\n"
}

const TOOL: [&str; 3] = [
    "● Running the build · 19s",
    "  ⎿  $ make build (19s)",
    "     (ctrl+b to run in background)",
];

fn texts(v: &[&str]) -> Vec<String> {
    v.iter().map(|s| s.to_string()).collect()
}

#[test]
fn the_queue_above_the_working_line_is_read() {
    let hint = format!("❯\u{a0}{HINT}");
    for q in [
        &["Run the tests"][..],
        &["Run the tests", "Check the docs"],
        &["Run the tests", "line one\nline two"],
    ] {
        let s = screen_2_1_358(&TOOL, q, &hint);
        assert!(take_back::shows_queue(&s, &texts(q), &[]), "{q:?}\n{s}");
        let (mut tb, _) = TakeBack::new(texts(q));
        assert_eq!(
            tb.screen(Ok(&s), Duration::ZERO),
            Do::Keys(vec!["up".into()])
        );
    }
}

#[test]
fn above_the_working_line_another_or_a_further_message_presses_nothing() {
    let hint = format!("❯\u{a0}{HINT}");
    let log = texts(&["Run the tests"]);
    for q in [
        &["Check the docs"][..],
        &["Check the docs", "Run the tests"],
        &["Run the tests", "Check the docs"],
        &["Run"],
        &[],
    ] {
        let s = screen_2_1_358(&TOOL, q, &hint);
        assert!(!take_back::shows_queue(&s, &log, &[]), "{q:?}");
    }
}

#[test]
fn prompts_taken_in_right_above_the_queue_are_not_queued() {
    // The agent took "first one" in mid-turn: it stands right above the
    // queue, and a tool line whose bullet blinks off reads as indented.
    let hint = format!("❯\u{a0}{HINT}");
    let above = ["❯ Build it", "", "  Ran 1 shell command", "", "❯ first one"];
    let s = screen_2_1_358(&above, &["Run the tests"], &hint);
    let queued = texts(&["Run the tests"]);
    let prompts = texts(&["Build it", "first one"]);
    assert!(take_back::shows_queue(&s, &queued, &prompts));
    // One the log does not hold may be queued: nothing is pressed.
    assert!(!take_back::shows_queue(&s, &queued, &prompts[..1]));
    assert!(!take_back::shows_queue(&s, &queued, &[]));
}

#[test]
fn a_prompt_sign_under_the_queues_line_is_no_queue() {
    let hint = format!("❯\u{a0}{HINT}");
    let s = screen_2_1_358(&TOOL, &["Run the tests"], &hint).replacen(
        "✽ Stacking",
        "❯ Check the docs\n✽ Stacking",
        1,
    );
    assert!(!take_back::shows_queue(&s, &texts(&["Run the tests"]), &[]));
}

// ---- texts an Up at the desk moved into the box

#[test]
fn an_older_prompt_does_not_authorise_up_for_a_further_queued_message() {
    let hint = format!("❯\u{a0}{HINT}");
    let log = texts(&["Check the docs"]);
    // Begins like a prompt, and is one from further back.
    for more in ["Run deployment", "Run\nnow"] {
        let s = screen_2_1_358(&TOOL, &[more, "Check the docs"], &hint);
        assert!(
            !take_back::shows_queue(&s, &log, &texts(&["Run"])),
            "{more}"
        );
    }
    let s = screen_2_1_358(&TOOL, &["Run", "Check the docs"], &hint);
    assert!(!take_back::shows_queue(&s, &log, &texts(&["Run", "Go on"])));
}

#[test]
fn each_text_pulled_into_the_desk_box_is_told_once() {
    let mut p = Parser::new(Agent::Claude);
    let mut fed = |op, t| {
        p.feed(&format!("{}\n", record(op, Some(t))));
        (p.queued(), p.pulled().to_vec())
    };
    for t in ["yes", "yes", "other", "more"] {
        assert!(fed("enqueue", t).1.is_empty());
    }
    fed("popAll", "yes");
    assert_eq!(
        fed("popAll", "yes"),
        (texts(&["other", "more"]), texts(&["yes", "yes"]))
    );
    // One record joining several names each.
    let all = texts(&["yes", "yes", "other", "more"]);
    assert_eq!(fed("popAll", "other\nmore"), (vec![], all.clone()));
    // Queued again and taken in: no pull.
    assert_eq!(fed("enqueue", "yes").1, all);
    assert_eq!(fed("remove", "yes").1, all);
}

#[test]
fn a_pull_is_told_when_its_enqueue_was_cut_off_the_log() {
    let mut p = Parser::new(Agent::Claude);
    p.feed(&format!("{}\n", record("popAll", Some("first"))));
    assert!(p.queued().is_empty());
    assert_eq!(p.pulled(), ["first"]);
}
