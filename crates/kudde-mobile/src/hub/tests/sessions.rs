//! Session-switch task 2.2: the session list through the hub and the switch
//! through the chat's guarded send (design D1, D2, D3; spec "An agent's
//! session can be switched from the chat"), against the fake core.

use super::*;
use crate::hub::chat::{Chat, ChatRefusal, ChatSent, ChatSession, ChatSessions};
use base64::Engine;
use kudde_chat::Agent;
use kudde_chat::sessions;

const ADDR: &str = "t1";
const SESSION: &str = "aaaaaaaa-1111-4111-8111-111111111111";
const OTHER: &str = "bbbbbbbb-3333-4333-8333-333333333333";
const LOG: &str =
    "/home/dev/.claude/projects/-home-dev-src-website/aaaaaaaa-1111-4111-8111-111111111111.jsonl";
const OTHER_LOG: &str =
    "/home/dev/.claude/projects/-home-dev-src-website/bbbbbbbb-3333-4333-8333-333333333333.jsonl";
const CODEX_LOG: &str = "/home/dev/.codex/sessions/2026/12/03/rollout-2026-12-03T10-00-00-aaaaaaaa-1111-4111-8111-111111111111.jsonl";
const PID: i64 = 4242;
const START: u64 = 9001;

fn terminal(status: &str, agent: &str) -> Value {
    json!({"address": ADDR, "cwd": "/home/dev/src/website", "state": "live",
           "status": {"state": status, "app": agent},
           "foreground": {"pid": PID, "name": agent, "argv": [agent]}})
}

fn exec_out(stdout: &str) -> Value {
    json!({"stdout": base64::engine::general_purpose::STANDARD.encode(stdout),
           "stderr": "", "code": 0, "timed_out": false, "truncated": false, "ms": 20})
}

fn probe(session: &str, log: &str) -> String {
    format!(
        "name claude\nprocstart {START}\npidfile {{\"sessionId\":\"{session}\",\"procStart\":\"{START}\"}}\nlog {log}\n"
    )
}

fn codex_probe() -> String {
    format!("name codex\nprocstart {START}\nfd 100 {CODEX_LOG}\n")
}

fn user_line(text: &str) -> String {
    json!({"type": "user", "isSidechain": false,
           "message": {"role": "user", "content": text}})
    .to_string()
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

/// A Claude Code chat on a connected desk, showing session [SESSION].
async fn claude_chat(r: &mut Rig) -> (Core, Arc<Chat>) {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "idle", 1)]).await;
    r.until_state(WS, connected).await;
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    chat.seed(
        LOG,
        SESSION,
        PID,
        &tail(0, &[user_line("Fix the upload retry")]),
    );
    (core, chat)
}

fn spawn_list(chat: &Arc<Chat>) -> tokio::task::JoinHandle<ChatSessions> {
    let chat = chat.clone();
    tokio::spawn(async move { chat.sessions_async().await })
}

fn spawn_switch(chat: &Arc<Chat>, id: &str, opening: u64) -> tokio::task::JoinHandle<ChatSent> {
    let chat = chat.clone();
    let id = id.to_owned();
    tokio::spawn(async move { chat.switch_async(&id, opening).await })
}

impl Core {
    /// The send's check: `terminal.get` with `status`, then the lookup.
    async fn serves_lookup(&mut self, status: &str, out: &str) {
        let req = self.expect("terminal.get").await;
        assert_eq!(req["params"]["terminal"], ADDR);
        let app = if out.starts_with("name codex") {
            "codex"
        } else {
            "claude"
        };
        self.reply(&req, terminal(status, app)).await;
        let req = self.expect("machine.exec").await;
        assert_eq!(req["params"]["argv"][2], kudde_chat::locate::SCRIPT);
        self.reply(&req, exec_out(out)).await;
    }

