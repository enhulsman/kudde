use super::*;
use herdr_proto::wire;
use tokio::io::AsyncWriteExt;

fn reading(hour: u32, percent: f64) -> String {
    json!({"type":"event_msg","timestamp":format!("2026-11-20T{hour:02}:00:00Z"),
        "payload":{"type":"token_count","info":{"last_token_usage":{"input_tokens":100},"model_context_window":1000},
        "rate_limits":{"limit_name":"Turbo","primary":{"window_minutes":300,"used_percent":percent,"resets_at":1795500000i64},
        "secondary":{"window_minutes":10080,"used_percent":40}}}}).to_string()
}

struct NoDial;
impl crate::link::Dialer for NoDial {
    fn dial(&self, _: crate::link::Target) -> crate::link::Dialing {
        Box::pin(async { Err(crate::link::DialError::Rejected) })
    }
}

// In-memory framed RPC, as the chat's image tests use: no TCP socket needed.
fn fake_chat(output: String) -> (Chat, Client, Arc<Mutex<Vec<Value>>>) {
    let hub = HubCore::start(
        std::env::temp_dir().join("kudde-usage-tests"),
        Arc::new(NoDial),
    );
    let (app, remote) = tokio::io::duplex(65536);
    let (r, w) = tokio::io::split(app);
    let client = Client::start(r, w);
    let calls = Arc::new(Mutex::new(Vec::new()));
    let seen = calls.clone();
    tokio::spawn(async move {
        let (mut r, mut w) = tokio::io::split(remote);
        while let Ok(Some(frame)) = wire::read_frame(&mut r).await {
            if frame.channel != 0 || frame.kind != wire::DATA {
                continue;
            }
            let req: Value = serde_json::from_slice(&frame.payload).unwrap();
            seen.lock().unwrap().push(req.clone());
            let result = if req["method"] == "terminal.get" {
                json!({"foreground":{"name":"codex","argv":[]},"status":{"state":"idle"}})
            } else {
                // An unchanged log: nothing past the offset asked for. A size
                // below it reads as a log cut short, which starts the chat over.
                let at: u64 = req["params"]["argv"][5]
                    .as_str()
                    .and_then(|at| at.parse().ok())
                    .unwrap_or(0);
                let unchanged = format!("size {at}\nfrom {at}\nnext {at}\n");
                let out = if req["params"]["argv"][2] == tail::SCRIPT {
                    &unchanged
                } else {
                    &output
                };
                json!({"stdout":base64::engine::general_purpose::STANDARD.encode(out),"truncated":false})
            };
            let reply = json!({"jsonrpc":"2.0","id":req["id"],"result":result});
            if w.write_all(&wire::encode(0, wire::DATA, reply.to_string().as_bytes()))
                .await
                .is_err()
            {
                break;
            }
        }
    });
    (
        Chat::new(hub, "workstation".into(), "t1".into()),
        client,
        calls,
    )
}
fn load(chat: &Chat, agent: Agent, path: &str, text: &str) {
    let now = Instant::now();
    let mut st = chat.state.lock().unwrap();
    st.take_lookup(
        &Term {
            agent: Some(agent),
            ..Default::default()
        },
        Some(Lookup::Found {
            path: path.into(),
            session: "session-a".into(),
        }),
        now,
    );
    let text = format!("{text}\n");
    let size = text.len() as u64;
    st.take_read(
        Ok(tail::Chunk {
            text,
            offsets: vec![0],
            skipped: None,
            dropped: None,
            partial: false,
            from: 0,
            next: size,
            size,
            file: None,
        }),
        now,
    );
}
const LOG: &str = "/work/sessions/2026/11/20/rollout-session-a.jsonl";

#[tokio::test]
async fn codex_poll_carries_windows_time_name_and_missing_note() {
    let (chat, _, _) = fake_chat(String::new());
    load(&chat, Agent::Codex, LOG, &reading(9, 12.5));
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(
        p.limits,
        vec![
            ChatWindow {
                minutes: Some(300),
                used_percent: 12.5,
                resets_at: Some(1795500000)
            },
            ChatWindow {
                minutes: Some(10080),
                used_percent: 40.0,
                resets_at: None
            }
        ]
    );
    assert_eq!(p.limits_at, Some(1795165200));
    assert_eq!(p.limits_name.as_deref(), Some("Turbo"));
    assert_eq!(p.usage_note, None);
    let (empty, c, _) = fake_chat(String::new());
    load(
        &empty,
        Agent::Codex,
        LOG,
        "{\"type\":\"event_msg\",\"payload\":{\"type\":\"token_count\",\"info\":{\"last_token_usage\":{\"input_tokens\":100}}}}",
    );
    empty.set_usage_open(true);
    empty.read_limits(&c, Instant::now()).await;
    let p = empty.view("idle", true, Times::default(), None);
    assert!(p.limits.is_empty());
    assert_eq!(p.usage_note, Some(UsageNote::CodexNotYet));
    assert_eq!(p.gauge_used, Some(100));
}

