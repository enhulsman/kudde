//! The branch's commits not on the base (OpenSpec change `branch-commits`,
//! design D1-D3): find the base, the commits from it to HEAD, and one
//! commit's files and diffs. A step machine like [`crate::Reader`]; every
//! call is read-only and never fetches.

use crate::call::{Shape, build};
use crate::parse::parse_counts;
use crate::read::{ENTRIES_MAX, Entry, Exec, Kind, Outcome, check};
use crate::{Base, Call, ObjectFormat, Path};

/// The most commits listed (spec: "Showing the newest 50 commits").
pub const COMMITS_MAX: usize = 50;
/// A subject is cut at this many bytes, on a character boundary.
pub const SUBJECT_MAX: usize = 200;
/// The remote's default branch as this machine last knew it.
pub const REMOTE_HEAD: &str = "refs/remotes/origin/HEAD";
/// The local bases, in order, after the remote's default.
pub const LOCAL_BASES: [&str; 2] = ["refs/heads/main", "refs/heads/master"];
/// Where the remote's default may point.
const ORIGIN: &str = "refs/remotes/origin/";

/// A full object id as git printed it: 40 or 64 lowercase hex digits, so it
/// can never be read as an option.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct Oid(String);

impl Oid {
    pub fn parse(s: &str) -> Option<Oid> {
        let hex = s
            .bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b));
        (hex && (s.len() == 40 || s.len() == 64)).then(|| Oid(s.to_owned()))
    }

    /// A call's output, one id and its line feed.
    fn from_out(out: &[u8]) -> Option<Oid> {
        let line = out.strip_suffix(b"\n").unwrap_or(out);
        Oid::parse(std::str::from_utf8(line).ok()?)
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }

    /// The first seven digits.
    pub fn short(&self) -> &str {
        &self.0[..7]
    }

    /// The empty tree in this id's object format.
    pub fn empty_tree(&self) -> Oid {
        let format = if self.0.len() == 64 {
            ObjectFormat::Sha256
        } else {
            ObjectFormat::Sha1
        };
        Oid(Base::EmptyTree(format).arg().to_owned())
    }
}

/// Capabilities of the desk's Git, from `git version`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct GitVersion(u32, u32, u32);

impl GitVersion {
    pub fn from_exec(exec: Exec) -> Option<Self> {
        let (out, cut) = check(exec, false, &[0]).ok()?;
        if cut {
            return None;
        }
        let line = std::str::from_utf8(&out).ok()?.trim();
        let version = line
            .strip_prefix("git version ")?
            .split_ascii_whitespace()
            .next()?;
        let mut parts = version.splitn(3, '.');
        let major = parts.next()?.parse().ok()?;
        let minor = parts.next()?.parse().ok()?;
        let patch = parts.next()?;
        let end = patch
            .find(|c: char| !c.is_ascii_digit())
            .unwrap_or(patch.len());
        let release = &patch[end..];
        // Git for Windows and distro builds append a vendor suffix. A Git
        // prerelease or a development snapshot does not prove the fix is present.
        if !release.is_empty()
            && !release
                .strip_prefix(".windows.")
                .is_some_and(|n| !n.is_empty() && n.bytes().all(|b| b.is_ascii_digit()))
            && !release.starts_with("-ubuntu")
            && !release.starts_with("-Ubuntu")
            && !release.starts_with("-debian")
        {
            return None;
        }
        Some(Self(major, minor, patch[..end].parse().ok()?))
    }

    /// The diff prefetch path also has to honor GIT_NO_LAZY_FETCH.
    pub fn guards_lazy_fetch(self) -> bool {
        let Self(major, minor, patch) = self;
        if major != 2 {
            return major > 2;
        }
        match minor {
            0..=38 => false,
            39 | 43 => patch >= 4,
            40 | 42 => patch >= 2,
            41 | 44 | 45 => patch >= 1,
            _ => true,
        }
    }

    pub fn has_first_parent_diff(self) -> bool {
        self >= Self(2, 31, 0)
    }
}

