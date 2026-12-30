//! The Changes view's hub half (OpenSpec change `changes-view`, design D5):
//! reads the agent's uncommitted changes through `machine.exec` with
//! `kudde-changes`' fixed calls, and tells the screen when to read again (a
//! status, turn or missed event of the terminal, or a restored connection).
//! It never sends anything to the terminal.

use super::{Conn, HubCore};
use herdr_proto::rpc::{CallError, Client, Stream, StreamItem};
use kudde_changes::{
    Commit, CommitFiles, Commits, CommitsReader, CommitsStep, Exec, GitVersion, Kind, List,
    Outcome, Reader, Shape, Step, build, commit_diff_call, commit_files_call, diff_call,
    full_repository, parse_commit_files, parse_diff,
};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// One file in the list.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ChangesEntry {
    /// The path from the repository's top, also the key for
    /// [`Changes::open`].
    pub path: String,
    /// The status word: changed, added, deleted, new, conflict, submodule or
    /// repository.
    pub kind: String,
    /// Lines added (a new file: its line count) and removed; None when not
    /// counted (binary, empty, submodule, repository).
    pub added: Option<u64>,
    pub removed: Option<u64>,
    /// Whether a tap opens its diff.
    pub opens: bool,
}

#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum ChangesList {
    /// Nothing read yet ("Reading the changes…").
    Reading,
    NotARepo,
    /// "Could not read the changes", git's first error line, Retry.
    Failed {
        line: Option<String>,
    },
    Listed {
        entries: Vec<ChangesEntry>,
        /// "Showing the first 1,000 changed files".
        capped: bool,
    },
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ChangesLine {
    pub text: String,
    /// Cut at 4,000 characters ("… (cut)").
    pub cut: bool,
}

#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum ChangesDiff {
    /// The open file's diff is being fetched.
    Reading,
    Lines {
        lines: Vec<ChangesLine>,
        /// How many of `lines` are file headers.
        headers: u32,
        /// "Too large to show on the phone".
        too_large: bool,
    },
    NoLongerChanged,
    Failed {
        line: Option<String>,
    },
}

/// A commit of the branch not on the base (branch-commits).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ChangesCommit {
    /// The full id, also the key for [`Changes::open_commit`].
    pub id: String,
    /// The first seven digits.
    pub short: String,
    /// Cut at 200 bytes.
    pub subject: String,
    /// Author time, seconds since the epoch.
    pub time_s: i64,
    /// Files changed against its first parent.
    pub files: u64,
    /// A merge commit: its files are shown against its first parent.
    pub merge: bool,
}

/// The section below the uncommitted list.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum ChangesCommits {
    /// "No main branch found. Looked for the remote's default, main and master."
    NoBase,
    /// "Could not find where this branch left <base>".
    NoMergeBase { base: String },
    /// "Commits not on <base> (<total>)" over the newest 50; none: "No
    /// commits beyond <base>". More than listed: "Showing the newest 50
    /// commits".
    Listed {
        base: String,
        total: u64,
        commits: Vec<ChangesCommit>,
    },
    /// "Could not read the changes", git's first error line.
    Failed { line: Option<String> },
}

/// The open commit's files.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum ChangesCommitFiles {
    Reading,
    Listed {
        entries: Vec<ChangesEntry>,
        /// "Showing the first 1,000 changed files".
        capped: bool,
    },
    Failed {
        line: Option<String>,
    },
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ChangesView {
    pub list: ChangesList,
    /// The open file's path and diff; None when the list shows. With a
    /// commit open, the file is that commit's.
    pub open: Option<String>,
    pub diff: Option<ChangesDiff>,
    /// The branch's commits; None: no section (not read yet, not a
    /// repository, no commit yet).
    #[uniffi(default = None)]
    pub commits: Option<ChangesCommits>,
    /// The open commit's id and files; None when the list shows.
    #[uniffi(default = None)]
    pub commit: Option<String>,
    #[uniffi(default = None)]
    pub files: Option<ChangesCommitFiles>,
    /// Metadata retained when a refresh drops the open commit from the section.
    #[uniffi(default = None)]
    pub commit_metadata: Option<ChangesCommit>,
}

/// The folder to read: the foreground process's (the folder the title bar
/// names), else the terminal's own.
pub(crate) fn folder_of(terminal: &Value) -> Option<String> {
    [&terminal["foreground"]["cwd"], &terminal["cwd"]]
        .into_iter()
        .filter_map(Value::as_str)
        .find(|c| !c.is_empty())
        .map(str::to_owned)
}