#[tokio::test]
async fn codex_credits_and_plan_type_never_reach_the_poll() {
    // Spec "Nothing to act on": the token count has credits and a plan type;
    // the poll the sheet draws from carries neither.
    let (chat, _, _) = fake_chat(String::new());
    let count = json!({"type":"event_msg","timestamp":"2026-11-20T09:00:00Z",
        "payload":{"type":"token_count","info":{"last_token_usage":{"input_tokens":100},"model_context_window":1000},
        "rate_limits":{"limit_name":null,"primary":{"window_minutes":10080,"used_percent":6.0,"resets_at":1795500000i64},
        "credits":{"has_credits":true,"unlimited":false,"balance":"12.50"},"plan_type":"team"}}});
    load(&chat, Agent::Codex, LOG, &count.to_string());
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.limits, vec![window(10080, 6.0, Some(1795500000))]);
    assert_eq!(p.limits_name, None);
    let all = format!("{p:?}");
    for word in ["team", "12.50", "credit", "balance", "plan"] {
        assert!(!all.contains(word), "{word} in {all}");
    }
}

#[tokio::test]
async fn codex_scan_only_on_sheet_open_and_each_minute() {
    let (chat, c, calls) = fake_chat(reading(11, 35.0));
    load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
    let now = Instant::now();
    for i in 0..=10 {
        chat.read_limits(&c, now + Duration::from_secs(i * 60))
            .await;
    }
    assert!(calls.lock().unwrap().is_empty());
    chat.set_usage_open(true);
    chat.read_limits(&c, now + Duration::from_secs(601)).await;
    chat.read_limits(&c, now + Duration::from_secs(660)).await;
    assert_eq!(calls.lock().unwrap().len(), 1);
    chat.read_limits(&c, now + Duration::from_secs(661)).await;
    assert_eq!(calls.lock().unwrap().len(), 2);
    let request = calls.lock().unwrap()[0].clone();
    assert_eq!(request["method"], "machine.exec");
    assert_eq!(
        request["params"]["argv"],
        json!(["sh", "-c", CODEX_LIMITS_SCRIPT, "sh", "/work/sessions"])
    );
    chat.set_usage_open(false);
    chat.read_limits(&c, now + Duration::from_secs(800)).await;
    assert_eq!(calls.lock().unwrap().len(), 2);
    chat.set_usage_open(true);
    chat.read_limits(&c, now + Duration::from_secs(801)).await;
    assert_eq!(
        calls.lock().unwrap().len(),
        3,
        "reopening reads immediately"
    );
}

#[tokio::test]
async fn codex_scan_newest_valid_reading_wins_and_bad_lines_are_skipped() {
    for (other, expected) in [
        (
            format!("broken\n{}\n{{\n{}", reading(11, 35.0), reading(8, 10.0)),
            35.0,
        ),
        (reading(8, 10.0), 20.0),
        (reading(9, 99.0), 20.0),
        ("unreadable".into(), 20.0),
    ] {
        let (chat, c, _) = fake_chat(other);
        load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
        chat.set_usage_open(true);
        chat.read_limits(&c, Instant::now()).await;
        let p = chat.view("idle", true, Times::default(), None);
        assert_eq!(p.limits[0].used_percent, expected);
        assert_eq!(
            p.limits_at,
            Some(if expected == 35.0 {
                1795172400
            } else {
                1795165200
            })
        );
        assert_eq!(
            p.gauge_percent,
            Some(10),
            "other sessions never change the context"
        );
    }
}

#[tokio::test]
async fn codex_scan_skips_other_path_shapes_and_claude() {
    for (agent, path) in [
        (Agent::Codex, "/work/rollout-a.jsonl"),
        (Agent::Codex, "/work/2026/xx/20/rollout-a.jsonl"),
        (Agent::Claude, LOG),
    ] {
        let (chat, c, calls) = fake_chat(String::new());
        load(&chat, agent, path, &reading(9, 20.0));
        chat.set_usage_open(true);
        chat.read_limits(&c, Instant::now()).await;
        // A Claude Code chat reads the sensor instead, never the Codex scan.
        assert!(
            calls
                .lock()
                .unwrap()
                .iter()
                .all(|r| r["params"]["argv"][2] != CODEX_LIMITS_SCRIPT),
            "{path}"
        );
    }
}

