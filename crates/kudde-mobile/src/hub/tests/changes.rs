//! Task 2.5: the Changes view's hub object against a scripted core
//! (changes-view design D5; spec "The screen follows the agent while it
//! shows", "Outside a git repository the screen says so").

use super::*;
use crate::hub::changes::{
    Changes, ChangesCommit, ChangesCommitFiles, ChangesCommits, ChangesDiff, ChangesEntry,
    ChangesList, ChangesView, exec_of, folder_of, wants_read,
};
use base64::Engine;
use herdr_proto::rpc::CallError;
use kudde_changes::{Base, Commit, Oid, RefName, Shape, build};
use std::sync::Arc;

const ADDR: &str = "t1";
const TOP: &str = "/home/dev/src/website";
const SUB: u32 = 7;
/// What the partial-clone probe finds in a full clone: only the format
/// record of the repository's own config (Codex 287).
const FULL_CONFIG: &[u8] = b"core.repositoryformatversion\n0\0";

fn exec_out(stdout: &[u8], code: i32) -> Value {
    let b64 = base64::engine::general_purpose::STANDARD.encode(stdout);
    json!({"stdout": b64, "stderr": "", "code": code, "timed_out": false,
           "truncated": false, "ms": 30})
}

fn terminal(fg_cwd: &str) -> Value {
    json!({"address": ADDR, "cwd": TOP, "state": "live",
           "foreground": {"pid": 42, "name": "claude", "argv": ["claude"], "cwd": fg_cwd}})
}

impl Core {
    /// Answers `events.subscribe` for the terminal on channel [`SUB`].
    async fn changes_subscribed(&mut self) {
        let req = self.expect("events.subscribe").await;
        assert_eq!(req["params"]["terminal"], ADDR, "{req}");
        self.reply(&req, json!({"channel": SUB, "seq": 0, "terminals": []}))
            .await;
    }

    /// The next request is `machine.exec` with exactly these calls' params.
    async fn exec(&mut self, shape: Shape<'_>, cwd: &str, stdout: &[u8], code: i32) {
        let mut req = self.expect("machine.exec").await;
        let version = build(Shape::Version, cwd).remove(0).params();
        // The desk's Git is read once per connection, just before the
        // section's first call (Codex 283: nowhere else).
        if matches!(shape, Shape::RemoteHead) && req["params"] == version {
            self.reply(&req, exec_out(b"git version 2.56.0\n", 0)).await;
            req = self.expect("machine.exec").await;
        }
        let want = build(shape, cwd).remove(0).params();
        assert_eq!(req["params"], want, "{req}");
        self.reply(&req, exec_out(stdout, code)).await;
    }

    async fn term_event(&mut self, kind: &str) {
        let line = json!({"jsonrpc": "2.0", "method": "event",
                          "params": {"seq": 1, "type": kind, "terminal": ADDR, "data": {}}});
        self.send(SUB, wire::DATA, format!("{line}\n").as_bytes())
            .await;
    }

    /// One read of a repository whose status is `status` (untracked only:
    /// no counts call) and whose grep finds `grep`.
    async fn serves_read(&mut self, fg: &str, status: &[u8], grep: Option<&[u8]>) {
        let req = self.expect("terminal.get").await;
        assert_eq!(req["params"]["terminal"], ADDR);
        self.reply(&req, terminal(fg)).await;
        self.exec(Shape::Top, fg, format!("{TOP}\n--\n").as_bytes(), 0)
            .await;
        self.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
        self.exec(Shape::Status, TOP, status, 0).await;
        if let Some(out) = grep {
            let req = self.expect("machine.exec").await;
            assert_eq!(req["params"]["argv"][11], "grep", "{req}");
            self.reply(&req, exec_out(out, 0)).await;
        }
        self.serves_no_base().await;
    }

    /// The section's read in a repository with no base: no origin/HEAD, no
    /// main, no master.
    async fn serves_no_base(&mut self) {
        self.exec(Shape::RemoteHead, TOP, b"", 1).await;
        self.exec(Shape::Verify(&RefName::local(0)), TOP, b"", 1)
            .await;
        self.exec(Shape::Verify(&RefName::local(1)), TOP, b"", 1)
            .await;
    }

    /// The section's read up to the log: origin/HEAD at origin/main.
    async fn serves_base(&mut self) {
        let origin = RefName::from_symref(b"refs/remotes/origin/main\n").unwrap();
        self.exec(Shape::RemoteHead, TOP, b"refs/remotes/origin/main\n", 0)
            .await;
        let id = format!("{BASE}\n");
        self.exec(Shape::Verify(&origin), TOP, id.as_bytes(), 0)
            .await;
        self.exec(Shape::MergeBase(&base(), &head()), TOP, id.as_bytes(), 0)
            .await;
    }

    /// A whole read of a clean repository whose branch holds `log`.
    async fn serves_read_with_log(&mut self, log: &[u8]) {
        let req = self.expect("terminal.get").await;
        self.reply(&req, terminal(TOP)).await;
        self.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
            .await;
        self.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
        self.exec(Shape::Status, TOP, b"", 0).await;
        self.serves_base().await;
        self.exec(log_shape(&base(), &head()), TOP, log, 0).await;
    }

    /// The partial-clone probe, answered as a full clone or as one whose
    /// remote has only a filter (Codex 283).
    async fn probe(&mut self, partial: bool) {
        let req = self.expect("machine.exec").await;
        assert_eq!(
            req["params"],
            build(Shape::PartialClone, TOP)[0].params(),
            "{req}"
        );
        if partial {
            self.reply(
                &req,
                exec_out(b"remote.origin.partialclonefilter\nblob:none\0", 0),
            )
            .await;
        } else {
            self.reply(&req, exec_out(FULL_CONFIG, 0)).await;
        }
    }

    /// The list's read of a clean repository, up to the section.
    async fn serves_clean_list(&mut self) {
        let req = self.expect("terminal.get").await;
        self.reply(&req, terminal(TOP)).await;
        self.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
            .await;
        self.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
        self.exec(Shape::Status, TOP, b"", 0).await;
    }