    /// The listing call, answered with `result`; the request.
    async fn serves_listing(&mut self, result: Value) -> Value {
        let req = self.expect("machine.exec").await;
        self.reply(&req, result).await;
        req
    }

    async fn silent(&mut self) {
        let got = tokio::time::timeout(Duration::from_secs(10), self.request()).await;
        assert!(got.is_err(), "unexpected request: {:?}", got.unwrap());
    }
}

// ---- the list

#[tokio::test(start_paused = true)]
async fn the_list_runs_the_script_on_the_log_shown() {
    let mut r = rig("sessions-list");
    let (mut core, chat) = claude_chat(&mut r).await;
    let got = spawn_list(&chat);
    let out = format!(
        "session {OTHER} 1800000000\ntitle upload retry\nfirst Fix the upload retry\nsession cccccccc-4444-4444-8444-444444444444 1799990000\nend\n"
    );
    let req = core.serves_listing(exec_out(&out)).await;
    assert_eq!(
        req["params"]["argv"],
        json!(["sh", "-c", sessions::SCRIPT, "sh", "claude", LOG, SESSION])
    );
    assert_eq!(
        got.await.unwrap(),
        ChatSessions::Listed {
            opening: 1,
            sessions: vec![
                ChatSession {
                    id: OTHER.into(),
                    title: "upload retry".into(),
                    first: "Fix the upload retry".into(),
                    modified: 1_800_000_000,
                },
                ChatSession {
                    id: "cccccccc-4444-4444-8444-444444444444".into(),
                    title: String::new(),
                    first: String::new(),
                    modified: 1_799_990_000,
                },
            ]
        }
    );
    core.silent().await;
}

#[tokio::test(start_paused = true)]
async fn the_current_session_is_never_listed() {
    let mut r = rig("sessions-current");
    let (mut core, chat) = claude_chat(&mut r).await;
    let got = spawn_list(&chat);
    let out = format!("session {SESSION} 1800000100\nsession {OTHER} 1800000000\nend\n");
    core.serves_listing(exec_out(&out)).await;
    let ChatSessions::Listed { sessions, .. } = got.await.unwrap() else {
        panic!()
    };
    assert_eq!(
        sessions.iter().map(|s| s.id.as_str()).collect::<Vec<_>>(),
        [OTHER]
    );
}

#[tokio::test(start_paused = true)]
async fn an_empty_folder_lists_nothing() {
    let mut r = rig("sessions-none");
    let (mut core, chat) = claude_chat(&mut r).await;
    let got = spawn_list(&chat);
    core.serves_listing(exec_out("end\n")).await;
    assert_eq!(
        got.await.unwrap(),
        ChatSessions::Listed {
            sessions: vec![],
            opening: 1
        }
    );
}

#[tokio::test(start_paused = true)]
async fn a_list_that_cannot_be_read_says_why() {
    let cases = [
        (
            json!({"stdout": "", "stderr": "", "code": 0, "timed_out": false, "truncated": true, "ms": 20}),
            "the output was cut",
        ),
        (
            json!({"stdout": "", "stderr": "", "code": 0, "timed_out": true, "truncated": false, "ms": 20}),
            "it took too long",
        ),
        (exec_out("missing\n"), "the log is gone"),
        (exec_out("session x\n"), "unexpected output"),
    ];
    for (i, (result, reason)) in cases.into_iter().enumerate() {
        let mut r = rig(&format!("sessions-fail-{i}"));
        let (mut core, chat) = claude_chat(&mut r).await;
        let got = spawn_list(&chat);
        core.serves_listing(result).await;
        assert_eq!(
            got.await.unwrap(),
            ChatSessions::Failed {
                reason: reason.into()
            }
        );
    }
}