/// A failed or truncated config probe cannot rule out a partial clone, nor
/// can one without the repository's format record: it did not read the
/// repository's own config (Codex 287).
pub fn full_repository(exec: Exec) -> bool {
    let Ok((0, out, false)) = ran(exec, &[0]) else {
        return false;
    };
    let Some(records) = out.strip_suffix(b"\0") else {
        return false;
    };
    let mut format = false;
    let promisors_off = records.split(|&b| b == 0).all(|record| {
        let Ok(line) = std::str::from_utf8(record) else {
            return false;
        };
        let Some((key, value)) = line.split_once('\n') else {
            return false;
        };
        if key == "core.repositoryformatversion" {
            format = true;
            return true;
        }
        key.starts_with("remote.")
            && key.ends_with(".promisor")
            && matches!(
                value.to_ascii_lowercase().as_str(),
                "false" | "no" | "off" | "0" | ""
            )
    });
    format && promisors_off
}

/// A ref the base may be: one of [`LOCAL_BASES`], or what `origin/HEAD`
/// points at (always under `refs/remotes/origin/`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RefName {
    /// The ref the call names.
    arg: String,
    /// The name it shows as, when not `arg`'s: a target that is not UTF-8,
    /// read through `origin/HEAD` itself (Codex 283).
    shown: Option<String>,
}

impl RefName {
    /// One of [`LOCAL_BASES`].
    pub fn local(i: usize) -> RefName {
        RefName {
            arg: LOCAL_BASES[i].to_owned(),
            shown: None,
        }
    }

    /// The `symbolic-ref` output, when it names a ref under
    /// `refs/remotes/origin/`: one line, printable, nothing git would read
    /// as more than a ref name. A name that is not UTF-8 never reaches an
    /// argument: the base is then read through `origin/HEAD`.
    pub fn from_symref(out: &[u8]) -> Option<RefName> {
        let name = out.strip_suffix(b"\n")?;
        let branch = name.strip_prefix(ORIGIN.as_bytes())?;
        let plain = name.iter().all(|&b| {
            b > b' ' && b != 0x7f && !matches!(b, b'~' | b'^' | b':' | b'?' | b'*' | b'[' | b'\\')
        });
        let components = branch
            .split(|&b| b == b'/')
            .all(|c| !c.is_empty() && !c.starts_with(b".") && !c.ends_with(b".lock"));
        let ok = plain
            && components
            && name != REMOTE_HEAD.as_bytes()
            && !name.ends_with(b".")
            && !name.windows(2).any(|w| w == b".." || w == b"@{");
        if !ok {
            return None;
        }
        Some(match std::str::from_utf8(name) {
            Ok(name) => RefName {
                arg: name.to_owned(),
                shown: None,
            },
            Err(_) => RefName {
                arg: REMOTE_HEAD.to_owned(),
                shown: Some(String::from_utf8_lossy(name).into_owned()),
            },
        })
    }

    pub fn as_str(&self) -> &str {
        &self.arg
    }

    /// As the heading names it: `origin/main`, `main`, `master`.
    pub fn display(&self) -> String {
        let n = self.shown.as_deref().unwrap_or(&self.arg);
        n.strip_prefix("refs/remotes/")
            .or_else(|| n.strip_prefix("refs/heads/"))
            .unwrap_or(n)
            .to_owned()
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Commit {
    pub id: Oid,
    pub parents: Vec<Oid>,
    /// Author time, seconds since the epoch.
    pub time: i64,
    /// The subject, cut at [`SUBJECT_MAX`] bytes.
    pub subject: String,
    /// Files changed against the first parent (the empty tree for a root).
    pub files: u64,
}

impl Commit {
    pub fn is_merge(&self) -> bool {
        self.parents.len() > 1
    }

    /// What its files and diffs are taken against: the first parent, or the
    /// empty tree for a root commit.
    pub fn from(&self) -> Oid {
        match self.parents.first() {
            Some(p) => p.clone(),
            None => self.id.empty_tree(),
        }
    }
}

/// How the section reads.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Commits {
    /// HEAD has no commit yet: no section.
    Unborn,
    /// "No main branch found. Looked for the remote's default, main and master."
    NoBase,
    /// "Could not find where this branch left <base>".
    NoMergeBase { base: String },
    /// "Commits not on <base> (<total>)", the newest [`COMMITS_MAX`] of them;
    /// none: "No commits beyond <base>".
    Listed {
        base: String,
        commits: Vec<Commit>,
        total: u64,
    },
}

/// What to do next.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum CommitsStep {
    Run(Call),
    Done(Outcome<Commits>),
}