    /// The section's read on a Git that does not guard lazy fetches, the
    /// probe before each call (Codex 283).
    async fn serves_old_section(&mut self, log: &[u8]) {
        let origin = RefName::from_symref(b"refs/remotes/origin/main\n").unwrap();
        let id = format!("{BASE}\n");
        self.probe(false).await;
        self.exec(Shape::RemoteHead, TOP, b"refs/remotes/origin/main\n", 0)
            .await;
        self.probe(false).await;
        self.exec(Shape::Verify(&origin), TOP, id.as_bytes(), 0)
            .await;
        self.probe(false).await;
        self.exec(Shape::MergeBase(&base(), &head()), TOP, id.as_bytes(), 0)
            .await;
        self.probe(false).await;
        self.exec(log_shape(&base(), &head()), TOP, log, 0).await;
    }

    /// No request arrives within 10 s (under the hub's 45 s dead-link limit).
    async fn quiet(&mut self) {
        let got = tokio::time::timeout(Duration::from_secs(10), self.request()).await;
        assert!(got.is_err(), "unexpected request: {:?}", got.unwrap());
    }
}

const HEAD_OUT: &[u8] = b"sha1\ncccccccccccccccccccccccccccccccccccccccc\n";
fn head() -> Oid {
    Oid::parse("cccccccccccccccccccccccccccccccccccccccc").unwrap()
}
fn log_shape<'a>(base: &'a Oid, head: &'a Oid) -> Shape<'a> {
    Shape::Log {
        base,
        head,
        first_parent: true,
        subjects: true,
    }
}

const BASE: &str = "5555555555555555555555555555555555555555";

fn base() -> Oid {
    Oid::parse(BASE).unwrap()
}

/// A commit as the log prints it and as the hub reads it.
struct Fixture {
    id: String,
    parents: Vec<String>,
    time: i64,
    subject: &'static str,
    files: u64,
}

fn fixture(c: char, parents: &[char], time: i64, subject: &'static str, files: u64) -> Fixture {
    Fixture {
        id: c.to_string().repeat(40),
        parents: parents.iter().map(|p| p.to_string().repeat(40)).collect(),
        time,
        subject,
        files,
    }
}

fn log_of(cs: &[Fixture]) -> Vec<u8> {
    let mut out = Vec::new();
    for c in cs {
        out.extend_from_slice(
            format!(
                "\0{}\0{}\0{}\0{}\n",
                c.id,
                c.parents.join(" "),
                c.time,
                c.subject
            )
            .as_bytes(),
        );
        if c.files > 0 {
            out.extend_from_slice(format!("\n {} files changed\n", c.files).as_bytes());
        }
    }
    out
}

fn shown(c: &Fixture) -> ChangesCommit {
    ChangesCommit {
        id: c.id.clone(),
        short: c.id[..7].to_owned(),
        subject: c.subject.to_owned(),
        time_s: c.time,
        files: c.files,
        merge: c.parents.len() > 1,
    }
}

fn commit_of(c: &Fixture) -> Commit {
    Commit {
        id: Oid::parse(&c.id).unwrap(),
        parents: c.parents.iter().map(|p| Oid::parse(p).unwrap()).collect(),
        time: c.time,
        subject: c.subject.to_owned(),
        files: c.files,
    }
}

async fn connected(r: &mut Rig) -> (Core, Arc<Changes>) {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "blocked", 1)])
        .await;
    r.until_state(WS, connected_state).await;
    let ch = Arc::new(Changes::new(r.hub.clone(), WS.into(), ADDR.into()));
    (core, ch)
}

fn connected_state(s: &MachineState) -> bool {
    matches!(s, MachineState::Connected { .. })
}

fn spawn<T: Send + 'static>(
    f: impl Future<Output = T> + Send + 'static,
) -> tokio::task::JoinHandle<T> {
    tokio::spawn(f)
}

fn new_file(path: &str, n: u64) -> ChangesEntry {
    ChangesEntry {
        path: path.into(),
        kind: "new".into(),
        added: Some(n),
        removed: Some(0),
        opens: true,
    }
}

#[test]
fn the_folder_is_the_foreground_processs() {
    assert_eq!(
        folder_of(&terminal("/home/dev/src/website/app")).as_deref(),
        Some("/home/dev/src/website/app")
    );
    let mut t = terminal("");
    assert_eq!(folder_of(&t).as_deref(), Some(TOP));
    t["foreground"] = Value::Null;
    assert_eq!(folder_of(&t).as_deref(), Some(TOP));
    assert_eq!(folder_of(&json!({})), None);
}

#[test]
fn exec_replies() {
    let spawn_failed = CallError::Rpc {
        kind: Some("spawn_failed".into()),
        message: "spawn_failed".into(),
        hint: None,
    };
    assert_eq!(exec_of(Err(spawn_failed)), kudde_changes::Exec::SpawnFailed);
    assert!(matches!(
        exec_of(Err(CallError::Lost)),
        kudde_changes::Exec::Error(_)
    ));
    assert!(matches!(
        exec_of(Ok(exec_out(b"x", 0))),
        kudde_changes::Exec::Ran { code: Some(0), .. }
    ));
    assert!(matches!(
        exec_of(Ok(json!({"stdout": "", "stderr": "", "code": null,
                          "timed_out": true, "truncated": false, "ms": 30}))),
        kudde_changes::Exec::Ran {
            code: None,
            timed_out: true,
            ..
        }
    ));
}

