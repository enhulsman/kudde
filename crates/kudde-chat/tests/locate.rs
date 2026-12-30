//! Which log belongs to a terminal, from what the desk reports.

use kudde_chat::Agent;
use kudde_chat::locate::{self, EmptyGuard, Lookup, Probe};
use std::fs::{self, File, FileTimes};
use std::path::PathBuf;
use std::process::Command;
use std::time::{Duration, UNIX_EPOCH};

fn claude_probe(
    session: &str,
    start: Option<u64>,
    proc_start: Option<u64>,
    logs: &[&str],
) -> Probe {
    Probe {
        name: "claude".into(),
        claude_session: Some(session.into()),
        claude_start: start,
        proc_start,
        claude_logs: logs.iter().map(|s| s.to_string()).collect(),
        codex_open: vec![],
        complete: true,
    }
}

const SID: &str = "aaaaaaaa-1111-4111-8111-111111111111";
const PIDFILE: &str = r#"{"pid":4242,"sessionId":"aaaaaaaa-1111-4111-8111-111111111111","cwd":"/work/website","procStart":9001,"version":"2.1.323","kind":"interactive"}"#;

#[test]
fn claude_log_comes_from_the_pid_file() {
    let p = claude_probe(
        SID,
        Some(9001),
        Some(9001),
        &["/u/.claude/projects/-work-website/aaaaaaaa-1111-4111-8111-111111111111.jsonl"],
    );
    assert_eq!(
        locate::decide(&p),
        Lookup::Found {
            path: "/u/.claude/projects/-work-website/aaaaaaaa-1111-4111-8111-111111111111.jsonl"
                .into(),
            session: SID.into(),
        }
    );
}

#[test]
fn a_reused_pid_does_not_match() {
    // The file names a process that started at another time: a stale file whose
    // pid now belongs to someone else.
    let p = claude_probe(SID, Some(9001), Some(1234), &["/x/a.jsonl"]);
    assert_eq!(locate::decide(&p), Lookup::Missed("process start differs"));
    let p = claude_probe(SID, None, Some(1234), &["/x/a.jsonl"]);
    assert_eq!(locate::decide(&p), Lookup::Missed("process start differs"));
}

#[test]
fn a_session_with_no_log_yet_is_an_empty_conversation() {
    // Right after start or /clear, before the first message.
    let p = claude_probe(SID, Some(9001), Some(9001), &[]);
    assert_eq!(
        locate::decide(&p),
        Lookup::Empty {
            session: SID.into()
        }
    );
}

#[test]
fn two_logs_with_the_same_session_id_are_refused() {
    let p = claude_probe(SID, Some(9001), Some(9001), &["/a/x.jsonl", "/b/x.jsonl"]);
    assert_eq!(locate::decide(&p), Lookup::Missed("several logs"));
}

/// Runs the desk script for a shell standing in for the agent, with `home` as
/// its home folder, asking for `agent`; returns what the desk printed.
fn probe_claude_home(case: &str, pidfile: Option<&str>, logs: &[&str], agent: &str) -> String {
    probe_claude_home_with(case, pidfile, logs, agent, None)
}

/// As [`probe_claude_home`], with the folder `awk` holding an `awk` put first on PATH.
fn probe_claude_home_with(
    case: &str,
    pidfile: Option<&str>,
    logs: &[&str],
    agent: &str,
    awk: Option<&std::path::Path>,
) -> String {
    let dir = ProbeDir(
        std::env::temp_dir().join(format!("kudde locate claude {} {case}", std::process::id())),
    );
    fs::create_dir_all(dir.0.join(".claude/sessions")).unwrap();
    fs::create_dir_all(dir.0.join(".claude/projects/-work-website")).unwrap();
    for log in logs {
        fs::write(dir.0.join(".claude/projects/-work-website").join(log), "").unwrap();
    }
    // The pid file is named after the shell that runs the script ($$).
    let script = r#"
        [ -n "$2" ] && printf '%s' "$2" > "$HOME/.claude/sessions/$$.json"
        exec sh -c "$1" sh "$$" "$3"
    "#;
    let mut cmd = Command::new("sh");
    cmd.env("HOME", &dir.0).args([
        "-c",
        script,
        "sh",
        locate::SCRIPT,
        pidfile.unwrap_or(""),
        agent,
    ]);
    if let Some(awk) = awk {
        cmd.env(
            "PATH",
            format!("{}:{}", awk.display(), std::env::var("PATH").unwrap()),
        );
    }
    let out = cmd.output().unwrap();
    assert!(out.status.success(), "{out:?}");
    String::from_utf8(out.stdout).unwrap()
}

// --- Claude Code 2.1.341 and later: the pid file keeps the sessions it named before ---

const OLD_SID: &str = "aaaaaaaa-1111-4111-8111-111111111111";
const NEW_SID: &str = "eeeeeeee-6666-4666-8666-666666666666";

