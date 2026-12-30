//! Real git in temporary repositories (design D8). Every test skips with a
//! message when git is missing. Global and system git config are shut out,
//! so a test's repository config is the only config.

#![allow(dead_code)]

use kudde_changes::{
    Call, Commit, CommitFiles, Commits, CommitsReader, CommitsStep, Diff, Entry, Exec, GitVersion,
    Kind, List, Outcome, Reader, Shape, Step, build, commit_diff_call, commit_files_call,
    diff_call, parse_commit_files, parse_diff,
};
use std::path::{Path as FsPath, PathBuf};
use std::process::Command;

pub fn has_git() -> bool {
    let ok = Command::new("git")
        .arg("--version")
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false);
    if !ok {
        eprintln!("skipped: git is not installed");
    }
    ok
}

/// Environment for every git this file starts: no global or system config,
/// no inherited repository.
fn isolate(c: &mut Command) -> &mut Command {
    c.env("GIT_CONFIG_GLOBAL", "/dev/null")
        .env("GIT_CONFIG_NOSYSTEM", "1")
        .env_remove("GIT_DIR")
        .env_remove("GIT_WORK_TREE")
        .env_remove("GIT_INDEX_FILE")
        .env_remove("GIT_CEILING_DIRECTORIES")
}

pub struct Scratch {
    pub dir: PathBuf,
}

impl Scratch {
    pub fn new(name: &str) -> Scratch {
        let dir = std::env::temp_dir().join(format!("kudde-changes-{}-{name}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        Scratch {
            dir: dir.canonicalize().unwrap(),
        }
    }

    /// A repository in `rel` (created) with `init_args`.
    pub fn repo(&self, rel: &str, init_args: &[&str]) -> Repo {
        let dir = self.dir.join(rel);
        std::fs::create_dir_all(&dir).unwrap();
        let r = Repo { dir };
        let mut args = vec!["init", "-q", "-b", "main"];
        args.extend_from_slice(init_args);
        r.git(&args);
        r
    }
}

impl Drop for Scratch {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

pub struct Repo {
    pub dir: PathBuf,
}

impl Repo {
    pub fn top(&self) -> String {
        self.dir.to_str().unwrap().to_owned()
    }

    /// Runs git in the repository and asserts it succeeded.
    pub fn git(&self, args: &[&str]) -> String {
        let out = isolate(Command::new("git").current_dir(&self.dir))
            .args([
                "-c",
                "user.name=Test",
                "-c",
                "user.email=test@example.org",
                "-c",
                "commit.gpgsign=false",
                "-c",
                "protocol.file.allow=always",
            ])
            .args(args)
            .output()
            .unwrap();
        assert!(
            out.status.success(),
            "git {args:?}: {}",
            String::from_utf8_lossy(&out.stderr)
        );
        String::from_utf8_lossy(&out.stdout).into_owned()
    }

    /// As [`Repo::git`], for arguments that are not UTF-8.
    pub fn git_bytes(&self, args: &[&[u8]]) {
        use std::os::unix::ffi::OsStrExt;
        let out = isolate(Command::new("git").current_dir(&self.dir))
            .args(args.iter().map(|a| std::ffi::OsStr::from_bytes(a)))
            .output()
            .unwrap();
        assert!(
            out.status.success(),
            "git: {}",
            String::from_utf8_lossy(&out.stderr)
        );
    }

    pub fn write(&self, rel: &str, bytes: impl AsRef<[u8]>) {
        let p = self.dir.join(rel);
        std::fs::create_dir_all(p.parent().unwrap()).unwrap();
        std::fs::write(p, bytes).unwrap();
    }

    pub fn commit_all(&self, msg: &str) {
        self.git(&["add", "-A"]);
        self.git(&["commit", "-q", "-m", msg]);
    }

    /// Everything staged and committed with author time `t`; empty allowed.
    pub fn commit_at(&self, msg: &str, t: i64) {
        self.git(&["add", "-A"]);
        let date = format!("@{t}");
        self.git(&["commit", "-q", "--allow-empty", "-m", msg, "--date", &date]);
    }