/// Codex 287: a reply outside the core's `ExecResult` schema is an error,
/// never empty output with both flags false.
#[test]
fn a_malformed_exec_reply_is_an_error() {
    let b64 = base64::engine::general_purpose::STANDARD.encode(FULL_CONFIG);
    let good = exec_out(FULL_CONFIG, 0);
    let without = |key: &str| {
        let mut v = good.clone();
        v.as_object_mut().unwrap().remove(key);
        v
    };
    let with = |key: &str, value: Value| {
        let mut v = good.clone();
        v[key] = value;
        v
    };
    for (name, reply) in [
        ("Codex's case", json!({"code": 1, "stdout": "!"})),
        ("only code and stdout", json!({"code": 0, "stdout": b64})),
        ("no stdout", without("stdout")),
        ("no stderr", without("stderr")),
        ("no truncated", without("truncated")),
        ("no timed_out", without("timed_out")),
        ("stdout not base64", with("stdout", json!("!"))),
        ("stderr not base64", with("stderr", json!("!"))),
        ("stdout not a string", with("stdout", json!(7))),
        ("truncated not a boolean", with("truncated", json!("false"))),
        ("timed_out not a boolean", with("timed_out", json!(0))),
        ("code a string", with("code", json!("0"))),
        ("code a fraction", with("code", json!(0.5))),
        ("not an object", json!("ok")),
    ] {
        let got = exec_of(Ok(reply));
        assert!(
            matches!(got, kudde_changes::Exec::Error(_)),
            "{name}: {got:?}"
        );
        assert!(!kudde_changes::full_repository(got), "{name}");
    }
    assert!(kudde_changes::full_repository(exec_of(Ok(good))));
}

#[test]
fn which_events_read() {
    let line = |kind: &str| {
        format!(
            "{}\n",
            json!({"jsonrpc": "2.0", "method": "event", "params": {"type": kind, "terminal": ADDR}})
        )
    };
    assert!(wants_read(line("status").as_bytes()));
    assert!(wants_read(line("turn").as_bytes()));
    assert!(wants_read(line("missed").as_bytes()));
    assert!(!wants_read(line("title").as_bytes()));
    assert!(!wants_read(line("size").as_bytes()));
    let hb = json!({"jsonrpc": "2.0", "method": "heartbeat", "params": {}});
    assert!(!wants_read(format!("{hb}\n").as_bytes()));
    // Two lines in one frame: one of them is enough.
    let two = format!("{}{}", line("title"), line("turn"));
    assert!(wants_read(two.as_bytes()));
}

// Opening reads from the folder the title bar names, from the top; nothing
// but reads reach the core.
#[tokio::test(start_paused = true)]
async fn opening_reads_the_list() {
    let mut r = rig("ch-open");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_read(
        "/home/dev/src/website/app",
        b"?? notes.md\0?? vendor/sdk/\0",
        Some(b"notes.md\x003\n"),
    )
    .await;
    let v = read.await.unwrap();
    assert_eq!(
        v,
        ChangesView {
            list: ChangesList::Listed {
                entries: vec![
                    new_file("notes.md", 3),
                    ChangesEntry {
                        path: "vendor/sdk/".into(),
                        kind: "repository".into(),
                        added: None,
                        removed: None,
                        opens: false,
                    },
                ],
                capped: false,
            },
            open: None,
            diff: None,
            commits: Some(ChangesCommits::NoBase),
            commit: None,
            files: None,
            commit_metadata: None,
        }
    );
    core.quiet().await;
}

#[tokio::test(start_paused = true)]
async fn no_git_on_the_desk_is_not_a_repository() {
    let mut r = rig("ch-spawn");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    let req = core.expect("machine.exec").await;
    core.refuse(&req, "spawn_failed", "spawn_failed").await;
    let v = read.await.unwrap();
    assert_eq!(v.list, ChangesList::NotARepo);
    // branch-commits: no section, and no call for it.
    assert_eq!(v.commits, None);
    core.quiet().await;
}

#[tokio::test(start_paused = true)]
async fn a_failure_offers_retry_and_retry_reads_again() {
    let mut r = rig("ch-retry");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    let req = core.expect("machine.exec").await;
    let b64 = base64::engine::general_purpose::STANDARD;
    core.reply(
        &req,
        json!({"stdout": "", "stderr": b64.encode("fatal: detected dubious ownership in repository\n"),
               "code": 128, "timed_out": false, "truncated": false}),
    )
    .await;
    assert_eq!(
        read.await.unwrap().list,
        ChangesList::Failed {
            line: Some("fatal: detected dubious ownership in repository".into())
        }
    );
    // Retry: the same read again, on the subscription already held.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read(TOP, b"", None).await;
    assert_eq!(
        read.await.unwrap().list,
        ChangesList::Listed {
            entries: vec![],
            capped: false
        }
    );
}

// Events during a read give one more read, never more; titles and
// heartbeats none.
#[tokio::test(start_paused = true)]
async fn status_and_turn_events_ask_for_one_read() {
    let mut r = rig("ch-events");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    // While the read runs: three events.
    core.term_event("status").await;
    core.term_event("turn").await;
    core.term_event("status").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"", 0).await;
    core.serves_no_base().await;
    read.await.unwrap();
    assert!(ch.wait_change_async(10_000).await);
    assert!(
        !ch.wait_change_async(10_000).await,
        "one read for the burst"
    );
    core.term_event("title").await;
    assert!(!ch.wait_change_async(10_000).await);
    let c = ch.clone();
    let wait = spawn(async move { c.wait_change_async(10_000).await });
    tokio::time::sleep(Duration::from_secs(5)).await;
    core.term_event("turn").await;
    assert!(wait.await.unwrap());
    core.quiet().await;
}

// An open diff is fetched again after each read that still lists its file,
// and reads "No longer changed" once it is gone.
#[tokio::test(start_paused = true)]
async fn an_open_diff_follows_the_file() {
    let mut r = rig("ch-diff");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_read(TOP, b"?? notes.md\0", Some(b"notes.md\x001\n"))
        .await;
    read.await.unwrap();

    let diff = b"diff --git a/notes.md b/notes.md\nnew file mode 100644\nindex 0000000..1111111\n--- /dev/null\n+++ b/notes.md\n@@ -0,0 +1 @@\n+one\n";
    let path = kudde_changes::parse_status(b"?? notes.md\0").remove(0).path;
    let c = ch.clone();
    let open = spawn(async move { c.open_async(Some("notes.md".into())).await });
    core.exec(Shape::NewFile(&path), TOP, diff, 1).await;
    let v = open.await.unwrap();
    assert_eq!(v.open.as_deref(), Some("notes.md"));
    let Some(ChangesDiff::Lines {
        lines,
        headers,
        too_large,
    }) = v.diff
    else {
        panic!("{v:?}")
    };
    assert_eq!((lines.len(), headers, too_large), (7, 5, false));
    assert_eq!(lines[6].text, "+one");

    // The agent goes on: the list is read, and the open diff again.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read(TOP, b"?? notes.md\0", Some(b"notes.md\x002\n"))
        .await;
    let diff2 = [&diff[..], b"+two\n"].concat();
    core.exec(Shape::NewFile(&path), TOP, &diff2, 1).await;
    let v = read.await.unwrap();
    let Some(ChangesDiff::Lines { lines, .. }) = v.diff else {
        panic!("{v:?}")
    };
    assert_eq!(lines.len(), 8);

    // The agent removes it: no diff call, "No longer changed".
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read(TOP, b"", None).await;
    let v = read.await.unwrap();
    assert_eq!(v.diff, Some(ChangesDiff::NoLongerChanged));
    assert_eq!(v.open.as_deref(), Some("notes.md"));

    // Back to the list: no call.
    let v = ch.open_async(None).await;
    assert_eq!((v.open, v.diff), (None, None));
    core.quiet().await;
}

