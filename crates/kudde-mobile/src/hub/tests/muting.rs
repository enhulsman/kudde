//! Muting one agent session, the hub's half (mute-session tasks 2.2, 3.1;
//! design D1, D3): the row's mark from the terminal list, and the menu's
//! call, which reads the foreground process's start through the chat's
//! lookup and sets or removes the `kudde.mute` label.

use super::*;
use base64::Engine;
use herdr_proto::mute;

const PID: i64 = 4242;

fn exec_out(stdout: &str) -> Value {
    let b64 = base64::engine::general_purpose::STANDARD.encode(stdout);
    json!({"stdout": b64, "stderr": "", "code": 0, "timed_out": false, "truncated": false, "ms": 30})
}

/// An agent with process `pid` in front, its terminal labelled `label`.
fn agent_in(address: &str, pid: Option<i64>, label: Option<&str>) -> Value {
    let mut t = agent(address, "working", 0);
    if let Some(pid) = pid {
        t["foreground"] = json!({"pid": pid, "name": "claude", "argv": ["claude"], "cwd": "/home/dev/src/website"});
    }
    if let Some(label) = label {
        t["labels"] = json!({ mute::LABEL: label });
    }
    t
}

fn muted(s: &HubSnapshot, address: &str) -> Option<bool> {
    s.agents
        .iter()
        .find(|r| r.address == address)
        .map(|r| r.muted)
}

async fn connected(r: &mut Rig, terminals: Vec<Value>) -> Core {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", terminals).await;
    r.until("rows", |s| !s.agents.is_empty()).await;
    core
}

#[tokio::test(start_paused = true)]
async fn rows_carry_the_mark_while_the_label_names_the_process_in_front() {
    let mut r = rig("mute-rows");
    let _core = connected(
        &mut r,
        vec![
            agent_in("t1", Some(PID), Some("4242:9001")),
            agent_in("t2", Some(4300), Some("4242:9001")),
            agent_in("t3", Some(4400), None),
            agent_in("t4", Some(4500), Some("muted")),
        ],
    )
    .await;
    let s = r.hub.snapshot();
    assert_eq!(muted(&s, "t1"), Some(true));
    assert_eq!(
        muted(&s, "t2"),
        Some(false),
        "a new process in that terminal"
    );
    assert_eq!(muted(&s, "t3"), Some(false));
    assert_eq!(
        muted(&s, "t4"),
        Some(false),
        "a label that names no process"
    );
}

#[tokio::test(start_paused = true)]
async fn a_labels_event_marks_and_unmarks_the_row() {
    let mut r = rig("mute-event");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), None)]).await;
    let record = agent_in("t1", Some(PID), Some("4242:9001"));
    core.event(
        1,
        "labels",
        "t1",
        json!({"labels": record["labels"], "record": record}),
    )
    .await;
    r.until("muted", |s| muted(s, "t1") == Some(true)).await;
    let record = agent_in("t1", Some(PID), None);
    core.event(
        2,
        "labels",
        "t1",
        json!({"labels": record["labels"], "record": record}),
    )
    .await;
    r.until("unmuted", |s| muted(s, "t1") == Some(false)).await;
}

#[tokio::test(start_paused = true)]
async fn the_agent_quitting_unmarks_the_row() {
    let mut r = rig("mute-quit");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), Some("4242:9001"))]).await;
    assert_eq!(muted(&r.hub.snapshot(), "t1"), Some(true));
    core.event(
        1,
        "foreground",
        "t1",
        json!({"pid": 77, "name": "zsh", "argv": ["-zsh"], "cwd": "/"}),
    )
    .await;
    r.until("a shell in front", |s| muted(s, "t1") == Some(false))
        .await;
}

async fn answer_probe(core: &mut Core, output: &str) {
    let look = core.expect("machine.exec").await;
    assert_eq!(
        look["params"]["argv"],
        json!(["sh", "-c", MUTE_PROBE, "sh", "4242"])
    );
    core.reply(&look, exec_out(output)).await;
}

async fn answer_get(core: &mut Core, label: Option<&str>) {
    let get = core.expect("terminal.get").await;
    assert_eq!(get["params"]["terminal"], "t1");
    core.reply(&get, agent_in("t1", Some(PID), label)).await;
}

