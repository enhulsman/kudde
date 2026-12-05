//! Session-switch task 2.1: the listing script against scratch folders, and
//! its parser (design D1, D3; spec "An agent's session can be switched from
//! the chat"). Folders, ids and texts are invented.

use kudde_chat::Agent;
use kudde_chat::sessions::{self, Listing, MAX, Session};
use std::fs::{self, File};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, SystemTime};

const CURRENT: &str = "aaaaaaaa-1111-4111-8111-111111111111";

/// An invented session id for `i`.
fn id(i: u32) -> String {
    format!("{i:08x}-0000-4000-8000-{i:012x}")
}

/// A scratch folder of its own, emptied.
fn scratch(name: &str) -> PathBuf {
    let d = PathBuf::from(env!("CARGO_TARGET_TMPDIR"))
        .join("sessions")
        .join(name);
    let _ = fs::remove_dir_all(&d);
    fs::create_dir_all(&d).unwrap();
    d
}

/// Writes `lines` to `path`, last written `age` seconds before a fixed time.
fn write(path: &Path, lines: &[String], age: u64) {
    fs::create_dir_all(path.parent().unwrap()).unwrap();
    let mut body = lines.join("\n");
    body.push('\n');
    fs::write(path, body).unwrap();
    touch(path, age);
}

const BASE: u64 = 1_800_000_000;

fn touch(path: &Path, age: u64) {
    let at = SystemTime::UNIX_EPOCH + Duration::from_secs(BASE - age);
    File::options()
        .write(true)
        .open(path)
        .unwrap()
        .set_modified(at)
        .unwrap();
}

fn run(agent: Agent, log: &Path, current: &str) -> String {
    let out = Command::new("sh")
        .args([
            "-c",
            sessions::SCRIPT,
            "sh",
            sessions::agent_arg(agent),
            log.to_str().unwrap(),
            current,
        ])
        .current_dir(log.parent().unwrap())
        .output()
        .unwrap();
    assert!(out.status.success(), "{out:?}");
    // The hub fails a listing with anything on stderr ("unexpected output").
    assert!(
        out.stderr.is_empty(),
        "stderr: {}",
        String::from_utf8_lossy(&out.stderr)
    );
    String::from_utf8_lossy(&out.stdout).into_owned()
}

fn listed(agent: Agent, log: &Path, current: &str) -> Vec<Session> {
    let out = run(agent, log, current);
    match sessions::parse(&out) {
        Some(Listing::Sessions(s)) => s,
        other => panic!("{other:?} from {out}"),
    }
}

// ---- Claude Code records, in the key order Claude Code writes them

fn claude_user(text: &str) -> String {
    format!(
        r#"{{"parentUuid":null,"isSidechain":false,"userType":"external","cwd":"/work/website","sessionId":"{CURRENT}","version":"2.1.335","type":"user","message":{{"role":"user","content":{}}},"uuid":"u1"}}"#,
        serde_json::to_string(text).unwrap()
    )
}

fn claude_user_blocks(blocks: &str) -> String {
    format!(
        r#"{{"parentUuid":null,"isSidechain":false,"type":"user","message":{{"role":"user","content":{blocks}}},"uuid":"u2"}}"#
    )
}

fn claude_meta(text: &str) -> String {
    format!(
        r#"{{"parentUuid":null,"isSidechain":false,"type":"user","message":{{"role":"user","content":{}}},"isMeta":true,"uuid":"u0"}}"#,
        serde_json::to_string(text).unwrap()
    )
}

fn claude_said(text: &str) -> String {
    format!(
        r#"{{"parentUuid":"u1","isSidechain":false,"type":"assistant","message":{{"id":"msg_1","role":"assistant","content":[{{"type":"text","text":{}}}]}},"uuid":"a1"}}"#,
        serde_json::to_string(text).unwrap()
    )
}

fn custom_title(title: &str, session: &str) -> String {
    format!(
        r#"{{"type":"custom-title","customTitle":{},"sessionId":"{session}"}}"#,
        serde_json::to_string(title).unwrap()
    )
}

fn snapshot() -> String {
    r#"{"type":"file-history-snapshot","messageId":"m0","snapshot":{"trackedFileBackups":{}},"isSnapshotUpdate":false}"#.into()
}

/// A Claude Code project folder holding the current session's log.
fn claude_folder(name: &str) -> (PathBuf, PathBuf) {
    let dir = scratch(name).join("projects").join("-work-website");
    let current = dir.join(format!("{CURRENT}.jsonl"));
    write(&current, &[claude_user("The session in front")], 0);
    (dir, current)
}

#[test]
fn claude_sessions_come_newest_first_without_the_current_one() {
    let (dir, current) = claude_folder("claude-order");
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user("Oldest")],
        300,
    );
    write(
        &dir.join(format!("{}.jsonl", id(2))),
        &[claude_user("Newest")],
        10,
    );
    write(
        &dir.join(format!("{}.jsonl", id(3))),
        &[claude_user("Middle")],
        100,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.as_str()).collect::<Vec<_>>(),
        [id(2), id(3), id(1)]
    );
    assert_eq!(got[0].modified, BASE - 10);
    assert_eq!(got[0].first.as_deref(), Some("Newest"));
    assert!(got.iter().all(|s| s.id != CURRENT));
}

#[test]
fn a_renamed_session_shows_its_last_title() {
    let (dir, current) = claude_folder("claude-title");
    let other = id(7);
    write(
        &dir.join(format!("{other}.jsonl")),
        &[
            custom_title("first name", &other),
            snapshot(),
            claude_user("Fix the upload retry"),
            claude_said("Done."),
            custom_title("upload retry", &other),
        ],
        20,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(got[0].title.as_deref(), Some("upload retry"));
    assert_eq!(got[0].first.as_deref(), Some("Fix the upload retry"));
}

#[test]
fn a_title_written_only_at_the_start_of_a_long_log_is_found() {
    // A title record in the first 64 KiB, none in the last 64 KiB.
    let (dir, current) = claude_folder("claude-title-head");
    let other = id(8);
    let mut lines = vec![
        custom_title("pricing page", &other),
        claude_user("Draft the pricing page"),
    ];
    for _ in 0..200 {
        lines.push(claude_said(&"Working through the copy. ".repeat(40)));
    }
    write(&dir.join(format!("{other}.jsonl")), &lines, 20);
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got[0].title.as_deref(), Some("pricing page"));
}