#[tokio::test(start_paused = true)]
async fn a_tracked_file_diffs_against_head() {
    let mut r = rig("ch-tracked");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b" M src/app.ts\0", 0).await;
    core.exec(
        Shape::Counts(Base::Head),
        TOP,
        b":100644 100644 aaa 000 M\0src/app.ts\x002\t1\tsrc/app.ts\0",
        0,
    )
    .await;
    core.serves_no_base().await;
    let v = read.await.unwrap();
    assert_eq!(
        v.list,
        ChangesList::Listed {
            entries: vec![ChangesEntry {
                path: "src/app.ts".into(),
                kind: "changed".into(),
                added: Some(2),
                removed: Some(1),
                opens: true,
            }],
            capped: false
        }
    );
    let path = kudde_changes::parse_status(b" M src/app.ts\0")
        .remove(0)
        .path;
    let c = ch.clone();
    let open = spawn(async move { c.open_async(Some("src/app.ts".into())).await });
    core.exec(Shape::Diff(Base::Head, &path), TOP, b"", 0).await;
    // An empty diff: changed back before it was opened.
    assert_eq!(open.await.unwrap().diff, Some(ChangesDiff::NoLongerChanged));
}

// A restored connection asks for a read; leaving drops the subscription.
#[tokio::test(start_paused = true)]
async fn a_restored_connection_reads_and_leaving_unsubscribes() {
    let mut r = rig("ch-reconnect");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_read(TOP, b"", None).await;
    read.await.unwrap();

    core.exit(0, "");
    let c = ch.clone();
    let wait = spawn(async move {
        let mut changed = false;
        for _ in 0..30 {
            if c.wait_change_async(10_000).await {
                changed = true;
                break;
            }
        }
        changed
    });
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "blocked", 1)])
        .await;
    core.changes_subscribed().await;
    assert!(wait.await.unwrap(), "a read after the connection came back");

    ch.leave_async().await;
    let f = loop {
        let f = wire::read_frame(&mut core.r).await.unwrap().unwrap();
        if f.channel == SUB {
            break f;
        }
    };
    assert_eq!(f.kind, wire::CLOSE, "the subscription is dropped");
    // Events sent after leaving are not held for the next visit.
    core.term_event("turn").await;
    assert!(!ch.wait_change_async(1_000).await);
}

/// Review 2026-11-16: a diff fetched for one file never lands under another.
#[tokio::test(start_paused = true)]
async fn a_slow_diff_of_the_last_file_does_not_land_under_the_next() {
    let mut r = rig("ch-stale");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_read(TOP, b"?? a.md\0?? b.md\0", Some(b"a.md\x001\nb.md\x001\n"))
        .await;
    read.await.unwrap();

    let diff = |p: &str, line: &str| {
        format!(
            "diff --git a/{p} b/{p}\nnew file mode 100644\nindex 0000000..1111111\n--- /dev/null\n+++ b/{p}\n@@ -0,0 +1 @@\n+{line}\n"
        )
    };
    // a.md is opened; its diff is slow.
    let c = ch.clone();
    let open_a = spawn(async move { c.open_async(Some("a.md".into())).await });
    let req_a = core.expect("machine.exec").await;
    assert_eq!(
        req_a["params"]["argv"].as_array().unwrap().last().unwrap(),
        "a.md"
    );
    // Back, then b.md, whose diff comes first.
    ch.open_async(None).await;
    let c = ch.clone();
    let open_b = spawn(async move { c.open_async(Some("b.md".into())).await });
    let req_b = core.expect("machine.exec").await;
    assert_eq!(
        req_b["params"]["argv"].as_array().unwrap().last().unwrap(),
        "b.md"
    );
    core.reply(&req_b, exec_out(diff("b.md", "bee").as_bytes(), 1))
        .await;
    open_b.await.unwrap();
    core.reply(&req_a, exec_out(diff("a.md", "ay").as_bytes(), 1))
        .await;
    open_a.await.unwrap();

    let v = ch.view();
    assert_eq!(v.open.as_deref(), Some("b.md"));
    let Some(ChangesDiff::Lines { lines, .. }) = v.diff else {
        panic!("{v:?}")
    };
    assert_eq!(lines.last().unwrap().text, "+bee");
}

/// Review 2026-11-16: the screen going off mid-read stops the read's
/// remaining calls; the next read starts again.
#[tokio::test(start_paused = true)]
async fn leaving_during_a_read_stops_its_calls() {
    let mut r = rig("ch-leave-mid");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    let head = core.expect("machine.exec").await;
    let c = ch.clone();
    let leave = spawn(async move { c.leave_async().await });
    // The flag is set before leave waits for anything.
    while !ch.has_left() {
        tokio::task::yield_now().await;
    }
    core.reply(&head, exec_out(HEAD_OUT, 0)).await;
    let v = read.await.unwrap();
    leave.await.unwrap();
    assert_eq!(
        v.list,
        ChangesList::Reading,
        "nothing listed from a read cut short"
    );
    core.quiet().await;

    // Back on: the lifecycle resumes, then a read runs whole.
    ch.resume();
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_read(TOP, b"", None).await;
    let v = read.await.unwrap();
    assert_eq!(
        v.list,
        ChangesList::Listed {
            entries: vec![],
            capped: false
        }
    );
}

