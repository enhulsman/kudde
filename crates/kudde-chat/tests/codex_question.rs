//! Codex's multiple-choice question, `request_user_input` (codex-questions
//! design D1 to D4). Shapes from the desk probes on Codex 0.172.0 and
//! 0.173.0: the call and its output in the rollout, the dialog on the
//! screen, the keys that answer it.

use kudde_chat::codex_question::{self, At, Pick, Plan};
use kudde_chat::question::{Choice, Question, Shape, State};
use kudde_chat::{Agent, Parser};

const COLOUR: &str = r#"{"questions":[{"header":"Colour","id":"colour","question":"Which colour?","options":[{"label":"Red","description":""},{"label":"Blue","description":""}]}]}"#;

fn colour() -> Question {
    Question {
        text: "Which colour?".into(),
        header: "Colour".into(),
        multi: false,
        options: vec![
            Choice {
                label: "Red".into(),
                description: String::new(),
                preview: None,
            },
            Choice {
                label: "Blue".into(),
                description: String::new(),
                preview: None,
            },
        ],
    }
}

fn size() -> Question {
    Question {
        text: "Which size?".into(),
        header: "Size".into(),
        multi: false,
        options: ["Small", "Medium", "Large"]
            .iter()
            .map(|l| Choice {
                label: (*l).into(),
                description: String::new(),
                preview: None,
            })
            .collect(),
    }
}

// ---- The call (D1)

#[test]
fn the_probed_call_reads_as_one_question() {
    assert_eq!(
        codex_question::read_arguments(COLOUR),
        Shape::Readable(vec![colour()])
    );
}

#[test]
fn descriptions_and_unknown_fields() {
    let args = r#"{"questions":[{"header":"Colour","id":"colour","question":"Which colour?","isOther":true,"options":[{"label":"Red","description":"A warm one","extra":1},{"label":"Blue"}]}],"more":true}"#;
    let Shape::Readable(qs) = codex_question::read_arguments(args) else {
        panic!("readable expected");
    };
    assert_eq!(qs[0].options[0].description, "A warm one");
    assert_eq!(qs[0].options[1].description, "");
}

