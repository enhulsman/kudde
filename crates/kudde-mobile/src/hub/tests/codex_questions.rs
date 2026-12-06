//! Codex-questions tasks 2.2 and 3.1: Codex's question card and its answer
//! against the fake core (design D1 to D5). The record is the rollout's
//! open `request_user_input` call; nothing is pressed before
//! `terminal.get`, a fresh lookup, the rollout and the screen agree; one
//! `terminal.keys` call per question; the next question on the screen, or
//! the call's output in the rollout, says the answer arrived.

use super::*;
use crate::hub::chat::{Chat, ChatAnswer, ChatChoice};
use base64::Engine;
use kudde_chat::Agent;

const ADDR: &str = "t1";
const THREAD: &str = "01a23904-32ff-7280-b16b-9840d1143bc6";
const ROLLOUT: &str = "/srv/agents/.codex/sessions/2026/12/03/rollout-2026-12-03T00-08-06-01a23904-32ff-7280-b16b-9840d1143bc6.jsonl";
const PID: i64 = 5151;
const START: u64 = 7007;

const COLOUR: &str = r#"{"questions":[{"header":"Colour","id":"colour","question":"Which colour?","options":[{"label":"Red","description":""},{"label":"Blue","description":""}]}]}"#;
const TWO: &str = r#"{"questions":[{"header":"Colour","id":"colour","question":"Which colour?","options":[{"label":"Red","description":""},{"label":"Blue","description":""}]},{"header":"Size","id":"size","question":"Which size?","options":[{"label":"Small","description":""},{"label":"Large","description":""}]}]}"#;

const ONE: &str = "\
• I will ask you one thing.

  Question 1/1 (1 unanswered)
  Which colour?
  › 1. Red
    2. Blue
    3. None of the above  Optionally, add details in notes (tab)
  tab to add notes | enter to submit answer | esc to interrupt
";
const FIRST_OF_TWO: &str = "\
  Question 1/2 (2 unanswered)
  Which colour?
  › 1. Red
    2. Blue
    3. None of the above  Optionally, add details in notes (tab)
  tab to add notes | enter to submit answer | ←/→ to navigate questions | esc to interrupt
";
const SECOND_OF_TWO: &str = "\
  Question 2/2 (1 unanswered)
  Which size?
  › 1. Small
    2. Large
    3. None of the above  Optionally, add details in notes (tab)
  tab to add notes | enter to submit all | ←/→ to navigate questions | esc to interrupt
";
const NOTES: &str = "\
  Question 1/1 (1 unanswered)
  Which colour?
    1. Red
    2. Blue
    3. None of the above
  › Add notes
  tab or esc to clear notes | enter to submit answer
";
const CONFIRM: &str = "\
  Question 2/2 (1 unanswered)
  Submit with unanswered questions?
  1 unanswered question
  › 1. Proceed  Submit with 1 unanswered question
    2. Go back  Return to the first unanswered question
  Press enter to confirm or esc to go back
";
const ANSWERED: &str = "• Which colour?\n  answer: Blue\n\n› \n";

fn call_line(id: &str, args: &str) -> String {
    json!({"type": "response_item",
           "payload": {"type": "function_call", "name": "request_user_input", "arguments": args, "call_id": id}})
    .to_string()
}

fn output_line(id: &str, out: &str) -> String {
    json!({"type": "response_item",
           "payload": {"type": "function_call_output", "call_id": id, "output": out}})
    .to_string()
}

fn terminal(status: &str, kind: Option<&str>) -> Value {
    let mut t = json!({"address": ADDR, "cwd": "/srv/src/website", "state": "live",
           "status": {"state": status, "app": "codex"},
           "foreground": {"pid": PID, "name": "codex", "argv": ["codex"]}});
    if let Some(k) = kind {
        t["status"]["kind"] = json!(k);
    }
    t
}

fn exec_out(stdout: &str) -> Value {
    json!({"stdout": base64::engine::general_purpose::STANDARD.encode(stdout),
           "stderr": "", "code": 0, "timed_out": false, "truncated": false, "ms": 20})
}