// --- branch-commits (#52) task 2.2: the section read on the existing
// triggers, a commit's files and diffs read once ---

fn three() -> Vec<Fixture> {
    vec![
        fixture('c', &['b', 'd'], 1_700_000_300, "Merge topic", 2),
        fixture('b', &['a'], 1_700_000_200, "Style the nav", 2),
        fixture('a', &['5'], 1_700_000_100, "Add the nav", 1),
    ]
}

// Scenario: An agent that commits as it goes; the section is read with the
// list, and again on the list's triggers.
#[tokio::test(start_paused = true)]
async fn the_section_is_read_with_the_list() {
    let mut r = rig("ch-commits");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    core.serves_read_with_log(&log_of(&cs)).await;
    let v = read.await.unwrap();
    assert_eq!(
        v.list,
        ChangesList::Listed {
            entries: vec![],
            capped: false
        }
    );
    assert_eq!(
        v.commits,
        Some(ChangesCommits::Listed {
            base: "origin/main".into(),
            total: 3,
            commits: cs.iter().map(shown).collect(),
        })
    );
    assert!(v.commits.as_ref().is_some_and(|c| matches!(c,
        ChangesCommits::Listed { commits, .. } if commits[0].merge && !commits[1].merge)));
    assert_eq!((v.commit, v.files), (None, None));
    core.quiet().await;

    // A turn: the list and the section are read again.
    core.term_event("turn").await;
    assert!(ch.wait_change_async(10_000).await);
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    let mut more = vec![fixture('e', &['c'], 1_700_000_400, "Document the nav", 1)];
    more.extend(three());
    core.serves_read_with_log(&log_of(&more)).await;
    let v = read.await.unwrap();
    let Some(ChangesCommits::Listed { total, commits, .. }) = v.commits else {
        panic!("{v:?}")
    };
    assert_eq!((total, commits.len()), (4, 4));
    core.quiet().await;
}

// Scenario: Many commits: 51 in the log asks for the count.
#[tokio::test(start_paused = true)]
async fn more_than_fifty_are_counted() {
    let mut r = rig("ch-commits-many");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs: Vec<Fixture> = (0..51)
        .map(|i| Fixture {
            id: format!("{:040x}", i + 1),
            parents: vec![format!("{:040x}", i + 2)],
            time: 1_700_000_000 - i as i64,
            subject: "work",
            files: 1,
        })
        .collect();
    core.serves_read_with_log(&log_of(&cs)).await;
    core.exec(Shape::Count(&base(), &head()), TOP, b"300\n", 0)
        .await;
    let v = read.await.unwrap();
    let Some(ChangesCommits::Listed { total, commits, .. }) = v.commits else {
        panic!("{v:?}")
    };
    assert_eq!((total, commits.len()), (300, 50));
    assert_eq!(commits[0].id, format!("{:040x}", 1));
    core.quiet().await;
}

// Scenario: Shallow clone, and a section that fails: the list is unaffected.
#[tokio::test(start_paused = true)]
async fn the_section_failing_leaves_the_list() {
    let mut r = rig("ch-commits-fail");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"?? notes.md\0", 0).await;
    let req = core.expect("machine.exec").await;
    core.reply(&req, exec_out(b"notes.md\x002\n", 0)).await;
    let origin = RefName::from_symref(b"refs/remotes/origin/main\n").unwrap();
    core.exec(Shape::RemoteHead, TOP, b"refs/remotes/origin/main\n", 0)
        .await;
    core.exec(
        Shape::Verify(&origin),
        TOP,
        format!("{BASE}\n").as_bytes(),
        0,
    )
    .await;
    // Shallow: no merge base.
    core.exec(Shape::MergeBase(&base(), &head()), TOP, b"", 1)
        .await;
    let v = read.await.unwrap();
    assert_eq!(
        v.commits,
        Some(ChangesCommits::NoMergeBase {
            base: "origin/main".into()
        })
    );
    assert_eq!(
        v.list,
        ChangesList::Listed {
            entries: vec![new_file("notes.md", 2)],
            capped: false
        }
    );

    // The log refused: the section fails with git's line, the list stays.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"", 0).await;
    core.serves_base().await;
    let req = core.expect("machine.exec").await;
    let b64 = base64::engine::general_purpose::STANDARD;
    core.reply(
        &req,
        json!({"stdout": "", "stderr": b64.encode("fatal: bad object\n"),
               "code": 128, "timed_out": false, "truncated": false}),
    )
    .await;
    let v = read.await.unwrap();
    assert_eq!(
        v.commits,
        Some(ChangesCommits::Failed {
            line: Some("fatal: bad object".into())
        })
    );
    assert_eq!(
        v.list,
        ChangesList::Listed {
            entries: vec![],
            capped: false
        }
    );
    core.quiet().await;
}

