//! Taking a queued message back from Claude Code (take-back-queued, task
//! 2.1): the queue records as probed on 2.1.335, the input box as the screen
//! shows it, and the step sequence against a fake terminal (design D1, D2).
//! Each failing step stops; Up is never pressed without the screen check; an
//! older prompt Up recalled is cleared and checked, never returned as text.

use kudde_chat::take_back::{
    self, Do, GAP, HINT, InputBox, Outcome, QueueOp, RECORD_WAIT, SETTLE, TakeBack,
};
use kudde_chat::{Agent, Parser};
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
        record("popAll", Some("first")),
        record("popAll", Some("second")),
    ] {
        p.feed(&format!("{l}\n"));
    }
    assert!(p.queued().is_empty());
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
    // How this run goes wrong.
    agent_first: bool,
    typed_after_up: Option<String>,
    paste_shows: Option<String>,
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
            s.push(format!("❯ {}", q.lines().next().unwrap_or("")));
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
            if !self.no_record {
                for q in &popped {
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
            self.input = format!("{}\n{t}", self.input);
        }
    }

    fn read_log(&mut self) -> Result<String, String> {
        self.events.push("log".into());
        if self.fail_log {
            return Err("Couldn't read the log".into());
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

/// Runs the sequence against `desk` with `queued` messages known queued;
/// the outcome and the time it took on the fake clock.
fn run(desk: &mut Desk, queued: usize) -> (Outcome, Duration) {
    let (mut tb, mut next) = TakeBack::new(queued);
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

fn keys(list: &[&[&str]]) -> Vec<String> {
    list.iter().map(|k| k.join(",")).collect()
}

// ---- the sequence

#[test]
fn one_queued_message_comes_back_and_the_desk_box_is_empty() {
    let mut desk = Desk::queued(&["Run the tests"]);
    let (got, took) = run(&mut desk, 1);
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
    let (got, _) = run(&mut desk, 3);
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
    let (got, _) = run(&mut desk, 1);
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
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::AlreadyTaken);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
}

#[test]
fn an_older_prompt_is_never_returned_without_a_pop_all_record() {
    // Up popped the queue but no record came within the second: the box
    // is cleared and checked, and its text is not taken for the message.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.no_record = true;
    let (got, took) = run(&mut desk, 1);
    assert_eq!(got, Outcome::AlreadyTaken);
    assert_eq!(desk.input, "");
    assert!(took >= RECORD_WAIT, "{took:?}");
}

#[test]
fn nothing_is_pressed_when_the_box_holds_other_text() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.input = "typed at the desk".into();
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert!(desk.keys_pressed().is_empty());
    assert_eq!(desk.queue, ["Run the tests"]);
}

#[test]
fn nothing_is_pressed_without_the_hint() {
    // The log still said queued, but the desk's box no longer reads the hint.
    let mut desk = Desk::queued(&[]);
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::NotOnScreen);
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn nothing_is_pressed_without_a_box_on_screen() {
    let (mut tb, first) = TakeBack::new(1);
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
    let (_, first) = TakeBack::new(0);
    assert_eq!(first, Do::Done(Outcome::NotQueued));
}

#[test]
fn an_unreadable_screen_before_up_presses_nothing() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_screen = true;
    let (got, _) = run(&mut desk, 1);
    assert!(matches!(got, Outcome::Failed(_)), "{got:?}");
    assert!(desk.keys_pressed().is_empty());
}

#[test]
fn an_up_that_may_not_have_arrived_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_up = true;
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.events.last().unwrap(), "keys up");
}

#[test]
fn a_failed_log_read_after_up_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_log = true;
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"]]));
    assert_eq!(desk.events.last().unwrap(), "log");
}

#[test]
fn an_unreadable_screen_after_up_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    let (mut tb, _) = TakeBack::new(1);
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
    // Only the lines Up brought back are cleared; the box then still holds
    // text, so the take-back stops with the note and presses nothing more.
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.typed_after_up = Some("my own note".into());
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    assert!(!desk.input.is_empty());
}

#[test]
fn a_clearing_call_that_fails_stops() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.fail_clear = true;
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    assert_eq!(desk.events.last().unwrap(), "keys ctrl+u");
}

#[test]
fn a_box_that_does_not_empty_is_unclean_and_never_cleared_twice() {
    let mut desk = Desk::queued(&["Run the tests"]);
    desk.ctrl_u_ignored = true;
    let (got, took) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Unclean);
    assert_eq!(desk.keys_pressed(), keys(&[&["up"], &["ctrl+u"]]));
    // It looked again for a lagging redraw, within bounds.
    assert!(took >= SETTLE && took < SETTLE * 3, "{took:?}");
}

#[test]
fn a_lagging_redraw_is_waited_for() {
    let mut desk = Desk::queued(&["Run the tests", "Check the docs"]);
    desk.lag = 2;
    let (got, _) = run(&mut desk, 2);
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
    let (got, _) = run(&mut desk, 3);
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
    let (got, took) = run(&mut desk, 1);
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
    let (got, _) = run(&mut desk, 1);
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
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Returned(vec![text.into()]));
    assert_eq!(
        desk.keys_pressed(),
        keys(&[&["up"], &["ctrl+u", "backspace", "ctrl+u"]])
    );
}

#[test]
fn the_desk_wrapping_is_taken_off_the_returned_text() {
    let mut desk = Desk::queued(&["<hc from=\"t1\">Run the tests</hc>"]);
    let (got, _) = run(&mut desk, 1);
    assert_eq!(got, Outcome::Returned(vec!["Run the tests".into()]));
    assert_eq!(desk.input, "");
}

#[test]
fn the_log_is_read_again_until_the_record_comes_within_the_second() {
    let (mut tb, _) = TakeBack::new(1);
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