    /// Runs git with `input` on stdin and asserts it succeeded.
    pub fn git_stdin(&self, args: &[&str], input: &[u8]) -> String {
        use std::io::Write;
        let mut child = isolate(Command::new("git").current_dir(&self.dir))
            .args(["-c", "user.name=Test", "-c", "user.email=test@example.org"])
            .args(args)
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
            .unwrap();
        child.stdin.take().unwrap().write_all(input).unwrap();
        let out = child.wait_with_output().unwrap();
        assert!(
            out.status.success(),
            "git {args:?}: {}",
            String::from_utf8_lossy(&out.stderr)
        );
        String::from_utf8_lossy(&out.stdout).into_owned()
    }

    /// A commit object written as given (a message holding a NUL, bytes
    /// that are not UTF-8, a signature header), on top of HEAD's tree and
    /// HEAD, made the branch's tip.
    pub fn raw_commit(&self, branch: &str, headers: &[u8], message: &[u8]) -> String {
        let tree = self.git(&["rev-parse", "HEAD^{tree}"]).trim().to_owned();
        let parent = self.git(&["rev-parse", "HEAD"]).trim().to_owned();
        let mut body = format!(
            "tree {tree}\nparent {parent}\nauthor Test <test@example.org> 1700000900 +0000\ncommitter Test <test@example.org> 1700000900 +0000\n"
        )
        .into_bytes();
        body.extend_from_slice(headers);
        body.push(b'\n');
        body.extend_from_slice(message);
        let id = self
            .git_stdin(
                &[
                    "hash-object",
                    "-t",
                    "commit",
                    "-w",
                    "--literally",
                    "--stdin",
                ],
                &body,
            )
            .trim()
            .to_owned();
        self.git(&["update-ref", &format!("refs/heads/{branch}"), &id]);
        id
    }

    /// `n` commits on `branch` (created from HEAD), each adding one file,
    /// with author and committer times from `t0` up, through fast-import.
    pub fn many_commits(&self, branch: &str, n: usize, t0: i64) {
        let head = self.git(&["rev-parse", "HEAD"]).trim().to_owned();
        let mut s = String::new();
        for i in 1..=n {
            let t = t0 + i as i64;
            let msg = format!("commit {i}");
            s += &format!(
                "commit refs/heads/{branch}\nauthor Test <test@example.org> {t} +0000\ncommitter Test <test@example.org> {t} +0000\ndata {}\n{msg}\n",
                msg.len()
            );
            if i == 1 {
                s += &format!("from {head}\n");
            }
            let body = format!("{i}\n");
            s += &format!(
                "M 644 inline many/{i:04}.txt\ndata {}\n{body}\n",
                body.len()
            );
        }
        self.git_stdin(&["fast-import", "--quiet"], s.as_bytes());
    }
}

/// The section's read after the list's, as the hub runs it, with the calls
/// it made.
pub fn commits_with(folder: &FsPath, extra: &[(&str, &str)]) -> (Outcome<Commits>, Vec<Call>) {
    let l = match read_with(folder, extra) {
        Outcome::Ok(l) => l,
        other => panic!("read: {other:?}"),
    };
    let version = GitVersion::from_exec(run(&build(Shape::Version, &l.top)[0]));
    drive_commits(&l, extra, version)
}

pub fn drive_commits(
    l: &List,
    extra: &[(&str, &str)],
    version: Option<GitVersion>,
) -> (Outcome<Commits>, Vec<Call>) {
    let mut r = CommitsReader::new(&l.top, l.head.clone(), version);
    let mut step = r.start();
    let mut calls = Vec::new();
    loop {
        match step {
            CommitsStep::Run(c) => {
                assert!(
                    calls.len() <= kudde_changes::commits::COMMITS_MAX * 2 + 5,
                    "a read that does not end"
                );
                let got = run_with(&c, extra);
                calls.push(c);
                step = r.feed(got);
            }
            CommitsStep::Done(o) => return (o, calls),
        }
    }
}

pub fn commits(folder: &FsPath) -> Commits {
    match commits_with(folder, &[]).0 {
        Outcome::Ok(c) => c,
        other => panic!("commits: {other:?}"),
    }
}

/// The listed commits, newest first, and their total.
pub fn listed(folder: &FsPath) -> (String, Vec<Commit>, u64) {
    match commits(folder) {
        Commits::Listed {
            base,
            commits,
            total,
        } => (base, commits, total),
        other => panic!("not listed: {other:?}"),
    }
}

pub fn subjects(cs: &[Commit]) -> Vec<&str> {
    cs.iter().map(|c| c.subject.as_str()).collect()
}

pub fn commit_files(top: &str, c: &Commit) -> CommitFiles {
    match parse_commit_files(run(&commit_files_call(top, c))) {
        Outcome::Ok(f) => f,
        other => panic!("files of {}: {other:?}", c.subject),
    }
}

pub fn commit_entry<'a>(f: &'a CommitFiles, path: &str) -> &'a Entry {
    f.entries
        .iter()
        .find(|e| e.path.as_bytes() == path.as_bytes())
        .unwrap_or_else(|| panic!("{path} not in the commit"))
}