/// Scenario: A commit's diff. A commit's files and diffs never change: each
/// is read once, never again on a refresh (design D4).
#[tokio::test(start_paused = true)]
async fn a_commits_files_and_diffs_are_read_once() {
    let mut r = rig("ch-commit-open");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    core.serves_read_with_log(&log_of(&cs)).await;
    read.await.unwrap();

    // The merge commit opens against its first parent.
    let merge = commit_of(&cs[0]);
    let c = ch.clone();
    let id = cs[0].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    core.exec(
        Shape::CommitFiles(&merge),
        TOP,
        b":100644 100644 aaa bbb M\0src/a.ts\0:000000 100644 000 ccc A\0src/b.ts\x002\t1\tsrc/a.ts\x004\t0\tsrc/b.ts\0",
        0,
    )
    .await;
    let v = open.await.unwrap();
    assert_eq!(v.commit.as_deref(), Some(cs[0].id.as_str()));
    assert_eq!((v.open.clone(), v.diff.clone()), (None, None));
    let files = ChangesCommitFiles::Listed {
        entries: vec![
            ChangesEntry {
                path: "src/a.ts".into(),
                kind: "changed".into(),
                added: Some(2),
                removed: Some(1),
                opens: true,
            },
            ChangesEntry {
                path: "src/b.ts".into(),
                kind: "added".into(),
                added: Some(4),
                removed: Some(0),
                opens: true,
            },
        ],
        capped: false,
    };
    assert_eq!(v.files, Some(files.clone()));
    // The list and the section are kept under it.
    assert!(matches!(v.commits, Some(ChangesCommits::Listed { .. })));

    // A refresh reads the list and the section, not the commit's files.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read_with_log(&log_of(&cs[1..])).await;
    let v = read.await.unwrap();
    assert_eq!(v.files, Some(files.clone()));
    assert_eq!(v.commit_metadata, Some(shown(&cs[0])));
    core.quiet().await;

    // A file in the commit opens its diff in that commit.
    let path = kudde_changes::parse_status(b" M src/a.ts\0").remove(0).path;
    let c = ch.clone();
    let open = spawn(async move { c.open_async(Some("src/a.ts".into())).await });
    let diff = b"diff --git a/src/a.ts b/src/a.ts\nindex aaa..bbb 100644\n--- a/src/a.ts\n+++ b/src/a.ts\n@@ -1 +1,2 @@\n-old\n+new\n+more\n";
    core.exec(Shape::CommitDiff(&merge, &path), TOP, diff, 0)
        .await;
    let v = open.await.unwrap();
    assert_eq!(v.open.as_deref(), Some("src/a.ts"));
    let Some(ChangesDiff::Lines { lines, headers, .. }) = v.diff.clone() else {
        panic!("{v:?}")
    };
    assert_eq!((lines.len(), headers), (8, 4));

    // A refresh does not fetch it again.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read_with_log(&log_of(&cs)).await;
    let again = read.await.unwrap();
    assert_eq!(again.diff, v.diff);
    core.quiet().await;

    // Back: the commit's files, then the list; no call.
    let v = ch.open_async(None).await;
    assert_eq!((v.open, v.diff), (None, None));
    assert_eq!(v.commit.as_deref(), Some(cs[0].id.as_str()));
    let v = ch.open_commit_async(None).await;
    assert_eq!((v.commit, v.files), (None, None));
    // Opened again: from what was read.
    let v = ch.open_commit_async(Some(cs[0].id.clone())).await;
    assert_eq!(v.files, Some(files));
    core.quiet().await;
}

#[tokio::test(start_paused = true)]
async fn a_failed_commit_read_is_read_again_on_retry() {
    let mut r = rig("ch-commit-retry");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    core.serves_read_with_log(&log_of(&cs)).await;
    read.await.unwrap();

    let plain = commit_of(&cs[1]);
    let c = ch.clone();
    let id = cs[1].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    let req = core.expect("machine.exec").await;
    assert_eq!(
        req["params"],
        build(Shape::CommitFiles(&plain), TOP).remove(0).params()
    );
    let b64 = base64::engine::general_purpose::STANDARD;
    core.reply(
        &req,
        json!({"stdout": "", "stderr": b64.encode("fatal: unable to read tree\n"),
               "code": 128, "timed_out": false, "truncated": false}),
    )
    .await;
    assert_eq!(
        open.await.unwrap().files,
        Some(ChangesCommitFiles::Failed {
            line: Some("fatal: unable to read tree".into())
        })
    );
    // Retry reads again, the commit's files included.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_read_with_log(&log_of(&cs)).await;
    core.exec(
        Shape::CommitFiles(&plain),
        TOP,
        b":100644 100644 aaa bbb M\0src/a.ts\x001\t1\tsrc/a.ts\0",
        0,
    )
    .await;
    let v = read.await.unwrap();
    assert!(
        matches!(v.files, Some(ChangesCommitFiles::Listed { .. })),
        "{v:?}"
    );
    core.quiet().await;

    // A commit no longer listed does not open, and changes nothing: no call
    // (review 287c: no pane whose Retry can never work).
    let before = ch.view();
    let v = ch.open_commit_async(Some("9".repeat(40))).await;
    assert_eq!(v, before);
    core.quiet().await;
}

/// Leaving during the section's read stops its calls, as for the list's.
#[tokio::test(start_paused = true)]
async fn leaving_during_the_sections_read_stops_its_calls() {
    let mut r = rig("ch-commits-leave");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"", 0).await;
    core.exec(Shape::Version, TOP, b"git version 2.56.0\n", 0)
        .await;
    let remote = core.expect("machine.exec").await;
    let c = ch.clone();
    let leave = spawn(async move { c.leave_async().await });
    while !ch.has_left() {
        tokio::task::yield_now().await;
    }
    core.reply(&remote, exec_out(b"", 1)).await;
    read.await.unwrap();
    leave.await.unwrap();
    core.quiet().await;
}

#[tokio::test(start_paused = true)]
async fn old_git_skips_each_partial_repository_and_probes_the_desk_once() {
    let mut r = rig("ch-partial-old");
    let (mut core, _) = connected(&mut r).await;
    for (i, config) in [
        b"remote.origin.promisor\ntrue\0".as_slice(),
        b"extensions.partialclone\norigin\0",
        FULL_CONFIG,
    ]
    .into_iter()
    .enumerate()
    {
        let c = Changes::new(r.hub.clone(), WS.into(), ADDR.into());
        let read = spawn(async move { c.read_async().await });
        core.changes_subscribed().await;
        let req = core.expect("terminal.get").await;
        core.reply(&req, terminal(TOP)).await;
        core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
            .await;
        core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
        core.exec(Shape::Status, TOP, b"", 0).await;
        if i == 0 {
            let req = core.expect("machine.exec").await;
            assert_eq!(req["params"], build(Shape::Version, TOP)[0].params());
            core.reply(&req, exec_out(b"git version 2.45.0.windows.1\n", 0))
                .await;
        }
        let req = core.expect("machine.exec").await;
        assert_eq!(req["params"], build(Shape::PartialClone, TOP)[0].params());
        core.reply(&req, exec_out(config, 0)).await;
        if config == FULL_CONFIG {
            // The probe passed: it runs again before each later call.
            core.exec(Shape::RemoteHead, TOP, b"", 1).await;
            core.probe(false).await;
            core.exec(Shape::Verify(&RefName::local(0)), TOP, b"", 1)
                .await;
            core.probe(false).await;
            core.exec(Shape::Verify(&RefName::local(1)), TOP, b"", 1)
                .await;
        }
        let view = read.await.unwrap();
        assert_eq!(
            view.list,
            ChangesList::Listed {
                entries: vec![],
                capped: false
            }
        );
        assert_eq!(
            view.commits,
            (config == FULL_CONFIG).then_some(ChangesCommits::NoBase)
        );
        core.quiet().await;
    }
}