#[tokio::test(start_paused = true)]
async fn a_codex_chat_lists_codex_rollouts() {
    let mut r = rig("sessions-codex");
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "idle", 1)]).await;
    r.until_state(WS, connected).await;
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    chat.seed_as(Agent::Codex, CODEX_LOG, SESSION, PID, None, &tail(0, &[]));
    let got = spawn_list(&chat);
    let req = core.serves_listing(exec_out("end\n")).await;
    assert_eq!(
        req["params"]["argv"],
        json!([
            "sh",
            "-c",
            sessions::SCRIPT,
            "sh",
            "codex",
            CODEX_LOG,
            SESSION
        ])
    );
    assert_eq!(
        got.await.unwrap(),
        ChatSessions::Listed {
            sessions: vec![],
            opening: 1
        }
    );
}

// ---- the switch

#[tokio::test(start_paused = true)]
async fn picking_a_session_types_resume_with_its_id_guarded_by_idle() {
    let mut r = rig("switch-idle");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("idle", &probe(SESSION, LOG)).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["terminal"], ADDR);
    assert_eq!(send["params"]["text"], format!("/resume {OTHER}"));
    assert_eq!(send["params"]["if"], "idle");
    core.reply(&send, json!({"turn": 2})).await;
    assert_eq!(got.await.unwrap(), ChatSent::Typed);
    core.silent().await;
}

#[tokio::test(start_paused = true)]
async fn a_codex_agent_is_switched_the_same_way() {
    let mut r = rig("switch-codex");
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "idle", 1)]).await;
    r.until_state(WS, connected).await;
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    chat.seed_as(Agent::Codex, CODEX_LOG, SESSION, PID, None, &tail(0, &[]));
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("idle", &codex_probe()).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["text"], format!("/resume {OTHER}"));
    assert_eq!(send["params"]["if"], "idle");
    core.reply(&send, json!({"turn": 2})).await;
    assert_eq!(got.await.unwrap(), ChatSent::Typed);
}

#[tokio::test(start_paused = true)]
async fn a_turn_started_since_the_list_is_refused_by_the_guard() {
    // The agent works now: the send still asks for idle, so the core refuses
    // it as any guarded send, and nothing is typed.
    let mut r = rig("switch-working");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("working", &probe(SESSION, LOG)).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["if"], "idle");
    core.refuse(&send, "precondition", "the terminal is working, not idle")
        .await;
    assert_eq!(
        got.await.unwrap(),
        ChatSent::Refused {
            refusal: ChatRefusal::Failed {
                reason: "the terminal is working, not idle".into()
            }
        }
    );
    core.silent().await;
}

#[tokio::test(start_paused = true)]
async fn a_done_agent_is_sent_to_without_a_guard() {
    // herdr-core has no guard for done, as for any send.
    let mut r = rig("switch-done");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("done", &probe(SESSION, LOG)).await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal("done", "claude")).await;
    let send = core.expect("terminal.send").await;
    assert!(send["params"].get("if").is_none(), "{send}");
    core.reply(&send, json!({"turn": 2})).await;
    assert_eq!(got.await.unwrap(), ChatSent::Typed);
}

#[tokio::test(start_paused = true)]
async fn another_session_in_front_types_nothing() {
    let mut r = rig("switch-changed");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("idle", &probe(OTHER, OTHER_LOG)).await;
    assert_eq!(got.await.unwrap(), not_a_session());
    core.silent().await;
}

#[tokio::test(start_paused = true)]
async fn a_blocked_agent_types_nothing() {
    let mut r = rig("switch-blocked");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("blocked", &probe(SESSION, LOG)).await;
    assert_eq!(
        got.await.unwrap(),
        ChatSent::Refused {
            refusal: ChatRefusal::Waiting
        }
    );
    core.silent().await;
}

