//! branch-commits (#52) task 2.1: the base, the commits and a commit's files
//! and diffs against real git (spec: "The branch's commits not on main are
//! listed", "A commit opens its own files and diffs"; design D1-D3).

mod common;

use common::*;
use kudde_changes::commits::{COMMITS_MAX, SUBJECT_MAX};
use kudde_changes::diff::LINES_MAX;
use kudde_changes::read::ENTRIES_MAX;
use kudde_changes::{
    Commit, Commits, CommitsReader, CommitsStep, Exec, Kind, Oid, Outcome, RefName, Shape, build,
    parse_log,
};

/// An upstream repository with one commit on main, cloned as `website`:
/// the clone has `origin/HEAD` pointing at `origin/main`.
fn cloned(s: &Scratch) -> (Repo, Repo) {
    let up = s.repo("upstream", &[]);
    up.write("README.md", "website\n");
    up.commit_at("first", 1_700_000_000);
    let here = Repo { dir: s.dir.clone() };
    here.git(&["clone", "-q", "upstream", "website"]);
    let r = Repo {
        dir: s.dir.join("website"),
    };
    (up, r)
}

fn shape_of(c: &kudde_changes::Call) -> String {
    c.argv[11].clone()
}

// Scenario: An agent that commits as it goes.
#[test]
fn an_agent_that_commits_as_it_goes() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("as-it-goes");
    let (_, r) = cloned(&s);
    r.git(&["checkout", "-q", "-b", "docs-nav"]);
    r.write("src/nav.ts", "one\n");
    r.commit_at("Add the nav", 1_700_000_100);
    r.write("src/nav.ts", "one\ntwo\n");
    r.write("src/nav.css", "a {}\n");
    r.commit_at("Style the nav", 1_700_000_200);
    r.write("docs/nav.md", "nav\n");
    r.commit_at("Document the nav", 1_700_000_300);
    // Nothing uncommitted.
    assert!(list(&r.dir).entries.is_empty());
    let (base, cs, total) = listed(&r.dir);
    assert_eq!(base, "origin/main");
    assert_eq!(total, 3);
    assert_eq!(
        subjects(&cs),
        ["Document the nav", "Style the nav", "Add the nav"]
    );
    let head = r.git(&["rev-parse", "HEAD"]).trim().to_owned();
    assert_eq!(cs[0].id.as_str(), head);
    assert_eq!(cs[0].id.short(), &head[..7]);
    assert_eq!(
        cs.iter().map(|c| c.time).collect::<Vec<_>>(),
        [1_700_000_300, 1_700_000_200, 1_700_000_100]
    );
    assert_eq!(cs.iter().map(|c| c.files).collect::<Vec<_>>(), [1, 2, 1]);
    assert!(cs.iter().all(|c| !c.is_merge() && c.parents.len() == 1));
    assert_eq!(cs[0].parents[0], cs[1].id);
}

// Scenario: Working on main itself.
#[test]
fn working_on_main_itself_shows_what_is_not_pushed() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("on-main");
    let (_, r) = cloned(&s);
    r.write("a.txt", "a\n");
    r.commit_at("one", 1_700_000_100);
    r.write("b.txt", "b\n");
    r.commit_at("two", 1_700_000_200);
    let (base, cs, total) = listed(&r.dir);
    assert_eq!((base.as_str(), total), ("origin/main", 2));
    assert_eq!(subjects(&cs), ["two", "one"]);
}

// Scenario: No remote.
#[test]
fn no_remote_and_a_local_master() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("master");
    let r = s.repo("website", &["-b", "master"]);
    r.write("a.txt", "a\n");
    r.commit_at("first", 1_700_000_000);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.write("b.txt", "b\n");
    r.commit_at("feature work", 1_700_000_100);
    let (base, cs, total) = listed(&r.dir);
    assert_eq!((base.as_str(), total), ("master", 1));
    assert_eq!(subjects(&cs), ["feature work"]);
}