fn tail(at: u64, lines: &[String]) -> String {
    let mut pos = at;
    let mut body = String::new();
    for l in lines {
        body.push_str(&format!("{pos} {l}\n"));
        pos += l.len() as u64 + 1;
    }
    format!("size {pos}\nfrom {at}\nnext {pos}\n{body}")
}

impl Core {
    /// `terminal.get` with the status given, then the lookup's probe.
    async fn serves_codex_check(&mut self, status: &str, kind: Option<&str>) {
        self.serves_codex_check_as(status, kind, PID, START).await;
    }

    /// As [Core::serves_codex_check], with the process in front as `pid`
    /// started at `start`.
    async fn serves_codex_check_as(
        &mut self,
        status: &str,
        kind: Option<&str>,
        pid: i64,
        start: u64,
    ) {
        let req = self.expect("terminal.get").await;
        assert_eq!(req["params"]["terminal"], ADDR);
        let mut t = terminal(status, kind);
        t["foreground"]["pid"] = json!(pid);
        self.reply(&req, t).await;
        let req = self.expect("machine.exec").await;
        assert_eq!(req["params"]["argv"][4], pid.to_string(), "{req}");
        self.reply(
            &req,
            exec_out(&format!(
                "name codex\nprocstart {start}\nrollout 100 {ROLLOUT}\nend\n"
            )),
        )
        .await;
    }

    async fn serves_codex_screen(&mut self, text: &str) {
        let req = self.expect("terminal.read").await;
        assert_eq!(req["params"]["terminal"], ADDR);
        self.reply(
            &req,
            json!({"text": text, "complete": true, "how": "screen"}),
        )
        .await;
    }

    async fn serves_rollout(&mut self, at: u64, lines: &[String]) {
        self.serves_rollout_out(&tail(at, lines)).await;
    }

    /// A rollout read answered with the tail script's output `out`.
    async fn serves_rollout_out(&mut self, out: &str) {
        let req = self.expect("machine.exec").await;
        assert_eq!(
            req["params"]["argv"][2],
            kudde_chat::tail::SCRIPT,
            "a rollout read"
        );
        self.reply(&req, exec_out(out)).await;
    }

    async fn takes_codex_keys(&mut self, keys: &[&str]) -> Value {
        let req = self.expect("terminal.keys").await;
        assert_eq!(req["params"]["terminal"], ADDR);
        assert_eq!(req["params"]["keys"], json!(keys), "{req}");
        req
    }

    async fn codex_quiet(&mut self) {
        let got = tokio::time::timeout(Duration::from_secs(10), self.request()).await;
        assert!(got.is_err(), "unexpected request: {:?}", got.unwrap());
    }
}

/// A Codex chat on a connected desk whose rollout holds `lines`.
async fn codex_chat(r: &mut Rig, lines: &[String]) -> (Core, Arc<Chat>, u64) {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "blocked", 1)])
        .await;
    r.until_state(WS, connected).await;
    let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
    let end = chat.seed_as(
        Agent::Codex,
        ROLLOUT,
        THREAD,
        PID,
        Some(START),
        &tail(0, lines),
    );
    (core, chat, end)
}

async fn poll(
    core: &mut Core,
    chat: &Arc<Chat>,
    t: Value,
    end: u64,
    screen: Option<&str>,
) -> crate::hub::chat::ChatPoll {
    let c = chat.clone();
    let got = tokio::spawn(async move { c.poll_for_test().await });
    let req = core.expect("terminal.get").await;
    core.reply(&req, t).await;
    core.serves_rollout(end, &[]).await;
    if let Some(s) = screen {
        core.serves_codex_screen(s).await;
    }
    got.await.unwrap()
}

fn answer(
    chat: &Arc<Chat>,
    id: &str,
    step: u32,
    choice: ChatChoice,
) -> tokio::task::JoinHandle<ChatAnswer> {
    let chat = chat.clone();
    let id = id.to_owned();
    tokio::spawn(async move { chat.answer_async(id, step, choice).await })
}

// ---- the card (D1, D2, D5)