#[tokio::test(start_paused = true)]
async fn leaving_before_queued_taps_and_retry_refuses_all_requests() {
    let mut r = rig("ch-leave-queued");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    // Have a valid file and a valid commit to tap.
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"?? notes.md\0", 0).await;
    let req = core.expect("machine.exec").await;
    core.reply(&req, exec_out(b"notes.md\x001\n", 0)).await;
    core.serves_base().await;
    core.exec(log_shape(&base(), &head()), TOP, &log_of(&cs), 0)
        .await;
    let before = read.await.unwrap();

    ch.leave_async().await;
    let c = ch.clone();
    let work = spawn(async move {
        assert_eq!(c.open_async(Some("notes.md".into())).await, before);
        assert_eq!(c.open_commit_async(Some(cs[0].id.clone())).await, before);
        assert_eq!(c.read_async().await, before);
    });
    core.quiet().await;
    work.await.unwrap();
}

#[tokio::test(start_paused = true)]
async fn a_late_worktree_diff_cannot_replace_the_commit_diff_of_the_same_path() {
    let mut r = rig("ch-diff-origin");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    let req = core.expect("terminal.get").await;
    core.reply(&req, terminal(TOP)).await;
    core.exec(Shape::Top, TOP, format!("{TOP}\n--\n").as_bytes(), 0)
        .await;
    core.exec(Shape::Head, TOP, HEAD_OUT, 0).await;
    core.exec(Shape::Status, TOP, b"?? notes.md\0", 0).await;
    let req = core.expect("machine.exec").await;
    core.reply(&req, exec_out(b"notes.md\x001\n", 0)).await;
    core.serves_base().await;
    core.exec(log_shape(&base(), &head()), TOP, &log_of(&cs), 0)
        .await;
    read.await.unwrap();

    let c = ch.clone();
    let worktree = spawn(async move { c.open_async(Some("notes.md".into())).await });
    let pending = core.expect("machine.exec").await;
    assert!(
        pending["params"]["argv"]
            .as_array()
            .unwrap()
            .contains(&json!("--no-index"))
    );
    ch.open_async(None).await;

    let c = ch.clone();
    let id = cs[0].id.clone();
    let commit = spawn(async move { c.open_commit_async(Some(id)).await });
    let merge = commit_of(&cs[0]);
    core.exec(
        Shape::CommitFiles(&merge),
        TOP,
        b":000000 100644 000 aaa A\0notes.md\x001\t0\tnotes.md\0",
        0,
    )
    .await;
    commit.await.unwrap();

    let c = ch.clone();
    let diff = spawn(async move { c.open_async(Some("notes.md".into())).await });
    let path = kudde_changes::parse_status(b"?? notes.md\0").remove(0).path;
    core.exec(Shape::CommitDiff(&merge, &path), TOP,
        b"diff --git a/notes.md b/notes.md\nnew file mode 100644\n--- /dev/null\n+++ b/notes.md\n@@ -0,0 +1 @@\n+committed\n", 0).await;
    let committed = diff.await.unwrap().diff;
    assert!(matches!(committed, Some(ChangesDiff::Lines { .. })));

    core.reply(&pending, exec_out(b"diff --git a/notes.md b/notes.md\nnew file mode 100644\n--- /dev/null\n+++ b/notes.md\n@@ -0,0 +1 @@\n+worktree\n", 1)).await;
    assert_eq!(worktree.await.unwrap().diff, committed);
}