#[test]
fn the_first_message_is_the_persons_own() {
    // Meta records, command wrappers and tool results are passed over.
    let (dir, current) = claude_folder("claude-first");
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[
            snapshot(),
            claude_meta(
                "Caveat: The messages below were generated by the user while running local commands.",
            ),
            claude_user(
                "<command-name>/model</command-name>\n<command-message>model</command-message>",
            ),
            claude_user("<local-command-stdout>Set model</local-command-stdout>"),
            claude_user("Add a health route\nwith a test"),
            claude_user("A later message"),
        ],
        10,
    );
    write(
        &dir.join(format!("{}.jsonl", id(2))),
        &[claude_user_blocks(
            r#"[{"type":"image","source":{"type":"base64","media_type":"image/png","data":"iVBORw0KGgo="}},{"type":"text","text":"What is on this screen?"}]"#,
        )],
        20,
    );
    write(
        &dir.join(format!("{}.jsonl", id(3))),
        &[claude_user_blocks(
            r#"[{"tool_use_id":"toolu_01","type":"tool_result","content":[{"type":"text","text":"tool output"}]}]"#,
        )],
        30,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got[0].first.as_deref(),
        Some("Add a health route with a test"),
        "one line"
    );
    assert_eq!(got[1].first.as_deref(), Some("What is on this screen?"));
    assert_eq!(
        got[2].first, None,
        "a tool result is not the person's message"
    );
}

#[test]
fn a_session_with_no_title_or_message_is_listed_untitled() {
    let (dir, current) = claude_folder("claude-untitled");
    write(&dir.join(format!("{}.jsonl", id(1))), &[snapshot()], 10);
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(
        (got[0].title.as_deref(), got[0].first.as_deref()),
        (None, None)
    );
}

#[test]
fn the_first_message_is_cut_to_200_bytes_and_decoded() {
    let (dir, current) = claude_folder("claude-cut");
    let long = format!("Quote \"this\" and é then {}", "word ".repeat(10_000));
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user(&long)],
        10,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    let first = got[0].first.clone().unwrap();
    assert!(
        first.starts_with("Quote \"this\" and é then word word"),
        "{first}"
    );
    assert!(first.len() <= 200, "{}", first.len());
    assert!(!first.contains('\u{fffd}'));
}

#[test]
fn a_cut_inside_a_character_or_an_escape_leaves_no_debris() {
    // 198 bytes of text, then a three-byte character the cut splits, and a
    // message whose cut lands inside a \u escape.
    let (dir, current) = claude_folder("claude-cut-char");
    let split = format!("{}€ tail", "x".repeat(198));
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user(&split)],
        10,
    );
    let escaped = format!(
        r#"{{"type":"user","message":{{"role":"user","content":"{}{}"}},"uuid":"u3"}}"#,
        "y".repeat(195),
        "\\u00e9\\u00e9"
    );
    write(&dir.join(format!("{}.jsonl", id(2))), &[escaped], 20);
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some("x".repeat(198).as_str()));
    assert_eq!(got[1].first.as_deref(), Some("y".repeat(195).as_str()));
}

#[test]
fn control_characters_in_a_title_are_dropped() {
    let (dir, current) = claude_folder("claude-controls");
    let other = id(1);
    write(
        &dir.join(format!("{other}.jsonl")),
        &[
            custom_title("api\u{1b}[31m red\ttab\u{7}", &other),
            claude_user("x"),
        ],
        10,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got[0].title.as_deref(), Some("api[31m red tab"));
}

#[test]
fn of_500_sessions_only_the_newest_20_are_listed() {
    let (dir, current) = claude_folder("claude-500");
    for i in 1..=500u32 {
        let other = id(i);
        write(
            &dir.join(format!("{other}.jsonl")),
            &[
                custom_title(&format!("session {i}"), &other),
                claude_user("x"),
            ],
            u64::from(i) * 10,
        );
    }
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got.len(), MAX);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        (1..=20).map(id).collect::<Vec<_>>()
    );
}

#[test]
fn only_session_files_are_listed_and_hostile_names_run_nothing() {
    let (dir, current) = claude_folder("claude-hostile");
    let marker = current.parent().unwrap().join("ran");
    let names = [
        "notes.jsonl".to_string(),
        "$(touch ran).jsonl".to_string(),
        "`touch ran`.jsonl".to_string(),
        "-rf.jsonl".to_string(),
        format!("{}\n{}.jsonl", id(5), id(6)),
        format!("{} .jsonl", id(9)),
        format!("agent-{}.jsonl", id(4)),
        format!("{}.jsonl.bak", id(3)),
    ];
    for n in &names {
        write(&dir.join(n), &[claude_user("not a session")], 10);
    }
    // A subagent's folder beside the logs.
    write(
        &dir.join(id(1))
            .join("subagents")
            .join(format!("{}.jsonl", id(2))),
        &[claude_user("a subagent")],
        5,
    );
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user("The real one")],
        20,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(1)]
    );
    assert!(!marker.exists(), "a file name ran as a command");
}

#[test]
fn a_huge_first_line_does_not_stop_the_listing() {
    // 3 MB on one line before the first message: the message lies past the
    // 64 KiB read, so the session is listed without one.
    let (dir, current) = claude_folder("claude-huge");
    let huge = format!(
        r#"{{"type":"attachment","data":"{}"}}"#,
        "A".repeat(3_000_000)
    );
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[huge, claude_user("Past the read")],
        10,
    );
    write(
        &dir.join(format!("{}.jsonl", id(2))),
        &[claude_user("Fine")],
        20,
    );
    let out = run(Agent::Claude, &current, CURRENT);
    assert!(out.len() < 8_000, "{} bytes printed", out.len());
    let Some(Listing::Sessions(got)) = sessions::parse(&out) else {
        panic!("{out}")
    };
    assert_eq!(got.len(), 2);
    assert_eq!(got[0].first, None);
    assert_eq!(got[1].first.as_deref(), Some("Fine"));
}

#[test]
fn a_current_log_that_is_gone_says_so() {
    let dir = scratch("claude-gone");
    let out = run(
        Agent::Claude,
        &dir.join(format!("{CURRENT}.jsonl")),
        CURRENT,
    );
    assert_eq!(sessions::parse(&out), Some(Listing::Missing));
}

// ---- Codex rollouts