#[test]
fn codex_limits_script_bounds_rollouts_age_and_keeps_last_matching_line() {
    use std::process::Command;
    let dir = std::env::temp_dir().join(format!("kudde-limits-script-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    for i in 0..25 {
        let file = dir.join(format!("rollout-{i:02}.jsonl"));
        std::fs::write(
            &file,
            format!(
                "{}\n{}\n{{\"payload\":{{\"type\":\"token_count\",\"rate_limits\":null}}}}\n",
                reading(8, 99.0),
                reading(9, f64::from(i))
            ),
        )
        .unwrap();
        let status = Command::new("touch")
            .args(["-d", &format!("{} minutes ago", 25 - i)])
            .arg(&file)
            .status()
            .unwrap();
        assert!(status.success());
    }
    let old = dir.join("rollout-old.jsonl");
    std::fs::write(&old, reading(9, 88.0)).unwrap();
    assert!(
        Command::new("touch")
            .args(["-d", "25 hours ago"])
            .arg(&old)
            .status()
            .unwrap()
            .success()
    );
    let run = || {
        let out = Command::new("sh")
            .args(["-c", CODEX_LIMITS_SCRIPT, "sh"])
            .arg(&dir)
            .output()
            .unwrap();
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        String::from_utf8(out.stdout).unwrap()
    };
    let out = run();
    let shares: Vec<_> = out
        .lines()
        .map(|line| {
            kudde_chat::read_codex_limits(&serde_json::from_str::<Value>(line).unwrap())
                .unwrap()
                .windows[0]
                .used_percent as u32
        })
        .collect();
    assert_eq!(shares, (5..25).rev().collect::<Vec<_>>());
    for entry in std::fs::read_dir(&dir).unwrap() {
        std::fs::remove_file(entry.unwrap().path()).unwrap();
    }
    std::fs::write(
        dir.join("rollout-empty.jsonl"),
        "{\"payload\":{\"type\":\"token_count\",\"rate_limits\":null}}\n",
    )
    .unwrap();
    assert!(run().is_empty());
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn codex_public_sheet_open_scans_immediately_and_polls_continue_it() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let (chat, c, calls) = {
        let _enter = rt.enter();
        fake_chat(reading(11, 35.0))
    };
    load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
    go_live(&chat, c);
    let scan_count = || {
        calls
            .lock()
            .unwrap()
            .iter()
            .filter(|r| r["params"]["argv"][2] == CODEX_LIMITS_SCRIPT)
            .count()
    };
    let p = rt.block_on(chat.poll_async(false));
    assert_eq!(p.limits[0].used_percent, 20.0);
    assert_eq!(scan_count(), 0);
    chat.set_usage_open(true);
    assert_eq!(scan_count(), 1, "opening itself performs the scan");
    let p = rt.block_on(chat.poll_async(false));
    assert_eq!(p.limits[0].used_percent, 35.0);
    assert_eq!(scan_count(), 1);
    chat.usage.lock().unwrap().last = Some(Instant::now() - Duration::from_secs(61));
    rt.block_on(chat.poll_async(false));
    assert_eq!(scan_count(), 2);
    chat.set_usage_open(false);
    rt.block_on(chat.poll_async(false));
    assert_eq!(scan_count(), 2);
}

#[tokio::test]
async fn codex_other_reading_does_not_leak_into_another_log() {
    let (chat, c, _) = fake_chat(reading(11, 35.0));
    load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
    chat.set_usage_open(true);
    chat.read_limits(&c, Instant::now()).await;
    let now = Instant::now();
    chat.state.lock().unwrap().take_lookup(
        &Term {
            agent: Some(Agent::Codex),
            ..Default::default()
        },
        Some(Lookup::Found {
            path: "/work/other/2026/11/20/rollout-b.jsonl".into(),
            session: "session-b".into(),
        }),
        now,
    );
    let p = chat.view("idle", true, Times::default(), None);
    assert!(p.limits.is_empty());
    assert_eq!(p.usage_note, Some(UsageNote::CodexNotYet));
}

// ---- Claude Code: the usage sensor's readings (design D1, task 3.4).

const CLAUDE_LOG: &str = "/work/.claude/projects/website/session-a.jsonl";

fn claude_line(input: u64) -> String {
    json!({"type":"assistant","sessionId":"session-a","isSidechain":false,
        "message":{"id":"m","role":"assistant","model":"claude-opus-5-5",
        "content":[{"type":"text","text":"ok"}],
        "usage":{"input_tokens":input,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":3}}})
    .to_string()
}

fn hex(text: &str) -> String {
    text.bytes().map(|b| format!("{b:02x}")).collect()
}

/// What the desk script prints for a session file and a newest file.
fn sensor(session: Option<&str>, newest: Option<&str>) -> String {
    let line = |label: &str, file: Option<&str>| match file {
        Some(text) => format!("{label} {}\n", hex(text)),
        None => format!("{label} -\n"),
    };
    format!("{}{}", line("session", session), line("newest", newest))
}

fn sensor_reading(at: i64, window: Option<u64>, windows: Value) -> String {
    let mut reading = json!({"v":1,"at":at});
    if let Some(window) = window {
        reading["window"] = json!(window);
    }
    if !windows.is_null() {
        reading["windows"] = windows;
    }
    reading.to_string()
}

fn window(minutes: u32, used_percent: f64, resets_at: Option<i64>) -> ChatWindow {
    ChatWindow {
        minutes: Some(minutes),
        used_percent,
        resets_at,
    }
}

fn load_session(chat: &Chat, agent: Agent, path: &str, session: &str, text: &str) {
    let now = Instant::now();
    let mut st = chat.state.lock().unwrap();
    st.take_lookup(
        &Term {
            agent: Some(agent),
            ..Default::default()
        },
        Some(Lookup::Found {
            path: path.into(),
            session: session.into(),
        }),
        now,
    );
    let text = format!("{text}\n");
    let size = text.len() as u64;
    st.take_read(
        Ok(tail::Chunk {
            text,
            offsets: vec![0],
            skipped: None,
            dropped: None,
            partial: false,
            from: 0,
            next: size,
            size,
            file: None,
        }),
        now,
    );
}

fn sensor_calls(calls: &Arc<Mutex<Vec<Value>>>) -> Vec<Value> {
    calls
        .lock()
        .unwrap()
        .iter()
        .filter(|r| r["params"]["argv"][2] == CLAUDE_USAGE_SCRIPT)
        .cloned()
        .collect()
}

/// A desk whose sensor answer is chosen per session id and can be held back
/// until released; each request is answered on its own task, so a held reply
/// can land after a later one.
struct Desk {
    outs: Arc<Mutex<HashMap<String, String>>>,
    holds: Arc<Mutex<HashMap<String, tokio::sync::oneshot::Receiver<()>>>>,
}

impl Desk {
    fn answer(&self, session: &str, out: String) {
        self.outs.lock().unwrap().insert(session.into(), out);
    }

    fn hold(&self, session: &str) -> tokio::sync::oneshot::Sender<()> {
        let (tx, rx) = tokio::sync::oneshot::channel();
        self.holds.lock().unwrap().insert(session.into(), rx);
        tx
    }
}

fn fake_desk() -> (Chat, Client, Arc<Mutex<Vec<Value>>>, Desk) {
    let hub = HubCore::start(
        std::env::temp_dir().join("kudde-usage-tests"),
        Arc::new(NoDial),
    );
    let (app, remote) = tokio::io::duplex(65536);
    let (r, w) = tokio::io::split(app);
    let client = Client::start(r, w);
    let calls = Arc::new(Mutex::new(Vec::new()));
    let desk = Desk {
        outs: Arc::default(),
        holds: Arc::default(),
    };
    let (seen, outs, holds) = (calls.clone(), desk.outs.clone(), desk.holds.clone());
    tokio::spawn(async move {
        let (mut r, w) = tokio::io::split(remote);
        let w = Arc::new(tokio::sync::Mutex::new(w));
        while let Ok(Some(frame)) = wire::read_frame(&mut r).await {
            if frame.channel != 0 || frame.kind != wire::DATA {
                continue;
            }
            let req: Value = serde_json::from_slice(&frame.payload).unwrap();
            seen.lock().unwrap().push(req.clone());
            let session = req["params"]["argv"][4]
                .as_str()
                .unwrap_or_default()
                .to_owned();
            let out = outs
                .lock()
                .unwrap()
                .get(&session)
                .cloned()
                .unwrap_or_default();
            let hold = holds.lock().unwrap().remove(&session);
            let w = w.clone();
            tokio::spawn(async move {
                if let Some(hold) = hold {
                    let _ = hold.await;
                }
                let result = json!({"stdout":base64::engine::general_purpose::STANDARD.encode(out),"truncated":false});
                let reply = json!({"jsonrpc":"2.0","id":req["id"],"result":result});
                let _ = w
                    .lock()
                    .await
                    .write_all(&wire::encode(0, wire::DATA, reply.to_string().as_bytes()))
                    .await;
            });
        }
    });
    (
        Chat::new(hub, "workstation".into(), "t1".into()),
        client,
        calls,
        desk,
    )
}

/// Makes the chat's machine live on `c`, so the public calls reach it.
fn go_live(chat: &Chat, c: Client) {
    let mut live = super::super::Live::paused();
    live.epoch = 1;
    chat.core
        .state
        .lock()
        .unwrap()
        .live
        .insert("workstation".into(), live);
    let conn = super::super::Conn {
        epoch: 1,
        serial: super::super::next_serial(),
        client: c,
        sizes: tokio::sync::watch::channel(Arc::default()).1,
        git: Default::default(),
    };
    chat.core.conns.lock().unwrap().insert(
        "workstation".into(),
        tokio::sync::watch::channel(Some(conn)).0,
    );
}

async fn claude_read(out: String) -> ChatPoll {
    let (chat, c, _) = fake_chat(out);
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    chat.read_limits(&c, Instant::now()).await;
    chat.view("idle", true, Times::default(), None)
}

#[tokio::test]
async fn claude_sensor_read_is_one_exec_with_the_session_id_last() {
    let (chat, c, calls) = fake_chat(sensor(None, None));
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    chat.read_limits(&c, Instant::now()).await;
    let calls = calls.lock().unwrap().clone();
    assert_eq!(calls.len(), 1);
    assert_eq!(calls[0]["method"], "machine.exec");
    assert_eq!(
        calls[0]["params"]["argv"],
        json!(["sh", "-c", CLAUDE_USAGE_SCRIPT, "sh", "session-a"])
    );
}

#[tokio::test]
async fn claude_sensor_cases_give_the_note_window_and_limits() {
    let five_41 = json!([{"id":"five_hour","used_percent":41,"resets_at":1795208400i64}]);
    let padded = format!(
        "{}{}",
        sensor_reading(100, Some(1_000_000), Value::Null),
        " ".repeat(5000)
    );
    struct Case<'a> {
        name: &'a str,
        out: String,
        note: Option<UsageNote>,
        window: Option<u64>,
        percent: Option<u32>,
        missing: bool,
        limits: Vec<ChatWindow>,
        at: Option<i64>,
    }
    let cases = [
        Case {
            name: "no sensor",
            out: "none\n".into(),
            note: Some(UsageNote::SensorOff),
            window: None,
            percent: None,
            missing: false,
            limits: vec![],
            at: None,
        },
        Case {
            name: "no reading at all",
            out: sensor(None, None),
            note: Some(UsageNote::SensorNoReading),
            window: None,
            percent: None,
            missing: true,
            limits: vec![],
            at: None,
        },
        Case {
            name: "another session's reading only",
            out: sensor(
                None,
                Some(&sensor_reading(1000, Some(200_000), five_41.clone())),
            ),
            note: None,
            window: None,
            percent: None,
            missing: true,
            limits: vec![window(300, 41.0, Some(1795208400))],
            at: Some(1000),
        },
        // Review 206: this session's own reading without a window size is a
        // reading, so the sheet says nothing of a missing one (decisions.md,
        // 2 December: that line is for another session's reading only).
        Case {
            name: "this session, limits and no window size",
            out: sensor(Some(&sensor_reading(1000, None, five_41.clone())), None),
            note: None,
            window: None,
            percent: None,
            missing: false,
            limits: vec![window(300, 41.0, Some(1795208400))],
            at: Some(1000),
        },
        Case {
            name: "this session without a window size, and another session's reading",
            out: sensor(
                Some(&sensor_reading(1000, None, five_41.clone())),
                Some(&sensor_reading(900, Some(200_000), Value::Null)),
            ),
            note: None,
            window: None,
            percent: None,
            missing: false,
            limits: vec![window(300, 41.0, Some(1795208400))],
            at: Some(1000),
        },
        Case {
            name: "this session, a window and no limits",
            out: sensor(
                Some(&sensor_reading(1000, Some(1_000_000), Value::Null)),
                None,
            ),
            note: Some(UsageNote::SensorNoLimits),
            window: Some(1_000_000),
            percent: Some(28),
            missing: false,
            limits: vec![],
            at: None,
        },
        Case {
            name: "the freshest limits win, the window stays this session's",
            out: sensor(
                Some(&sensor_reading(
                    1000,
                    Some(1_000_000),
                    json!([{"id":"seven_day","used_percent":60}]),
                )),
                Some(&sensor_reading(
                    2200,
                    Some(200_000),
                    json!([{"id":"seven_day","used_percent":62}]),
                )),
            ),
            note: None,
            window: Some(1_000_000),
            percent: Some(28),
            missing: false,
            limits: vec![window(10080, 62.0, None)],
            at: Some(2200),
        },
        Case {
            name: "a newer reading without limits leaves the older one's",
            out: sensor(
                Some(&sensor_reading(
                    1000,
                    Some(1_000_000),
                    json!([{"id":"seven_day","used_percent":60}]),
                )),
                Some(&sensor_reading(2200, Some(200_000), Value::Null)),
            ),
            note: None,
            window: Some(1_000_000),
            percent: Some(28),
            missing: false,
            limits: vec![window(10080, 60.0, None)],
            at: Some(1000),
        },
        Case {
            name: "an older other reading loses",
            out: sensor(
                Some(&sensor_reading(
                    2200,
                    Some(1_000_000),
                    json!([{"id":"seven_day","used_percent":60}]),
                )),
                Some(&sensor_reading(
                    1000,
                    Some(200_000),
                    json!([{"id":"seven_day","used_percent":62}]),
                )),
            ),
            note: None,
            window: Some(1_000_000),
            percent: Some(28),
            missing: false,
            limits: vec![window(10080, 60.0, None)],
            at: Some(2200),
        },
        Case {
            name: "5 hours first, week second, other ids and bad shares left out",
            out: sensor(
                Some(&sensor_reading(
                    1000,
                    Some(1_000_000),
                    json!([
                        {"id":"seven_day","used_percent":70,"resets_at":1795500000i64},
                        {"id":"other","used_percent":12.5},
                        {"id":"five_hour","used_percent":"bad"},
                        {"id":"five_hour","used_percent":15,"resets_at":1795208400i64}
                    ]),
                )),
                None,
            ),
            note: None,
            window: Some(1_000_000),
            percent: Some(28),
            missing: false,
            limits: vec![
                window(300, 15.0, Some(1795208400)),
                window(10080, 70.0, Some(1795500000)),
            ],
            at: Some(1000),
        },
        Case {
            name: "half a JSON object",
            out: sensor(Some("{\"v\":1,\"at\":"), None),
            note: Some(UsageNote::SensorNoReading),
            window: None,
            percent: None,
            missing: true,
            limits: vec![],
            at: None,
        },
        Case {
            name: "5,000 bytes",
            out: sensor(Some(&padded), None),
            note: Some(UsageNote::SensorNoReading),
            window: None,
            percent: None,
            missing: true,
            limits: vec![],
            at: None,
        },
        Case {
            name: "another version",
            out: sensor(
                Some(&json!({"v":2,"at":1000,"window":1_000_000}).to_string()),
                None,
            ),
            note: Some(UsageNote::SensorNoReading),
            window: None,
            percent: None,
            missing: true,
            limits: vec![],
            at: None,
        },
        Case {
            name: "no time",
            out: sensor(Some(&json!({"v":1,"window":1_000_000}).to_string()), None),
            note: Some(UsageNote::SensorNoReading),
            window: None,
            percent: None,
            missing: true,
            limits: vec![],
            at: None,
        },
    ];
    for case in cases {
        let p = claude_read(case.out).await;
        let name = case.name;
        assert_eq!(p.usage_note, case.note, "{name}");
        assert_eq!(p.gauge_used, Some(283_000), "{name}");
        assert_eq!(p.gauge_window, case.window, "{name}");
        assert_eq!(p.gauge_percent, case.percent, "{name}");
        assert_eq!(p.sensor_window_missing, case.missing, "{name}");
        assert_eq!(p.limits, case.limits, "{name}");
        assert_eq!(p.limits_at, case.at, "{name}");
        assert_eq!(p.limits_name, None, "{name}");
    }
}

#[tokio::test]
async fn claude_sensor_output_of_another_shape_keeps_the_last_reading() {
    let (chat, c, _) = fake_chat("session 7b\nnewest -\nextra\n".into());
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    chat.read_limits(&c, Instant::now()).await;
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.usage_note, None, "no claim before a reading");
    assert!(!p.sensor_window_missing);
    let seven = json!([{"id":"seven_day","used_percent":60}]);
    let good = sensor(Some(&sensor_reading(1000, Some(1_000_000), seven)), None);
    let six = format!("session -\n{}", "newest -\n".repeat(6));
    for out in [
        "",
        "newest -\nsession -\n",
        "none\nsession -\n",
        "session -\n",
        "session\nnewest -\n",
        six.as_str(),
    ] {
        let (chat, c, calls, desk) = fake_desk();
        desk.answer("session-a", good.clone());
        load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
        let now = Instant::now();
        chat.read_limits(&c, now).await;
        desk.answer("session-a", out.into());
        chat.read_limits(&c, now + Duration::from_secs(61)).await;
        assert_eq!(sensor_calls(&calls).len(), 2, "{out:?} was read");
        let p = chat.view("idle", true, Times::default(), None);
        assert_eq!(
            p.gauge_window,
            Some(1_000_000),
            "{out:?} keeps the last reading"
        );
        assert_eq!(p.limits, vec![window(10080, 60.0, None)], "{out:?}");
        assert_eq!(p.usage_note, None, "{out:?}");
    }
}

#[tokio::test]
async fn claude_an_empty_or_broken_file_counts_alone_as_no_reading() {
    let theirs = sensor_reading(
        2200,
        Some(200_000),
        json!([{"id":"seven_day","used_percent":62}]),
    );
    let mine = sensor_reading(1000, Some(1_000_000), Value::Null);
    let big = "61".repeat(4097);
    for (out, gauge_window, used) in [
        (
            format!("session \nnewest {}\n", hex(&theirs)),
            None,
            Some(62.0),
        ),
        (
            format!("session {}\nnewest \n", hex(&mine)),
            Some(1_000_000),
            None,
        ),
        (
            format!("session 7\nnewest {}\n", hex(&theirs)),
            None,
            Some(62.0),
        ),
        (
            format!("session zz\nnewest {}\n", hex(&theirs)),
            None,
            Some(62.0),
        ),
        (
            format!("session {big}\nnewest {}\n", hex(&theirs)),
            None,
            Some(62.0),
        ),
    ] {
        let p = claude_read(out.clone()).await;
        let name = &out[..out.len().min(40)];
        assert_eq!(p.gauge_window, gauge_window, "{name}");
        assert_eq!(p.limits.first().map(|w| w.used_percent), used, "{name}");
        assert!(p.sensor_window_missing == gauge_window.is_none(), "{name}");
    }
    // A window shown before does not stay once its file turns empty.
    let (chat, c, _, desk) = fake_desk();
    desk.answer("session-a", sensor(Some(&mine), None));
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    let now = Instant::now();
    chat.read_limits(&c, now).await;
    assert_eq!(
        chat.view("idle", true, Times::default(), None).gauge_window,
        Some(1_000_000)
    );
    desk.answer("session-a", "session \nnewest -\n".into());
    chat.read_limits(&c, now + Duration::from_secs(61)).await;
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.gauge_window, None);
    assert_eq!(p.usage_note, Some(UsageNote::SensorNoReading));
}

#[tokio::test]
async fn claude_files_tied_for_newest_are_settled_by_the_readings_time() {
    let older = sensor_reading(1000, None, json!([{"id":"seven_day","used_percent":60}]));
    let newer = sensor_reading(2200, None, json!([{"id":"seven_day","used_percent":62}]));
    let bare = sensor_reading(3000, None, Value::Null);
    for (ties, at) in [
        (vec![&older, &newer], 2200),
        (vec![&newer, &older], 2200),
        (vec![&bare, &older], 1000),
        (vec![&older, &bare, &newer, &bare, &older], 2200),
    ] {
        let lines: String = ties
            .iter()
            .map(|t| format!("newest {}\n", hex(t)))
            .collect();
        let p = claude_read(format!("session -\n{lines}")).await;
        assert_eq!(p.limits_at, Some(at), "{} tied", ties.len());
    }
}

#[tokio::test]
async fn claude_hostile_session_id_makes_no_exec() {
    let long = "a".repeat(65);
    for session in ["", "../x", "a b", "a;b", "a\nb", long.as_str()] {
        let (chat, c, calls) = fake_chat(sensor(None, None));
        load_session(
            &chat,
            Agent::Claude,
            CLAUDE_LOG,
            session,
            &claude_line(283_000),
        );
        chat.set_usage_open(true);
        chat.read_limits(&c, Instant::now()).await;
        assert!(calls.lock().unwrap().is_empty(), "{session:?}");
        let p = chat.view("idle", true, Times::default(), None);
        assert_eq!(p.usage_note, None, "{session:?}");
    }
    let (chat, c, calls) = fake_chat(sensor(None, None));
    load_session(
        &chat,
        Agent::Claude,
        CLAUDE_LOG,
        &"a".repeat(64),
        &claude_line(1),
    );
    chat.read_limits(&c, Instant::now()).await;
    assert_eq!(
        calls.lock().unwrap().len(),
        1,
        "64 characters is a session id"
    );
}

#[tokio::test]
async fn claude_reads_on_open_each_minute_and_the_sheet_opening_restarts_the_minute() {
    let (chat, c, calls) = fake_chat(sensor(Some("{\"v\":1,\"at\":"), None));
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    let now = Instant::now();
    // Ten minutes of polls every 10 s with the sheet closed: the first poll
    // reads, then one a minute (a broken file changes nothing in that).
    for i in 0..=60 {
        chat.read_limits(&c, now + Duration::from_secs(i * 10))
            .await;
    }
    assert_eq!(sensor_calls(&calls).len(), 11);
    assert_eq!(calls.lock().unwrap().len(), 11, "each read is one call");
    chat.read_limits(&c, now + Duration::from_secs(605)).await;
    assert_eq!(sensor_calls(&calls).len(), 11);
    chat.set_usage_open(true);
    chat.read_limits(&c, now + Duration::from_secs(606)).await;
    assert_eq!(
        sensor_calls(&calls).len(),
        12,
        "opening the sheet reads at once"
    );
    chat.read_limits(&c, now + Duration::from_secs(620)).await;
    assert_eq!(sensor_calls(&calls).len(), 12);
}

#[tokio::test]
async fn claude_returning_to_the_chat_reads_at_once() {
    let (chat, c, calls) = fake_chat(sensor(None, None));
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    let now = Instant::now();
    chat.read_limits(&c, now).await;
    chat.leave();
    chat.read_limits(&c, now + Duration::from_secs(10)).await;
    assert_eq!(
        sensor_calls(&calls).len(),
        2,
        "the return is a chat opening"
    );
    chat.read_limits(&c, now + Duration::from_secs(20)).await;
    assert_eq!(sensor_calls(&calls).len(), 2);
}

#[tokio::test]
async fn claude_reply_from_before_leaving_does_not_replace_the_return_read() {
    let (chat, c, calls, desk) = fake_desk();
    let seven = |p: f64| json!([{"id":"seven_day","used_percent":p}]);
    desk.answer(
        "session-a",
        sensor(
            Some(&sensor_reading(1000, Some(1_000_000), seven(60.0))),
            None,
        ),
    );
    let release = desk.hold("session-a");
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    let now = Instant::now();
    let leave_and_return = async {
        // The read from before leaving is still on its way back.
        while sensor_calls(&calls).is_empty() {
            tokio::task::yield_now().await;
        }
        chat.leave();
        desk.answer(
            "session-a",
            sensor(
                Some(&sensor_reading(1100, Some(200_000), seven(62.0))),
                None,
            ),
        );
        chat.read_limits(&c, now + Duration::from_secs(1)).await;
        release.send(()).unwrap();
    };
    tokio::join!(chat.read_limits(&c, now), leave_and_return);
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(sensor_calls(&calls).len(), 2);
    assert_eq!(p.gauge_window, Some(200_000), "the return read's window");
    assert_eq!(p.limits, vec![window(10080, 62.0, None)]);
}

#[tokio::test]
async fn codex_open_sheet_keeps_its_minute_across_leaving() {
    let (chat, c, calls) = fake_chat(reading(11, 35.0));
    load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
    let now = Instant::now();
    chat.set_usage_open(true);
    chat.read_limits(&c, now).await;
    assert_eq!(calls.lock().unwrap().len(), 1);
    chat.leave();
    chat.read_limits(&c, now + Duration::from_secs(10)).await;
    assert_eq!(
        calls.lock().unwrap().len(),
        1,
        "the sheet stayed open: at most one scan a minute"
    );
    chat.read_limits(&c, now + Duration::from_secs(61)).await;
    assert_eq!(calls.lock().unwrap().len(), 2);
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.limits_at, Some(1795172400), "the 11:00 scan still lands");
}

#[test]
fn claude_public_sheet_open_reads_at_once() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let (chat, c, calls) = {
        let _enter = rt.enter();
        fake_chat(sensor(None, None))
    };
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    go_live(&chat, c);
    assert!(sensor_calls(&calls).is_empty());
    chat.set_usage_open(true);
    assert_eq!(sensor_calls(&calls).len(), 1, "opening itself reads");
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.usage_note, Some(UsageNote::SensorNoReading));
}