#[tokio::test(start_paused = true)]
async fn what_is_not_a_session_id_is_never_typed() {
    let mut r = rig("switch-hostile");
    let (mut core, chat) = claude_chat(&mut r).await;
    // A real sheet's token, with the hostile ids planted in its offer as a
    // parser fault would: only the hub's own id check stands in the way.
    let opening = offer_other(&mut core, &chat).await;
    let hostile = ["", "x; rm -rf .", "bbbbbbbb-3333-4333-8333-33333333333\n"];
    chat.also_offer_for_test(&hostile);
    for id in hostile {
        let got = spawn_switch(&chat, id, opening);
        core.silent().await;
        assert_eq!(got.await.unwrap(), not_a_session(), "{id:?}");
    }
    // The offer is still whole: the real row can be picked.
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("idle", &probe(SESSION, LOG)).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["text"], format!("/resume {OTHER}"));
    core.reply(&send, json!({"turn": 2})).await;
    assert_eq!(got.await.unwrap(), ChatSent::Typed);
}

#[tokio::test(start_paused = true)]
async fn after_the_switch_the_chat_shows_the_resumed_conversation() {
    let mut r = rig("switch-follow");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("idle", &probe(SESSION, LOG)).await;
    let send = core.expect("terminal.send").await;
    core.reply(&send, json!({"turn": 2})).await;
    assert_eq!(got.await.unwrap(), ChatSent::Typed);
    // The next poll looks the session up again (a command was sent) and
    // reads the resumed session's log.
    let poll = {
        let chat = chat.clone();
        tokio::spawn(async move { chat.poll_for_test().await })
    };
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal("idle", "claude")).await;
    let req = core.expect("machine.exec").await;
    assert_eq!(req["params"]["argv"][2], kudde_chat::locate::SCRIPT);
    core.reply(&req, exec_out(&probe(OTHER, OTHER_LOG))).await;
    let req = core.expect("machine.exec").await;
    assert_eq!(req["params"]["argv"][2], kudde_chat::tail::SCRIPT);
    assert_eq!(req["params"]["argv"][4], OTHER_LOG);
    core.reply(
        &req,
        exec_out(&tail(0, &[user_line("Draft the pricing page")])),
    )
    .await;
    let p = poll.await.unwrap();
    assert_eq!(
        p.rows.iter().map(|r| r.text.as_str()).collect::<Vec<_>>(),
        ["Draft the pricing page"]
    );
}

fn not_a_session() -> ChatSent {
    ChatSent::Refused {
        refusal: ChatRefusal::Failed {
            reason: "Not a session".into(),
        },
    }
}

async fn offer_other(core: &mut Core, chat: &Arc<Chat>) -> u64 {
    let list = spawn_list(chat);
    core.serves_listing(exec_out(&format!("session {OTHER} 1800000000\nend\n")))
        .await;
    let ChatSessions::Listed { opening, .. } = list.await.unwrap() else {
        panic!("listing failed")
    };
    opening
}

#[tokio::test(start_paused = true)]
async fn an_id_outside_the_offered_list_is_refused() {
    let mut r = rig("switch-unoffered");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, "cccccccc-4444-4444-8444-444444444444", opening);
    core.silent().await;
    assert_eq!(got.await.unwrap(), not_a_session());
}

#[tokio::test(start_paused = true)]
async fn a_pick_for_the_previous_shown_session_is_refused() {
    let mut r = rig("switch-stale-sheet");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    chat.seed(
        OTHER_LOG,
        OTHER,
        PID,
        &tail(0, &[user_line("A different session")]),
    );
    let got = spawn_switch(&chat, OTHER, opening);
    core.silent().await;
    assert_eq!(got.await.unwrap(), not_a_session());
}

#[tokio::test(start_paused = true)]
async fn a_done_agent_that_started_working_before_send_is_refused() {
    let mut r = rig("switch-done-recheck");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    core.serves_lookup("done", &probe(SESSION, LOG)).await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal("working", "claude")).await;
    core.silent().await;
    assert_eq!(
        got.await.unwrap(),
        ChatSent::Refused {
            refusal: ChatRefusal::Waiting
        }
    );
}