/// Codex 283: the desk's Git is read again on a new connection, so a desk
/// replaced under the same name never inherits a trusted version.
#[tokio::test(start_paused = true)]
async fn a_new_connection_reads_the_desks_git_again() {
    let mut r = rig("ch-version-conn");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    core.exec(Shape::Version, TOP, b"git version 2.56.0\n", 0)
        .await;
    core.serves_no_base().await;
    read.await.unwrap();

    core.exit(0, "");
    let mut core = r.core().await;
    core.connect("0.1.15", vec![agent(ADDR, "blocked", 1)])
        .await;
    while r.hub.live_conn(WS).is_none() {
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    let c = Arc::new(Changes::new(r.hub.clone(), WS.into(), ADDR.into()));
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    let req = core.expect("machine.exec").await;
    assert_eq!(req["params"], build(Shape::Version, TOP)[0].params());
    core.reply(&req, exec_out(b"git version 2.45.0\n", 0)).await;
    core.probe(true).await;
    let v = read.await.unwrap();
    assert_eq!(v.commits, None);
    core.quiet().await;
}

/// Codex 283: on a Git that does not guard lazy fetches, the probe runs
/// before every history call, a commit's files and a file's diff included;
/// a partial clone found there stops the call.
#[tokio::test(start_paused = true)]
async fn old_git_probes_before_every_history_call() {
    let mut r = rig("ch-probe-each");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    core.exec(Shape::Version, TOP, b"git version 2.45.0\n", 0)
        .await;
    let cs = three();
    core.serves_old_section(&log_of(&cs)).await;
    let v = read.await.unwrap();
    assert!(
        matches!(v.commits, Some(ChangesCommits::Listed { .. })),
        "{v:?}"
    );

    // The repository became a partial clone: the commit does not open.
    let c = ch.clone();
    let id = cs[1].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    core.probe(true).await;
    let v = open.await.unwrap();
    assert_eq!(v.files, Some(ChangesCommitFiles::Failed { line: None }));
    core.quiet().await;

    // Full again: the commit opens, then its file's diff meets a partial clone.
    let plain = commit_of(&cs[1]);
    let c = ch.clone();
    let id = cs[1].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    core.probe(false).await;
    core.exec(
        Shape::CommitFiles(&plain),
        TOP,
        b":100644 100644 aaa bbb M\0src/a.ts\x001\t1\tsrc/a.ts\0",
        0,
    )
    .await;
    let v = open.await.unwrap();
    assert!(
        matches!(v.files, Some(ChangesCommitFiles::Listed { .. })),
        "{v:?}"
    );
    let c = ch.clone();
    let open = spawn(async move { c.open_async(Some("src/a.ts".into())).await });
    core.probe(true).await;
    let v = open.await.unwrap();
    assert_eq!(v.diff, Some(ChangesDiff::Failed { line: None }));
    core.quiet().await;
}

/// Codex 283: a commit tap queued from the last list does nothing once a
/// refresh took the section away.
#[tokio::test(start_paused = true)]
async fn a_commit_tap_after_the_section_went_away_changes_nothing() {
    let mut r = rig("ch-tap-absent");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    core.exec(Shape::Version, TOP, b"git version 2.45.0\n", 0)
        .await;
    let cs = three();
    core.serves_old_section(&log_of(&cs)).await;
    read.await.unwrap();

    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_clean_list().await;
    core.probe(true).await;
    let absent = read.await.unwrap();
    assert_eq!(absent.commits, None);

    let v = ch.open_commit_async(Some(cs[0].id.clone())).await;
    assert_eq!(v, absent);
    core.quiet().await;
}

/// Review 287c: a tap queued from a list whose section has since failed
/// changes nothing either.
#[tokio::test(start_paused = true)]
async fn a_commit_tap_after_the_section_failed_changes_nothing() {
    let mut r = rig("ch-tap-failed");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    core.serves_read_with_log(&log_of(&cs)).await;
    read.await.unwrap();

    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_clean_list().await;
    core.serves_base().await;
    core.exec(log_shape(&base(), &head()), TOP, b"", 128).await;
    let failed = read.await.unwrap();
    assert!(
        matches!(failed.commits, Some(ChangesCommits::Failed { .. })),
        "{failed:?}"
    );

    let v = ch.open_commit_async(Some(cs[0].id.clone())).await;
    assert_eq!(v, failed);
    core.quiet().await;
}

const ONE_FILE: &[u8] = b":100644 100644 aaa bbb M\0src/a.ts\x001\t1\tsrc/a.ts\0";

/// Codex 287: a files reply that lands after a refresh took the section
/// away is not kept, and a tap queued from the old list changes nothing.
#[tokio::test(start_paused = true)]
async fn a_late_files_reply_after_the_section_went_away_opens_nothing() {
    let mut r = rig("ch-tap-late-files");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    core.exec(Shape::Version, TOP, b"git version 2.45.0\n", 0)
        .await;
    let cs = three();
    core.serves_old_section(&log_of(&cs)).await;
    read.await.unwrap();

    // The commit's files are asked for, and the reply is held.
    let plain = commit_of(&cs[1]);
    let c = ch.clone();
    let id = cs[1].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    core.probe(false).await;
    let files = core.expect("machine.exec").await;
    assert_eq!(
        files["params"],
        build(Shape::CommitFiles(&plain), TOP)[0].params()
    );

    // A refresh meets a partial clone: the section goes, the commit with it.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.serves_clean_list().await;
    core.probe(true).await;
    let absent = read.await.unwrap();
    assert_eq!((&absent.commits, &absent.commit), (&None, &None));

    // The held reply lands, then the tap queued from the old list.
    core.reply(&files, exec_out(ONE_FILE, 0)).await;
    open.await.unwrap();
    let v = ch.open_commit_async(Some(cs[1].id.clone())).await;
    assert_eq!(v, absent);
    core.quiet().await;
}

/// Codex 287: a read commit a refresh no longer lists stays open, but once
/// left it does not open again from a tap queued from the old list.
#[tokio::test(start_paused = true)]
async fn a_read_commit_no_longer_listed_does_not_reopen_after_back() {
    let mut r = rig("ch-tap-unlisted-read");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    let cs = three();
    core.serves_read_with_log(&log_of(&cs)).await;
    read.await.unwrap();

    let plain = commit_of(&cs[2]);
    let c = ch.clone();
    let id = cs[2].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    core.exec(Shape::CommitFiles(&plain), TOP, ONE_FILE, 0)
        .await;
    open.await.unwrap();

    // The branch was rewritten: the refresh lists another commit only.
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    let other = [fixture('e', &['5'], 1_700_000_400, "Other work", 1)];
    core.serves_read_with_log(&log_of(&other)).await;
    let v = read.await.unwrap();
    assert_eq!(v.commit.as_deref(), Some(cs[2].id.as_str()), "{v:?}");

    let back = ch.open_commit_async(None).await;
    assert_eq!(back.commit, None);
    let v = ch.open_commit_async(Some(cs[2].id.clone())).await;
    assert_eq!(v, back);
    core.quiet().await;
}

/// Review 287c: leaving while the probe before a commit's files runs stops
/// the files' call.
#[tokio::test(start_paused = true)]
async fn leaving_during_the_probe_before_a_commit_stops_its_call() {
    let mut r = rig("ch-probe-leave");
    let (mut core, ch) = connected(&mut r).await;
    let c = ch.clone();
    let read = spawn(async move { c.read_async().await });
    core.changes_subscribed().await;
    core.serves_clean_list().await;
    core.exec(Shape::Version, TOP, b"git version 2.45.0\n", 0)
        .await;
    let cs = three();
    core.serves_old_section(&log_of(&cs)).await;
    read.await.unwrap();

    let c = ch.clone();
    let id = cs[1].id.clone();
    let open = spawn(async move { c.open_commit_async(Some(id)).await });
    let probe = core.expect("machine.exec").await;
    assert_eq!(probe["params"], build(Shape::PartialClone, TOP)[0].params());
    ch.leave_async().await;
    core.reply(&probe, exec_out(FULL_CONFIG, 0)).await;
    open.await.unwrap();
    core.quiet().await;
}