#[test]
fn shapes_the_card_cannot_take() {
    let q = |extra: &str| {
        format!(
            r#"{{"header":"H","id":"q","question":"Which?","options":[{{"label":"A","description":""}}]{extra}}}"#
        )
    };
    let four = format!(
        r#"{{"questions":[{},{},{},{}]}}"#,
        q(""),
        q(""),
        q(""),
        q("")
    );
    let cases = [
        ("not JSON", "{questions".to_string(), vec![]),
        ("no questions", r#"{"questions":[]}"#.to_string(), vec![]),
        ("four questions", four, vec!["Which?"; 4]),
        (
            "no id",
            r#"{"questions":[{"question":"Which?","options":[{"label":"A"}]}]}"#.to_string(),
            vec!["Which?"],
        ),
        (
            "an empty id",
            r#"{"questions":[{"id":"","question":"Which?","options":[{"label":"A"}]}]}"#
                .to_string(),
            vec!["Which?"],
        ),
        (
            "no options",
            r#"{"questions":[{"id":"q","question":"Which?","options":[]}]}"#.to_string(),
            vec!["Which?"],
        ),
        (
            "an option with no label",
            r#"{"questions":[{"id":"q","question":"Which?","options":[{"description":"x"}]}]}"#
                .to_string(),
            vec!["Which?"],
        ),
    ];
    for (name, args, texts) in cases {
        assert_eq!(
            codex_question::read_arguments(&args),
            Shape::Unreadable {
                texts: texts.into_iter().map(str::to_owned).collect()
            },
            "{name}"
        );
    }
}

fn call(id: &str, args: &str) -> String {
    serde_json::json!({
        "type": "response_item",
        "payload": {"type": "function_call", "name": "request_user_input", "arguments": args, "call_id": id}
    })
    .to_string()
}

fn output(id: &str, out: &str) -> String {
    serde_json::json!({
        "type": "response_item",
        "payload": {"type": "function_call_output", "call_id": id, "output": out}
    })
    .to_string()
}

#[test]
fn the_open_call_is_the_question() {
    let mut p = Parser::new(Agent::Codex);
    p.feed(&format!("{}\n", call("call_1", COLOUR)));
    let a = p.question().expect("the open call");
    assert_eq!(a.id, "call_1");
    assert_eq!(a.state, State::Pending);
    assert_eq!(a.shape, Shape::Readable(vec![colour()]));
    // Its output answers it: no card.
    p.feed(&format!(
        "{}\n",
        output("call_1", r#"{"answers":{"colour":{"answers":["Blue"]}}}"#)
    ));
    assert!(p.question().is_none());
    assert_eq!(p.asked("call_1").map(|a| a.state), Some(State::Answered));
}

#[test]
fn the_last_open_call_counts() {
    let mut p = Parser::new(Agent::Codex);
    p.feed(&format!(
        "{}\n{}\n{}\n",
        call("call_1", COLOUR),
        output("call_1", r#"{"answers":{}}"#),
        call("call_2", COLOUR)
    ));
    assert_eq!(p.question().map(|a| a.id.as_str()), Some("call_2"));
    // An output for another call, or another tool's call, changes nothing.
    p.feed(&format!("{}\n", output("call_9", "{}")));
    let other = serde_json::json!({
        "type": "response_item",
        "payload": {"type": "function_call", "name": "shell", "arguments": "{}", "call_id": "call_3"}
    });
    p.feed(&format!("{other}\n"));
    assert_eq!(p.question().map(|a| a.id.as_str()), Some("call_2"));
}

#[test]
fn a_claude_log_never_reads_a_codex_call() {
    let mut p = Parser::new(Agent::Claude);
    p.feed(&format!("{}\n", call("call_1", COLOUR)));
    assert!(p.question().is_none());
}

// ---- The screen (D2, D4)

const ONE: &str = "\
• I will ask you one thing.

  Question 1/1 (1 unanswered)
  Which colour?
  › 1. Red
    2. Blue
    3. None of the above  Optionally, add details in notes (tab)
  tab to add notes | enter to submit answer | esc to interrupt
";

#[test]
fn the_probed_dialog_shows_the_question_and_its_pointer() {
    assert_eq!(
        codex_question::at(ONE, &[colour()]),
        At::Question {
            step: 0,
            pointer: Some(0)
        }
    );
    let on_none = ONE
        .replace("  › 1. Red", "    1. Red")
        .replace("    3. None", "  › 3. None");
    assert_eq!(
        codex_question::at(&on_none, &[colour()]),
        At::Question {
            step: 0,
            pointer: Some(2)
        }
    );
}

#[test]
fn descriptions_in_a_second_column_and_wrapped() {
    let screen = "\
  Question 1/1 (1 unanswered)
  Which colour?
  › 1. Red                  A warm colour that goes well with the
                            edge
    2. Blue                 Cool
    3. None of the above    Optionally, add details in notes (tab)
";
    assert_eq!(
        codex_question::at(screen, &[colour()]),
        At::Question {
            step: 0,
            pointer: Some(0)
        }
    );
}

#[test]
fn the_dialog_is_read_from_its_last_question_line() {
    // An earlier dialog in the chat above, then the one that waits.
    let screen = format!(
        "  Question 1/1 (1 unanswered)\n  Which size?\n  › 1. Small\n    2. Medium\n    3. Large\n    4. None of the above\n\n{ONE}"
    );
    assert_eq!(
        codex_question::at(&screen, &[colour()]),
        At::Question {
            step: 0,
            pointer: Some(0)
        }
    );
    // And the other way round: the waiting dialog is not this call's.
    let screen = format!(
        "{ONE}\n  Question 1/1 (1 unanswered)\n  Which size?\n  › 1. Small\n    2. Medium\n    3. Large\n    4. None of the above\n"
    );
    assert_eq!(codex_question::at(&screen, &[colour()]), At::Gone);
}

#[test]
fn a_dialog_that_is_not_the_call() {
    let gone = |screen: &str, why: &str| {
        assert_eq!(codex_question::at(screen, &[colour()]), At::Gone, "{why}");
    };
    gone("• Which colour?\n  answer: Blue\n", "answered: no dialog");
    gone(
        &ONE.replace("Which colour?", "Which size?"),
        "another question",
    );
    gone(
        &ONE.replace("Question 1/1", "Question 1/2"),
        "another count",
    );
    gone(
        &ONE.replace("1. Red", "1. Red dog"),
        "a label the call does not hold",
    );
    gone(
        &ONE.replace("1. Red", "1. Blue")
            .replace("2. Blue", "2. Red"),
        "the options in another order",
    );
    gone(
        &ONE.replace(
            "    3. None of the above  Optionally, add details in notes (tab)\n",
            "",
        ),
        "no None row",
    );
    gone(&ONE.replace("    2. Blue\n", ""), "an option missing");
    gone(
        &ONE.replace("    2. Blue\n", "    2. Blue\n    3. Green\n")
            .replace("3. None", "4. None"),
        "an option the call does not hold",
    );
}

#[test]
fn two_questions_step_by_the_question_line() {
    let qs = [colour(), size()];
    let second = "\
  Question 2/2 (1 unanswered)
  Which size?
  › 1. Small
    2. Medium
    3. Large
    4. None of the above  Optionally, add details in notes (tab)
  tab to add notes | enter to submit all | ←/→ to navigate questions | esc to interrupt
";
    assert_eq!(
        codex_question::at(second, &qs),
        At::Question {
            step: 1,
            pointer: Some(0)
        }
    );
    // `m unanswered` is left out once none is.
    let last = second.replace("Question 2/2 (1 unanswered)", "Question 2/2");
    assert_eq!(
        codex_question::at(&last, &qs),
        At::Question {
            step: 1,
            pointer: Some(0)
        }
    );
    // Question 1/2 showing the second question's text is not the call.
    let wrong = second.replace("Question 2/2", "Question 1/2");
    assert_eq!(codex_question::at(&wrong, &qs), At::Gone);
}

#[test]
fn the_unanswered_confirmation() {
    let screen = format!(
        "{}\n  Submit with unanswered questions?\n  1 unanswered question\n  › 1. Proceed  Submit with 1 unanswered question\n    2. Go back  Return to the first unanswered question\n  Press enter to confirm or esc to go back\n",
        ONE.replace("Question 1/1 (1 unanswered)", "Question 2/2 (1 unanswered)")
    );
    assert_eq!(
        codex_question::at(&screen, &[colour(), size()]),
        At::Confirm
    );
}

#[test]
fn the_notes_field() {
    let open = ONE.replace("  › 1. Red", "    1. Red").replace(
        "    3. None of the above  Optionally, add details in notes (tab)\n",
        "    3. None of the above\n  › Add notes\n",
    );
    assert!(codex_question::notes_open(&open));
    assert!(!codex_question::notes_open(ONE));
    // Still the question; the pointer is on no numbered row.
    assert_eq!(
        codex_question::at(&open, &[colour()]),
        At::Question {
            step: 0,
            pointer: None
        }
    );
}

// ---- The keys (D3)

fn keys(k: &[&str]) -> Plan {
    Plan {
        keys: k.iter().map(|s| (*s).to_owned()).collect(),
        note: None,
    }
}

#[test]
fn an_option_on_a_question_that_is_not_the_last_is_its_digit() {
    let qs = [colour(), size()];
    for pointer in [0, 1, 2] {
        assert_eq!(
            codex_question::plan(&qs, 0, pointer, &Pick::Option(1)),
            Some(keys(&["2"])),
            "pointer {pointer}"
        );
    }
}

#[test]
fn an_option_on_the_last_question_moves_from_the_pointer() {
    let qs = [colour()];
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::Option(1)),
        Some(keys(&["down", "enter"]))
    );
    assert_eq!(
        codex_question::plan(&qs, 0, 1, &Pick::Option(1)),
        Some(keys(&["enter"]))
    );
    assert_eq!(
        codex_question::plan(&qs, 0, 2, &Pick::Option(0)),
        Some(keys(&["up", "up", "enter"]))
    );
}

#[test]
fn a_tenth_option_has_no_digit() {
    let mut q = size();
    q.options = (1..=10)
        .map(|n| Choice {
            label: format!("Option {n}"),
            description: String::new(),
            preview: None,
        })
        .collect();
    let qs = [q, colour()];
    let mut expected = vec!["down"; 9];
    expected.push("enter");
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::Option(9)),
        Some(keys(&expected))
    );
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::Option(8)),
        Some(keys(&["9"]))
    );
}

