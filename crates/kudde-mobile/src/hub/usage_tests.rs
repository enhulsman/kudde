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
                let out = if req["params"]["argv"][2] == tail::SCRIPT {
                    "size 0\nfrom 0\nnext 0\n"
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
            from: 0,
            next: size,
            size,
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
        assert!(calls.lock().unwrap().is_empty());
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
        client: c,
        sizes: tokio::sync::watch::channel(Arc::new(HashMap::new())).1,
    };
    chat.core.conns.lock().unwrap().insert(
        "workstation".into(),
        tokio::sync::watch::channel(Some(conn)).0,
    );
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