#[derive(Clone, Debug)]
enum Stage {
    RemoteHead,
    /// Verifying a candidate: origin/HEAD's target (None) or
    /// [`LOCAL_BASES`]`[i]`.
    Verify(Option<usize>, RefName),
    MergeBase,
    Log {
        subjects: bool,
    },
    Subject(usize),
    MergeStat(usize),
    Count,
    Done,
}

/// One read of the section, from the repository's top.
pub struct CommitsReader {
    top: String,
    head: Option<Oid>,
    first_parent: bool,
    more: bool,
    stage: Stage,
    /// The base as the heading names it, and its commit.
    base: Option<(String, Oid)>,
    commits: Vec<Commit>,
}

type Checked<T> = Result<T, Outcome<Commits>>;

/// A call's exit code, output and whether it was cut, when the code is one
/// of `ok`; else the failure, with git's first error line.
fn ran(exec: Exec, ok: &[i32]) -> Checked<(i32, Vec<u8>, bool)> {
    match exec {
        Exec::Ran {
            code: Some(code),
            stdout,
            truncated,
            timed_out: false,
            ..
        } if ok.contains(&code) => Ok((code, stdout, truncated)),
        other => Err(match check(other, false, &[]) {
            Err(Outcome::Failed(line)) => Outcome::Failed(line),
            _ => Outcome::Failed(None),
        }),
    }
}

impl CommitsReader {
    /// `head` is the snapshot from the uncommitted list's HEAD read.
    pub fn new(top: &str, head: Option<Oid>, version: Option<GitVersion>) -> CommitsReader {
        CommitsReader {
            top: top.to_owned(),
            head,
            first_parent: version.is_some_and(GitVersion::has_first_parent_diff),
            more: false,
            stage: Stage::RemoteHead,
            base: None,
            commits: Vec::new(),
        }
    }

    fn run(&mut self, stage: Stage, shape: Shape) -> CommitsStep {
        self.stage = stage;
        CommitsStep::Run(build(shape, &self.top).remove(0))
    }

    /// The first call; with no first commit, no call and no section.
    pub fn start(&mut self) -> CommitsStep {
        if self.head.is_none() {
            self.stage = Stage::Done;
            return CommitsStep::Done(Outcome::Ok(Commits::Unborn));
        }
        self.run(Stage::RemoteHead, Shape::RemoteHead)
    }

    /// The result of the last call; the next step.
    pub fn feed(&mut self, exec: Exec) -> CommitsStep {
        match self.advance(exec) {
            Ok(step) => step,
            Err(o) => {
                self.stage = Stage::Done;
                CommitsStep::Done(o)
            }
        }
    }

    /// The local base after `after` (None: the first), or no base at all.
    fn next_local(&mut self, after: Option<usize>) -> Checked<CommitsStep> {
        let i = after.map_or(0, |i| i + 1);
        if i == LOCAL_BASES.len() {
            return Err(Outcome::Ok(Commits::NoBase));
        }
        let r = RefName::local(i);
        Ok(self.run(Stage::Verify(Some(i), r.clone()), Shape::Verify(&r)))
    }

    fn base_id(&self) -> Checked<Oid> {
        self.base
            .as_ref()
            .map(|b| b.1.clone())
            .ok_or(Outcome::Failed(None))
    }

    fn head_id(&self) -> Checked<Oid> {
        self.head.clone().ok_or(Outcome::Failed(None))
    }

    fn log(&mut self, subjects: bool) -> Checked<CommitsStep> {
        let base = self.base_id()?;
        let head = self.head_id()?;
        Ok(self.run(
            Stage::Log { subjects },
            Shape::Log {
                base: &base,
                head: &head,
                first_parent: self.first_parent,
                subjects,
            },
        ))
    }

    fn after_subjects(&mut self, start: usize) -> Checked<CommitsStep> {
        if !self.first_parent
            && let Some(offset) = self.commits[start..].iter().position(Commit::is_merge)
        {
            let at = start + offset;
            let commit = self.commits[at].clone();
            return Ok(self.run(Stage::MergeStat(at), Shape::MergeStat(&commit)));
        }
        if self.more {
            let base = self.base_id()?;
            let head = self.head_id()?;
            return Ok(self.run(Stage::Count, Shape::Count(&base, &head)));
        }
        Err(self.listed(self.commits.len() as u64))
    }