#[test]
fn main_before_master_and_the_remote_before_both() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("order");
    let r = s.repo("website", &[]);
    r.write("a.txt", "a\n");
    r.commit_at("first", 1_700_000_000);
    r.git(&["branch", "master"]);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.commit_at("work", 1_700_000_100);
    assert_eq!(listed(&r.dir).0, "main");

    // A clone whose local main has a commit not pushed: the remote's default
    // is the base, so that commit shows too (design D1's plus).
    let s2 = Scratch::new("order-clone");
    let (_, c) = cloned(&s2);
    c.write("local.txt", "l\n");
    c.commit_at("not pushed yet", 1_700_000_200);
    c.git(&["checkout", "-q", "-b", "feature"]);
    c.commit_at("feature work", 1_700_000_300);
    let (base, cs, _) = listed(&c.dir);
    assert_eq!(base, "origin/main");
    assert_eq!(subjects(&cs), ["feature work", "not pushed yet"]);
}

#[test]
fn a_dangling_origin_head_falls_to_main() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("dangling");
    let (_, r) = cloned(&s);
    r.git(&[
        "symbolic-ref",
        "refs/remotes/origin/HEAD",
        "refs/remotes/origin/gone",
    ]);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.commit_at("work", 1_700_000_100);
    assert_eq!(listed(&r.dir).0, "main");
}

// Design D1, recorded: a remote not called origin falls to step 2.
#[test]
fn a_remote_not_called_origin_falls_to_main() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("upstream-name");
    let up = s.repo("upstream", &[]);
    up.commit_at("first", 1_700_000_000);
    Repo { dir: s.dir.clone() }.git(&["clone", "-q", "-o", "upstream", "upstream", "website"]);
    let r = Repo {
        dir: s.dir.join("website"),
    };
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.commit_at("work", 1_700_000_100);
    assert_eq!(listed(&r.dir).0, "main");
}

#[test]
fn no_base_found() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("no-base");
    let r = s.repo("website", &["-b", "trunk"]);
    r.write("a.txt", "a\n");
    r.commit_at("first", 1_700_000_000);
    assert_eq!(commits(&r.dir), Commits::NoBase);
}

#[test]
fn head_at_the_base_has_no_commits_beyond() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("at-base");
    let (_, r) = cloned(&s);
    let (o, calls) = commits_with(&r.dir, &[]);
    assert_eq!(
        o,
        Outcome::Ok(Commits::Listed {
            base: "origin/main".into(),
            commits: vec![],
            total: 0,
        })
    );
    // No count call when the log holds every commit.
    assert!(calls.iter().all(|c| shape_of(c) != "rev-list"));
}

#[test]
fn a_repository_with_no_commit_has_no_section_and_runs_nothing() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("unborn");
    let r = s.repo("website", &[]);
    r.write("a.txt", "a\n");
    let (o, calls) = commits_with(&r.dir, &[]);
    assert_eq!(o, Outcome::Ok(Commits::Unborn));
    assert!(calls.is_empty(), "{calls:?}");
}

// Scenario: Shallow clone.
#[test]
fn a_shallow_clone_cannot_find_the_branch_point() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("shallow");
    let up = s.repo("upstream", &[]);
    up.write("a.txt", "a\n");
    up.commit_at("first", 1_700_000_000);
    up.git(&["checkout", "-q", "-b", "feature"]);
    up.write("f.txt", "f\n");
    up.commit_at("feature one", 1_700_000_100);
    up.commit_at("feature two", 1_700_000_200);
    up.git(&["checkout", "-q", "main"]);
    for i in 0..3 {
        up.commit_at(&format!("main {i}"), 1_700_000_300 + i);
    }
    let url = format!("file://{}", up.dir.display());
    Repo { dir: s.dir.clone() }.git(&[
        "clone",
        "-q",
        "--depth",
        "1",
        "--no-single-branch",
        "-b",
        "feature",
        &url,
        "website",
    ]);
    let r = Repo {
        dir: s.dir.join("website"),
    };
    r.write("f.txt", "f\nchanged\n");
    assert_eq!(
        commits(&r.dir),
        Commits::NoMergeBase {
            base: "origin/main".into()
        }
    );
    // The uncommitted list is unaffected.
    assert_eq!(names(&list(&r.dir)), ["f.txt"]);
}