/// A pid file as Claude Code 2.1.347 writes it after `/clear` and the new
/// session's first answer (observed 2026-12-14; values made neutral): one
/// line, no newline, and a `formerNames` list whose entries carry the
/// `sessionId` of the session each name belonged to. The current session is
/// the top-level `sessionId`.
fn pidfile_after_clear(former: &[&str]) -> String {
    let names: Vec<String> = former
        .iter()
        .enumerate()
        .map(|(i, s)| {
            format!(r#"{{"name":"Earlier work {i}","until":179728013103{i},"sessionId":"{s}"}}"#)
        })
        .collect();
    format!(
        r#"{{"pid":4242,"sessionId":"{NEW_SID}","cwd":"/work/website","startedAt":1797280065059,"procStart":"9001","version":"2.1.347","peerProtocol":1,"peerFeatures":["notify_idle","reply_across_default_dirs"],"kind":"interactive","entrypoint":"cli","messagingSocketPath":"/run/user/1000/cc-socks/4242.sock","name":"Later work","nameSource":"auto","nameSince":1797280131036,"sessionSince":1797280126991,"status":"idle","updatedAt":1797280142000,"statusUpdatedAt":1797280142000,"bridgeSessionId":"session_0000example","formerNames":[{}]}}"#,
        names.join(",")
    )
}

#[test]
fn after_clear_the_log_is_the_current_sessions_not_a_former_names() {
    // The fault: the chat kept showing the conversation before /clear, as the
    // desk read the last "sessionId" on the line (formerNames' own).
    for (case, former) in [
        ("one", vec![OLD_SID]),
        ("two", vec!["cccccccc-3333-4333-8333-333333333333", OLD_SID]),
    ] {
        let logs = [format!("{OLD_SID}.jsonl"), format!("{NEW_SID}.jsonl")];
        let logs: Vec<&str> = logs.iter().map(String::as_str).collect();
        let out = probe_claude_home(case, Some(&pidfile_after_clear(&former)), &logs, "claude");
        let p = locate::parse_probe(&out);
        assert_eq!(p.claude_session.as_deref(), Some(NEW_SID), "{case}: {out}");
        assert_eq!(p.claude_start, Some(9001), "{case}: {out}");
        assert_eq!(p.claude_logs.len(), 1, "{case}: {out}");
        assert!(
            p.claude_logs[0].ends_with(&format!("/{NEW_SID}.jsonl")),
            "{case}: {out}"
        );
        assert!(
            !out.contains(OLD_SID),
            "a former session never leaves the desk: {out}"
        );
    }
}

#[test]
fn after_clear_before_the_first_answer_the_new_session_is_empty() {
    // /resume or /clear, then nothing written yet: the old log exists, the new
    // one not. The chat is the new, empty conversation, not the old one.
    let out = probe_claude_home(
        "empty",
        Some(&pidfile_after_clear(&[OLD_SID])),
        &[&format!("{OLD_SID}.jsonl")],
        "claude",
    );
    let p = locate::parse_probe(&out);
    assert_eq!(p.claude_session.as_deref(), Some(NEW_SID), "{out}");
    assert!(p.claude_logs.is_empty(), "{out}");
}

#[test]
fn the_session_is_the_top_level_one_wherever_its_key_stands() {
    // Key order is Claude Code's to change; nesting decides, not position.
    let reordered = format!(
        r#"{{"formerNames":[{{"name":"Earlier","sessionId":"{OLD_SID}"}}],"pid":4242,"procStart":9001,"sessionId":"{NEW_SID}"}}"#
    );
    let pretty = format!(
        "{{\n  \"pid\": 4242,\n  \"sessionId\": \"{NEW_SID}\",\n  \"procStart\": \"9001\",\n  \"formerNames\": [\n    {{\"sessionId\": \"{OLD_SID}\"}}\n  ]\n}}\n"
    );
    for (case, file) in [("reordered", reordered), ("pretty", pretty)] {
        for (awk, dir) in awks(&format!("top {case}")) {
            let out = probe_claude_home_with(
                &format!("{case} {awk}"),
                Some(&file),
                &[],
                "claude",
                dir.as_ref().map(|d| d.0.as_path()),
            );
            let p = locate::parse_probe(&out);
            assert_eq!(
                p.claude_session.as_deref(),
                Some(NEW_SID),
                "{case} {awk}: {out}"
            );
            assert_eq!(p.claude_start, Some(9001), "{case} {awk}: {out}");
        }
    }
}

#[test]
fn a_session_id_only_inside_former_names_or_twice_at_the_top_is_unreadable() {
    let only_former = format!(
        r#"{{"pid":4242,"procStart":9001,"formerNames":[{{"name":"Earlier","sessionId":"{OLD_SID}"}}]}}"#
    );
    let twice = format!(r#"{{"sessionId":"{OLD_SID}","procStart":9001,"sessionId":"{NEW_SID}"}}"#);
    let nested = format!(r#"{{"procStart":9001,"bridge":{{"sessionId":"{OLD_SID}"}}}}"#);
    for (case, file) in [
        ("former", only_former),
        ("twice", twice),
        ("nested", nested),
    ] {
        let out = probe_claude_home(case, Some(&file), &[&format!("{OLD_SID}.jsonl")], "claude");
        assert_eq!(
            locate::lookup(Some(Agent::Claude), Some(&out)),
            Lookup::Missed("session file unreadable"),
            "{case}: {out}"
        );
        assert!(!out.contains(OLD_SID), "{case}: {out}");
    }
}

#[test]
fn only_the_session_id_and_its_start_leave_the_desk() {
    // Review 118: the whole pid file (folder, version, kind) crossed the connection.
    let file = PIDFILE
        .replace("/work/website", "/SENTINEL-FOLDER")
        .replace("2.1.323", "SENTINEL-VERSION");
    let out = probe_claude_home(
        "fields",
        Some(&file),
        &["aaaaaaaa-1111-4111-8111-111111111111.jsonl"],
        "claude",
    );
    assert!(!out.contains("SENTINEL"), "{out}");
    assert!(!out.contains("pidfile"), "{out}");
    let p = locate::parse_probe(&out);
    assert_eq!(p.claude_session.as_deref(), Some(SID));
    assert_eq!(p.claude_start, Some(9001));
    assert_eq!(p.claude_logs.len(), 1, "{out}");
    assert!(p.complete, "{out}");
}

#[test]
fn claude_writes_proc_start_as_a_string() {
    // As Claude Code 2.1.322-2.1.323 write it: "procStart":"9001".
    let file = PIDFILE.replace("\"procStart\":9001", "\"procStart\":\"9001\"");
    let p = locate::parse_probe(&probe_claude_home("string", Some(&file), &[], "claude"));
    assert_eq!(p.claude_start, Some(9001));
}

#[test]
fn an_unreadable_or_idless_session_file_is_missed() {
    for (case, file) in [
        ("no id", r#"{"pid":4242,"procStart":9001}"#),
        ("not json", r#"{"pid":42"#),
        ("odd id", r#"{"sessionId":"../../x","procStart":9001}"#),
    ] {
        let out = probe_claude_home(case, Some(file), &[], "claude");
        let got = locate::lookup(Some(Agent::Claude), Some(&out));
        assert_eq!(
            got,
            Lookup::Missed("session file unreadable"),
            "{case}: {out}"
        );
    }
    let out = probe_claude_home("none", None, &[], "claude");
    assert_eq!(
        locate::lookup(Some(Agent::Claude), Some(&out)),
        Lookup::Missed("no session file")
    );
}

#[test]
fn a_codex_lookup_sends_nothing_of_claude() {
    let out = probe_claude_home(
        "codex",
        Some(PIDFILE),
        &["aaaaaaaa-1111-4111-8111-111111111111.jsonl"],
        "codex",
    );
    assert!(!out.contains(SID), "{out}");
    assert!(!out.contains("log "), "{out}");
}

fn codex_probe(open: &[(&str, u64)]) -> Probe {
    Probe {
        name: "codex".into(),
        codex_open: open.iter().map(|(p, m)| (p.to_string(), *m)).collect(),
        complete: true,
        ..Probe::default()
    }
}

const R1: &str = "/c/.codex/sessions/2026/11/13/rollout-2026-11-13T16-26-14-01a1d584-3784-7b73-991e-7e1205e3a546.jsonl";
const L1: &str = "/c/.codex/thread-writer-locks/01a1d584-3784-7b73-991e-7e1205e3a546.lock";
const R2: &str = "/c/.codex/sessions/2026/11/13/rollout-2026-11-13T16-31-13-01a1d588-c7a0-7f61-b91d-7bb85b1693dc.jsonl";
const L2: &str = "/c/.codex/thread-writer-locks/01a1d588-c7a0-7f61-b91d-7bb85b1693dc.lock";

const CODEX_HEADERS: &str = include_str!("fixtures/codex-locate.jsonl");
const MAIN_ID: &str = "aaaaaaaa-1111-4111-8111-111111111111";

struct ProbeDir(PathBuf);

impl Drop for ProbeDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

/// One Codex thread on the desk: its rollout's text, thread id, mtime and the
/// folder under `sessions/` it sits in.
struct Thread<'a> {
    text: String,
    id: &'a str,
    mtime: u64,
    folder: &'a str,
    rollout: Rollout,
}

/// Where a thread's rollout is: held open (the usual case), on disk but not
/// seen open (its descriptor missed), or not written yet (/new before the
/// first message).
#[derive(Clone, Copy, PartialEq)]
enum Rollout {
    Open,
    Unseen,
    None,
}

fn thread<'a>(header: &str, id: &'a str, mtime: u64) -> Thread<'a> {
    Thread {
        text: format!("{header}\n"),
        id,
        mtime,
        folder: "day",
        rollout: Rollout::Open,
    }
}

/// Runs the desk script for a shell holding these threads' rollouts and locks
/// open, and returns what it printed.
fn probe_threads(case: &str, threads: &[Thread]) -> String {
    probe_threads_at(case, threads, false)
}

/// As [`probe_threads`], with `sessions/` a link to the folder holding the
/// rollouts when `linked`.
fn probe_threads_at(case: &str, threads: &[Thread], linked: bool) -> String {
    probe_threads_with(case, threads, linked, None)
}

/// The awks a desk may have: the system one, and mawk and BusyBox awk where
/// this machine has them, each as a folder to put first on PATH.
/// Each folder goes when its entry is dropped.
fn awks(case: &str) -> Vec<(String, Option<ProbeDir>)> {
    let mut all = vec![("system".to_owned(), None)];
    for (name, bin) in [
        ("mawk", "/usr/bin/mawk"),
        ("busybox", "/usr/lib/initramfs-tools/bin/busybox"),
    ] {
        if std::path::Path::new(bin).exists() {
            let dir = std::env::temp_dir().join(format!(
                "kudde-locate-awk-{}-{case}-{name}",
                std::process::id()
            ));
            fs::create_dir_all(&dir).unwrap();
            let link = dir.join("awk");
            let _ = fs::remove_file(&link);
            std::os::unix::fs::symlink(bin, &link).unwrap();
            all.push((name.to_owned(), Some(ProbeDir(dir))));
        }
    }
    all
}

/// As [`probe_threads_at`], with the folder `awk` holding an `awk` put first on PATH.
fn probe_threads_with(
    case: &str,
    threads: &[Thread],
    linked: bool,
    awk: Option<&std::path::Path>,
) -> String {
    let dir =
        ProbeDir(std::env::temp_dir().join(format!("kudde locate {} {case}", std::process::id())));
    let locks = dir.0.join("thread-writer-locks");
    fs::create_dir_all(&locks).unwrap();
    if linked {
        let store = dir.0.join("store/sessions");
        fs::create_dir_all(&store).unwrap();
        std::os::unix::fs::symlink(&store, dir.0.join("sessions")).unwrap();
    }
    let mut paths = Vec::new();
    for t in threads {
        let sessions = dir.0.join("sessions").join(t.folder);
        fs::create_dir_all(&sessions).unwrap();
        let rollout = sessions.join(format!("rollout-day-{}.jsonl", t.id));
        let lock = locks.join(format!("{}.lock", t.id));
        let mut held = vec![lock.clone()];
        fs::write(&lock, "").unwrap();
        if t.rollout != Rollout::None {
            fs::write(&rollout, &t.text).unwrap();
            if t.rollout == Rollout::Open {
                held.insert(0, rollout);
            } else {
                set_mtime(&rollout, t.mtime);
            }
        }
        for path in held {
            File::open(&path)
                .unwrap()
                .set_times(FileTimes::new().set_modified(UNIX_EPOCH + Duration::from_secs(t.mtime)))
                .unwrap();
            paths.push(path);
        }
    }
    // Give each probe its own process and open files, even in a parallel run.
    let open_rollouts = r#"
        script=$1; shift; i=3
        for f do eval "exec $i<\"\$f\""; i=$((i + 1)); done
        exec sh -c "$script" sh "$$" codex
    "#;
    let mut cmd = Command::new("sh");
    cmd.args(["-c", open_rollouts, "sh", locate::SCRIPT])
        .args(paths);
    if let Some(awk) = awk {
        cmd.env(
            "PATH",
            format!("{}:{}", awk.display(), std::env::var("PATH").unwrap()),
        );
    }
    let out = cmd.output().unwrap();
    assert!(out.status.success(), "{out:?}");
    let stdout = String::from_utf8(out.stdout).unwrap();
    // The desk classifies the header; the header itself never crosses the connection.
    assert!(!stdout.contains("session_meta"), "{stdout}");
    // Every line is one whole fact: nothing a path could split.
    for line in stdout.lines() {
        let key = line.split(' ').next().unwrap();
        assert!(
            ["name", "procstart", "rollout", "lock", "end"].contains(&key),
            "{line:?} in {stdout}"
        );
    }
    stdout
}

fn set_mtime(path: &std::path::Path, secs: u64) {
    File::open(path)
        .unwrap()
        .set_times(FileTimes::new().set_modified(UNIX_EPOCH + Duration::from_secs(secs)))
        .unwrap();
}

fn probe_rollouts(case: &str, headers: [(usize, u64); 2]) -> Lookup {
    let threads: Vec<Thread> = headers
        .iter()
        .map(|&(index, mtime)| {
            let header = CODEX_HEADERS.lines().nth(index).unwrap();
            let id = [MAIN_ID, GUARDIAN_ID, REVIEW_ID][index];
            thread(header, id, mtime)
        })
        .collect();
    let stdout = probe_threads(case, &threads);
    assert!(
        stdout.contains("rollout ") || stdout.contains("lock ") || stdout.contains("end"),
        "{stdout}"
    );
    locate::lookup(Some(Agent::Codex), Some(&stdout))
}

const GUARDIAN_ID: &str = "bbbbbbbb-5b5b-4b4b-8b8b-bbbbbbbbbbbb";
const REVIEW_ID: &str = "cccccccc-3333-4333-8333-333333333333";
const OTHER_ID: &str = "dddddddd-4444-4444-8444-444444444444";

fn main_header() -> &'static str {
    CODEX_HEADERS.lines().next().unwrap()
}

fn header(payload: &str) -> String {
    format!(
        r#"{{"timestamp":"2026-11-13T10:00:00.000Z","ordinal":0,"type":"session_meta","payload":{payload}}}"#
    )
}

fn found(stdout: &str) -> Lookup {
    locate::lookup(Some(Agent::Codex), Some(stdout))
}

#[test]
fn a_subagent_header_with_spaces_is_still_a_subagent() {
    let sub = header(&format!(
        r#"{{"id":"{REVIEW_ID}","source": {{ "subagent" : "review"}}}}"#
    ));
    let out = probe_threads(
        "spaced",
        &[
            thread(main_header(), MAIN_ID, 100),
            thread(&sub, REVIEW_ID, 200),
        ],
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    // Review 118 (medium): an excluded thread's id and paths stay on the desk.
    assert!(!out.contains(REVIEW_ID), "{out}");
}

#[test]
fn a_subagent_field_deeper_in_a_main_header_does_not_exclude_it() {
    let main = header(&format!(
        r#"{{"id":"{OTHER_ID}","source":"cli","git":{{"source":{{"subagent":"x"}}}},"note":"\"source\":{{\"subagent\""}}"#
    ));
    let out = probe_threads(
        "nested",
        &[
            thread(main_header(), MAIN_ID, 100),
            thread(&main, OTHER_ID, 200),
        ],
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == OTHER_ID),
        "{out}"
    );
}

#[test]
fn an_unfinished_or_unknown_header_never_wins() {
    let unfinished = header(&format!(
        r#"{{"id":"{OTHER_ID}","source":{{"subagent":"review"}}"#
    ));
    let whole_no_newline = header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#));
    let no_source = header(&format!(r#"{{"id":"{OTHER_ID}"}}"#));
    let not_meta =
        format!(r#"{{"type":"response_item","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#);
    let oversized = header(&format!(
        r#"{{"id":"{OTHER_ID}","instructions":"{}","source":"cli"}}"#,
        "x".repeat(1_100_000)
    ));
    for (case, text) in [
        ("unfinished", unfinished.clone()),
        ("no newline", whole_no_newline),
        ("no source", format!("{no_source}\n")),
        ("not meta", format!("{not_meta}\n")),
        ("oversized", format!("{oversized}\n")),
        ("empty", String::new()),
    ] {
        let newer = Thread {
            text,
            ..thread("", OTHER_ID, 200)
        };
        let out = probe_threads(case, &[thread(main_header(), MAIN_ID, 100), newer]);
        assert!(
            matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
            "{case}: {out}"
        );
        assert!(!out.contains(OTHER_ID), "{case}: {out}");
    }
}

#[test]
fn a_path_with_a_newline_is_left_out_whole_and_a_backslash_kept() {
    let newline = Thread {
        folder: "da\ny",
        ..thread(main_header(), OTHER_ID, 200)
    };
    let out = probe_threads("newline", &[thread(main_header(), MAIN_ID, 100), newline]);
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");

    let slash = Thread {
        folder: "d\\a\\ny",
        ..thread(main_header(), MAIN_ID, 100)
    };
    let out = probe_threads("backslash", &[slash]);
    match found(&out) {
        Lookup::Found { path, .. } => assert!(
            path.ends_with(&format!("sessions/d\\a\\ny/rollout-day-{MAIN_ID}.jsonl")),
            "{path}"
        ),
        other => panic!("{other:?}: {out}"),
    }
}

#[test]
fn a_newer_guardian_rollout_does_not_replace_the_main_thread() {
    let got = probe_rollouts("guardian", [(0, 100), (1, 200)]);
    assert!(
        matches!(&got, Lookup::Found { session, .. } if session == MAIN_ID),
        "{got:?}"
    );
}

#[test]
fn a_newer_non_guardian_subagent_does_not_replace_the_main_thread() {
    let got = probe_rollouts("subagent", [(0, 100), (2, 200)]);
    assert!(
        matches!(&got, Lookup::Found { session, .. } if session == MAIN_ID),
        "{got:?}"
    );
}

#[test]
fn a_guardian_rollout_in_the_same_second_does_not_make_the_main_thread_ambiguous() {
    let got = probe_rollouts("tie", [(0, 100), (1, 100)]);
    assert!(
        matches!(&got, Lookup::Found { session, .. } if session == MAIN_ID),
        "{got:?}"
    );
}

#[test]
fn only_subagent_rollouts_and_their_locks_leave_no_conversation() {
    let got = probe_rollouts("subagents only", [(1, 100), (2, 200)]);
    assert!(matches!(got, Lookup::Missed(_)), "{got:?}");
}

#[test]
fn an_answer_cut_short_decides_nothing() {
    // Review 118 (high): output cut after a rollout line, before the end mark,
    // could admit a thread whose classification never arrived.
    let whole = format!("name codex\nprocstart 1\nrollout 100 {R1}\nlock 100 {L1}\nend\n");
    assert!(matches!(
        locate::lookup(Some(Agent::Codex), Some(&whole)),
        Lookup::Found { .. }
    ));
    let cut = format!("name codex\nprocstart 1\nrollout 100 {R1}\n");
    assert_eq!(
        locate::lookup(Some(Agent::Codex), Some(&cut)),
        Lookup::Missed("the lookup was cut short")
    );
    let cut = format!("name claude\nprocstart 9001\nsession {SID}\nsessionstart 9001\n");
    assert_eq!(
        locate::lookup(Some(Agent::Claude), Some(&cut)),
        Lookup::Missed("the lookup was cut short")
    );
}

#[test]
fn codex_log_is_the_rollout_it_holds_open() {
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 0), (R1, 100)])),
        Lookup::Found {
            path: R1.into(),
            session: "01a1d584-3784-7b73-991e-7e1205e3a546".into()
        }
    );
}