fn meta(id: &str, cwd: &str) -> String {
    format!(
        r#"{{"timestamp":"2026-12-01T10:00:00.000Z","ordinal":0,"type":"session_meta","payload":{{"id":"{id}","timestamp":"2026-12-01T10:00:00.000Z","cwd":{},"originator":"codex-tui","cli_version":"0.173.0","source":"cli","base_instructions":{{"text":"{}"}}}}}}"#,
        serde_json::to_string(cwd).unwrap(),
        "Be helpful. ".repeat(200)
    )
}

fn agents_md() -> String {
    r##"{"timestamp":"2026-12-01T10:00:00.200Z","ordinal":2,"type":"response_item","payload":{"type":"message","role":"user","content":[{"type":"input_text","text":"# AGENTS.md instructions\n\n<INSTRUCTIONS>rules</INSTRUCTIONS>"}]}}"##.into()
}

fn codex_user(text: &str) -> String {
    format!(
        r#"{{"timestamp":"2026-12-01T10:00:01.100Z","ordinal":4,"type":"event_msg","payload":{{"type":"item_completed","thread_id":"th","turn_id":"turn1","item":{{"type":"UserMessage","id":"i1","content":[{{"type":"text","text":{},"text_elements":[]}}]}}}}}}"#,
        serde_json::to_string(text).unwrap()
    )
}

/// A Codex sessions tree; the current rollout is in `/work/api`.
fn codex_tree(name: &str) -> (PathBuf, PathBuf) {
    let root = scratch(name).join("codex").join("sessions");
    let current = root.join(format!(
        "2026/12/03/rollout-2026-12-03T10-00-00-{CURRENT}.jsonl"
    ));
    write(
        &current,
        &[
            meta(CURRENT, "/work/api"),
            codex_user("The session in front"),
        ],
        0,
    );
    (root, current)
}

fn rollout(root: &Path, day: &str, id: &str) -> PathBuf {
    root.join(format!(
        "2026/{day}/rollout-2026-{}T09-00-00-{id}.jsonl",
        day.replace('/', "-")
    ))
}

#[test]
fn codex_lists_rollouts_of_the_same_folder_only() {
    let (root, current) = codex_tree("codex-folder");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta(&id(1), "/work/api"),
            agents_md(),
            codex_user("Add a health route"),
        ],
        50,
    );
    write(
        &rollout(&root, "11/30", &id(2)),
        &[meta(&id(2), "/work/api"), codex_user("Older, same folder")],
        500,
    );
    write(
        &rollout(&root, "12/03", &id(3)),
        &[meta(&id(3), "/work/website"), codex_user("Another folder")],
        20,
    );
    write(
        &rollout(&root, "12/03", &id(4)),
        &[
            meta(&id(4), "/work/api/client"),
            codex_user("A child folder"),
        ],
        30,
    );
    write(
        &rollout(&root, "12/01", &id(5)),
        &[meta(&id(5), "/work/apiary"), codex_user("A longer name")],
        40,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(1), id(2)]
    );
    assert_eq!(
        got[0].first.as_deref(),
        Some("Add a health route"),
        "not the AGENTS.md record"
    );
    assert_eq!(got[0].title, None);
    assert_eq!(got[0].modified, BASE - 50);
}

#[test]
fn codex_lists_at_most_20() {
    let (root, current) = codex_tree("codex-many");
    for i in 1..=60u32 {
        write(
            &rollout(&root, "12/02", &id(i)),
            &[meta(&id(i), "/work/api"), codex_user("x")],
            u64::from(i) * 10,
        );
    }
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        (1..=20).map(id).collect::<Vec<_>>()
    );
}

#[test]
fn codex_ignores_files_that_are_not_rollouts() {
    let (root, current) = codex_tree("codex-names");
    let marker = current.parent().unwrap().join("ran");
    write(
        &root.join("2026/12/02/$(touch ran).jsonl"),
        &[meta(&id(1), "/work/api")],
        10,
    );
    write(
        &root.join(format!("2026/12/02/rollout-x-{}.jsonl.tmp", id(2))),
        &[meta(&id(2), "/work/api")],
        10,
    );
    write(
        &rollout(&root, "12/02", &id(3)),
        &[meta(&id(3), "/work/api"), codex_user("Real")],
        20,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(3)]
    );
    assert!(!marker.exists());
}

// ---- Codex titles: the session index, else the first message far in

/// One entry of Codex's `session_index.jsonl`, in the key order Codex writes.
fn index_entry(id: &str, name: &str) -> String {
    format!(
        r#"{{"id":"{id}","thread_name":{},"updated_at":"2026-12-02T10:00:00.000000000Z"}}"#,
        serde_json::to_string(name).unwrap()
    )
}

/// The Codex home's `session_index.jsonl` beside `root` (its `sessions`).
fn write_index(root: &Path, lines: &[String]) {
    let path = root.parent().unwrap().join("session_index.jsonl");
    write(&path, lines, 0);
}

/// Instruction records Codex writes before the first user message, about
/// `bytes` long in all.
fn preamble(bytes: usize) -> Vec<String> {
    let chunk = "Follow the house rules for the api folder. ".repeat(200);
    (0..bytes.div_ceil(chunk.len()))
        .map(|i| {
            format!(
                r#"{{"timestamp":"2026-12-01T10:00:00.300Z","ordinal":{},"type":"response_item","payload":{{"type":"message","role":"developer","content":[{{"type":"input_text","text":"{chunk}"}}]}}}}"#,
                i + 3
            )
        })
        .collect()
}

#[test]
fn a_codex_title_comes_from_the_session_index() {
    // The last entry for a session wins; the current session's and other
    // sessions' entries name nobody listed.
    let (root, current) = codex_tree("codex-index");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[meta(&id(1), "/work/api"), codex_user("Add a health route")],
        50,
    );
    write(
        &rollout(&root, "12/02", &id(2)),
        &[meta(&id(2), "/work/api"), codex_user("Tidy the readme")],
        60,
    );
    write_index(
        &root,
        &[
            index_entry(&id(1), "Health route"),
            index_entry(CURRENT, "The one in front"),
            index_entry(&id(9), "Elsewhere"),
            index_entry(&id(1), "Health route and tests"),
        ],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(1), id(2)]
    );
    assert_eq!(got[0].title.as_deref(), Some("Health route and tests"));
    assert_eq!(got[1].title, None);
    assert_eq!(got[1].first.as_deref(), Some("Tidy the readme"));
}