#[test]
fn an_unrelated_history_cannot_find_the_branch_point() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("unrelated");
    let r = s.repo("website", &[]);
    r.commit_at("first", 1_700_000_000);
    r.git(&["checkout", "-q", "--orphan", "pages"]);
    r.write("index.html", "<p>\n");
    r.commit_at("pages", 1_700_000_100);
    assert_eq!(
        commits(&r.dir),
        Commits::NoMergeBase {
            base: "main".into()
        }
    );
}

#[test]
fn a_detached_head_lists_the_same_commits() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("detached");
    let (_, r) = cloned(&s);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.commit_at("one", 1_700_000_100);
    r.commit_at("two", 1_700_000_200);
    r.git(&["checkout", "-q", "--detach", "feature"]);
    let (base, cs, total) = listed(&r.dir);
    assert_eq!((base.as_str(), total), ("origin/main", 2));
    assert_eq!(subjects(&cs), ["two", "one"]);
}

// Scenario: Many commits.
#[test]
fn three_hundred_commits_list_the_newest_fifty_and_count_all() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("many");
    let (_, r) = cloned(&s);
    r.many_commits("feature", 300, 1_700_001_000);
    r.git(&["checkout", "-q", "feature"]);
    let (o, calls) = commits_with(&r.dir, &[]);
    let Outcome::Ok(Commits::Listed {
        base,
        commits,
        total,
    }) = o
    else {
        panic!("{o:?}")
    };
    assert_eq!((base.as_str(), total), ("origin/main", 300));
    assert_eq!(commits.len(), COMMITS_MAX);
    assert_eq!(commits[0].subject, "commit 300");
    assert_eq!(commits[49].subject, "commit 251");
    assert!(commits.iter().all(|c| c.files == 1));
    assert_eq!(
        calls.iter().filter(|c| shape_of(c) == "rev-list").count(),
        1
    );
}

#[test]
fn fifty_commits_are_all_shown_and_fifty_one_are_cut() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("fifty");
    let (_, r) = cloned(&s);
    r.many_commits("fifty", 50, 1_700_001_000);
    r.git(&["checkout", "-q", "fifty"]);
    let (_, cs, total) = listed(&r.dir);
    assert_eq!((cs.len(), total), (50, 50));
    r.commit_at("one more", 1_700_002_000);
    let (_, cs, total) = listed(&r.dir);
    assert_eq!((cs.len(), total), (50, 51));
    assert_eq!(cs[0].subject, "one more");
}

// Design D2: merged side branches are included; a merge counts its files
// against its first parent; a root merged in from an unrelated history
// opens against the empty tree.
#[test]
fn merge_and_root_commits() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("merge");
    let r = s.repo("website", &[]);
    r.write("a.txt", "a\n");
    r.commit_at("first", 1_700_000_000);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.write("f.txt", "f\n");
    r.commit_at("feature work", 1_700_000_100);
    r.git(&["checkout", "-q", "-b", "topic"]);
    r.write("t1.txt", "t\n");
    r.write("t2.txt", "t\n");
    r.commit_at("topic work", 1_700_000_200);
    r.git(&["checkout", "-q", "--orphan", "vendor"]);
    r.git(&["rm", "-q", "-r", "--cached", "."]);
    for f in ["a.txt", "f.txt", "t1.txt", "t2.txt"] {
        std::fs::remove_file(r.dir.join(f)).unwrap();
    }
    r.write("vendor/lib.js", "one\ntwo\n");
    r.commit_at("vendor drop", 1_700_000_250);
    r.git(&["checkout", "-q", "feature"]);
    r.git(&["merge", "-q", "--no-ff", "-m", "Merge topic", "topic"]);
    r.git(&[
        "merge",
        "-q",
        "--allow-unrelated-histories",
        "-m",
        "Merge vendor",
        "vendor",
    ]);
    let (base, cs, total) = listed(&r.dir);
    assert_eq!((base.as_str(), total), ("main", 5));
    let by = |subject: &str| cs.iter().find(|c| c.subject == subject).unwrap();
    let topic_merge = by("Merge topic");
    assert!(topic_merge.is_merge());
    assert_eq!(topic_merge.files, 2, "against its first parent");
    assert_eq!(by("topic work").files, 2);
    let root = by("vendor drop");
    assert!(root.parents.is_empty());
    assert_eq!(root.files, 1);

    let top = r.top();
    let f = commit_files(&top, topic_merge);
    assert_eq!(
        kinds(&f),
        [
            ("t1.txt".into(), Kind::Added, Some((1, 0))),
            ("t2.txt".into(), Kind::Added, Some((1, 0))),
        ]
    );
    let f = commit_files(&top, root);
    assert_eq!(
        kinds(&f),
        [("vendor/lib.js".into(), Kind::Added, Some((2, 0)))]
    );
    let d = commit_diff(&top, root, &f, "vendor/lib.js");
    assert_eq!(&texts(&d)[d.headers..], ["@@ -0,0 +1,2 @@", "+one", "+two"]);
}