#[test]
fn after_new_codex_shows_the_new_thread_even_before_its_first_message() {
    // /new keeps the old rollout open and takes a lock for the new thread (the
    // lock's time is when /new ran); its rollout appears with the first message.
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 50), (R1, 100), (L2, 150)])),
        Lookup::Empty {
            session: "01a1d588-c7a0-7f61-b91d-7bb85b1693dc".into()
        }
    );
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 50), (R1, 100), (L2, 150), (R2, 200)])),
        Lookup::Found {
            path: R2.into(),
            session: "01a1d588-c7a0-7f61-b91d-7bb85b1693dc".into()
        }
    );
}

#[test]
fn new_in_the_same_second_as_the_old_threads_last_write_is_the_new_thread() {
    // A lock with no rollout yet came after the old thread's turn ended.
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 50), (R1, 100), (L2, 100)])),
        Lookup::Empty {
            session: "01a1d588-c7a0-7f61-b91d-7bb85b1693dc".into()
        }
    );
}

#[test]
fn after_resume_codex_shows_the_resumed_thread_before_anything_is_written_to_it() {
    // Seen with Codex 0.169.0: /resume of an older thread keeps the current
    // rollout open, writes nothing to the resumed one, and touches its lock.
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 300), (R1, 100), (L2, 150), (R2, 200)])),
        Lookup::Found {
            path: R1.into(),
            session: "01a1d584-3784-7b73-991e-7e1205e3a546".into()
        }
    );
    // Back to the newer thread by /resume: its lock is touched in turn.
    assert_eq!(
        locate::decide(&codex_probe(&[(L1, 300), (R1, 310), (L2, 400), (R2, 200)])),
        Lookup::Found {
            path: R2.into(),
            session: "01a1d588-c7a0-7f61-b91d-7bb85b1693dc".into()
        }
    );
}