#[test]
fn a_codex_session_without_an_index_entry_shows_its_first_message_far_in() {
    // Codex writes its instructions first: the person's message sits some
    // 200 KiB into the rollout, past the 64 KiB a Claude Code log is read.
    let (root, current) = codex_tree("codex-far");
    let mut lines = vec![meta(&id(1), "/work/api")];
    lines.extend(preamble(230 * 1024));
    lines.push(codex_user("Rename the upload handler"));
    write(&rollout(&root, "12/02", &id(1)), &lines, 50);
    write_index(&root, &[index_entry(&id(7), "Another session")]);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(got[0].title, None);
    assert_eq!(got[0].first.as_deref(), Some("Rename the upload handler"));
}

#[test]
fn a_codex_first_message_past_the_bound_stays_untitled() {
    let (root, current) = codex_tree("codex-past");
    let mut lines = vec![meta(&id(1), "/work/api")];
    lines.extend(preamble(sessions::CODEX_FIRST_READ + 16 * 1024));
    lines.push(codex_user("Too far in"));
    write(&rollout(&root, "12/02", &id(1)), &lines, 50);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(
        (got[0].title.as_deref(), got[0].first.as_deref()),
        (None, None)
    );
}

#[test]
fn a_malformed_index_line_is_skipped() {
    // A line cut mid-write, one that is not JSON, and one that names the
    // session only inside another's title: the whole entry before them wins.
    let (root, current) = codex_tree("codex-index-bad");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta(&id(1), "/work/api"),
            codex_user("Draft the pricing page"),
        ],
        50,
    );
    write_index(
        &root,
        &[
            index_entry(&id(1), "Pricing page"),
            format!(r#"{{"id":"{}","thread_name":"Half writ"#, id(1)),
            "not json at all".to_string(),
            index_entry(
                &id(8),
                &format!(r#"{{"id":"{}","thread_name":"Hijack"}}"#, id(1)),
            ),
            format!(r#"{{"id":"{}","thread_name":42}}"#, id(1)),
        ],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(got[0].title.as_deref(), Some("Pricing page"));
}

// ---- the parser

#[test]
fn the_parser_wants_the_scripts_end() {
    let a = id(1);
    assert_eq!(
        sessions::parse(&format!("session {a} 100\nfirst Hi\n")),
        None,
        "cut off"
    );
    assert_eq!(sessions::parse(""), None);
    assert_eq!(
        sessions::parse(&format!("session {a} 100\nfirst Hi\nend\n")),
        Some(Listing::Sessions(vec![Session {
            id: a.clone(),
            modified: 100,
            title: None,
            first: Some("Hi".into()),
        }]))
    );
}

#[test]
fn the_parser_drops_what_is_not_a_session() {
    let a = id(1);
    let out = format!(
        "title before any session\nsession not-an-id 5\nfirst for the bad one\nsession {a} x\nsession {a} 7\ntitle  \nfirst   \nsession {CURRENT} 9 extra\nnoise\nend\n"
    );
    let Some(Listing::Sessions(got)) = sessions::parse(&out) else {
        panic!()
    };
    assert_eq!(got.len(), 2);
    assert_eq!(got[0].id, CURRENT);
    assert_eq!(
        got[1],
        Session {
            id: a,
            modified: 7,
            title: None,
            first: None
        }
    );
}

#[test]
fn the_parser_keeps_20_newest_first() {
    let mut out = String::new();
    for i in 1..=30u32 {
        out.push_str(&format!("session {} {}\n", id(i), i));
    }
    out.push_str("end\n");
    let Some(Listing::Sessions(got)) = sessions::parse(&out) else {
        panic!()
    };
    assert_eq!(got.len(), MAX);
    assert_eq!(got[0].modified, 30);
    assert_eq!(got[19].modified, 11);
}

#[test]
fn session_ids_and_the_resume_text() {
    assert!(sessions::is_session_id(CURRENT));
    assert!(sessions::is_session_id(
        "01a23cd1-99a7-7d22-bf3b-a10ff67699bb"
    ));
    assert!(!sessions::is_session_id(""));
    assert!(!sessions::is_session_id(
        "aaaaaaaa-1111-4111-8111-11111111111"
    ));
    assert!(!sessions::is_session_id(
        "aaaaaaaa-1111-4111-8111-11111111111\n"
    ));
    assert!(!sessions::is_session_id(
        "AAAAAAAA-1111-4111-8111-111111111111"
    ));
    assert!(!sessions::is_session_id(
        "aaaaaaaa-1111-4111-8111-11111111111;"
    ));
    assert_eq!(
        sessions::resume(CURRENT).as_deref(),
        Some(format!("/resume {CURRENT}").as_str())
    );
    assert_eq!(sessions::resume("x; rm -rf ."), None);
}

#[test]
fn claude_excludes_symlinks_and_logs_from_another_folder() {
    let (dir, current) = claude_folder("claude-real-same-folder");
    let other = dir.parent().unwrap().join("elsewhere.jsonl");
    write(&other, &[claude_user("Linked log")], 1);
    std::os::unix::fs::symlink(&other, dir.join(format!("{}.jsonl", id(1)))).unwrap();
    write(
        &dir.join(format!("{}.jsonl", id(2))),
        &[claude_user("Another folder").replace("/work/website", "/work/docs")],
        2,
    );
    write(
        &dir.join(format!("{}.jsonl", id(3))),
        &[claude_user("Same folder")],
        3,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got.into_iter().map(|s| s.id).collect::<Vec<_>>(), [id(3)]);
}

#[test]
fn codex_ignores_a_symlinked_index_and_mismatched_metadata() {
    let (root, current) = codex_tree("codex-real-index");
    let index = root.parent().unwrap().join("index-copy.jsonl");
    write(&index, &[index_entry(&id(1), "Linked title")], 0);
    std::os::unix::fs::symlink(&index, root.parent().unwrap().join("session_index.jsonl")).unwrap();
    for (file_id, meta_id) in [(1, 1), (2, 3)] {
        write(
            &rollout(&root, "12/02", &id(file_id)),
            &[meta(&id(meta_id), "/work/api"), codex_user("Real message")],
            u64::from(file_id),
        );
    }
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got.len(), 1);
    assert_eq!(got[0].id, id(1));
    assert_eq!(got[0].title, None);
    assert_eq!(got[0].first.as_deref(), Some("Real message"));
}

#[test]
fn codex_filters_the_folder_before_cutting_off_newer_rollouts() {
    let (root, current) = codex_tree("codex-filter-before-cutoff");
    for i in 1..=201 {
        write(
            &rollout(&root, "12/02", &id(i)),
            &[meta(&id(i), "/work/docs")],
            i.into(),
        );
    }
    write(
        &rollout(&root, "12/02", &id(202)),
        &[meta(&id(202), "/work/api"), codex_user("Same folder")],
        202,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got.into_iter().map(|s| s.id).collect::<Vec<_>>(), [id(202)]);
}

#[test]
fn rejects_ids_with_dashes_outside_uuid_separators() {
    let malformed = "-aaaaaaa-1111-4111-8111-111111111111";
    let (dir, current) = claude_folder("claude-uuid");
    write(
        &dir.join(format!("{malformed}.jsonl")),
        &[claude_user("Ignore")],
        1,
    );
    let out = run(Agent::Claude, &current, CURRENT);
    assert!(!sessions::is_session_id(malformed));
    assert!(!out.contains(malformed));
}

#[test]
fn a_search_only_folder_fails_instead_of_listing_empty() {
    use std::os::unix::fs::PermissionsExt;
    let (dir, current) = claude_folder("claude-search-only");
    fs::set_permissions(&dir, fs::Permissions::from_mode(0o111)).unwrap();
    let out = Command::new("sh")
        .args([
            "-c",
            sessions::SCRIPT,
            "sh",
            "claude",
            current.to_str().unwrap(),
            CURRENT,
        ])
        .output()
        .unwrap();
    fs::set_permissions(&dir, fs::Permissions::from_mode(0o755)).unwrap();
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn an_unreadable_current_log_is_not_missing() {
    use std::os::unix::fs::PermissionsExt;
    let (_, current) = claude_folder("claude-unreadable");
    fs::set_permissions(&current, fs::Permissions::from_mode(0o000)).unwrap();
    let out = Command::new("sh")
        .args([
            "-c",
            sessions::SCRIPT,
            "sh",
            "claude",
            current.to_str().unwrap(),
            CURRENT,
        ])
        .output()
        .unwrap();
    assert_ne!(
        sessions::parse(&String::from_utf8_lossy(&out.stdout)),
        Some(Listing::Missing)
    );
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn a_malformed_index_record_falls_back_to_the_real_message() {
    let (root, current) = codex_tree("codex-index-invalid");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta(&id(1), "/work/api"),
            codex_user("Draft the pricing page"),
        ],
        50,
    );
    write_index(
        &root,
        &[format!(
            r#"{{"id":"{}","thread_name":"Invalid", broken}}"#,
            id(1)
        )],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got[0].title, None);
    assert_eq!(got[0].first.as_deref(), Some("Draft the pricing page"));
}

#[test]
fn wrappers_do_not_hide_the_first_real_message() {
    let (dir, current) = claude_folder("claude-many-wrappers");
    let mut records = vec![claude_user("<local-command-stdout>Output</local-command-stdout>"); 6];
    records.push(claude_user("<div> renders incorrectly"));
    write(&dir.join(format!("{}.jsonl", id(1))), &records, 1);
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some("<div> renders incorrectly"));
}

#[test]
fn invalid_mtimes_sort_after_valid_dates() {
    let out = format!(
        "session {} {}\nsession {} {BASE}\nend\n",
        id(1),
        u64::MAX,
        id(2)
    );
    let Some(Listing::Sessions(got)) = sessions::parse(&out) else {
        panic!("{out}")
    };
    assert_eq!(got[0].id, id(2));
    assert_eq!(got[1].modified, 0);
}

fn tool_shim(dir: &Path, tool: &str, body: &str) {
    use std::os::unix::fs::PermissionsExt;
    let path = dir.join(tool);
    fs::write(&path, format!("#!/bin/sh\n{body}\n")).unwrap();
    fs::set_permissions(path, fs::Permissions::from_mode(0o755)).unwrap();
}

fn run_with_tools(agent: Agent, current: &Path, tools: &Path) -> std::process::Output {
    let path = std::env::join_paths(
        std::iter::once(tools.to_path_buf())
            .chain(std::env::split_paths(&std::env::var_os("PATH").unwrap())),
    )
    .unwrap();
    Command::new("sh")
        .args([
            "-c",
            sessions::SCRIPT,
            "sh",
            sessions::agent_arg(agent),
            current.to_str().unwrap(),
            CURRENT,
        ])
        .env("PATH", path)
        .current_dir(tools)
        .output()
        .unwrap()
}

#[test]
fn the_codex_index_is_read_once_for_the_whole_listing() {
    let (root, current) = codex_tree("codex-index-once");
    let tools = root.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    for tool in ["tail", "dd"] {
        tool_shim(
            &tools,
            tool,
            &format!(
                r#"
for arg; do
    case $arg in */session_index.jsonl) echo read >> index-reads; break;; esac
done
exec /usr/bin/{tool} "$@"
"#
            ),
        );
    }
    let entries: Vec<_> = (1..=3)
        .map(|i| {
            write(
                &rollout(&root, "12/02", &id(i)),
                &[meta(&id(i), "/work/api")],
                i.into(),
            );
            index_entry(&id(i), "Title from the index")
        })
        .collect();
    write_index(&root, &entries);
    let out = run_with_tools(Agent::Codex, &current, &tools);
    assert!(out.status.success(), "{out:?}");
    assert!(out.stderr.is_empty(), "{out:?}");
    let Some(Listing::Sessions(got)) = sessions::parse(&String::from_utf8_lossy(&out.stdout))
    else {
        panic!("{out:?}")
    };
    assert_eq!(got.len(), 3);
    assert!(
        got.iter()
            .all(|s| s.title.as_deref() == Some("Title from the index"))
    );
    assert_eq!(
        fs::read_to_string(tools.join("index-reads")).unwrap(),
        "read\n"
    );
}