// Scenario: A commit's diff.
#[test]
fn a_commits_files_and_one_files_diff() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("files");
    let (_, r) = cloned(&s);
    r.write("src/a.txt", "one\ntwo\n");
    r.write("old.txt", "gone\n");
    r.write("logo.png", [0u8, 1, 2, 0, 255]);
    r.commit_at("base", 1_700_000_100);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.write("src/a.txt", "one\nTWO\nthree\n");
    std::fs::remove_file(r.dir.join("old.txt")).unwrap();
    r.write("new.txt", "n\n");
    r.write("logo.png", [0u8, 9, 9, 0, 255]);
    r.commit_at("change four files", 1_700_000_200);
    // Uncommitted work changes nothing in the commit's view.
    r.write("src/a.txt", "uncommitted\n");
    let (_, cs, _) = listed(&r.dir);
    let c = &cs[0];
    assert_eq!(c.files, 4);
    let top = r.top();
    let f = commit_files(&top, c);
    assert!(!f.capped);
    assert_eq!(
        kinds(&f),
        [
            ("logo.png".into(), Kind::Changed, None),
            ("new.txt".into(), Kind::Added, Some((1, 0))),
            ("old.txt".into(), Kind::Deleted, Some((0, 1))),
            ("src/a.txt".into(), Kind::Changed, Some((2, 1))),
        ]
    );
    let d = commit_diff(&top, c, &f, "src/a.txt");
    assert_eq!(
        &texts(&d)[d.headers..],
        ["@@ -1,2 +1,3 @@", " one", "-two", "+TWO", "+three"]
    );
    let d = commit_diff(&top, c, &f, "logo.png");
    assert!(texts(&d).iter().any(|l| l.starts_with("Binary files ")));
}

// Huge commits: the same caps as the uncommitted list and its diffs.
#[test]
fn a_huge_commit_is_capped_like_the_list() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("huge");
    let (_, r) = cloned(&s);
    r.git(&["checkout", "-q", "-b", "feature"]);
    for i in 0..1200 {
        r.write(&format!("gen/{i:04}.json"), "{}\n");
    }
    let mut big = String::new();
    for i in 0..(LINES_MAX + 100) {
        big += &format!("{i}\n");
    }
    // Sorts before gen/, so it is among the first 1,000 files listed.
    r.write("big.log", &big);
    r.commit_at("vendor everything", 1_700_000_100);
    let (_, cs, _) = listed(&r.dir);
    assert_eq!(cs[0].files, 1201);
    let top = r.top();
    let f = commit_files(&top, &cs[0]);
    assert_eq!(f.entries.len(), ENTRIES_MAX);
    assert!(f.capped);
    let d = commit_diff(&top, &cs[0], &f, "big.log");
    assert!(d.too_large);
    assert_eq!(d.body_len(), LINES_MAX);
}