/// A `machine.exec` reply as `kudde-changes` takes it.
pub(crate) fn exec_of(reply: Result<Value, CallError>) -> Exec {
    match reply {
        Ok(v) => Exec::from_result(&v),
        Err(e) if e.kind() == Some("spawn_failed") => Exec::SpawnFailed,
        Err(e) => Exec::Error(e.kind().unwrap_or("no answer").to_owned()),
    }
}

/// Whether a frame of the terminal's event stream asks for a read: a
/// status, turn or missed event (not a heartbeat, title or size change).
pub(crate) fn wants_read(frame: &[u8]) -> bool {
    frame
        .split(|&b| b == b'\n')
        .filter_map(|l| serde_json::from_slice::<Value>(l).ok())
        .any(|v| {
            v["method"] == "missed"
                || matches!(
                    v["params"]["type"].as_str(),
                    Some("status" | "turn" | "missed")
                )
        })
}

/// How long the phone waits for a call past git's own timeout.
const MARGIN: Duration = Duration::from_secs(10);

fn entry_of(e: &kudde_changes::Entry) -> ChangesEntry {
    ChangesEntry {
        path: e.path.display(),
        kind: word(e.kind).into(),
        added: e.counts.map(|c| c.0),
        removed: e.counts.map(|c| c.1),
        opens: e.kind != Kind::Repository && std::str::from_utf8(e.path.as_bytes()).is_ok(),
    }
}

fn list_of(o: &Option<Outcome<List>>) -> ChangesList {
    match o {
        None => ChangesList::Reading,
        Some(Outcome::NotARepo) => ChangesList::NotARepo,
        Some(Outcome::Failed(line)) => ChangesList::Failed { line: line.clone() },
        Some(Outcome::Ok(l)) => ChangesList::Listed {
            entries: l.entries.iter().map(entry_of).collect(),
            capped: l.capped,
        },
    }
}

fn commit_of(c: &Commit) -> ChangesCommit {
    ChangesCommit {
        id: c.id.as_str().to_owned(),
        short: c.id.short().to_owned(),
        subject: c.subject.clone(),
        time_s: c.time,
        files: c.files,
        merge: c.is_merge(),
    }
}

fn commits_of(o: &Option<Outcome<Commits>>) -> Option<ChangesCommits> {
    match o {
        None | Some(Outcome::Ok(Commits::Unborn)) => None,
        Some(Outcome::Ok(Commits::NoBase)) => Some(ChangesCommits::NoBase),
        Some(Outcome::Ok(Commits::NoMergeBase { base })) => {
            Some(ChangesCommits::NoMergeBase { base: base.clone() })
        }
        Some(Outcome::Ok(Commits::Listed {
            base,
            commits,
            total,
        })) => Some(ChangesCommits::Listed {
            base: base.clone(),
            total: *total,
            commits: commits.iter().map(commit_of).collect(),
        }),
        Some(Outcome::NotARepo) => Some(ChangesCommits::Failed { line: None }),
        Some(Outcome::Failed(line)) => Some(ChangesCommits::Failed { line: line.clone() }),
    }
}

fn files_of(f: &CommitFiles) -> ChangesCommitFiles {
    ChangesCommitFiles::Listed {
        entries: f.entries.iter().map(entry_of).collect(),
        capped: f.capped,
    }
}

fn diff_of(o: Outcome<kudde_changes::Diff>) -> ChangesDiff {
    match o {
        Outcome::Ok(d) if d.is_empty() => ChangesDiff::NoLongerChanged,
        Outcome::Ok(d) => ChangesDiff::Lines {
            headers: d.headers as u32,
            too_large: d.too_large,
            lines: d
                .lines
                .into_iter()
                .map(|l| ChangesLine {
                    text: l.text,
                    cut: l.cut,
                })
                .collect(),
        },
        Outcome::NotARepo | Outcome::Failed(None) => ChangesDiff::Failed { line: None },
        Outcome::Failed(line) => ChangesDiff::Failed { line },
    }
}

async fn run(c: &Client, call: &kudde_changes::Call) -> Exec {
    let wait = Duration::from_secs(call.timeout_s) + MARGIN;
    exec_of(c.call_timeout("machine.exec", call.params(), wait).await)
}

/// The status word of an entry.
pub(crate) fn word(kind: Kind) -> &'static str {
    match kind {
        Kind::Changed => "changed",
        Kind::Added => "added",
        Kind::Deleted => "deleted",
        Kind::New => "new",
        Kind::Conflict => "conflict",
        Kind::Submodule => "submodule",
        Kind::Repository => "repository",
    }
}

