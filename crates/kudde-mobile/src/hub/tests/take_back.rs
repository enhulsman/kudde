//! Take-back-queued task 2.2: taking a queued message back from a Claude
//! Code agent through the hub, against the fake core. The order of the calls
//! is the safety: the target check, a fresh log read and the screen's hint
//! come before Up; the log's `popAll` gives the text; the desk box is
//! cleared and read empty before the text comes back.

use super::*;
use crate::hub::chat::{Chat, ChatTakeBack, ChatTakeBackRefusal};
use base64::Engine;
use kudde_chat::Agent;
use kudde_chat::take_back::HINT;

const ADDR: &str = "t1";
const SESSION: &str = "aaaaaaaa-1111-4111-8111-111111111111";
const OTHER_SESSION: &str = "bbbbbbbb-3b3b-4b3b-8b3b-3b3b3b3b3b3b";
const LOG: &str =
    "/home/dev/.claude/projects/-home-dev-src-website/aaaaaaaa-1111-4111-8111-111111111111.jsonl";
const PID: i64 = 4242;
const START: u64 = 9001;
const RULE: &str = "────────────────────────────────────────";

fn op(operation: &str, content: &str) -> String {
    json!({"type": "queue-operation", "operation": operation,
           "timestamp": "2026-12-03T10:00:00.000Z", "sessionId": SESSION,
           "content": content})
    .to_string()
}

/// The person's prompt as Claude Code logs it.
fn prompt(text: &str) -> String {
    json!({"type": "user", "sessionId": SESSION, "uuid": "p1",
           "timestamp": "2026-12-03T09:59:00.000Z",
           "message": {"role": "user", "content": text}})
    .to_string()
}

fn removed(content: &str) -> String {
    json!({"type": "queue-operation", "operation": "remove",
           "timestamp": "2026-12-03T10:00:00.000Z", "sessionId": SESSION,
           "content": content, "reason": "absorbed_mid_turn",
           "commandUuid": "u", "deliveryId": "d"})
    .to_string()
}

/// Claude Code's screen: the queued messages above the input box, the box
/// holding `inside` (its lines as drawn).
fn screen(queued: &[&str], inside: &[&str]) -> String {
    let mut s = vec![
        "● Running the build".to_string(),
        "  ⎿  Running…".to_string(),
    ];
    s.extend(queued.iter().map(|q| format!("❯ {q}")));
    s.push(RULE.into());
    s.extend(inside.iter().map(|l| l.to_string()));
    s.push(RULE.into());
    s.push("  ⏵⏵ accept edits on (shift+tab to cycle)".into());
    s.join("\n") + "\n"
}

/// The box after Up recalled an older prompt: its top border says so.
fn recalled_screen(inside: &[&str]) -> String {
    screen(&[], inside).replacen(RULE, "──────────────────────────── History 1/1 ──", 1)
}

fn hint(queued: &[&str]) -> String {
    screen(queued, &[&format!("❯ {HINT}")])
}

fn empty() -> String {
    screen(&[], &["❯ "])
}

fn terminal(status: &str, name: &str) -> Value {
    json!({"address": ADDR, "cwd": "/home/dev/src/website", "state": "live",
           "status": {"state": status, "app": name},
           "foreground": {"pid": PID, "name": name, "argv": [name]}})
}

fn exec_out(stdout: &str) -> Value {
    json!({"stdout": base64::engine::general_purpose::STANDARD.encode(stdout),
           "stderr": "", "code": 0, "timed_out": false, "truncated": false, "ms": 20})
}

fn probe(session: &str) -> String {
    format!(
        "name claude\nprocstart {START}\nsession {session}\nsessionstart {START}\nlog {LOG}\nend\n"
    )
}

/// The tail script's output for `lines` written from byte `at`.
fn tail(at: u64, lines: &[String]) -> String {
    let mut body = String::new();
    let mut pos = at;
    for l in lines {
        body.push_str(&format!("{pos} {l}\n"));
        pos += l.len() as u64 + 1;
    }
    format!("size {pos}\nfrom {at}\nnext {pos}\n{body}")
}