#[test]
fn a_resume_in_the_same_second_as_the_other_threads_last_write_is_not_guessed() {
    let got = locate::decide(&codex_probe(&[(L1, 200), (R1, 100), (L2, 150), (R2, 200)]));
    assert!(matches!(got, Lookup::Missed(_)), "{got:?}");
}

#[test]
fn two_codex_rollouts_written_in_the_same_second_are_not_guessed() {
    // Whole-second times cannot tell which thread is in front (a resumed
    // older thread beside the current one): say so instead of picking.
    let got = locate::decide(&codex_probe(&[(L1, 50), (R1, 200), (L2, 150), (R2, 200)]));
    assert!(matches!(got, Lookup::Missed(_)), "{got:?}");
}

#[test]
fn a_shell_or_another_program_has_no_log() {
    let mut p = codex_probe(&[]);
    p.name = "zsh".into();
    assert_eq!(locate::decide(&p), Lookup::None);
}

#[test]
fn the_desk_script_output_parses_into_a_probe() {
    let out = format!("name codex\nprocstart 7\nrollout 100 {R1}\nlock 0 {L1}\nend\n");
    let p = locate::parse_probe(&out);
    assert_eq!(p.name, "codex");
    assert!(p.complete);
    assert_eq!(p.codex_open, vec![(R1.into(), 100), (L1.into(), 0)]);

    let out = format!(
        "name claude\nprocstart 9001\nsession {SID}\nsessionstart 9001\nlog /x/a b.jsonl\nend\n"
    );
    let p = locate::parse_probe(&out);
    assert_eq!(p.claude_session.as_deref(), Some(SID));
    assert_eq!(p.claude_start, Some(9001));
    assert_eq!(p.proc_start, Some(9001));
    assert_eq!(p.claude_logs, vec!["/x/a b.jsonl".to_string()]);
}