#[test]
fn a_candidate_removed_after_enumeration_is_a_listing_failure() {
    let (dir, current) = claude_folder("claude-disappeared");
    let tools = dir.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    let candidate = dir.join(format!("{}.jsonl", id(1)));
    write(&candidate, &[claude_user("Disappearing log")], 1);
    fs::write(
        tools.join("vanishes"),
        candidate.as_os_str().as_encoded_bytes(),
    )
    .unwrap();
    for tool in ["ls", "find"] {
        tool_shim(
            &tools,
            tool,
            &format!(
                r#"
/usr/bin/{tool} "$@" > found || exit
rm -f -- "$(cat vanishes)"
cat found
"#
            ),
        );
    }
    let out = run_with_tools(Agent::Claude, &current, &tools);
    assert!(!candidate.exists());
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn an_awk_that_stops_at_the_first_nul_is_a_listing_failure() {
    let (dir, current) = claude_folder("claude-nul-awk");
    let tools = dir.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    for i in 1..=2 {
        write(
            &dir.join(format!("{}.jsonl", id(i))),
            &[claude_user("Listed log")],
            i.into(),
        );
    }
    // BusyBox awk ends its input at the first NUL byte: of the
    // NUL-separated file list it reads one name and exits 0.
    tool_shim(
        &tools,
        "awk",
        r#"
case $1 in
    *'RS = "\0"'*) /usr/bin/head -z -n 1 "$2" | /usr/bin/awk "$1"; exit;;
esac
exec /usr/bin/awk "$@""#,
    );
    let out = run_with_tools(Agent::Claude, &current, &tools);
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn a_short_read_split_on_blank_lines_is_a_listing_failure() {
    let (dir, current) = claude_folder("claude-blank-line-awk");
    let tools = dir.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    // The newest name holds two blank lines, so a short read gives as many
    // lines as the list has names.
    write(
        &dir.join("a\n\nb\n\nc.jsonl"),
        &[claude_user("Odd name")],
        0,
    );
    touch(&current, 50);
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user("Listed log")],
        100,
    );
    // BusyBox awk takes "\0" as an empty RS, records split on blank lines,
    // and its input ends at the first NUL byte.
    tool_shim(
        &tools,
        "awk",
        r#"
case $1 in
    *'RS = "\0"'*)
        /usr/bin/head -z -n 1 "$2" | /usr/bin/tr -d '\000' |
            /usr/bin/awk 'BEGIN { RS = "" } { gsub(/\\/, "\\0134"); gsub(/\n/, "\\0012"); print }'
        exit;;
