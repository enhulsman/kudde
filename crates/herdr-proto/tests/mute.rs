//! Muting one agent session (mute-session spec "One agent can be muted",
//! "A muted agent is left out of the counts"; design D1, D3): the label's
//! value, its parsing, the match against the foreground process, the
//! `terminal.label` calls, and the row's mark in the shared attention model.

use herdr_proto::attention::Tracker;
use herdr_proto::mute::{self, Mute};
use serde_json::{Value, json};

fn agent(address: &str, pid: Option<i64>, label: Option<&str>) -> Value {
    let mut t = json!({
        "address": address,
        "state": "live",
        "cwd": "/home/me/src/website",
        "argv": ["claude"],
        "labels": {},
        "name": null,
        "parent": null,
        "reported": true,
        "status": {"state": "working", "app": "claude"},
        "status_ms": 1_000,
        "turn": 0,
    });
    if let Some(pid) = pid {
        t["foreground"] = json!({"pid": pid, "name": "claude", "argv": ["claude"], "cwd": "/home/me/src/website"});
    }
    if let Some(label) = label {
        t["labels"] = json!({ mute::LABEL: label, "herdr.space": "s1" });
    }
    t
}

#[test]
fn the_label_is_kudde_mute() {
    assert_eq!(mute::LABEL, "kudde.mute");
}

#[test]
fn the_value_is_the_pid_and_start_or_the_pid_alone() {
    assert_eq!(mute::value(4242, Some(9001)), "4242:9001");
    assert_eq!(mute::value(4242, None), "4242");
}

#[test]
fn a_value_parses_back_to_its_process() {
    assert_eq!(
        mute::parse("4242:9001"),
        Some(Mute {
            pid: 4242,
            start: Some(9001)
        })
    );
    assert_eq!(
        mute::parse("4242"),
        Some(Mute {
            pid: 4242,
            start: None
        })
    );
    for (pid, start) in [
        (1, None),
        (7, Some(0)),
        (i64::from(u32::MAX), Some(u64::MAX)),
    ] {
        assert_eq!(
            mute::parse(&mute::value(pid, start)),
            Some(Mute { pid, start })
        );
    }
}

#[test]
fn text_that_names_no_process_does_not_parse() {
    for bad in [
        "",
        " ",
        "abc",
        "4242:",
        ":9001",
        "4242:9001:1",
        "-4242",
        "+4242",
        "0",
        "0:5",
        "4242:x",
        "x:9001",
        " 4242:9001",
        "4242:9001 ",
        "4242 9001",
        "4242:-1",
        "42.5",
        "١٢",
        "99999999999999999999999",
    ] {
        assert_eq!(mute::parse(bad), None, "{bad:?}");
    }
}

#[test]
fn the_label_is_read_from_the_terminal_record() {
    assert_eq!(
        mute::label_of(&agent("t1", Some(4242), Some("4242:9001"))),
        Some(Mute {
            pid: 4242,
            start: Some(9001)
        })
    );
    assert_eq!(mute::label_of(&agent("t1", Some(4242), None)), None);
    assert_eq!(
        mute::label_of(&agent("t1", Some(4242), Some("garbage"))),
        None
    );
    let mut odd = agent("t1", Some(4242), None);
    odd["labels"] = json!({ mute::LABEL: 4242 });
    assert_eq!(mute::label_of(&odd), None, "not a string");
    let mut none = agent("t1", Some(4242), None);
    none["labels"] = Value::Null;
    assert_eq!(mute::label_of(&none), None);
}

#[test]
fn a_label_matches_its_own_process_only() {
    let start = |pid: i64| (pid == 4242).then_some(9001);
    assert!(mute::matches(
        &agent("t1", Some(4242), Some("4242:9001")),
        start
    ));
    // Another process in the same terminal.
    assert!(!mute::matches(
        &agent("t1", Some(4300), Some("4242:9001")),
        start
    ));
    // The same id, started at another time: a new process.
    assert!(!mute::matches(
        &agent("t1", Some(4242), Some("4242:9002")),
        start
    ));
    // The start cannot be read: not confirmed, so not muted.
    assert!(!mute::matches(
        &agent("t1", Some(4242), Some("4242:9001")),
        |_| None
    ));
    // No foreground process, no label, a malformed label.
    assert!(!mute::matches(&agent("t1", None, Some("4242:9001")), start));
    assert!(!mute::matches(&agent("t1", Some(4242), None), start));
    assert!(!mute::matches(
        &agent("t1", Some(4242), Some("4242:nine")),
        start
    ));
}

#[test]
fn a_label_without_a_start_matches_on_the_pid_alone() {
    assert!(mute::matches(
        &agent("t1", Some(4242), Some("4242")),
        |_| { None }
    ));
    assert!(!mute::matches(
        &agent("t1", Some(4243), Some("4242")),
        |_| { None }
    ));
}

#[test]
fn the_phone_matches_on_the_pid() {
    assert!(mute::matches_pid(&agent(
        "t1",
        Some(4242),
        Some("4242:9001")
    )));
    assert!(mute::matches_pid(&agent("t1", Some(4242), Some("4242"))));
    assert!(!mute::matches_pid(&agent(
        "t1",
        Some(4300),
        Some("4242:9001")
    )));
    assert!(!mute::matches_pid(&agent("t1", None, Some("4242:9001"))));
    assert!(!mute::matches_pid(&agent("t1", Some(4242), None)));
    assert!(!mute::matches_pid(&agent("t1", Some(4242), Some("muted"))));
}

#[test]
fn muting_sets_the_label_and_unmuting_removes_it() {
    assert_eq!(
        mute::set_params("t7", 4242, Some(9001)),
        json!({"terminal": "t7", "labels": {"kudde.mute": "4242:9001"}})
    );
    assert_eq!(
        mute::set_params("t7", 4242, None),
        json!({"terminal": "t7", "labels": {"kudde.mute": "4242"}})
    );
    assert_eq!(
        mute::clear_params("t7"),
        json!({"terminal": "t7", "labels": {"kudde.mute": ""}})
    );
}

#[test]
fn the_start_is_field_22_of_the_process_stat() {
    let me = i64::from(std::process::id());
    let stat = std::fs::read_to_string("/proc/self/stat").unwrap();
    let after = stat.rsplit_once(") ").unwrap().1;
    let want: u64 = after.split(' ').nth(19).unwrap().parse().unwrap();
    assert_eq!(mute::proc_start(me), Some(want));
    assert_eq!(mute::proc_start(-1), None);
    assert_eq!(mute::proc_start(0), None);
    assert_eq!(
        mute::proc_start(i64::from(i32::MAX)),
        None,
        "no such process"
    );
}

#[test]
fn a_row_is_marked_muted_while_the_label_names_its_process() {
    let mut t = Tracker::default();
    t.observe(
        "WSL",
        &[
            agent("t1", Some(4242), Some("4242:9001")),
            agent("t2", Some(4300), Some("4242:9001")),
            agent("t3", Some(4400), None),
            agent("t4", Some(4500), Some("oops")),
        ],
        1,
    );
    let muted = |a: &str| t.rows().into_iter().find(|r| r.address == a).unwrap().muted;
    assert!(muted("t1"));
    assert!(!muted("t2"), "a new process in that terminal");
    assert!(!muted("t3"));
    assert!(!muted("t4"));
}