#[tokio::test(start_paused = true)]
async fn a_message_queued_since_opening_refuses_the_pick() {
    let mut r = rig("switch-queued");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    chat.seed(
        LOG,
        SESSION,
        PID,
        &tail(
            0,
            &[
                user_line("Fix the upload retry"),
                json!({
                    "type":"queue-operation", "operation":"enqueue", "content":"Run the tests"
                })
                .to_string(),
            ],
        ),
    );
    let got = spawn_switch(&chat, OTHER, opening);
    core.silent().await;
    assert_eq!(
        got.await.unwrap(),
        ChatSent::Refused {
            refusal: ChatRefusal::Waiting
        }
    );
}

#[tokio::test(start_paused = true)]
async fn leaving_during_the_switch_check_types_nothing() {
    let mut r = rig("switch-leave");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let got = spawn_switch(&chat, OTHER, opening);
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal("idle", "claude")).await;
    let req = core.expect("machine.exec").await;
    chat.leave();
    core.reply(&req, exec_out(&probe(SESSION, LOG))).await;
    core.silent().await;
    assert_eq!(got.await.unwrap(), not_a_session());
}

#[tokio::test(start_paused = true)]
async fn leaving_during_a_list_discards_the_late_result() {
    let mut r = rig("list-leave");
    let (mut core, chat) = claude_chat(&mut r).await;
    let got = spawn_list(&chat);
    let req = core.expect("machine.exec").await;
    chat.leave();
    core.reply(
        &req,
        exec_out(&format!("session {OTHER} 1800000000\nend\n")),
    )
    .await;
    assert!(matches!(got.await.unwrap(), ChatSessions::Failed { .. }));
}

#[tokio::test(start_paused = true)]
async fn a_failed_listing_call_uses_the_approved_reason() {
    let mut r = rig("listing-call-failed");
    let (mut core, chat) = claude_chat(&mut r).await;
    let got = spawn_list(&chat);
    let req = core.expect("machine.exec").await;
    core.refuse(&req, "unavailable", "Transport closed").await;
    assert_eq!(
        got.await.unwrap(),
        ChatSessions::Failed {
            reason: "the desk did not answer".into()
        }
    );
}

#[tokio::test(start_paused = true)]
async fn listing_stderr_and_nonzero_exit_are_failures() {
    let mut r = rig("listing-exec-failed");
    let (mut core, chat) = claude_chat(&mut r).await;
    for (field, value) in [("code", json!(1)), ("stderr", json!("read error"))] {
        let got = spawn_list(&chat);
        let mut result = exec_out("end\n");
        result[field] = value;
        core.serves_listing(result).await;
        assert_eq!(
            got.await.unwrap(),
            ChatSessions::Failed {
                reason: "unexpected output".into()
            }
        );
    }
}

#[tokio::test(start_paused = true)]
async fn a_disconnected_poll_identifies_a_held_log_as_offline() {
    let mut r = rig("sessions-offline");
    let (_core, chat) = claude_chat(&mut r).await;
    r.hub.suspend();
    let poll = chat.poll_for_test().await;
    assert_eq!(poll.found, crate::hub::chat::ChatFound::Found);
    assert!(!poll.connected);
}

#[tokio::test(start_paused = true)]
async fn a_pick_after_a_reconnect_is_refused() {
    // The sheet was listed on the connection before: its rows are not
    // trusted on the new one.
    let mut r = rig("switch-reconnect");
    let (mut core, chat) = claude_chat(&mut r).await;
    let opening = offer_other(&mut core, &chat).await;
    let before = r.hub.live_conn(WS).unwrap().serial;
    core.exit(0, "");
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "idle", 1)]).await;
    while r.hub.live_conn(WS).is_none_or(|c| c.serial == before) {
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    let got = spawn_switch(&chat, OTHER, opening);
    core.silent().await;
    assert_eq!(got.await.unwrap(), not_a_session());
}