esac
exec /usr/bin/awk "$@""#,
    );
    let out = run_with_tools(Agent::Claude, &current, &tools);
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn an_awk_that_escapes_a_backslash_wrongly_is_a_listing_failure() {
    let (dir, current) = claude_folder("claude-escape-awk");
    let tools = dir.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user("Listed log")],
        100,
    );
    // Every record read, but a backslash left as itself.
    tool_shim(
        &tools,
        "awk",
        r#"
case $1 in
    *'RS = "\0"'*) /usr/bin/awk "$@" | /usr/bin/sed 's/\\0134/\\/g'; exit;;
esac
exec /usr/bin/awk "$@""#,
    );
    let out = run_with_tools(Agent::Claude, &current, &tools);
    assert!(!out.status.success() || !out.stderr.is_empty(), "{out:?}");
}

#[test]
fn the_codex_read_budget_includes_the_index_and_rollout_headers() {
    let (root, current) = codex_tree("codex-byte-budget");
    let tools = root.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    tool_shim(
        &tools,
        "dd",
        r#"
temp=$(mktemp) || exit 1
trap 'rm -f -- "$temp"' EXIT
/usr/bin/dd "$@" > "$temp" || exit 1
wc -c < "$temp" >> bytes-read
cat "$temp"
"#,
    );
    write_index(&root, &["x".repeat(1_048_576)]);
    let intro = preamble(499_000);
    for i in 1..=20 {
        let session = id(i);
        let mut records = vec![meta(&session, "/work/api")];
        records.extend(intro.iter().cloned());
        records.push(codex_user("Near the end of the read window"));
        write(&rollout(&root, "12/02", &session), &records, i.into());
    }
    let out = run_with_tools(Agent::Codex, &current, &tools);
    assert!(out.status.success(), "{out:?}");
    assert!(out.stderr.is_empty(), "{out:?}");
    assert_eq!(
        sessions::parse(&String::from_utf8_lossy(&out.stdout)),
        Some(Listing::Cut)
    );
    let bytes = fs::read_to_string(tools.join("bytes-read")).unwrap();
    assert_eq!(
        bytes
            .lines()
            .map(|n| n.trim().parse::<usize>().unwrap())
            .sum::<usize>(),
        10 * 1024 * 1024
    );
}

#[test]
fn a_long_user_paste_starts_with_the_message_instead_of_its_transport_tag() {
    let (dir, current) = claude_folder("claude-long-paste");
    let message = format!("Fix the upload retry. {}", "Keep the details. ".repeat(20));
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user(&format!(
            "<pasted_content id=\"1\">{message}</pasted_content>"
        ))],
        1,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert!(
        got[0]
            .first
            .as_deref()
            .is_some_and(|first| first.starts_with("Fix the upload retry."))
    );
}

// ---- Fix round (Codex 285)

/// A Codex developer record of exactly `len` bytes, newline not counted.
fn filler(len: usize) -> String {
    let head = r#"{"timestamp":"2026-12-01T10:00:00.300Z","type":"response_item","payload":{"type":"message","role":"developer","content":[{"type":"input_text","text":""#;
    let tail = r#""}]}}"#;
    format!("{head}{}{tail}", "f".repeat(len - head.len() - tail.len()))
}

/// A rollout's records whose first user message text starts at byte `at`.
fn message_at(session: &str, at: usize, text: &str) -> Vec<String> {
    let header = meta(session, "/work/api");
    let user = codex_user(text);
    let key = r#""text":""#;
    let prefix = user.find(key).unwrap() + key.len();
    let fill = at - (header.len() + 1) - 1 - prefix;
    vec![header, filler(fill), user]
}

#[test]
fn a_newline_and_digits_in_a_folder_name_resolve_to_the_real_rollout() {
    // A newline followed by a digit must not decode as one octal escape:
    // "02\n3" would otherwise become "02S", where a decoy waits.
    let (root, current) = codex_tree("codex-newline-digits");
    let name = format!("rollout-2026-12-02T09-00-00-{}.jsonl", id(1));
    write(
        &root.join("2026/12/02\n3").join(&name),
        &[meta(&id(1), "/work/api"), codex_user("Real message")],
        10,
    );
    write(
        &root.join("2026/12/02S").join(&name),
        &[meta(&id(1), "/work/docs"), codex_user("Decoy")],
        20,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(1)]
    );
    assert_eq!(got[0].first.as_deref(), Some("Real message"));
}

/// A session header with another object before its payload.
fn meta_beside(other: (&str, &str), session: &str, cwd: &str) -> String {
    format!(
        r#"{{"timestamp":"2026-12-01T10:00:00.000Z","type":"session_meta","git":{{"id":"{}","cwd":"{}"}},"payload":{{"id":"{session}","cwd":"{cwd}","base_instructions":{{"text":"Be helpful."}}}}}}"#,
        other.0, other.1
    )
}

