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
        "name claude\nprocstart {START}\npidfile {{\"sessionId\":\"{session}\",\"procStart\":\"{START}\"}}\nlog {LOG}\n"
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
    let req = core.expect("terminal.get").await;
    assert_eq!(req["params"]["terminal"], ADDR);
    core.reply(&req, terminal(status, "claude")).await;
    let req = core.expect("machine.exec").await;
    assert_eq!(req["params"]["argv"][4], PID.to_string(), "{req}");
    core.reply(&req, exec_out(&probe(session))).await;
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
    let end = chat.seed_as(agent, LOG, SESSION, PID, &tail(0, lines));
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
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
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
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    let pops = [
        op("popAll", "first"),
        op("popAll", "second"),
        op("popAll", "third"),
    ];
    serves_log(&mut core, end, &pops).await;
    serves_screen(&mut core, &screen(&[], &["❯ first", "  second", "  third"])).await;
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
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    let end = serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &hint(&["Run the tests"])).await;
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[removed("Run the tests")]).await;
    // Up found no queue and recalled an older prompt into the desk box.
    serves_screen(&mut core, &screen(&[], &["❯ Explain the build"])).await;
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
async fn a_message_the_log_shows_taken_in_is_not_queued() {
    let mut r = rig("tb-taken");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[removed("Run the tests")]).await;
    assert_eq!(got.await.unwrap(), refused(ChatTakeBackRefusal::NotQueued));
    nothing_more(&mut core).await;
}

#[tokio::test(start_paused = true)]
async fn no_up_without_the_hint_on_screen() {
    let mut r = rig("tb-nohint");
    let queued = [op("enqueue", "Run the tests")];
    let (mut core, chat, end) = open_chat(&mut r, Agent::Claude, &queued).await;
    let got = spawn_take_back(&chat);
    serves_check(&mut core, "working", SESSION).await;
    serves_log(&mut core, end, &[]).await;
    serves_screen(&mut core, &empty()).await;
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
    let up = takes_keys(&mut core, &["up"]).await;
    core.reply(&up, json!({"turn": 3})).await;
    serves_log(&mut core, end, &[op("popAll", "Run the tests")]).await;
    serves_screen(&mut core, &screen(&[], &["❯ Run the tests"])).await;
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