#[tokio::test(start_paused = true)]
async fn the_open_call_a_question_block_and_the_screen_give_the_card() {
    let mut r = rig("cq-card");
    let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", COLOUR)]).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("question")),
        end,
        Some(ONE),
    )
    .await;
    let q = p.question.expect("a card");
    assert_eq!(q.id, "call_1");
    assert!(q.readable);
    assert!(q.codex, "a Codex card: no Skip, None of the above");
    assert_eq!(q.step, 0);
    assert_eq!(q.questions.len(), 1);
    assert_eq!(q.questions[0].text, "Which colour?");
    let labels: Vec<&str> = q.questions[0]
        .options
        .iter()
        .map(|o| o.label.as_str())
        .collect();
    assert_eq!(labels, ["Red", "Blue"]);
}

#[tokio::test(start_paused = true)]
async fn the_second_question_of_a_call() {
    let mut r = rig("cq-second");
    let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", TWO)]).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("question")),
        end,
        Some(SECOND_OF_TWO),
    )
    .await;
    let q = p.question.expect("a card");
    assert!(q.readable);
    assert_eq!(q.step, 1);
}

#[tokio::test(start_paused = true)]
async fn a_screen_that_does_not_show_the_call_opens_the_terminal() {
    for (name, screen) in [
        ("confirmation", CONFIRM),
        (
            "another question",
            &*ONE.replace("Which colour?", "Which shape?"),
        ),
    ] {
        let mut r = rig("cq-refused");
        let args = if name == "confirmation" { TWO } else { COLOUR };
        let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", args)]).await;
        let p = poll(
            &mut core,
            &chat,
            terminal("blocked", Some("question")),
            end,
            Some(screen),
        )
        .await;
        let q = p.question.expect("the Open the terminal card");
        assert!(!q.readable, "{name}");
        assert!(q.questions.is_empty(), "{name}");
        assert!(q.codex, "{name}");
    }
}

#[tokio::test(start_paused = true)]
async fn an_unreadable_call_opens_the_terminal_with_its_texts() {
    let mut r = rig("cq-unreadable");
    let args = r#"{"questions":[{"question":"Which colour?","options":[{"label":"Red"}]}]}"#;
    let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", args)]).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("question")),
        end,
        None,
    )
    .await;
    let q = p.question.expect("a card");
    assert!(!q.readable);
    assert_eq!(q.texts, ["Which colour?"]);
}

#[tokio::test(start_paused = true)]
async fn no_card_without_an_open_call_or_a_question_block() {
    let answered = [call_line("call_1", COLOUR), output_line("call_1", "{}")];
    let mut r = rig("cq-none");
    let (mut core, chat, end) = codex_chat(&mut r, &answered).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("question")),
        end,
        None,
    )
    .await;
    assert!(p.question.is_none(), "answered");
    let mut r = rig("cq-perm");
    let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", COLOUR)]).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("permission")),
        end,
        None,
    )
    .await;
    assert!(p.question.is_none(), "another kind");
    let mut r = rig("cq-working");
    let (mut core, chat, end) = codex_chat(&mut r, &[call_line("call_1", COLOUR)]).await;
    let p = poll(&mut core, &chat, terminal("working", None), end, None).await;
    assert!(p.question.is_none(), "working");
}

// ---- the answer (D3, D4)

/// A chat whose card holds `args`'s call (a poll showed it on `screen`).
async fn held(r: &mut Rig, args: &str, screen: &str) -> (Core, Arc<Chat>, u64) {
    let (mut core, chat, end) = codex_chat(r, &[call_line("call_1", args)]).await;
    let p = poll(
        &mut core,
        &chat,
        terminal("blocked", Some("question")),
        end,
        Some(screen),
    )
    .await;
    assert!(p.question.is_some_and(|q| q.readable));
    (core, chat, end)
}