#[test]
fn codex_reads_the_id_and_folder_from_the_payload_only() {
    let (root, current) = codex_tree("codex-payload-only");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta_beside((&id(1), "/work/api"), &id(1), "/work/docs"),
            codex_user("Another folder"),
        ],
        10,
    );
    write(
        &rollout(&root, "12/02", &id(2)),
        &[
            meta_beside((&id(9), "/work/docs"), &id(2), "/work/api"),
            codex_user("Same folder"),
        ],
        20,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.id.clone()).collect::<Vec<_>>(),
        [id(2)]
    );
    assert_eq!(got[0].first.as_deref(), Some("Same folder"));
}

#[test]
fn a_codex_title_of_only_unicode_spaces_falls_back_to_the_first_message() {
    let (root, current) = codex_tree("codex-index-unicode-blank");
    for (i, text) in [(1, "Draft the pricing page"), (2, "Tidy the readme")] {
        write(
            &rollout(&root, "12/02", &id(i)),
            &[meta(&id(i), "/work/api"), codex_user(text)],
            i.into(),
        );
    }
    write_index(
        &root,
        &[
            index_entry(&id(1), "\u{a0}"),
            format!(
                r#"{{"id":"{}","thread_name":"   ","updated_at":"2026-12-02T10:00:00Z"}}"#,
                id(2)
            ),
        ],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.title.as_deref(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [
            (None, Some("Draft the pricing page")),
            (None, Some("Tidy the readme"))
        ]
    );
}

#[test]
fn a_command_wrapper_block_before_the_persons_text_is_passed_over() {
    let (dir, current) = claude_folder("claude-wrapper-block");
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user_blocks(
            r#"[{"type":"text","text":"<command-name>/model</command-name>"},{"type":"text","text":"Add a health route"}]"#,
        )],
        10,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some("Add a health route"));
}

#[test]
fn a_claude_title_record_matches_in_any_key_order_and_spacing() {
    let (dir, current) = claude_folder("claude-title-order");
    for (i, record) in [
        (
            1,
            format!(
                r#"{{ "sessionId": "{}", "customTitle": "upload retry", "type": "custom-title" }}"#,
                id(1)
            ),
        ),
        (
            2,
            format!(
                r#"{{"customTitle":"pricing page","type":"custom-title","sessionId":"{}"}}"#,
                id(2)
            ),
        ),
    ] {
        write(
            &dir.join(format!("{}.jsonl", id(i))),
            &[claude_user("x"), record],
            i.into(),
        );
    }
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.title.as_deref()).collect::<Vec<_>>(),
        [Some("upload retry"), Some("pricing page")]
    );
}

#[test]
fn a_first_message_cut_by_the_header_probe_is_read_to_its_end() {
    // The first 8 KiB end ten bytes into the message: the label is not
    // "Rename the".
    let (root, current) = codex_tree("codex-probe-boundary");
    let text = "Rename the upload handler and keep its tests";
    write(
        &rollout(&root, "12/02", &id(1)),
        &message_at(&id(1), 8192 - 10, text),
        10,
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some(text));
}

#[test]
fn a_first_message_cut_by_the_budget_makes_the_listing_cut() {
    // The index and 17 untitled rollouts leave the last rollout a budget
    // that ends ten bytes into its first message: no row with a shortened
    // label, the sheet says the output was cut.
    let (root, current) = codex_tree("codex-budget-boundary");
    write_index(&root, &["x".repeat(1_048_576)]);
    let far = sessions::CODEX_FIRST_READ;
    let mut untitled = vec![meta(&id(1), "/work/api")];
    untitled.extend(preamble(far + 16 * 1024));
    for i in 1..=17 {
        untitled[0] = meta(&id(i), "/work/api");
        write(&rollout(&root, "12/02", &id(i)), &untitled, i.into());
    }
    let header = usize::try_from(fs::metadata(&current).unwrap().len()).unwrap();
    let left = 10 * 1024 * 1024 - 1_048_576 - header - 17 * far;
    write(
        &rollout(&root, "12/01", &id(18)),
        &message_at(&id(18), left - 10, "Rename the upload handler"),
        100,
    );
    let out = run(Agent::Codex, &current, CURRENT);
    assert_eq!(sessions::parse(&out), Some(Listing::Cut), "{out}");
}

#[test]
fn the_sort_spills_into_the_scripts_own_scratch_folder() {
    let (dir, current) = claude_folder("claude-sort-scratch");
    let tools = dir.parent().unwrap().join("tools");
    fs::create_dir(&tools).unwrap();
    tool_shim(
        &tools,
        "sort",
        r#"
prev=
for arg; do
    if [ "$prev" = -T ] && [ -d "$arg" ]; then printf '%s' "$arg" > sort-scratch; fi
    prev=$arg
done
exec /usr/bin/sort "$@"
"#,
    );
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[claude_user("Listed")],
        1,
    );
    let out = run_with_tools(Agent::Claude, &current, &tools);
    assert!(out.status.success(), "{out:?}");
    assert!(out.stderr.is_empty(), "{out:?}");
    let scratch = fs::read_to_string(tools.join("sort-scratch")).expect("sort -T <folder>");
    assert!(
        !Path::new(&scratch).exists(),
        "the script's temporary folder, removed at exit: {scratch}"
    );
}

// ---- Fix round (Claude 289c)

#[test]
fn a_claude_folder_with_another_session_lists_without_a_warning() {
    // Every candidate's title read runs the record pattern; gawk 5 warned
    // on it, and the hub fails a listing with stderr.
    let (dir, current) = claude_folder("claude-no-warning");
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[
            claude_user("Add a health route"),
            custom_title("health route", &id(1)),
        ],
        10,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.title.as_deref(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [(Some("health route"), Some("Add a health route"))]
    );
}

#[test]
fn a_codex_listing_with_a_session_index_lists_without_a_warning() {
    let (root, current) = codex_tree("codex-index-no-warning");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[meta(&id(1), "/work/api"), codex_user("Add a health route")],
        10,
    );
    write_index(&root, &[index_entry(&id(1), "Health route")]);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter().map(|s| s.title.as_deref()).collect::<Vec<_>>(),
        [Some("Health route")]
    );
}