/// `terminal.get` (Claude Code, `status`) and the lookup naming `session`.
async fn serves_check(core: &mut Core, status: &str, session: &str) {
    serves_check_full(core, status, session, PID, START).await;
}

/// As [serves_check] (working, [SESSION]) for the process `pid` started at
/// `start`: a resumed session is a new process with the same session.
async fn serves_process(core: &mut Core, pid: i64, start: u64) {
    serves_check_full(core, "working", SESSION, pid, start).await;
}

async fn serves_check_full(core: &mut Core, status: &str, session: &str, pid: i64, start: u64) {
    let req = core.expect("terminal.get").await;
    assert_eq!(req["params"]["terminal"], ADDR);
    let mut t = terminal(status, "claude");
    t["foreground"]["pid"] = json!(pid);
    core.reply(&req, t).await;
    let req = core.expect("machine.exec").await;
    assert_eq!(req["params"]["argv"][4], pid.to_string(), "{req}");
    let out = probe(session).replace(&format!("{START}"), &start.to_string());
    core.reply(&req, exec_out(&out)).await;
}

/// A read of the log from `at`, answered with `lines`; the log's new end.
async fn serves_log(core: &mut Core, at: u64, lines: &[String]) -> u64 {
    let req = core.expect("machine.exec").await;
    assert_eq!(
        req["params"]["argv"][2],
        kudde_chat::tail::SCRIPT,
        "a log read"
    );
    assert_eq!(req["params"]["argv"][5], at.to_string(), "{req}");
    core.reply(&req, exec_out(&tail(at, lines))).await;
    at + lines.iter().map(|l| l.len() as u64 + 1).sum::<u64>()
}

async fn serves_screen(core: &mut Core, text: &str) {
    let req = core.expect("terminal.read").await;
    assert_eq!(req["params"]["terminal"], ADDR);
    core.reply(
        &req,
        json!({"text": text, "complete": true, "how": "screen"}),
    )
    .await;
}

/// The next request is `terminal.keys` with exactly these keys.
async fn takes_keys(core: &mut Core, keys: &[&str]) -> Value {
    let req = core.expect("terminal.keys").await;
    assert_eq!(req["params"]["terminal"], ADDR);
    assert_eq!(req["params"]["keys"], json!(keys), "{req}");
    req
}

async fn nothing_more(core: &mut Core) {
    let got = tokio::time::timeout(Duration::from_secs(10), core.request()).await;
    assert!(got.is_err(), "unexpected request: {:?}", got.unwrap());
}

/// A chat on a connected desk holding `lines` of `agent`'s log.
async fn open_chat(r: &mut Rig, agent: Agent, lines: &[String]) -> (Core, Arc<Chat>, u64) {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent_row()]).await;
    r.until_state(WS, connected).await;
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    let end = chat.seed_as(agent, LOG, SESSION, PID, None, &tail(0, lines));
    (core, chat, end)
}

fn agent_row() -> Value {
    super::agent(ADDR, "working", 1)
}

fn spawn_take_back(chat: &Arc<Chat>) -> tokio::task::JoinHandle<ChatTakeBack> {
    let chat = chat.clone();
    tokio::spawn(async move { chat.take_back_async().await })
}

fn refused(refusal: ChatTakeBackRefusal) -> ChatTakeBack {
    ChatTakeBack::Refused { refusal }
}

// ---- taken back

#[tokio::test(start_paused = true)]
async fn one_queued_message_comes_back_after_up_and_a_checked_empty_box() {
    let mut r = rig("tb-one");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let clear = takes_keys(&mut core, &["ctrl+u"]).await;
    core.reply(&clear, json!({"turn": 3})).await;
    serves_screen(&mut core, &empty()).await;
    assert_eq!(
        got.await.unwrap(),
        ChatTakeBack::Returned {
            messages: vec!["Run the tests".into()]
        }
    );
    nothing_more(&mut core).await;
    // The chat's own log now holds the queue empty: no bubble reads Queued.
    assert!(chat.held().unwrap().queued.is_empty());
    // Its own Up is no pull at the desk: the same text sent again keeps its bubble.
    assert!(chat.held().unwrap().pulled.is_empty());
}