#[test]
fn a_launcher_wrapped_agent_is_located_as_that_agent() {
    // An npm install runs as `node .../cli.js`: the process name is node.
    let mut p = claude_probe(SID, Some(9001), Some(9001), &["/x/a.jsonl"]);
    p.name = "node".into();
    assert_eq!(locate::decide(&p), Lookup::None);
    assert!(matches!(
        locate::decide_for(Agent::Claude, &p),
        Lookup::Found { .. }
    ));
}

// ---- the four results (spec: the lookup's results)

#[test]
fn no_session_file_or_no_rollout_is_missed() {
    let mut p = claude_probe(SID, Some(9001), Some(9001), &[]);
    p.claude_session = None;
    assert_eq!(locate::decide(&p), Lookup::Missed("no session file"));
    let p = claude_probe("?", None, Some(9001), &[]);
    assert_eq!(
        locate::decide(&p),
        Lookup::Missed("session file unreadable")
    );
    assert_eq!(
        locate::decide(&codex_probe(&[])),
        Lookup::Missed("no rollout open")
    );
}

#[test]
fn the_lookup_is_none_without_an_agent_and_missed_when_the_desk_does_not_answer() {
    assert_eq!(locate::lookup(None, Some("name zsh\nend\n")), Lookup::None);
    assert!(matches!(
        locate::lookup(Some(Agent::Claude), None),
        Lookup::Missed(_)
    ));
    let out = format!(
        "name claude\nprocstart 9001\nsession {SID}\nsessionstart 9001\nlog /x/a.jsonl\nend\n"
    );
    assert_eq!(
        locate::lookup(Some(Agent::Claude), Some(&out)),
        Lookup::Found {
            path: "/x/a.jsonl".into(),
            session: SID.into()
        }
    );
}