    fn read_subject(&mut self, at: usize) -> CommitsStep {
        let id = self.commits[at].id.clone();
        self.run(Stage::Subject(at), Shape::Subject(&id))
    }

    fn advance(&mut self, exec: Exec) -> Checked<CommitsStep> {
        match std::mem::replace(&mut self.stage, Stage::Done) {
            Stage::RemoteHead => {
                let (code, out, _) = ran(exec, &[0, 1])?;
                match (code, RefName::from_symref(&out)) {
                    (0, Some(r)) => Ok(self.run(Stage::Verify(None, r.clone()), Shape::Verify(&r))),
                    _ => self.next_local(None),
                }
            }
            Stage::Verify(at, r) => {
                let (code, out, _) = ran(exec, &[0, 1])?;
                if code == 1 {
                    return self.next_local(at);
                }
                let id = Oid::from_out(&out).ok_or(Outcome::Failed(None))?;
                self.base = Some((r.display(), id.clone()));
                let head = self.head_id()?;
                Ok(self.run(Stage::MergeBase, Shape::MergeBase(&id, &head)))
            }
            Stage::MergeBase => {
                let (code, out, _) = ran(exec, &[0, 1])?;
                if code == 1 {
                    let base = self.base.take().map(|b| b.0).unwrap_or_default();
                    return Err(Outcome::Ok(Commits::NoMergeBase { base }));
                }
                Oid::from_out(&out).ok_or(Outcome::Failed(None))?;
                self.log(true)
            }
            Stage::Log { subjects } => {
                let (_, out, truncated) = ran(exec, &[0])?;
                // Git's pretty-format bound counts columns, so combining marks can
                // still fill the transport buffer. Re-read just the metadata and
                // then read each subject in its own bounded call in that case.
                if truncated && subjects {
                    return self.log(false);
                }
                let mut commits = Vec::new();
                if truncated || !parse_log_into(&out, &mut commits) {
                    return Err(Outcome::Failed(None));
                }
                self.more = commits.len() > COMMITS_MAX;
                commits.truncate(COMMITS_MAX);
                self.commits = commits;
                if !subjects && !self.commits.is_empty() {
                    return Ok(self.read_subject(0));
                }
                self.after_subjects(0)
            }
            Stage::Subject(at) => {
                let (_, out, _) = ran(exec, &[0])?;
                let subject = out.split(|&b| b == b'\n').next().unwrap_or_default();
                self.commits[at].subject = cut_subject(subject);
                if at + 1 < self.commits.len() {
                    return Ok(self.read_subject(at + 1));
                }
                self.after_subjects(0)
            }
            Stage::MergeStat(at) => {
                let (_, out, truncated) = ran(exec, &[0])?;
                if truncated {
                    return Err(Outcome::Failed(None));
                }
                self.commits[at].files = files_of(&out);
                self.after_subjects(at + 1)
            }
            Stage::Count => {
                let (_, out, _) = ran(exec, &[0])?;
                let total = std::str::from_utf8(&out)
                    .ok()
                    .and_then(|s| s.trim().parse::<u64>().ok())
                    .ok_or(Outcome::Failed(None))?;
                if total < self.commits.len() as u64 {
                    return Err(Outcome::Failed(None));
                }
                Err(self.listed(total))
            }
            Stage::Done => Err(Outcome::Failed(None)),
        }
    }

    fn listed(&mut self, total: u64) -> Outcome<Commits> {
        Outcome::Ok(Commits::Listed {
            base: self.base.take().map(|b| b.0).unwrap_or_default(),
            commits: std::mem::take(&mut self.commits),
            total,
        })
    }
}

/// A subject cut at [`SUBJECT_MAX`] bytes, on a character boundary.
fn cut_subject(bytes: &[u8]) -> String {
    let bytes = &bytes[..bytes.len().min(SUBJECT_MAX + 3)];
    let mut s = String::from_utf8_lossy(bytes).into_owned();
    if s.len() > SUBJECT_MAX {
        let mut at = SUBJECT_MAX;
        while !s.is_char_boundary(at) {
            at -= 1;
        }
        s.truncate(at);
    }
    s
}