/// The desk's Git, read once per connection and shared by all its Changes
/// screens, concurrent reads included. A new connection reads it again, so a
/// desk replaced under the same name never inherits it (Codex 283).
pub(crate) type GitProbe = Arc<tokio::sync::OnceCell<Option<GitVersion>>>;

/// What is held between calls.
#[derive(Default)]
struct Held {
    list: Option<Outcome<List>>,
    open: Option<String>,
    diff: Option<ChangesDiff>,
    /// The section, read with the list.
    commits: Option<Outcome<Commits>>,
    /// The open commit's id and what its files show.
    commit: Option<String>,
    commit_metadata: Option<Commit>,
    files: Option<ChangesCommitFiles>,
    /// Commits whose files were read: they never change (design D4).
    read: HashMap<String, (Commit, CommitFiles)>,
}

impl Held {
    /// The listed commit `id`.
    fn listed(&self, id: &str) -> Option<&Commit> {
        match &self.commits {
            Some(Outcome::Ok(Commits::Listed { commits, .. })) => {
                commits.iter().find(|c| c.id.as_str() == id)
            }
            _ => None,
        }
    }

    /// The repository's top, from the last list read.
    fn top(&self) -> Option<String> {
        match &self.list {
            Some(Outcome::Ok(l)) => Some(l.top.clone()),
            _ => None,
        }
    }
}

#[derive(uniffi::Object)]
pub struct Changes {
    core: Arc<HubCore>,
    machine: String,
    address: String,
    held: Mutex<Held>,
    /// This terminal's events, and the connection they came on.
    events: tokio::sync::Mutex<Option<(u64, Stream)>>,
    /// The screen left; only starting its lifecycle again clears it.
    left: AtomicBool,
}

impl Changes {
    pub(crate) fn new(core: Arc<HubCore>, machine: String, address: String) -> Self {
        Changes {
            core,
            machine,
            address,
            held: Mutex::new(Held::default()),
            events: tokio::sync::Mutex::new(None),
            left: AtomicBool::new(false),
        }
    }

    pub(crate) fn view(&self) -> ChangesView {
        let h = self.held.lock().unwrap();
        ChangesView {
            list: list_of(&h.list),
            open: h.open.clone(),
            diff: h.diff.clone(),
            commits: commits_of(&h.commits),
            commit: h.commit.clone(),
            files: h.files.clone(),
            commit_metadata: h.commit_metadata.as_ref().map(commit_of),
        }
    }

    /// The screen left (the screen off or gone) since the last read began.
    pub(crate) fn has_left(&self) -> bool {
        self.left.load(Ordering::SeqCst)
    }

    /// Subscribes to the terminal's events on `conn` unless already.
    async fn subscribe(&self, conn: &Conn) -> bool {
        let mut events = self.events.lock().await;
        if events
            .as_ref()
            .is_some_and(|(epoch, _)| *epoch == conn.epoch)
        {
            return true;
        }
        match conn
            .client
            .subscribe(json!({"terminal": self.address}))
            .await
        {
            Ok((_, stream)) => {
                *events = Some((conn.epoch, stream));
                true
            }
            Err(_) => {
                *events = None;
                false
            }
        }
    }

    /// Subscribes (if not yet) and reads the list, then the open diff. With
    /// no connection the held view stays.
    pub(crate) async fn read_async(&self) -> ChangesView {
        if self.has_left() {
            return self.view();
        }
        let Some(conn) = self.core.live_conn(&self.machine) else {
            return self.view();
        };
        // Subscribed first, so a change during the read asks for one more.
        self.subscribe(&conn).await;
        let c = &conn.client;
        let got = c
            .call("terminal.get", json!({"terminal": self.address}))
            .await;
        let outcome = match got.ok().as_ref().and_then(folder_of) {
            None => Outcome::Failed(None),
            Some(folder) => {
                let mut reader = Reader::new(&folder);
                let mut step = reader.start();
                loop {
                    // Leaving stops a read between calls: nothing more runs while
                    // the screen is off (review 2026-11-16).
                    if self.has_left() {
                        return self.view();
                    }
                    match step {
                        Step::Run(call) => step = reader.feed(run(c, &call).await),
                        Step::Done(o) => break o,
                    }
                }
            }
        };
        // The section, after the list and only for a repository: its failing
        // leaves the list as it is.
        let commits = match &outcome {
            Outcome::Ok(list) => self.read_commits(&conn, list).await,
            _ => None,
        };
        if self.has_left() {
            return self.view();
        }
        {
            let mut h = self.held.lock().unwrap();
            h.list = Some(outcome);
            h.commits = commits;
            if h.commits.is_none() && h.commit.is_some() {
                h.commit = None;
                h.commit_metadata = None;
                h.files = None;
                h.open = None;
                h.diff = None;
            }
            // Keep what was read of the commits still listed, and the open one.
            let keep: Vec<String> = match &h.commits {
                Some(Outcome::Ok(Commits::Listed { commits, .. })) => {
                    commits.iter().map(|c| c.id.as_str().to_owned()).collect()
                }
                _ => Vec::new(),
            };
            let open = h.commit.clone();
            h.read
                .retain(|id, _| keep.contains(id) || open.as_deref() == Some(id.as_str()));
        }
        if self.held.lock().unwrap().commit.is_some() {
            self.retry_commit(&conn).await;
        } else {
            self.fetch_open(c).await;
        }
        self.view()
    }