#[test]
fn two_agents_in_one_folder_each_find_their_own_log() {
    let b_sid = "bbbbbbbb-5555-4555-8555-555555555555";
    let a = claude_probe(
        SID,
        Some(9001),
        Some(9001),
        &["/u/.claude/projects/-work-website/a.jsonl"],
    );
    let b = claude_probe(
        b_sid,
        Some(9100),
        Some(9100),
        &["/u/.claude/projects/-work-website/b.jsonl"],
    );
    let session = |l: Lookup| match l {
        Lookup::Found { session, .. } => session,
        other => panic!("{other:?}"),
    };
    assert_eq!(session(locate::decide(&a)), SID);
    assert_eq!(session(locate::decide(&b)), b_sid);
}

#[test]
fn the_agent_in_front_by_name_or_by_the_script_node_runs() {
    assert_eq!(
        locate::agent_in_front("claude", &["claude", "--continue"]),
        Some(Agent::Claude)
    );
    assert_eq!(
        locate::agent_in_front("codex", &["codex"]),
        Some(Agent::Codex)
    );
    let npm = [
        "node",
        "/usr/lib/node_modules/@anthropic-ai/claude-code/cli.js",
    ];
    assert_eq!(locate::agent_in_front("node", &npm), Some(Agent::Claude));
    assert_eq!(
        locate::agent_in_front("node", &["node", "/opt/bin/codex", "--no-daemon"]),
        Some(Agent::Codex)
    );
    assert_eq!(
        locate::agent_in_front("node", &["node", "/opt/lib/@openai/codex/bin/codex.js"]),
        Some(Agent::Codex)
    );
    // Node names its main thread: /proc/<pid>/comm reads MainThread.
    let nvm = [
        "/home/u/.nvm/versions/node/v24.15.0/bin/node",
        "/home/u/.npm-global/bin/claude",
    ];
    assert_eq!(
        locate::agent_in_front("MainThread", &nvm),
        Some(Agent::Claude)
    );
    assert_eq!(
        locate::agent_in_front("node", &["node", "server.js"]),
        None,
        "another node program"
    );
    assert_eq!(
        locate::agent_in_front("MainThread", &["/usr/bin/node", "src/cli.mjs", "--live"]),
        None
    );
    assert_eq!(locate::agent_in_front("zsh", &["-zsh"]), None);
    assert_eq!(
        locate::agent_in_front("vim", &["vim", "claude.md"]),
        None,
        "an argument named after one is not it"
    );
    assert_eq!(
        locate::agent_in_front("less", &["less", "/usr/local/bin/codex"]),
        None,
        "only node's script counts"
    );
}