#[test]
fn none_of_the_above_with_and_without_a_note() {
    let qs = [colour()];
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::None(String::new())),
        Some(keys(&["down", "down", "enter"]))
    );
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::None("  ".into())),
        Some(keys(&["down", "down", "enter"]))
    );
    assert_eq!(
        codex_question::plan(&qs, 0, 1, &Pick::None("medium please".into())),
        Some(Plan {
            keys: vec!["down".into(), "tab".into()],
            note: Some("medium please".into()),
        })
    );
    // Also on a question that is not the last: Down, never a digit.
    assert_eq!(
        codex_question::plan(&[colour(), size()], 0, 0, &Pick::None(String::new())),
        Some(keys(&["down", "down", "enter"]))
    );
}

#[test]
fn answers_that_do_not_fit() {
    let qs = [colour()];
    assert_eq!(codex_question::plan(&qs, 0, 0, &Pick::Option(2)), None);
    assert_eq!(codex_question::plan(&qs, 1, 0, &Pick::Option(0)), None);
    assert_eq!(codex_question::plan(&qs, 0, 3, &Pick::Option(0)), None);
    // A note with a line break would send early: the note field is one line.
    assert_eq!(
        codex_question::plan(&qs, 0, 0, &Pick::None("one\ntwo".into())),
        None
    );
}
