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

/// A ref the base may be: one of [`LOCAL_BASES`], or what `origin/HEAD`
/// points at (always under `refs/remotes/origin/`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RefName(String);

impl RefName {
    /// One of [`LOCAL_BASES`].
    pub fn local(i: usize) -> RefName {
        RefName(LOCAL_BASES[i].to_owned())
    }

    /// The `symbolic-ref` output, when it names a ref under
    /// `refs/remotes/origin/`: one line, printable, nothing git would read
    /// as more than a ref name.
    pub fn from_symref(out: &[u8]) -> Option<RefName> {
        let name = std::str::from_utf8(out.strip_suffix(b"\n")?).ok()?;
        let branch = name.strip_prefix(ORIGIN)?;
        let plain = name.bytes().all(|b| {
            b.is_ascii_graphic() && !matches!(b, b'~' | b'^' | b':' | b'?' | b'*' | b'[' | b'\\')
        });
        (plain && !branch.is_empty() && name != REMOTE_HEAD).then(|| RefName(name.to_owned()))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }

    /// As the heading names it: `origin/main`, `main`, `master`.
    pub fn display(&self) -> String {
        let n = &self.0;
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
    Log,
    Count,
    Done,
}

/// One read of the section, from the repository's top.
pub struct CommitsReader {
    top: String,
    unborn: bool,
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
    /// `unborn`: the list read found no first commit.
    pub fn new(top: &str, unborn: bool) -> CommitsReader {
        CommitsReader {
            top: top.to_owned(),
            unborn,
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
        if self.unborn {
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
                Ok(self.run(Stage::MergeBase, Shape::MergeBase(&id)))
            }
            Stage::MergeBase => {
                let (code, out, _) = ran(exec, &[0, 1])?;
                if code == 1 {
                    let base = self.base.take().map(|b| b.0).unwrap_or_default();
                    return Err(Outcome::Ok(Commits::NoMergeBase { base }));
                }
                Oid::from_out(&out).ok_or(Outcome::Failed(None))?;
                let id = self.base_id()?;
                Ok(self.run(Stage::Log, Shape::Log(&id)))
            }
            Stage::Log => {
                let (_, out, truncated) = ran(exec, &[0])?;
                let mut commits = parse_log(&out);
                // The last record of a cut output may be cut itself.
                if truncated {
                    commits.pop();
                }
                let more = truncated || commits.len() > COMMITS_MAX;
                commits.truncate(COMMITS_MAX);
                self.commits = commits;
                if more {
                    let id = self.base_id()?;
                    return Ok(self.run(Stage::Count, Shape::Count(&id)));
                }
                let total = self.commits.len() as u64;
                Err(self.listed(total))
            }
            Stage::Count => {
                let (_, out, _) = ran(exec, &[0])?;
                let total = std::str::from_utf8(&out)
                    .ok()
                    .and_then(|s| s.trim().parse::<u64>().ok())
                    .ok_or(Outcome::Failed(None))?;
                Err(self.listed(total.max(self.commits.len() as u64)))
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
    let mut fields = out.split(|&b| b == 0);
    if fields.next() != Some(&[][..]) {
        return commits;
    }
    while let (Some(id), Some(parents), Some(time), Some(rest)) =
        (fields.next(), fields.next(), fields.next(), fields.next())
    {
        let Some(lf) = rest.iter().position(|&b| b == b'\n') else {
            break;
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
            break;
        };
        commits.push(Commit {
            id,
            parents,
            time,
            subject: cut_subject(subject),
            files: files_of(stat),
        });
    }
    commits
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