#[tokio::test]
async fn claude_late_reply_for_the_old_session_is_dropped() {
    let (chat, c, calls, desk) = fake_desk();
    let seven = |p: f64| json!([{"id":"seven_day","used_percent":p}]);
    desk.answer(
        "session-a",
        sensor(
            Some(&sensor_reading(1000, Some(1_000_000), seven(60.0))),
            None,
        ),
    );
    desk.answer(
        "session-b",
        sensor(Some(&sensor_reading(900, Some(200_000), seven(10.0))), None),
    );
    let release = desk.hold("session-a");
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    let now = Instant::now();
    let switch = async {
        // The reply for session-a is on its way when the chat moves on.
        while sensor_calls(&calls).is_empty() {
            tokio::task::yield_now().await;
        }
        load_session(
            &chat,
            Agent::Claude,
            "/work/.claude/projects/website/session-b.jsonl",
            "session-b",
            &claude_line(283_000),
        );
        chat.read_limits(&c, now).await;
        release.send(()).unwrap();
    };
    tokio::join!(chat.read_limits(&c, now), switch);
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(sensor_calls(&calls).len(), 2);
    assert_eq!(
        p.gauge_window,
        Some(200_000),
        "session-b's window, not session-a's"
    );
    assert_eq!(p.limits, vec![window(10080, 10.0, None)]);
}