#[tokio::test(start_paused = true)]
async fn the_last_question_moves_from_the_pointer_and_the_output_confirms() {
    let mut r = rig("cq-last");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["down", "enter"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    core.serves_rollout(
        end,
        &[output_line(
            "call_1",
            r#"{"answers":{"colour":{"answers":["Blue"]}}}"#,
        )],
    )
    .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn a_question_before_the_last_is_its_digit_and_the_next_question_confirms() {
    let mut r = rig("cq-digit");
    let (mut core, chat, end) = held(&mut r, TWO, FIRST_OF_TWO).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(FIRST_OF_TWO).await;
    let keys = core.takes_codex_keys(&["2"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    core.serves_codex_screen(SECOND_OF_TWO).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn none_of_the_above_with_a_note() {
    let mut r = rig("cq-note");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(
        &chat,
        "call_1",
        0,
        ChatChoice::Other {
            text: "medium please".into(),
        },
    );
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["down", "down", "tab"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    // The note only once the screen shows its field open.
    core.serves_codex_screen(NOTES).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["terminal"], ADDR);
    assert_eq!(send["params"]["text"], "medium please");
    assert_eq!(send["params"]["force"], true);
    core.reply(&send, json!({"turn": 3, "status": "working"}))
        .await;
    core.serves_rollout(
        end,
        &[output_line(
            "call_1",
            r#"{"answers":{"colour":{"answers":["None of the above","user_note: medium please"]}}}"#,
        )],
    )
    .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn none_of_the_above_without_a_note_is_enter_on_its_row() {
    let mut r = rig("cq-none-row");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(
        &chat,
        "call_1",
        0,
        ChatChoice::Other {
            text: String::new(),
        },
    );
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["down", "down", "enter"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    core.serves_rollout(end, &[output_line("call_1", "{}")])
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
}

#[tokio::test(start_paused = true)]
async fn no_keys_once_the_status_is_no_longer_blocked() {
    let mut r = rig("cq-desk");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 0 });
    core.serves_codex_check("working", None).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::AlreadyAnswered);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn no_keys_once_the_rollout_holds_the_output() {
    let mut r = rig("cq-output");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 0 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[output_line("call_1", "{}")])
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::AlreadyAnswered);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn no_keys_for_another_kind_another_question_or_a_note_with_a_line_break() {
    let mut r = rig("cq-kind");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 0 });
    core.serves_codex_check("blocked", Some("permission")).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;

    let mut r = rig("cq-screen");
    let (mut core, chat, end) = held(&mut r, TWO, FIRST_OF_TWO).await;
    // The card's step is question 1; the screen moved on at the desk.
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 0 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(SECOND_OF_TWO).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;

    let mut r = rig("cq-break");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(
        &chat,
        "call_1",
        0,
        ChatChoice::Other {
            text: "one\ntwo".into(),
        },
    );
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn skip_is_not_a_codex_answer() {
    let mut r = rig("cq-skip");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Skip);
    assert!(matches!(got.await.unwrap(), ChatAnswer::Failed { .. }));
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn an_output_that_never_comes_is_unconfirmed_and_not_repeated() {
    let mut r = rig("cq-unconfirmed");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 0 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["enter"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    let mut got = got;
    let answered = loop {
        let req = tokio::select! {
            req = core.request() => req,
            a = &mut got => break a.unwrap(),
        };
        match req["method"].as_str() {
            Some("machine.exec") => core.reply(&req, exec_out(&tail(end, &[]))).await,
            Some("terminal.read") => {
                core.reply(
                    &req,
                    json!({"text": ANSWERED, "complete": true, "how": "screen"}),
                )
                .await
            }
            other => panic!("only reads after the keys, got {other:?}: {req}"),
        }
    };
    assert_eq!(answered, ChatAnswer::Unconfirmed);
    core.codex_quiet().await;
}

// ---- 241 H2: the reread before the keys must succeed and name this call.

#[tokio::test(start_paused = true)]
async fn no_keys_when_the_reread_fails() {
    let mut r = rig("cq-reread-fails");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout_out("").await;
    assert!(matches!(got.await.unwrap(), ChatAnswer::Failed { .. }));
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn the_reread_goes_on_to_the_end_before_the_keys() {
    let mut r = rig("cq-reread-short");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    // A read that stops short of the end: more records follow, the output among them.
    let filler = json!({"type": "event_msg", "payload": {"type": "agent_reasoning"}}).to_string();
    let done = output_line("call_1", "{}");
    let next = end + filler.len() as u64 + 1;
    let size = next + done.len() as u64 + 1;
    core.serves_rollout_out(&format!(
        "size {size}\nfrom {end}\nnext {next}\n{end} {filler}\n"
    ))
    .await;
    core.serves_rollout(next, &[done]).await;
    assert_eq!(got.await.unwrap(), ChatAnswer::AlreadyAnswered);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn no_keys_when_a_newer_call_asks_the_same() {
    let mut r = rig("cq-newer-call");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    // call_1 never got an output, and call_2 asks the same words on the same screen.
    core.serves_rollout(end, &[call_line("call_2", COLOUR)])
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;
}

// ---- 241 H3: the card is bound to the process that asked.

#[tokio::test(start_paused = true)]
async fn no_keys_for_another_process() {
    let mut r = rig("cq-other-pid");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check_as("blocked", Some("question"), PID + 1, START)
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;
}

#[tokio::test(start_paused = true)]
async fn no_keys_for_a_reused_pid_started_later() {
    let mut r = rig("cq-reused-pid");
    let (mut core, chat, _) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check_as("blocked", Some("question"), PID, START + 1)
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Changed);
    core.codex_quiet().await;
}

// ---- 241 L5: a note whose send reply lags: the screen says it arrived, then
// one empty keys call keeps the order before the output is read.

#[tokio::test(start_paused = true)]
async fn a_note_whose_send_reply_lags() {
    let mut r = rig("cq-note-lag");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(
        &chat,
        "call_1",
        0,
        ChatChoice::Other {
            text: "medium please".into(),
        },
    );
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout(end, &[]).await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["down", "down", "tab"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    core.serves_codex_screen(NOTES).await;
    let send = core.expect("terminal.send").await;
    assert_eq!(send["params"]["text"], "medium please");
    // No reply yet: the screen shows the notes field gone.
    core.serves_codex_screen(ANSWERED).await;
    let barrier = core.takes_codex_keys(&[]).await;
    core.reply(&barrier, json!({"turn": 3})).await;
    core.serves_rollout(end, &[output_line("call_1", "{}")])
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
}

// ---- 243 H2: a held question is not answerable past a record the desk
// dropped, a rollout shorter than the cursor, or a read that stopped
// without a partial last record.

/// The real tail script's output for `content` read from `start`.
fn real_tail(name: &str, content: &str, start: u64) -> String {
    let path = std::env::temp_dir().join(format!("cq-tail-{}-{name}.jsonl", std::process::id()));
    std::fs::write(&path, content).unwrap();
    let out = std::process::Command::new("sh")
        .args([
            "-c",
            kudde_chat::tail::SCRIPT,
            "sh",
            path.to_str().unwrap(),
            &start.to_string(),
            "",
        ])
        .output()
        .unwrap();
    std::fs::remove_file(path).unwrap();
    assert!(out.status.success());
    String::from_utf8(out.stdout).unwrap()
}

/// A rollout record in the canonical envelope.
fn rollout_row(payload: &str) -> String {
    format!(
        "{{\"timestamp\":\"2026-12-03T10:00:00.000Z\",\"ordinal\":9,\"type\":\"response_item\",\"payload\":{payload}}}\n"
    )
}

/// A held call_1, then a tap whose reread is answered with `out`: no screen
/// read and no keys follow.
async fn tap_refused_after(name: &str, out: impl FnOnce(u64) -> String) -> ChatAnswer {
    let mut r = rig(name);
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout_out(&out(end)).await;
    core.codex_quiet().await;
    got.await.unwrap()
}

#[tokio::test(start_paused = true)]
async fn no_keys_when_a_newer_question_in_another_layout_was_dropped() {
    let a = format!("{}\n", call_line("call_1", COLOUR));
    let b = rollout_row(&format!(
        "{{\"type\":\"function_call\",\"arguments\":{},\"name\":\"request_user_input\",\"call_id\":\"call_2\"}}",
        serde_json::to_string(COLOUR).unwrap()
    ));
    let got = tap_refused_after("cq-dropped-b", |end| {
        assert_eq!(end, a.len() as u64);
        real_tail("dropped-b", &(a.clone() + &b), end)
    })
    .await;
    assert_eq!(got, ChatAnswer::Changed);
}

#[tokio::test(start_paused = true)]
async fn no_keys_when_a_newer_question_was_too_large_to_read() {
    let a = format!("{}\n", call_line("call_1", COLOUR));
    let big = format!(
        "{{\"questions\":[],\"pad\":\"{}\"}}",
        "x".repeat(kudde_chat::tail::READ_MAX as usize)
    );
    let b = rollout_row(&format!(
        "{{\"type\":\"function_call\",\"name\":\"request_user_input\",\"arguments\":{},\"call_id\":\"call_2\"}}",
        serde_json::to_string(&big).unwrap()
    ));
    let got = tap_refused_after("cq-oversized-b", |end| {
        real_tail("oversized-b", &(a.clone() + &b), end)
    })
    .await;
    assert_eq!(got, ChatAnswer::Changed);
}

#[tokio::test(start_paused = true)]
async fn no_keys_when_the_rollout_is_shorter_than_the_cursor() {
    // Replaced at the same path: a newer complete question, fewer bytes.
    let b = format!("{}\n", call_line("c2", COLOUR));
    let got = tap_refused_after("cq-shorter", |end| {
        assert!((b.len() as u64) < end);
        real_tail("shorter", &b, end)
    })
    .await;
    assert!(matches!(got, ChatAnswer::Failed { .. }), "{got:?}");
}

#[tokio::test(start_paused = true)]
async fn no_keys_when_a_read_stops_without_a_partial_last_record() {
    // The append race: the size covers a complete record the read left
    // unread, and nothing says the last record is still being written.
    let got = tap_refused_after("cq-no-progress", |end| {
        format!("size {}\nfrom {end}\nnext {end}\n", end + 40)
    })
    .await;
    assert!(matches!(got, ChatAnswer::Failed { .. }), "{got:?}");
}

#[tokio::test(start_paused = true)]
async fn a_partial_last_record_still_lets_the_tap_through() {
    let mut r = rig("cq-partial");
    let (mut core, chat, end) = held(&mut r, COLOUR, ONE).await;
    let a = format!("{}\n", call_line("call_1", COLOUR));
    let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
    core.serves_codex_check("blocked", Some("question")).await;
    core.serves_rollout_out(&real_tail("partial", &(a + "{\"timestamp\":\"2026"), end))
        .await;
    core.serves_codex_screen(ONE).await;
    let keys = core.takes_codex_keys(&["down", "enter"]).await;
    core.reply(&keys, json!({"turn": 3})).await;
    core.serves_rollout(end, &[output_line("call_1", "{}")])
        .await;
    assert_eq!(got.await.unwrap(), ChatAnswer::Done);
}

// ---- 243 H3: the card is answerable only for a concrete process start,
// through the poll's own lookup.

#[tokio::test(start_paused = true)]
async fn a_lookup_without_a_process_start_gives_no_answerable_card() {
    for (name, start) in [("cq-start", Some(START)), ("cq-no-start", None)] {
        let mut r = rig(name);
        r.add_trusted(WS, WS_KEY);
        r.hub.resume();
        let mut core = r.core().await;
        core.connect("0.1.15", vec![agent(ADDR, "blocked", 1)])
            .await;
        r.until_state(WS, connected).await;
        let chat = Arc::new(Chat::new(r.hub.clone(), WS.into(), ADDR.into()));
        let c = chat.clone();
        let polled = tokio::spawn(async move { c.poll_for_test().await });
        let req = core.expect("terminal.get").await;
        core.reply(&req, terminal("blocked", Some("question")))
            .await;
        let req = core.expect("machine.exec").await;
        assert_eq!(req["params"]["argv"][4], PID.to_string(), "{req}");
        let procstart = start
            .map(|s| format!("procstart {s}\n"))
            .unwrap_or_default();
        core.reply(
            &req,
            exec_out(&format!(
                "name codex\n{procstart}rollout 100 {ROLLOUT}\nend\n"
            )),
        )
        .await;
        core.serves_rollout(0, &[call_line("call_1", COLOUR)]).await;
        core.serves_codex_screen(ONE).await;
        let q = polled.await.unwrap().question.expect("a card");
        assert!(q.codex, "{name}");
        assert_eq!(q.readable, start.is_some(), "{name}");
        if start.is_none() {
            let got = answer(&chat, "call_1", 0, ChatChoice::Pick { index: 1 });
            core.codex_quiet().await;
            assert_eq!(got.await.unwrap(), ChatAnswer::Changed, "{name}");
        }
    }
}