pub fn commit_diff(top: &str, c: &Commit, f: &CommitFiles, path: &str) -> Diff {
    let e = commit_entry(f, path);
    let call = commit_diff_call(top, c, e).expect("a diff call");
    match parse_diff(e.kind, run(&call)) {
        Outcome::Ok(d) => d,
        other => panic!("diff {path}: {other:?}"),
    }
}

/// A file of a commit: its path, kind and line counts.
pub type FileRow = (String, Kind, Option<(u64, u64)>);

pub fn kinds(f: &CommitFiles) -> Vec<FileRow> {
    f.entries
        .iter()
        .map(|e| (e.path.display(), e.kind, e.counts))
        .collect()
}

/// Runs a call as herdr-core's `machine.exec` would: argv as given, the
/// call's cwd and env on top of this process's (plus `extra`).
pub fn run_with(call: &kudde_changes::Call, extra: &[(&str, &str)]) -> Exec {
    let mut c = Command::new(&call.argv[0]);
    isolate(&mut c)
        .args(&call.argv[1..])
        .current_dir(&call.cwd)
        .envs(call.env().iter().copied())
        .envs(extra.iter().copied());
    match c.output() {
        Ok(o) => Exec::Ran {
            code: o.status.code(),
            truncated: o.stdout.len() > 8 * 1024 * 1024,
            stdout: o.stdout.into_iter().take(8 * 1024 * 1024).collect(),
            stderr: o.stderr,
            timed_out: false,
        },
        Err(_) => Exec::SpawnFailed,
    }
}

pub fn run(call: &kudde_changes::Call) -> Exec {
    run_with(call, &[])
}

pub fn read_with(folder: &FsPath, extra: &[(&str, &str)]) -> Outcome<List> {
    let mut r = Reader::new(folder.to_str().unwrap());
    let mut step = r.start();
    let mut calls = 0;
    loop {
        match step {
            Step::Run(c) => {
                calls += 1;
                assert!(calls < 100, "a read that does not end");
                step = r.feed(run_with(&c, extra));
            }
            Step::Done(o) => return o,
        }
    }
}

pub fn read(folder: &FsPath) -> Outcome<List> {
    read_with(folder, &[])
}

pub fn list(folder: &FsPath) -> List {
    match read(folder) {
        Outcome::Ok(l) => l,
        other => panic!("read: {other:?}"),
    }
}

pub fn entry<'a>(l: &'a List, path: &str) -> &'a Entry {
    l.entries
        .iter()
        .find(|e| e.path.as_bytes() == path.as_bytes())
        .unwrap_or_else(|| panic!("{path} not in {:?}", names(l)))
}

pub fn names(l: &List) -> Vec<String> {
    l.entries.iter().map(|e| e.path.display()).collect()
}

pub fn diff(l: &List, path: &str) -> Diff {
    let e = entry(l, path);
    let c = diff_call(l, e).expect("a diff call");
    match parse_diff(e.kind, run(&c)) {
        Outcome::Ok(d) => d,
        other => panic!("diff {path}: {other:?}"),
    }
}

pub fn texts(d: &Diff) -> Vec<&str> {
    d.lines.iter().map(|l| l.text.as_str()).collect()
}