#[test]
fn a_wrapper_cut_by_the_header_probe_still_leads_to_the_real_message() {
    // The first 8 KiB end ten bytes into a wrapper message; the person's
    // own message lies some 20 KB further on, within the 512 KiB read.
    let (root, current) = codex_tree("codex-probe-wrapper");
    let mut lines = message_at(
        &id(1),
        8192 - 10,
        "<environment_context>\n  <cwd>/work/api</cwd>\n</environment_context>",
    );
    lines.push(filler(20_000));
    lines.push(codex_user("Real first message"));
    write(&rollout(&root, "12/02", &id(1)), &lines, 10);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some("Real first message"));
}

// ---- Last round (Codex 289)

/// A Codex user message record with only the fields the listing reads.
fn codex_user_bare(text: &str) -> String {
    format!(
        r#"{{"type":"event_msg","payload":{{"type":"item_completed","item":{{"type":"UserMessage","content":[{{"type":"text","text":{}}}]}}}}}}"#,
        serde_json::to_string(text).unwrap()
    )
}

/// A rollout where a read ends ten bytes into a wrapper message at `cut`,
/// and the person's `text` starts in the 256 bytes after the cut.
fn wrapper_cut_at(session: &str, cut: usize, text: &str) -> Vec<String> {
    let header = meta(session, "/work/api");
    let wrapper = codex_user_bare("<environment_context></environment_context>");
    let key = r#""text":""#;
    let prefix = wrapper.find(key).unwrap() + key.len();
    let fill = cut - 10 - (header.len() + 1) - 1 - prefix;
    let lines = vec![header, filler(fill), wrapper, codex_user_bare(text)];
    let body = lines.join("\n");
    let start = body.rfind(key).unwrap() + key.len();
    assert!(
        start > cut && start < cut + 256,
        "the message starts at {start}, within the 256 bytes after {cut}"
    );
    lines
}

#[test]
fn a_message_starting_after_a_wrapper_the_probe_cut_is_read_on_not_cut() {
    // The probe ends inside a wrapper that ends within the next 256 bytes;
    // the person's message starts there and runs past them. It was not
    // within the probe, so the 512 KiB read follows, not a "cut" listing.
    let (root, current) = codex_tree("codex-probe-wrapper-then-message");
    let text = format!(
        "Rename the upload handler{}",
        " and keep its tests".repeat(7)
    );
    let lines = wrapper_cut_at(&id(1), 8192, &text);
    let start = lines.join("\n").rfind(&text[..20]).unwrap();
    assert!(start + text.len() > 8192 + 256, "runs past the 256 bytes");
    write(&rollout(&root, "12/02", &id(1)), &lines, 10);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(got[0].first.as_deref(), Some(text.as_str()));
}

#[test]
fn a_message_starting_past_the_512_kib_read_is_not_the_label() {
    // The 512 KiB read ends inside a wrapper; the message after it starts
    // beyond the read, outside D3's window: the row stays untitled.
    let (root, current) = codex_tree("codex-far-wrapper-then-message");
    let lines = wrapper_cut_at(&id(1), sessions::CODEX_FIRST_READ, "Beyond the window");
    write(&rollout(&root, "12/02", &id(1)), &lines, 10);
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.id.clone(), s.title.as_deref(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [(id(1), None, None)]
    );
}

#[test]
fn a_codex_title_of_an_escaped_space_falls_back_to_the_first_message() {
    let (root, current) = codex_tree("codex-index-escaped-space");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta(&id(1), "/work/api"),
            codex_user("Draft the pricing page"),
        ],
        10,
    );
    write_index(
        &root,
        &[format!(
            r#"{{"id":"{}","thread_name":"{}","updated_at":"2026-12-02T10:00:00Z"}}"#,
            id(1),
            // The six characters of the escape, not a space.
            concat!("\\", "u", "0020")
        )],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.title.as_deref(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [(None, Some("Draft the pricing page"))]
    );
}

#[test]
fn a_whole_character_that_ends_the_title_excerpt_keeps_the_title() {
    // 198 spaces and a two-byte character fill the 200 bytes exactly. The
    // character is whole, so the title stands.
    let (root, current) = codex_tree("codex-index-whole-last-character");
    write(
        &rollout(&root, "12/02", &id(1)),
        &[
            meta(&id(1), "/work/api"),
            codex_user("Draft the pricing page"),
        ],
        10,
    );
    write_index(
        &root,
        &[index_entry(&id(1), &format!("{}é", " ".repeat(198)))],
    );
    let got = listed(Agent::Codex, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.title.as_deref(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [(Some("é"), None)]
    );
}

#[test]
fn only_direct_text_blocks_of_the_content_array_are_read() {
    // After the wrapper block the scan stays inside `content`: a sibling
    // field and a text object nested in another block are not the message.
    let (dir, current) = claude_folder("claude-content-bounds");
    write(
        &dir.join(format!("{}.jsonl", id(1))),
        &[r#"{"parentUuid":null,"isSidechain":false,"type":"user","message":{"role":"user","content":[{"type":"text","text":"<command-name>/model</command-name>"}],"extra":{"type":"text","text":"wrong"}},"uuid":"u2"}"#.to_string()],
        10,
    );
    write(
        &dir.join(format!("{}.jsonl", id(2))),
        &[claude_user_blocks(
            r#"[{"type":"document","source":{"type":"text","text":"nested"}},{"type":"text","text":"Add a health route"}]"#,
        )],
        20,
    );
    let got = listed(Agent::Claude, &current, CURRENT);
    assert_eq!(
        got.iter()
            .map(|s| (s.id.clone(), s.first.as_deref()))
            .collect::<Vec<_>>(),
        [(id(1), None), (id(2), Some("Add a health route"))]
    );
}

#[test]
fn a_message_after_a_cut_wrapper_in_a_file_that_ends_there_is_the_label() {
    // The probe ends inside a wrapper; the person's message starts and the
    // file ends within the next 256 bytes, with or without a last newline.
    // No 512 KiB read follows, so the message is found in what was read.
    for (i, newline) in [(1, true), (2, false)] {
        let (root, current) = codex_tree(&format!("codex-probe-wrapper-file-end-{i}"));
        let lines = wrapper_cut_at(&id(1), 8192, "Fix the login bug");
        let path = rollout(&root, "12/02", &id(1));
        write(&path, &lines, 10);
        if !newline {
            fs::write(&path, lines.join("\n")).unwrap();
            touch(&path, 10);
        }
        assert!(fs::metadata(&path).unwrap().len() < 8192 + 256);
        let got = listed(Agent::Codex, &current, CURRENT);
        assert_eq!(
            got[0].first.as_deref(),
            Some("Fix the login bug"),
            "newline: {newline}"
        );
    }
}