#[tokio::test]
async fn claude_reading_does_not_follow_the_chat_to_another_session() {
    let (chat, c, _) = fake_chat(sensor(
        Some(&sensor_reading(
            1000,
            Some(1_000_000),
            json!([{"id":"seven_day","used_percent":60}]),
        )),
        None,
    ));
    load(&chat, Agent::Claude, CLAUDE_LOG, &claude_line(283_000));
    chat.read_limits(&c, Instant::now()).await;
    assert_eq!(
        chat.view("idle", true, Times::default(), None).gauge_window,
        Some(1_000_000)
    );
    load_session(
        &chat,
        Agent::Claude,
        "/work/.claude/projects/website/session-b.jsonl",
        "session-b",
        &claude_line(283_000),
    );
    let p = chat.view("idle", true, Times::default(), None);
    assert_eq!(p.gauge_window, None);
    assert!(p.limits.is_empty());
    assert_eq!(p.usage_note, None);
}

#[tokio::test]
async fn codex_never_reads_the_sensor() {
    let (chat, c, calls) = fake_chat(reading(11, 35.0));
    load(&chat, Agent::Codex, LOG, &reading(9, 20.0));
    chat.read_limits(&c, Instant::now()).await;
    chat.set_usage_open(true);
    chat.read_limits(&c, Instant::now()).await;
    assert!(sensor_calls(&calls).is_empty());
    assert_eq!(calls.lock().unwrap().len(), 1, "only the Codex scan");
}