#[tokio::test(start_paused = true)]
async fn muting_reads_the_start_of_the_process_in_front_and_sets_the_label() {
    let mut r = rig("mute-set");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), None)]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, Some(9001)).await });
    answer_probe(&mut core, "live\n9001\n").await;
    answer_get(&mut core, None).await;
    let set = core.expect("terminal.label").await;
    assert_eq!(set["params"], mute::set_params("t1", PID, Some(9001)));
    core.reply(&set, agent_in("t1", Some(PID), Some("4242:9001")))
        .await;
    assert_eq!(done.await.unwrap(), Ok(()));
}

#[tokio::test(start_paused = true)]
async fn without_a_start_the_label_holds_only_a_verified_live_pid() {
    let mut r = rig("mute-pid");
    let live = agent_in("t1", Some(PID), None);
    let mut core = connected(&mut r, vec![live.clone()]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, None).await });
    let look = core.expect("machine.exec").await;
    core.refuse(&look, "denied", "machine.exec is not allowed")
        .await;
    expect_no_label_write(done, &mut core, &live).await;

    // A successful liveness check can support a PID-only label.
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, None).await });
    answer_probe(&mut core, "live\n\n").await;
    answer_get(&mut core, None).await;
    let set = core.expect("terminal.label").await;
    assert_eq!(set["params"], mute::set_params("t1", PID, None));
    core.reply(&set, agent_in("t1", Some(PID), Some("4242")))
        .await;
    assert_eq!(done.await.unwrap(), Ok(()));
}

#[tokio::test(start_paused = true)]
async fn unmuting_removes_the_label_for_the_pid_seen() {
    let mut r = rig("mute-clear");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), Some("4242:9001"))]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", false, PID, Some(9002)).await });
    // The phone's PID-only mark may be due to an older start. A current
    // request for this PID can still clear that label.
    answer_probe(&mut core, "live\n9002\n").await;
    answer_get(&mut core, Some("4242:9001")).await;
    let clear = core.expect("terminal.label").await;
    assert_eq!(clear["params"], mute::clear_params("t1"));
    core.reply(&clear, agent_in("t1", Some(PID), None)).await;
    assert_eq!(done.await.unwrap(), Ok(()));
}

#[tokio::test(start_paused = true)]
async fn a_refused_label_is_an_error() {
    let mut r = rig("mute-refused");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), Some("4242:9001"))]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", false, PID, None).await });
    answer_probe(&mut core, "live\n9001\n").await;
    answer_get(&mut core, Some("4242:9001")).await;
    let clear = core.expect("terminal.label").await;
    core.refuse(&clear, "not_found", "not_found").await;
    assert!(matches!(done.await.unwrap(), Err(HubError::Invalid { .. })));
}

#[tokio::test(start_paused = true)]
async fn nothing_is_sent_without_a_process_in_front() {
    let mut r = rig("mute-nofg");
    let _core = connected(&mut r, vec![agent_in("t1", None, None)]).await;
    let got = r.hub.set_muted(WS, "t1", true, PID, None).await;
    assert!(matches!(got, Err(HubError::Invalid { .. })), "{got:?}");
    let got = r.hub.set_muted(WS, "t9", true, PID, None).await;
    assert!(
        matches!(got, Err(HubError::Invalid { .. })),
        "no such terminal: {got:?}"
    );
}

#[tokio::test(start_paused = true)]
async fn a_machine_not_connected_or_not_listed_mutes_nothing() {
    let r = rig("mute-off");
    let got = r.hub.set_muted("nowhere", "t1", true, PID, None).await;
    assert_eq!(
        got,
        Err(HubError::NotFound {
            name: "nowhere".into()
        })
    );
    r.add_trusted(WS, WS_KEY);
    let got = r.hub.set_muted(WS, "t1", true, PID, None).await;
    assert!(matches!(got, Err(HubError::Invalid { .. })), "{got:?}");
}