// Hostile subjects: a NUL, line breaks, 10 KB, bytes that are not UTF-8, a
// subject that reads like the stat line.
#[test]
fn hostile_subjects() {
    if !has_git() {
        return;
    }
    let s = Scratch::new("subjects");
    let (_, r) = cloned(&s);
    r.git(&["checkout", "-q", "-b", "feature"]);
    r.write("a.txt", "a\n");
    r.commit_at(&"x".repeat(10 * 1024), 1_700_000_100);
    r.commit_at(
        &format!("{}\u{e9}tail", "a".repeat(SUBJECT_MAX - 1)),
        1_700_000_200,
    );
    r.commit_at("first line\nsecond line\n\nbody", 1_700_000_300);
    r.commit_at("9 files changed, 9 insertions(+)", 1_700_000_400);
    r.raw_commit("feature", b"", b"before\0after\n");
    r.raw_commit("feature", b"", b"caf\xe9 au lait\n");
    let (_, cs, total) = listed(&r.dir);
    assert_eq!(total, 6);
    assert_eq!(cs[0].subject, "caf\u{fffd} au lait");
    assert_eq!(cs[1].subject, "before");
    assert_eq!(cs[2].subject, "9 files changed, 9 insertions(+)");
    assert_eq!(cs[2].files, 0);
    assert_eq!(cs[3].subject, "first line second line");
    assert_eq!(
        cs[4].subject,
        "a".repeat(SUBJECT_MAX - 1),
        "cut on a character"
    );
    assert_eq!(cs[5].subject, "x".repeat(SUBJECT_MAX));
    assert_eq!(cs[5].files, 1);
}

// --- The step machine against scripted results ---

fn ran(code: i32, stdout: &[u8], stderr: &[u8]) -> Exec {
    Exec::Ran {
        code: Some(code),
        stdout: stdout.to_vec(),
        stderr: stderr.to_vec(),
        truncated: false,
        timed_out: false,
    }
}

const TOP: &str = "/work/website";
const BASE_ID: &str = "5555555555555555555555555555555555555555";

fn expect_run(step: CommitsStep, want: Shape) {
    match step {
        CommitsStep::Run(c) => assert_eq!(c, build(want, TOP).remove(0)),
        other => panic!("{other:?}"),
    }
}

#[test]
fn the_steps_in_order() {
    let mut r = CommitsReader::new(TOP, false);
    expect_run(r.start(), Shape::RemoteHead);
    let origin = RefName::from_symref(b"refs/remotes/origin/main\n").unwrap();
    expect_run(
        r.feed(ran(0, b"refs/remotes/origin/main\n", b"")),
        Shape::Verify(&origin),
    );
    // origin/HEAD names a ref that is gone: main, then master.
    expect_run(r.feed(ran(1, b"", b"")), Shape::Verify(&RefName::local(0)));
    expect_run(r.feed(ran(1, b"", b"")), Shape::Verify(&RefName::local(1)));
    let base = Oid::parse(BASE_ID).unwrap();
    expect_run(
        r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b"")),
        Shape::MergeBase(&base),
    );
    expect_run(
        r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b"")),
        Shape::Log(&base),
    );
    match r.feed(ran(0, b"", b"")) {
        CommitsStep::Done(Outcome::Ok(Commits::Listed {
            base,
            commits,
            total,
        })) => {
            assert_eq!((base.as_str(), commits.len(), total), ("master", 0, 0));
        }
        other => panic!("{other:?}"),
    }
}

#[test]
fn origin_head_not_under_origin_is_not_a_base() {
    let mut r = CommitsReader::new(TOP, false);
    r.start();
    expect_run(
        r.feed(ran(0, b"refs/heads/main\n", b"")),
        Shape::Verify(&RefName::local(0)),
    );
}