    /// The desk's Git on `conn`.
    async fn git_version(&self, conn: &Conn, top: &str) -> Option<GitVersion> {
        *conn
            .git
            .get_or_init(|| async {
                let call = build(Shape::Version, top).remove(0);
                GitVersion::from_exec(run(&conn.client, &call).await)
            })
            .await
    }

    /// Whether a history call may run now (design D5): the desk's Git guards
    /// lazy fetches itself, or the repository passes the partial-clone probe
    /// just before the call (Codex 283: before every one, not once a read).
    async fn may_read_history(&self, conn: &Conn, top: &str) -> bool {
        if self
            .git_version(conn, top)
            .await
            .is_some_and(GitVersion::guards_lazy_fetch)
        {
            return true;
        }
        if self.has_left() {
            return false;
        }
        let call = build(Shape::PartialClone, top).remove(0);
        full_repository(run(&conn.client, &call).await)
    }

    async fn read_commits(&self, conn: &Conn, list: &List) -> Option<Outcome<Commits>> {
        let head = list.head.clone()?;
        if self.has_left() {
            return None;
        }
        let version = self.git_version(conn, &list.top).await;
        let mut reader = CommitsReader::new(&list.top, Some(head), version);
        let mut step = reader.start();
        while !self.has_left() {
            match step {
                CommitsStep::Run(call) => {
                    if !self.may_read_history(conn, &list.top).await || self.has_left() {
                        return None;
                    }
                    step = reader.feed(run(&conn.client, &call).await);
                }
                CommitsStep::Done(outcome) => return Some(outcome),
            }
        }
        None
    }

    /// With a commit open, reads again only what failed: its files, or the
    /// open file's diff. What was read never changes (design D4).
    async fn retry_commit(&self, c: &Conn) {
        let (id, files_failed, diff_failed) = {
            let h = self.held.lock().unwrap();
            let Some(id) = h.commit.clone() else { return };
            (
                id,
                !matches!(h.files, Some(ChangesCommitFiles::Listed { .. })),
                h.open.is_some() && matches!(h.diff, Some(ChangesDiff::Failed { .. }) | None),
            )
        };
        if files_failed {
            self.fetch_commit(c, &id).await;
        } else if diff_failed {
            self.fetch_commit_diff(c).await;
        }
    }

    /// Reads the open commit `id`'s files, unless they were read.
    async fn fetch_commit(&self, c: &Conn, id: &str) {
        let (call, commit, top) = {
            let mut h = self.held.lock().unwrap();
            if self.has_left() || h.commits.is_none() || h.commit.as_deref() != Some(id) {
                return;
            }
            if let Some((_, f)) = h.read.get(id) {
                h.files = Some(files_of(f));
                return;
            }
            let (Some(commit), Some(top)) = (h.commit_metadata.clone(), h.top()) else {
                h.files = Some(ChangesCommitFiles::Failed { line: None });
                return;
            };
            (commit_files_call(&top, &commit), commit, top)
        };
        if !self.may_read_history(c, &top).await || self.has_left() {
            let mut h = self.held.lock().unwrap();
            if !self.has_left() && h.commit.as_deref() == Some(id) {
                h.files = Some(ChangesCommitFiles::Failed { line: None });
            }
            return;
        }
        let got = parse_commit_files(run(&c.client, &call).await);
        let mut h = self.held.lock().unwrap();
        // The person may have gone back, or to another commit, meanwhile.
        let here = !self.has_left() && h.commit.as_deref() == Some(id);
        match got {
            Outcome::Ok(f) => {
                if here {
                    h.files = Some(files_of(&f));
                }
                // Kept only for a commit still listed or open: a refresh
                // meanwhile pruned the others (Codex 287).
                if here || h.listed(id).is_some() {
                    h.read.insert(id.to_owned(), (commit, f));
                }
            }
            Outcome::Failed(line) if here => {
                h.files = Some(ChangesCommitFiles::Failed { line });
            }
            _ if here => h.files = Some(ChangesCommitFiles::Failed { line: None }),
            _ => {}
        }
    }