#[test]
fn claude_usage_script_prints_none_or_both_files_in_hex() {
    use std::process::Command;
    let home = std::env::temp_dir().join(format!("kudde-usage-script-{}", std::process::id()));
    let dir = home.join(".local/state/kudde-push/usage/claude");
    let run = |session: &str| {
        let out = Command::new("sh")
            .args(["-c", CLAUDE_USAGE_SCRIPT, "sh", session])
            .env("HOME", &home)
            .output()
            .unwrap();
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        String::from_utf8(out.stdout).unwrap()
    };
    std::fs::create_dir_all(&home).unwrap();
    assert_eq!(run("session-a"), "none\n");
    std::fs::create_dir_all(&dir).unwrap();
    assert_eq!(run("session-a"), "session -\nnewest -\n");
    let touch = |name: &str, text: &str, ago: &str| {
        let path = dir.join(name);
        std::fs::write(&path, text).unwrap();
        assert!(
            Command::new("touch")
                .args(["-d", ago])
                .arg(&path)
                .status()
                .unwrap()
                .success()
        );
    };
    touch("session-a.json", "mine\nnewest 00", "2 minutes ago");
    touch("session-b.json", "theirs", "1 minute ago");
    // Newer, but not a reading's name, a link or a FIFO: never the newest.
    touch("bad name.json", "x", "now");
    touch(".kudde-usage-1-2.tmp", "x", "now");
    std::os::unix::fs::symlink(dir.join("session-a.json"), dir.join("link.json")).unwrap();
    assert!(
        Command::new("mkfifo")
            .arg(dir.join("fifo.json"))
            .status()
            .unwrap()
            .success()
    );
    assert_eq!(
        run("session-a"),
        format!(
            "session {}\nnewest {}\n",
            hex("mine\nnewest 00"),
            hex("theirs")
        )
    );
    assert_eq!(
        run("link"),
        format!("session -\nnewest {}\n", hex("theirs"))
    );
    assert_eq!(
        run("fifo"),
        format!("session -\nnewest {}\n", hex("theirs"))
    );
    touch("session-c.json", &"y".repeat(5000), "now");
    assert_eq!(
        run("session-c"),
        format!(
            "session {}\nnewest {}\n",
            hex(&"y".repeat(4097)),
            hex(&"y".repeat(4097))
        )
    );
    std::fs::remove_dir_all(&home).unwrap();
}