/// Only validation reads may occur before a stale operation is refused.
async fn expect_no_label_write(
    mut done: tokio::task::JoinHandle<Result<(), HubError>>,
    core: &mut Core,
    live: &Value,
) {
    loop {
        tokio::select! {
            result = &mut done => {
                assert!(matches!(result.unwrap(), Err(HubError::Invalid { .. })));
                return;
            }
            req = core.request() => match req["method"].as_str() {
                Some("terminal.get") => core.reply(&req, live.clone()).await,
                Some("machine.exec") => {
                    assert_eq!(req["params"]["argv"][4], PID.to_string(), "probed a different PID");
                    core.reply(&req, exec_out("live\n9001\n")).await;
                }
                _ => panic!("a stale action must not write a label: {req}"),
            }
        }
    }
}

#[tokio::test(start_paused = true)]
async fn mute_refuses_a_replacement_already_in_front() {
    let mut r = rig("mute-replaced");
    let replacement = agent_in("t1", Some(4300), None);
    let mut core = connected(&mut r, vec![replacement.clone()]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, None).await });
    expect_no_label_write(done, &mut core, &replacement).await;
}

#[tokio::test(start_paused = true)]
async fn mute_refuses_a_replacement_that_arrives_during_the_probe() {
    let mut r = rig("mute-replaced-during-probe");
    let mut core = connected(&mut r, vec![agent_in("t1", Some(PID), None)]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, None).await });
    let look = core.expect("machine.exec").await;
    core.reply(&look, exec_out("live\n9001\n")).await;
    expect_no_label_write(done, &mut core, &agent_in("t1", Some(4300), None)).await;
}

#[tokio::test(start_paused = true)]
async fn mute_never_writes_a_bare_pid_when_the_process_is_gone() {
    let mut r = rig("mute-dead");
    let stale = agent_in("t1", Some(PID), None);
    let mut core = connected(&mut r, vec![stale.clone()]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, None).await });
    let look = core.expect("machine.exec").await;
    core.reply(&look, exec_out("")).await;
    expect_no_label_write(done, &mut core, &stale).await;
}

#[tokio::test(start_paused = true)]
async fn stale_unmute_leaves_a_label_for_another_process_alone() {
    let mut r = rig("mute-stale-clear");
    let old = agent_in("t1", Some(PID), Some("4242:9001"));
    let mut core = connected(&mut r, vec![old]).await;
    // The local subscription still shows the old label, but the desk has a
    // different label when the request arrives.
    let live = agent_in("t1", Some(PID), Some("4300:9002"));
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", false, PID, None).await });
    expect_no_label_write(done, &mut core, &live).await;
}

#[tokio::test(start_paused = true)]
async fn mute_refuses_a_reused_pid_when_the_phone_saw_another_start() {
    let mut r = rig("mute-reused-pid");
    let live = agent_in("t1", Some(PID), None);
    let mut core = connected(&mut r, vec![live.clone()]).await;
    let hub = r.hub.clone();
    let done = tokio::spawn(async move { hub.set_muted(WS, "t1", true, PID, Some(9001)).await });
    let look = core.expect("machine.exec").await;
    core.reply(&look, exec_out("live\n9002\n")).await;
    expect_no_label_write(done, &mut core, &live).await;
}

#[tokio::test(start_paused = true)]
async fn the_phone_gets_the_listed_pid_and_the_start_observed_by_chat() {
    let mut r = rig("mute-phone-identity");
    let terminal = agent_in("t1", Some(PID), None);
    let mut core = connected(&mut r, vec![terminal.clone()]).await;
    let chat = chat::Chat::new(r.hub.clone(), WS.into(), "t1".into());
    let poll = tokio::spawn(async move { chat.poll_for_test().await });
    let get = core.expect("terminal.get").await;
    core.reply(&get, terminal).await;
    let look = core.expect("machine.exec").await;
    assert_eq!(look["params"]["argv"][4], PID.to_string());
    core.reply(&look, exec_out("name claude\nprocstart 9001\n"))
        .await;
    let polled = poll.await.unwrap();
    assert_eq!(
        (
            r.hub.snapshot().agents[0].foreground_pid,
            polled.process.map(|p| (p.pid, p.start)),
        ),
        (Some(PID), Some((PID, Some(9001)))),
    );
}