    /// Fetches the open file's diff in the open commit.
    async fn fetch_commit_diff(&self, c: &Conn) {
        let call = {
            let mut h = self.held.lock().unwrap();
            if self.has_left() || h.commits.is_none() {
                return;
            }
            let (Some(id), Some(path)) = (h.commit.clone(), h.open.clone()) else {
                return;
            };
            let Some(top) = h.top() else {
                h.diff = Some(ChangesDiff::Failed { line: None });
                return;
            };
            let found = h.read.get(&id).and_then(|(commit, f)| {
                let e = f
                    .entries
                    .iter()
                    .find(|e| e.path.as_bytes() == path.as_bytes())?;
                Some((e.kind, commit_diff_call(&top, commit, e)))
            });
            match found {
                Some((kind, Some(call))) => (id, path, kind, call, top),
                _ => {
                    h.diff = Some(ChangesDiff::Failed { line: None });
                    return;
                }
            }
        };
        let (id, path, kind, call, top) = call;
        if self.has_left() {
            return;
        }
        let allowed = self.may_read_history(c, &top).await;
        if self.has_left() {
            return;
        }
        let got = if allowed {
            diff_of(parse_diff(kind, run(&c.client, &call).await))
        } else {
            ChangesDiff::Failed { line: None }
        };
        let mut h = self.held.lock().unwrap();
        if !self.has_left()
            && h.commit.as_deref() == Some(id.as_str())
            && h.open.as_deref() == Some(path.as_str())
        {
            h.diff = Some(got);
        }
    }

    /// Fetches the open file's diff, or says it is no longer changed.
    async fn fetch_open(&self, c: &Client) {
        let call = {
            let mut h = self.held.lock().unwrap();
            if self.has_left() || h.commit.is_some() {
                return;
            }
            let Some(open) = h.open.clone() else { return };
            let Some(Outcome::Ok(list)) = &h.list else {
                return;
            };
            match list
                .entries
                .iter()
                .find(|e| e.path.as_bytes() == open.as_bytes())
            {
                None => {
                    h.diff = Some(ChangesDiff::NoLongerChanged);
                    return;
                }
                Some(e) => match diff_call(list, e) {
                    None => {
                        h.diff = Some(ChangesDiff::Failed { line: None });
                        return;
                    }
                    Some(call) => (open, e.kind, call),
                },
            }
        };
        let (path, kind, call) = call;
        let got = parse_diff(kind, run(c, &call).await);
        let mut h = self.held.lock().unwrap();
        // The person may have gone back, or on to another file, meanwhile.
        if !self.has_left() && h.commit.is_none() && h.open.as_deref() == Some(path.as_str()) {
            h.diff = Some(diff_of(got));
        }
    }

    /// Opens `path`'s diff (None: back to the list) and fetches it.
    pub(crate) async fn open_async(&self, path: Option<String>) -> ChangesView {
        if self.has_left() {
            return self.view();
        }
        {
            let mut h = self.held.lock().unwrap();
            h.diff = path.as_ref().map(|_| ChangesDiff::Reading);
            h.open = path;
        }
        let (open, in_commit) = {
            let h = self.held.lock().unwrap();
            (h.open.is_some(), h.commit.is_some())
        };
        if open {
            match self.core.live_conn(&self.machine) {
                Some(conn) if in_commit => self.fetch_commit_diff(&conn).await,
                Some(conn) => self.fetch_open(&conn.client).await,
                None => {
                    self.held.lock().unwrap().diff = Some(ChangesDiff::Failed { line: None });
                }
            }
        }
        self.view()
    }