#[tokio::test(start_paused = true)]
async fn three_queued_come_back_in_order() {
    let mut r = rig("tb-three");
    let queued = [
        op("enqueue", "first"),
        op("enqueue", "second"),
        op("enqueue", "third"),
    ];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["first", "second", "third"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    let pops = [
        op("popAll", "first"),
        op("popAll", "second"),
        op("popAll", "third"),
    ];
    serves_log(&mut core, end, &pops).await;
    serves_screen(&mut core, &screen(&[], &["❯ first", "  second", "  third"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let clear = takes_keys(
        &mut core,
        &["ctrl+u", "backspace", "ctrl+u", "backspace", "ctrl+u"],
    )
    .await;
    core.reply(&clear, json!({"turn": 3})).await;
    serves_screen(&mut core, &empty()).await;
    assert_eq!(
        got.await.unwrap(),
        ChatTakeBack::Returned {
            messages: vec!["first".into(), "second".into(), "third".into()]
        }
    );
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn the_agent_was_faster_and_the_recalled_prompt_is_cleared() {
    let mut r = rig("tb-faster");
    // The older prompt Up recalls is one the log holds (check 251).
    let queued = [prompt("Explain the build"), op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[removed("Run the tests")]).await;
    // Up found no queue and recalled an older prompt into the desk box: its
    // top border reads "History k/n" (as probed).
    serves_screen(&mut core, &recalled_screen(&["❯ Explain the build"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let clear = takes_keys(&mut core, &["ctrl+u"]).await;
    core.reply(&clear, json!({"turn": 3})).await;
    serves_screen(&mut core, &empty()).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::AlreadyTaken);
    nothing_more(&mut core).await;
}

// ---- not taken back

#[tokio::test(start_paused = true)]
async fn codex_is_not_offered_and_nothing_is_called() {
    let mut r = rig("tb-codex");
    let (mut core, chat, _) = open_chat(&mut r, Agent::Codex, &[]).await;
    let got = spawn_take_back(&chat);
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::NotClaude));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn another_session_in_front_presses_nothing() {
    let mut r = rig("tb-session");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, _) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", OTHER_SESSION).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::Changed));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn the_agent_taking_it_in_before_the_check_shows_the_note() {
    // Check 249: the bubble still read Queued, the fresh read finds the
    // agent's `remove`. Nothing is pressed, and the approved note shows, as
    // for the same record seen just after Up.
    let mut r = rig("tb-taken");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[removed("Run the tests")]).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::AlreadyTaken);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn nothing_queued_presses_nothing() {
    let mut r = rig("tb-none");
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &[]).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::NotQueued));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn another_queued_message_on_screen_presses_nothing() {
    // Check 249: the log holds "Run the tests"; the desk shows another
    // message queued under the same hint.
    let mut r = rig("tb-other-queued");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Check the docs"])).await;
    serves_log(&mut core, end, &[]).await;
    assert_eq!(
        got.await.unwrap(),
        refused(ChatTakeBackRefusal::NotOnScreen)
    );
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_box_holding_text_like_the_hint_presses_nothing() {
    let mut r = rig("tb-like-hint");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    let typed = format!("❯ {HINT} later");
    serves_screen(&mut core, &screen(&["Run the tests"], &[&typed])).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::Unclean);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_new_process_before_up_presses_nothing() {
    // Check 249: the session resumed under another process between the
    // check and Up. The keys go only to the process checked.
    let mut r = rig("tb-new-pid-up");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_process(&mut core, PID + 1, START + 7).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::Changed));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_restarted_process_with_the_same_pid_before_up_presses_nothing() {
    let mut r = rig("tb-new-start-up");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_process(&mut core, PID, START + 7).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::Changed));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_new_process_before_clearing_stops_without_clearing() {
    let mut r = rig("tb-new-pid-clear");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
    serves_process(&mut core, PID + 1, START + 7).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::Unclean);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn no_up_without_the_hint_on_screen() {
    let mut r = rig("tb-nohint");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &empty()).await;
    serves_log(&mut core, end, &[]).await;
    assert_eq!(
        got.await.unwrap(),
        refused(ChatTakeBackRefusal::NotOnScreen)
    );
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn other_text_in_the_desk_box_presses_nothing() {
    let mut r = rig("tb-typed");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    serves_screen(
        &mut core,
        &screen(&["Run the tests"], &["❯ typed at the desk"]),
    )
    .await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::Unclean);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn an_up_with_no_reply_stops_without_clearing() {
    let mut r = rig("tb-noreply");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let _unanswered = takes_keys(&mut core, &["up"]).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::Unclean);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_box_still_holding_text_after_clearing_is_unclean() {
    let mut r = rig("tb-unclean");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let clear = takes_keys(&mut core, &["ctrl+u"]).await;
    core.reply(&clear, json!({"turn": 3})).await;
    // Every look afterwards still shows text; no key goes again.
    let mut got = got;
    let outcome = loop {
        let req = tokio::select! {
            req = core.request() => req,
            o = &mut got => break o.unwrap(),
        };
        assert_eq!(req["method"], "terminal.read", "only screen reads: {req}");
        let text = screen(&[], &["❯ typed at the desk"]);
        core.reply(
            &req,
            json!({"text": text, "complete": true, "how": "screen"}),
        )
        .await;
    };
    assert_eq!(outcome, ChatTakeBack::Unclean);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn not_connected_refuses_before_any_call() {
    let r = rig("tb-offline");
    r.add_trusted(WS, WS_KEY);
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    chat.seed_as(
        Agent::Claude,
        LOG,
        SESSION,
        PID,
        None,
        &tail(0, &[op("enqueue", "Run the tests")]),
    );
    let got = chat.take_back_async().await;
    assert!(
        matches!(
            got,
            ChatTakeBack::Refused {
                refusal: ChatTakeBackRefusal::Failed { .. }
            }
        ),
        "{got:?}"
    );
}

// ---- check 251

#[tokio::test(start_paused = true)]
async fn the_agent_taking_it_in_before_the_screen_read_shows_the_note() {
    // The fresh read still saw it queued; the agent took it before the
    // screen read, so neither queue nor hint shows. The log, read once
    // more, says so: the existing note, nothing pressed.
    let mut r = rig("tb-taken-late");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &empty()).await;
    serves_log(&mut core, end, &[removed("Run the tests")]).await;
    assert_eq!(got.await.unwrap(), ChatTakeBack::AlreadyTaken);
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_session_resumed_under_another_process_since_the_send_refuses() {
    // The phone's send went to PID; the same session now runs under another
    // process. The baseline is the send's target, not the process at the tap.
    let mut r = rig("tb-resumed");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, _) = open_chat(&mut r, Agent::Claude, &queued).await;
    chat.sent_to_for_test(PID, Some(START), SESSION);
    let got = spawn_take_back(&chat);
    serves_process(&mut core, PID + 1, START + 7).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::Changed));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn the_process_the_send_went_to_may_take_it_back() {
    let mut r = rig("tb-sent-to");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    chat.sent_to_for_test(PID, Some(START), SESSION);
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
    serves_check(&mut core, "working", SESSION).await;
    let clear = takes_keys(&mut core, &["ctrl+u"]).await;
    core.reply(&clear, json!({"turn": 3})).await;
    serves_screen(&mut core, &empty()).await;
    assert_eq!(
        got.await.unwrap(),
        ChatTakeBack::Returned {
            messages: vec!["Run the tests".into()]
        }
    );
}