// ---- Empty turns Missed after the first turn (spec)

const SESSION: &str = "aaaaaaaa-1111-4111-8111-111111111111";

fn empty() -> Lookup {
    Lookup::Empty {
        session: SESSION.into(),
    }
}

#[test]
fn empty_turns_missed_when_the_first_turn_ends_without_a_log() {
    let mut g = EmptyGuard::default();
    assert_eq!(g.apply(empty()), empty(), "before any turn");
    g.turn_ended(&empty());
    assert!(
        matches!(g.apply(empty()), Lookup::Missed(_)),
        "a misread id: the terminal, not an empty chat for good"
    );
    assert!(
        matches!(g.apply(empty()), Lookup::Missed(_)),
        "and it stays so"
    );
}

#[test]
fn empty_that_finds_its_log_or_a_new_session_is_not_missed() {
    let mut g = EmptyGuard::default();
    g.turn_ended(&empty());
    let found = Lookup::Found {
        path: "/x/a.jsonl".into(),
        session: SESSION.into(),
    };
    assert_eq!(g.apply(found.clone()), found);
    // /clear: a new session id, Empty again until its own first turn ends.
    let fresh = Lookup::Empty {
        session: "cccccccc-3333-4333-8333-333333333333".into(),
    };
    assert_eq!(g.apply(fresh.clone()), fresh);
    // A turn that ended while the log was found judges nothing.
    let mut g = EmptyGuard::default();
    g.turn_ended(&found);
    assert_eq!(g.apply(empty()), empty());
}

// ---- Review 133 (round 3): main only on a clean header; a lock alone needs evidence.