    /// Opens a commit's files (None: back to the list), read once.
    pub(crate) async fn open_commit_async(&self, id: Option<String>) -> ChangesView {
        if self.has_left() {
            return self.view();
        }
        {
            let mut h = self.held.lock().unwrap();
            // A tap queued from a list whose section has since gone, failed
            // or dropped that commit changes nothing (Codex 283, review 287c),
            // what was read of it included (Codex 287).
            if let Some(id) = id.as_deref()
                && h.listed(id).is_none()
            {
                drop(h);
                return self.view();
            }
            h.open = None;
            h.diff = None;
            h.files = id.as_ref().map(|_| ChangesCommitFiles::Reading);
            h.commit_metadata = id.as_deref().and_then(|id| h.listed(id).cloned());
            h.commit = id.clone();
        }
        if let Some(id) = id {
            let read = self.held.lock().unwrap().read.contains_key(&id);
            match self.core.live_conn(&self.machine) {
                _ if read => {
                    let mut h = self.held.lock().unwrap();
                    h.files = h.read.get(&id).map(|(_, f)| files_of(f));
                }
                Some(conn) => self.fetch_commit(&conn, &id).await,
                None => {
                    self.held.lock().unwrap().files =
                        Some(ChangesCommitFiles::Failed { line: None });
                }
            }
        }
        self.view()
    }

    pub(crate) async fn wait_change_async(&self, timeout_ms: u32) -> bool {
        let deadline = tokio::time::Instant::now() + Duration::from_millis(timeout_ms.into());
        loop {
            if self.left.load(Ordering::SeqCst) {
                tokio::time::sleep_until(deadline).await;
                return false;
            }
            let mut events = self.events.lock().await;
            if let Some((_, stream)) = events.as_mut() {
                // What came during the read: one read for all of it.
                let mut wanted = false;
                let mut gone = false;
                while let Ok(item) = tokio::time::timeout(Duration::ZERO, stream.recv()).await {
                    match item {
                        StreamItem::Data(d) => wanted |= wants_read(&d),
                        StreamItem::Closed(_) | StreamItem::Lost => {
                            gone = true;
                            break;
                        }
                    }
                }
                if wanted {
                    return true;
                }
                if !gone {
                    let next = async {
                        loop {
                            match stream.recv().await {
                                StreamItem::Data(d) if wants_read(&d) => return true,
                                StreamItem::Data(_) => {}
                                StreamItem::Closed(_) | StreamItem::Lost => return false,
                            }
                        }
                    };
                    match tokio::time::timeout_at(deadline, next).await {
                        Ok(true) => return true,
                        Ok(false) => {}
                        Err(_) => return false,
                    }
                }
                *events = None;
            }
            drop(events);
            // The subscription is gone: once the connection is back,
            // subscribe again and read.
            if let Some(conn) = self.core.live_conn(&self.machine)
                && self.subscribe(&conn).await
            {
                return true;
            }
            let now = tokio::time::Instant::now();
            if now >= deadline {
                return false;
            }
            tokio::time::sleep((deadline - now).min(Duration::from_secs(1))).await;
        }
    }

    /// The screen left: the subscription goes.
    pub(crate) async fn leave_async(&self) {
        self.left.store(true, Ordering::SeqCst);
        *self.events.lock().await = None;
    }
}

#[uniffi::export]
impl Changes {
    /// Reads the list and the open diff. Blocks: call it off the main thread.
    pub fn read(&self) -> ChangesView {
        let core = self.core.clone();
        core.runtime().block_on(self.read_async())
    }

    /// Opens a file's diff, or with None goes back to the list. Blocks.
    pub fn open(&self, path: Option<String>) -> ChangesView {
        let core = self.core.clone();
        core.runtime().block_on(self.open_async(path))
    }

    /// Opens a commit's files, or with None goes back to the list. A
    /// commit's files and diffs are read once. Blocks.
    pub fn open_commit(&self, id: Option<String>) -> ChangesView {
        let core = self.core.clone();
        core.runtime().block_on(self.open_commit_async(id))
    }

    /// Waits up to `timeout_ms` for a reason to read again: a status, turn
    /// or missed event of the terminal, or the connection restored. Events
    /// that came during a read give one true, never more. Blocks.
    pub fn wait_change(&self, timeout_ms: u32) -> bool {
        let core = self.core.clone();
        core.runtime().block_on(self.wait_change_async(timeout_ms))
    }

    /// Start reading again when the screen lifecycle starts.
    pub fn resume(&self) {
        self.left.store(false, Ordering::SeqCst);
    }

    /// The screen went off or was left: queued requests are refused until
    /// the lifecycle starts again.
    pub fn leave(&self) {
        let core = self.core.clone();
        core.runtime().block_on(self.leave_async())
    }
}