#[test]
fn claude_usage_script_prints_every_file_tied_for_newest() {
    use std::process::Command;
    let home = std::env::temp_dir().join(format!("kudde-usage-ties-{}", std::process::id()));
    let dir = home.join(".local/state/kudde-push/usage/claude");
    std::fs::create_dir_all(&dir).unwrap();
    let touch = |name: &str, at: &str| {
        let path = dir.join(format!("{name}.json"));
        std::fs::write(&path, name).unwrap();
        assert!(
            Command::new("touch")
                .args(["-d", at])
                .arg(&path)
                .status()
                .unwrap()
                .success()
        );
    };
    let run = || {
        let out = Command::new("sh")
            .args(["-c", CLAUDE_USAGE_SCRIPT, "sh", "session-z"])
            .env("HOME", &home)
            .output()
            .unwrap();
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        String::from_utf8(out.stdout).unwrap()
    };
    let newest = |names: &[&str]| -> String {
        names
            .iter()
            .map(|n| format!("newest {}\n", hex(n)))
            .collect()
    };
    // Same time to the shell's precision (BusyBox ash compares whole seconds;
    // dash finer): each is printed, and the phone settles it by `at`.
    touch("session-a", "2026-12-01 09:00:00");
    touch("session-b", "2026-12-01 10:00:00");
    touch("session-c", "2026-12-01 10:00:00");
    assert_eq!(
        run(),
        format!("session -\n{}", newest(&["session-b", "session-c"]))
    );
    // A newer file ends the tie.
    touch("session-d", "2026-12-01 11:00:00");
    assert_eq!(run(), format!("session -\n{}", newest(&["session-d"])));
    // At most five lines however many tie.
    for name in [
        "session-e",
        "session-f",
        "session-g",
        "session-h",
        "session-i",
    ] {
        touch(name, "2026-12-01 11:00:00");
    }
    assert_eq!(
        run(),
        format!(
            "session -\n{}",
            newest(&[
                "session-d",
                "session-e",
                "session-f",
                "session-g",
                "session-h"
            ])
        )
    );
    std::fs::remove_dir_all(&home).unwrap();
}