/// " 3 files changed, ..." as 3; no stat line is no file.
fn files_of(stat: &[u8]) -> u64 {
    String::from_utf8_lossy(stat)
        .lines()
        .find_map(|l| {
            let (n, rest) = l.trim_start().split_once(' ')?;
            let stat = rest.starts_with("file changed") || rest.starts_with("files changed");
            if stat { n.parse().ok() } else { None }
        })
        .unwrap_or(0)
}

/// The log call's output: `NUL id NUL parents NUL time NUL subject LF`, then
/// for a commit with changes `LF shortstat LF`. A subject never holds a NUL
/// (git ends it there) or a line feed (git joins its lines), so the fields
/// stay apart; a record that does not parse ends the list.
pub fn parse_log(out: &[u8]) -> Vec<Commit> {
    let mut commits = Vec::new();
    parse_log_into(out, &mut commits);
    commits
}

fn parse_log_into(out: &[u8], commits: &mut Vec<Commit>) -> bool {
    let mut fields = out.split(|&b| b == 0);
    if fields.next() != Some(&[][..]) {
        return false;
    }
    while let Some(id) = fields.next() {
        let (Some(parents), Some(time), Some(rest)) = (fields.next(), fields.next(), fields.next())
        else {
            return false;
        };
        let Some(lf) = rest.iter().position(|&b| b == b'\n') else {
            return false;
        };
        let (subject, stat) = (&rest[..lf], &rest[lf + 1..]);
        let id = std::str::from_utf8(id).ok().and_then(Oid::parse);
        let parents = std::str::from_utf8(parents).ok().and_then(|p| {
            p.split_whitespace()
                .map(Oid::parse)
                .collect::<Option<Vec<_>>>()
        });
        let time = std::str::from_utf8(time).ok().and_then(|t| t.parse().ok());
        let (Some(id), Some(parents), Some(time)) = (id, parents, time) else {
            return false;
        };
        commits.push(Commit {
            id,
            parents,
            time,
            subject: cut_subject(subject.trim_ascii_end()),
            files: files_of(stat),
        });
    }
    true
}

/// One commit's files.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CommitFiles {
    pub entries: Vec<Entry>,
    /// More than [`ENTRIES_MAX`] files, or the output was cut.
    pub capped: bool,
}

/// The call that lists `commit`'s files.
pub fn commit_files_call(top: &str, commit: &Commit) -> Call {
    build(Shape::CommitFiles(commit), top).remove(0)
}

/// The outcome of the files call, in git's order (by path).
pub fn parse_commit_files(exec: Exec) -> Outcome<CommitFiles> {
    let (out, truncated) = match check(exec, false, &[0]) {
        Ok(r) => r,
        Err(Outcome::Failed(line)) => return Outcome::Failed(line),
        Err(_) => return Outcome::Failed(None),
    };
    let counts = parse_counts(&out);
    let mut capped = truncated;
    let mut entries = Vec::new();
    for path in &counts.order {
        let Some(r) = counts.raw.get(path) else {
            continue;
        };
        if entries.len() == ENTRIES_MAX {
            capped = true;
            break;
        }
        let submodule = r.old_mode == "160000" || r.new_mode == "160000";
        let kind = match r.letter {
            _ if submodule => Kind::Submodule,
            b'A' => Kind::Added,
            b'D' => Kind::Deleted,
            _ => Kind::Changed,
        };
        let numstat = counts.numstat.get(path).copied().flatten();
        entries.push(Entry {
            path: Path::from_git(path),
            kind,
            counts: if submodule { None } else { numstat },
            modes: Some((r.old_mode.clone(), r.new_mode.clone())),
        });
    }
    Outcome::Ok(CommitFiles { entries, capped })
}

/// The call that fetches `entry`'s diff in `commit`; None when its path
/// cannot be passed.
pub fn commit_diff_call(top: &str, commit: &Commit, entry: &Entry) -> Option<Call> {
    build(Shape::CommitDiff(commit, &entry.path), top)
        .into_iter()
        .next()
}