#[test]
fn no_merge_base_and_failures() {
    let to_merge_base = |r: &mut CommitsReader| {
        r.start();
        r.feed(ran(1, b"", b""));
        r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b""));
    };
    let mut r = CommitsReader::new(TOP, false);
    to_merge_base(&mut r);
    assert_eq!(
        r.feed(ran(1, b"", b"")),
        CommitsStep::Done(Outcome::Ok(Commits::NoMergeBase {
            base: "main".into()
        }))
    );
    // A timeout, or git refusing, reads as a failure with git's first line.
    let mut r = CommitsReader::new(TOP, false);
    to_merge_base(&mut r);
    assert_eq!(
        r.feed(Exec::Ran {
            code: None,
            stdout: vec![],
            stderr: vec![],
            truncated: false,
            timed_out: true
        }),
        CommitsStep::Done(Outcome::Failed(None))
    );
    let mut r = CommitsReader::new(TOP, false);
    to_merge_base(&mut r);
    r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b""));
    assert_eq!(
        r.feed(ran(128, b"", b"fatal: bad object\n")),
        CommitsStep::Done(Outcome::Failed(Some("fatal: bad object".into())))
    );
    let mut r = CommitsReader::new(TOP, false);
    r.start();
    assert_eq!(
        r.feed(ran(128, b"", b"fatal: something\n")),
        CommitsStep::Done(Outcome::Failed(Some("fatal: something".into())))
    );
    // Not an id where one was expected.
    let mut r = CommitsReader::new(TOP, false);
    r.start();
    r.feed(ran(1, b"", b""));
    assert_eq!(
        r.feed(ran(0, b"--output=x\n", b"")),
        CommitsStep::Done(Outcome::Failed(None))
    );
}

#[test]
fn the_log_is_parsed_whatever_it_holds() {
    let a = "a".repeat(40);
    let b = "b".repeat(40);
    let c = "c".repeat(40);
    let mut out = Vec::new();
    out.extend_from_slice(
        format!("\0{a}\0{b} {c}\x001700000300\0Merge topic\n\n 2 files changed, 3 insertions(+)\n")
            .as_bytes(),
    );
    out.extend_from_slice(format!("\0{b}\0{c}\x001700000200\0empty\n").as_bytes());
    out.extend_from_slice(
        format!("\0{c}\0\x001700000100\0root\n\n 1 file changed, 1 deletion(-)\n").as_bytes(),
    );
    let got = parse_log(&out);
    assert_eq!(got.len(), 3);
    assert_eq!(
        got[0],
        Commit {
            id: Oid::parse(&a).unwrap(),
            parents: vec![Oid::parse(&b).unwrap(), Oid::parse(&c).unwrap()],
            time: 1_700_000_300,
            subject: "Merge topic".into(),
            files: 2,
        }
    );
    assert_eq!((got[1].files, got[1].parents.len()), (0, 1));
    assert_eq!((got[2].files, got[2].parents.len()), (1, 0));
    // A record cut off at the end is dropped, the ones before it kept.
    let root_start = out
        .windows(41)
        .rposition(|w| w[0] == 0 && w[1..] == *c.as_bytes())
        .unwrap();
    assert_eq!(parse_log(&out[..root_start + 10]).len(), 2);
    // Garbage gives nothing, never a commit with a made-up id.
    assert!(parse_log(b"\0HEAD\0\x001\0x\n").is_empty());
    assert!(parse_log(b"").is_empty());
}

#[test]
fn a_cut_log_drops_its_last_record_and_counts() {
    let mut r = CommitsReader::new(TOP, false);
    r.start();
    r.feed(ran(1, b"", b""));
    r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b""));
    let base = Oid::parse(BASE_ID).unwrap();
    expect_run(
        r.feed(ran(0, format!("{BASE_ID}\n").as_bytes(), b"")),
        Shape::Log(&base),
    );
    let mut out = Vec::new();
    for (i, id) in ["a", "b", "c"].iter().enumerate() {
        let id = id.repeat(40);
        out.extend_from_slice(format!("\0{id}\0{BASE_ID}\x00170000000{i}\0s{i}\n").as_bytes());
    }
    let step = r.feed(Exec::Ran {
        code: Some(0),
        stdout: out,
        stderr: vec![],
        truncated: true,
        timed_out: false,
    });
    expect_run(step, Shape::Count(&base));
    match r.feed(ran(0, b"120\n", b"")) {
        CommitsStep::Done(Outcome::Ok(Commits::Listed { commits, total, .. })) => {
            assert_eq!(subjects(&commits), ["s0", "s1"]);
            assert_eq!(total, 120);
        }
        other => panic!("{other:?}"),
    }
}