#[test]
fn a_malformed_or_sourceless_header_is_never_main() {
    for (case, h) in [
        // Astra (133, high): both were classed main.
        (
            "missing comma",
            format!(
                r#"{{"type":"session_meta","payload":{{"id":"{OTHER_ID}","source":"cli" "cwd":"/w"}}}}"#
            ),
        ),
        (
            "empty source",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":""}}"#)),
        ),
        (
            "number source",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":7}}"#)),
        ),
        (
            "null source",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":null}}"#)),
        ),
        (
            "object source",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":{{"cli":true}}}}"#)),
        ),
        (
            "text after",
            format!(
                "{} x",
                header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#))
            ),
        ),
        (
            "trailing comma",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli",}}"#)),
        ),
        (
            "two sources",
            header(&format!(
                r#"{{"id":"{OTHER_ID}","source":{{"subagent":"review"}},"source":"cli"}}"#
            )),
        ),
        (
            "two types",
            format!(
                r#"{{"type":"session_meta","type":"x","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#
            ),
        ),
        (
            "an array",
            format!(
                r#"[{}]"#,
                header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#))
            ),
        ),
        // Astra (143, high 1 and 2).
        (
            "bad escape",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":"c\qli"}}"#)),
        ),
        (
            "bad hex",
            header(&format!(r#"{{"id":"{OTHER_ID}","source":"\u00zzcli"}}"#)),
        ),
        (
            "raw control",
            header(&format!(
                "{{\"id\":\"{OTHER_ID}\",\"source\":\"c\u{1}li\"}}"
            )),
        ),
        (
            "separator key",
            format!(
                r#"{{"type":"session_meta","payload":{{"id":"{OTHER_ID}"}},"payload\u001csource":"cli"}}"#
            ),
        ),
        (
            "two payloads",
            format!(
                r#"{{"type":"session_meta","payload":{{"id":"{OTHER_ID}","source":"cli"}},"payload":{{"id":"{OTHER_ID}"}}}}"#
            ),
        ),
        (
            "nul in key",
            format!(
                r#"{{"type":"session_meta","t\u0000ype":"x","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#
            ),
        ),
    ] {
        let newer = Thread {
            text: format!("{h}\n"),
            ..thread("", OTHER_ID, 200)
        };
        let out = probe_threads(case, &[thread(main_header(), MAIN_ID, 100), newer]);
        assert!(
            matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
            "{case}: {out}"
        );
        assert!(!out.contains(OTHER_ID), "{case}: {out}");
    }
}

#[test]
fn a_raw_nul_or_a_repeated_read_key_is_never_main_on_any_awk() {
    // Astra (158): a raw NUL byte passed the control check on mawk and gawk,
    // and BusyBox awk decided on the part of the line before it; a second
    // timestamp, cwd or cli_version was still main, though tail refuses it.
    for (case, h) in [
        (
            "raw nul in source",
            header(&format!("{{\"id\":\"{OTHER_ID}\",\"source\":\"c\0li\"}}")),
        ),
        (
            "raw nul in key",
            header(&format!("{{\"id\":\"{OTHER_ID}\",\"so\0urce\":\"cli\"}}")),
        ),
        (
            "raw nul after header",
            format!(
                "{}\0 x",
                header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#))
            ),
        ),
        (
            "two timestamps",
            format!(
                r#"{{"timestamp":"T","timestamp":"U","type":"session_meta","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#
            ),
        ),
        (
            "two cwds",
            header(&format!(
                r#"{{"id":"{OTHER_ID}","cwd":"/a","cwd":"/b","source":"cli"}}"#
            )),
        ),
        (
            "two versions",
            header(&format!(
                r#"{{"id":"{OTHER_ID}","cli_version":"1","cli_version":"2","source":"cli"}}"#
            )),
        ),
    ] {
        for (awk, dir) in awks(case) {
            let newer = Thread {
                text: format!("{h}\n"),
                ..thread("", OTHER_ID, 200)
            };
            let out = probe_threads_with(
                &format!("{case} {awk}"),
                &[thread(main_header(), MAIN_ID, 100), newer],
                false,
                dir.as_ref().map(|dir| dir.0.as_path()),
            );
            assert!(
                matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
                "{case} {awk}: {out}"
            );
            assert!(!out.contains(OTHER_ID), "{case} {awk}: {out}");
        }
    }
}

#[test]
fn an_escaped_spelling_of_a_header_key_is_read_as_that_key() {
    // Astra (133): an escaped `source` key in a valid main header was ignored.
    for (case, h) in [
        (
            "source key",
            header(&format!(r#"{{"id":"{OTHER_ID}","s\u006furce":"cli"}}"#)),
        ),
        (
            "type key",
            format!(
                r#"{{"t\u0079pe":"session_meta","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#
            ),
        ),
        (
            "type value",
            format!(
                r#"{{"type":"session\u005Fmeta","payload":{{"id":"{OTHER_ID}","source":"cli"}}}}"#
            ),
        ),
    ] {
        let newer = Thread {
            text: format!("{h}\n"),
            ..thread("", OTHER_ID, 200)
        };
        let out = probe_threads(case, &[thread(main_header(), MAIN_ID, 100), newer]);
        assert!(
            matches!(found(&out), Lookup::Found { session, .. } if session == OTHER_ID),
            "{case}: {out}"
        );
    }
    let sub = header(&format!(
        r#"{{"id":"{OTHER_ID}","source":{{"sub\u0061gent":"review"}}}}"#
    ));
    let newer = Thread {
        text: format!("{sub}\n"),
        ..thread("", OTHER_ID, 200)
    };
    let out = probe_threads(
        "escaped subagent",
        &[thread(main_header(), MAIN_ID, 100), newer],
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");
}

#[test]
fn a_lock_whose_rollout_was_not_seen_open_is_admitted_only_on_evidence() {
    // Astra (133, high): a subagent rollout's descriptor missed while its lock
    // was seen left the lock eligible, and as the newest it became an empty
    // chat in place of the main one.
    let sub = header(&format!(
        r#"{{"id":"{OTHER_ID}","source":{{"subagent":"review"}}}}"#
    ));
    let unseen = Thread {
        rollout: Rollout::Unseen,
        ..thread(&sub, OTHER_ID, 200)
    };
    let out = probe_threads(
        "unseen subagent",
        &[thread(main_header(), MAIN_ID, 100), unseen],
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");

    // A main rollout not seen open is read from disk: it is that thread's log.
    let main = header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#));
    let unseen = Thread {
        rollout: Rollout::Unseen,
        ..thread(&main, OTHER_ID, 200)
    };
    let out = probe_threads(
        "unseen main",
        &[thread(main_header(), MAIN_ID, 100), unseen],
    );
    match found(&out) {
        Lookup::Found { path, session } => {
            assert_eq!(session, OTHER_ID, "{out}");
            assert!(
                path.ends_with(&format!("rollout-day-{OTHER_ID}.jsonl")),
                "{out}"
            );
        }
        other => panic!("{other:?}: {out}"),
    }

    // A rollout on disk that cannot be classified (unfinished) admits nothing.
    let broken = Thread {
        text: header(&format!(r#"{{"id":"{OTHER_ID}""#)),
        rollout: Rollout::Unseen,
        ..thread("", OTHER_ID, 200)
    };
    let out = probe_threads(
        "unseen broken",
        &[thread(main_header(), MAIN_ID, 100), broken],
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");

    // /new before its first message: the thread has no rollout anywhere yet,
    // which is what tells it from a missed one. It stays today's empty chat.
    let fresh = Thread {
        rollout: Rollout::None,
        ..thread("", OTHER_ID, 200)
    };
    let out = probe_threads("new thread", &[thread(main_header(), MAIN_ID, 100), fresh]);
    assert_eq!(
        found(&out),
        Lookup::Empty {
            session: OTHER_ID.into()
        },
        "{out}"
    );
}

#[test]
fn a_lock_with_two_rollouts_on_disk_and_none_open_is_not_admitted() {
    let main = header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#));
    let a = Thread {
        rollout: Rollout::Unseen,
        ..thread(&main, OTHER_ID, 200)
    };
    let b = Thread {
        rollout: Rollout::Unseen,
        folder: "day2",
        ..thread(&main, OTHER_ID, 200)
    };
    let out = probe_threads("two on disk", &[thread(main_header(), MAIN_ID, 100), a, b]);
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");
}

#[test]
fn a_linked_sessions_folder_is_searched_through_the_link() {
    // Astra (143, high 4): find did not follow a linked `sessions/`, found
    // nothing, and the lock passed for a thread with no rollout yet.
    let main = header(&format!(r#"{{"id":"{OTHER_ID}","source":"cli"}}"#));
    let unseen = Thread {
        rollout: Rollout::Unseen,
        ..thread(&main, OTHER_ID, 200)
    };
    let out = probe_threads_at(
        "linked main",
        &[thread(main_header(), MAIN_ID, 100), unseen],
        true,
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == OTHER_ID),
        "{out}"
    );
    let sub = header(&format!(
        r#"{{"id":"{OTHER_ID}","source":{{"subagent":"review"}}}}"#
    ));
    let unseen = Thread {
        rollout: Rollout::Unseen,
        ..thread(&sub, OTHER_ID, 200)
    };
    let out = probe_threads_at(
        "linked subagent",
        &[thread(main_header(), MAIN_ID, 100), unseen],
        true,
    );
    assert!(
        matches!(found(&out), Lookup::Found { session, .. } if session == MAIN_ID),
        "{out}"
    );
    assert!(!out.contains(OTHER_ID), "{out}");
}
