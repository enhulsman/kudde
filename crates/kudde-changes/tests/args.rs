//! Task 2.1: the argument lists (design D2).

use kudde_changes::call::{ENV, GREP_ARGS_MAX, PREFIX};
use kudde_changes::{Base, Call, ObjectFormat, Path, Shape, build, parse_status};

const TOP: &str = "/work/website";

/// Paths as git prints them, so the builder gets them the only way it can.
fn paths(names: &[&[u8]]) -> Vec<Path> {
    let mut out = Vec::new();
    for n in names {
        out.extend_from_slice(b"?? ");
        out.extend_from_slice(n);
        out.push(0);
    }
    parse_status(&out).into_iter().map(|e| e.path).collect()
}

fn one(shape: Shape, cwd: &str) -> Call {
    let mut calls = build(shape, cwd);
    assert_eq!(calls.len(), 1, "{shape:?}");
    calls.remove(0)
}

fn args(call: &Call) -> Vec<&str> {
    assert_eq!(call.argv[0], "git");
    assert_eq!(&call.argv[1..=PREFIX.len()], PREFIX);
    let mut args = &call.argv[1 + PREFIX.len()..];
    if call.env().contains(&("GIT_NO_REPLACE_OBJECTS", "1")) {
        assert!(call.env().contains(&("GIT_GRAFT_FILE", "/dev/null")));
        let guards = [
            "-c",
            "diff.orderFile=/dev/null",
            "-c",
            "i18n.logOutputEncoding=UTF-8",
        ];
        assert_eq!(&args[..guards.len()], guards);
        args = &args[guards.len()..];
    }
    args.iter().map(String::as_str).collect()
}

#[test]
fn prefix_holds_every_guard() {
    for flag in [
        "--no-pager",
        "--literal-pathspecs",
        "core.fsmonitor=false",
        "diff.autoRefreshIndex=false",
        "core.quotePath=false",
        "color.ui=never",
    ] {
        assert!(PREFIX.contains(&flag), "{flag}");
    }
    let env: Vec<(&str, &str)> = ENV.to_vec();
    for kv in [
        ("GIT_OPTIONAL_LOCKS", "0"),
        ("GIT_LITERAL_PATHSPECS", "1"),
        ("GIT_NO_LAZY_FETCH", "1"),
        ("LC_ALL", "C"),
        ("LANGUAGE", "C"),
    ] {
        assert!(env.contains(&kv), "{kv:?}");
    }
}

#[test]
fn top_runs_from_the_agents_folder() {
    let c = one(Shape::Top, "/work/website/app");
    assert_eq!(args(&c), ["rev-parse", "--show-toplevel", "--"]);
    assert_eq!(c.cwd, "/work/website/app");
    assert_eq!(c.timeout_s, 20);
}

#[test]
fn head() {
    let c = one(Shape::Head, TOP);
    assert_eq!(
        args(&c),
        [
            "rev-parse",
            "--show-object-format",
            "--verify",
            "--quiet",
            "HEAD",
            "--"
        ]
    );
    assert_eq!(c.cwd, TOP);
    assert_eq!(c.timeout_s, 20);
}

#[test]
fn status() {
    let c = one(Shape::Status, TOP);
    assert_eq!(
        args(&c),
        [
            "status",
            "--porcelain=v1",
            "-z",
            "--no-renames",
            "--untracked-files=all",
            "--ignore-submodules=dirty",
            "--"
        ]
    );
    assert_eq!(c.timeout_s, 30);
}

#[test]
fn counts_against_head_and_the_empty_trees() {
    for (base, id) in [
        (Base::Head, "HEAD"),
        (
            Base::EmptyTree(ObjectFormat::Sha1),
            "4b825dc642cb6eb9a060e54bf8d69288fbee4904",
        ),
        (
            Base::EmptyTree(ObjectFormat::Sha256),
            "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321",
        ),
    ] {
        let c = one(Shape::Counts(base), TOP);
        assert_eq!(
            args(&c),
            [
                "diff",
                id,
                "--raw",
                "--numstat",
                "-z",
                "--no-renames",
                "--ignore-submodules=dirty",
                "--no-ext-diff",
                "--no-textconv",
                "--"
            ]
        );
        assert_eq!(c.timeout_s, 30);
    }
}

#[test]
fn diff_puts_the_path_after_the_options() {
    for name in [
        &b"src/main.rs"[..],
        b"HEAD",
        b"--output=x",
        b":(glob)*",
        b"-n",
        b"with space",
        b"line\nbreak",
    ] {
        let p = &paths(&[name])[0];
        let c = one(Shape::Diff(Base::Head, p), TOP);
        let want = std::str::from_utf8(name).unwrap();
        assert_eq!(
            args(&c),
            [
                "diff",
                "HEAD",
                "--no-ext-diff",
                "--no-textconv",
                "--no-color",
                "--submodule=short",
                "--ignore-submodules=dirty",
                "--",
                want
            ]
        );
        assert_eq!(c.cwd, TOP);
        assert_eq!(c.timeout_s, 30);
    }
}

#[test]
fn new_file_diffs_against_dev_null() {
    let p = &paths(&[b"--output=x"])[0];
    let c = one(Shape::NewFile(p), TOP);
    assert_eq!(
        args(&c),
        [
            "diff",
            "--no-index",
            "--no-ext-diff",
            "--no-textconv",
            "--no-color",
            "--",
            "/dev/null",
            "--output=x"
        ]
    );
    assert_eq!(c.timeout_s, 30);
}

#[test]
fn new_file_counts() {
    let ps = paths(&[b"a.txt", b"-n", b"docs/b c.md"]);
    let refs: Vec<&Path> = ps.iter().collect();
    let c = one(Shape::NewFileCounts(&refs), TOP);
    assert_eq!(
        args(&c),
        [
            "grep",
            "--untracked",
            "-I",
            "-c",
            "-z",
            "--no-color",
            "-e",
            "",
            "--",
            "a.txt",
            "-n",
            "docs/b c.md"
        ]
    );
    assert_eq!(c.timeout_s, 30);
}

#[test]
fn folders_never_reach_grep_or_new_file() {
    let ps = paths(&[b"vendor/lib/", b"a.txt", b"other/"]);
    assert!(ps[0].is_folder() && ps[2].is_folder());
    assert!(build(Shape::NewFile(&ps[0]), TOP).is_empty());
    assert!(build(Shape::Diff(Base::Head, &ps[0]), TOP).is_empty());
    let refs: Vec<&Path> = ps.iter().collect();
    let c = one(Shape::NewFileCounts(&refs), TOP);
    let after = &args(&c)[9..];
    assert_eq!(after, ["a.txt"]);
    let only_folders = [&ps[0], &ps[2]];
    assert!(build(Shape::NewFileCounts(&only_folders), TOP).is_empty());
}

#[test]
fn paths_not_utf8_are_not_passed() {
    let ps = paths(&[b"caf\xe9.txt", b"ok.txt"]);
    assert_eq!(ps[0].display(), "caf\u{fffd}.txt");
    assert!(build(Shape::NewFile(&ps[0]), TOP).is_empty());
    assert!(build(Shape::Diff(Base::Head, &ps[0]), TOP).is_empty());
    let refs: Vec<&Path> = ps.iter().collect();
    let c = one(Shape::NewFileCounts(&refs), TOP);
    assert_eq!(&args(&c)[9..], ["ok.txt"]);
}

fn arg_bytes(c: &Call) -> usize {
    c.argv.iter().map(|a| a.len() + 1).sum()
}

#[test]
fn grep_is_cut_at_24_kb_of_arguments() {
    let names: Vec<Vec<u8>> = (0..3000)
        .map(|i| format!("src/generated/module_{i:05}.rs").into_bytes())
        .collect();
    let slices: Vec<&[u8]> = names.iter().map(Vec::as_slice).collect();
    let ps = paths(&slices);
    let refs: Vec<&Path> = ps.iter().collect();
    let calls = build(Shape::NewFileCounts(&refs), TOP);
    assert!(calls.len() > 1);
    let mut seen = Vec::new();
    for c in &calls {
        assert!(arg_bytes(c) <= GREP_ARGS_MAX, "{}", arg_bytes(c));
        let a = args(c);
        assert_eq!(
            a[..9],
            [
                "grep",
                "--untracked",
                "-I",
                "-c",
                "-z",
                "--no-color",
                "-e",
                "",
                "--"
            ]
        );
        seen.extend(a[9..].iter().map(|s| s.to_string()));
    }
    let want: Vec<String> = names
        .iter()
        .map(|n| String::from_utf8(n.clone()).unwrap())
        .collect();
    assert_eq!(seen, want, "every path once, in order");
    // Each call but the last is full: the next path would not have fitted.
    for (c, next) in calls.iter().zip(calls.iter().skip(1)) {
        let first_next = &next.argv[1 + PREFIX.len() + 9];
        assert!(arg_bytes(c) + first_next.len() + 1 > GREP_ARGS_MAX);
    }
}

#[test]
fn a_path_longer_than_the_cut_gets_a_call_of_its_own() {
    let long = vec![b'x'; GREP_ARGS_MAX + 10];
    let ps = paths(&[b"a.txt", &long, b"b.txt"]);
    let refs: Vec<&Path> = ps.iter().collect();
    let calls = build(Shape::NewFileCounts(&refs), TOP);
    let lists: Vec<Vec<usize>> = calls
        .iter()
        .map(|c| args(c)[9..].iter().map(|s| s.len()).collect())
        .collect();
    assert_eq!(lists, [vec![5], vec![GREP_ARGS_MAX + 10], vec![5]]);
}

/// Every shape: `--` present, only reading subcommands, no option that
/// writes, and nothing from a path before the `--`.
#[test]
fn no_shape_writes_and_paths_follow_the_double_dash() {
    let ps = paths(&[b"--output=x", b"HEAD", b"a.txt"]);
    let refs: Vec<&Path> = ps.iter().collect();
    let shapes = [
        Shape::Top,
        Shape::Head,
        Shape::Status,
        Shape::Counts(Base::Head),
        Shape::NewFileCounts(&refs),
        Shape::Diff(Base::Head, &ps[0]),
        Shape::Diff(Base::EmptyTree(ObjectFormat::Sha1), &ps[1]),
        Shape::NewFile(&ps[0]),
    ];
    for s in shapes {
        for c in build(s, TOP) {
            let a = args(&c);
            assert!(
                ["rev-parse", "status", "diff", "grep"].contains(&a[0]),
                "{s:?}"
            );
            let dd = a.iter().position(|x| *x == "--").expect("--");
            for opt in &a[..dd] {
                assert!(!opt.starts_with("--output"), "{s:?}: {opt}");
                assert!(
                    ![
                        "-o",
                        "--write",
                        "-w",
                        "--fix",
                        "--refresh",
                        "--open-files-in-pager",
                        "-O"
                    ]
                    .contains(opt),
                    "{s:?}: {opt}"
                );
            }
            for p in ["--output=x", "a.txt"] {
                assert!(!a[..dd].contains(&p), "{s:?}: {p} before --");
            }
            assert_eq!(c.params()["env"]["GIT_OPTIONAL_LOCKS"], "0");
            assert_eq!(c.params()["cwd"], TOP);
            assert!(
                c.params()["line"].is_null(),
                "argv only, never a shell line"
            );
        }
    }
}

// --- branch-commits (#52): the base, the commits, a commit's files and diffs ---

use kudde_changes::commits::{COMMITS_MAX, LOCAL_BASES, REMOTE_HEAD};
use kudde_changes::{Commit, Oid, RefName};

const ID: &str = "1111111111111111111111111111111111111111";
const P1: &str = "2222222222222222222222222222222222222222";
const P2: &str = "3333333333333333333333333333333333333333";
const ID256: &str = "4444444444444444444444444444444444444444444444444444444444444444";

fn oid(s: &str) -> Oid {
    Oid::parse(s).expect(s)
}

fn commit(id: &str, parents: &[&str]) -> Commit {
    Commit {
        id: oid(id),
        parents: parents.iter().map(|p| oid(p)).collect(),
        time: 1_700_000_000,
        subject: "subject".into(),
        files: 1,
    }
}

#[test]
fn an_oid_is_full_lowercase_hex_only() {
    assert_eq!(oid(ID).as_str(), ID);
    assert_eq!(oid(ID256).as_str(), ID256);
    assert_eq!(oid(ID).short(), "1111111");
    for bad in [
        "",
        "HEAD",
        "-n",
        "--output=x",
        &ID[..39],
        &format!("{ID}0"),
        &ID.to_uppercase().replace('1', "A"),
        &format!("{}g", &ID[..39]),
        &format!("{ID}\n"),
        &format!("-{}", &ID[..39]),
    ] {
        assert_eq!(Oid::parse(bad), None, "{bad:?}");
    }
    assert_eq!(
        oid(ID).empty_tree().as_str(),
        "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
    );
    assert_eq!(
        oid(ID256).empty_tree().as_str(),
        "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321"
    );
}

#[test]
fn a_base_ref_is_a_fixed_local_or_under_origin() {
    assert_eq!(LOCAL_BASES, ["refs/heads/main", "refs/heads/master"]);
    assert_eq!(REMOTE_HEAD, "refs/remotes/origin/HEAD");
    assert_eq!(RefName::local(0).display(), "main");
    assert_eq!(RefName::local(1).display(), "master");
    let r = RefName::from_symref(b"refs/remotes/origin/main\n").unwrap();
    assert_eq!(r.as_str(), "refs/remotes/origin/main");
    assert_eq!(r.display(), "origin/main");
    let r = RefName::from_symref(b"refs/remotes/origin/release/2.x\n").unwrap();
    assert_eq!(r.display(), "origin/release/2.x");
    for bad in [
        &b""[..],
        b"\n",
        b"refs/heads/main\n",
        b"refs/remotes/upstream/main\n",
        b"refs/remotes/origin/\n",
        b"refs/remotes/origin/HEAD\n",
        b"-refs/remotes/origin/main\n",
        b"refs/remotes/origin/ma in\n",
        b"refs/remotes/origin/main\nrefs/remotes/origin/other\n",
        b"refs/remotes/origin/ma\0in\n",
        b"refs/remotes/origin/caf\xe9 x\n",
        b"refs/remotes/origin/caf\xe9/.x\n",
    ] {
        assert_eq!(RefName::from_symref(bad), None, "{bad:?}");
    }
}

/// Codex 283: Git allows a ref name that is not UTF-8. The base is then read
/// through `origin/HEAD` itself, so the name never reaches an argument; the
/// heading shows it with the bytes replaced.
#[test]
fn a_default_branch_that_is_not_utf8_is_read_through_origin_head() {
    let r = RefName::from_symref(b"refs/remotes/origin/caf\xe9\n").unwrap();
    assert_eq!(r.as_str(), "refs/remotes/origin/HEAD");
    assert_eq!(r.display(), "origin/caf\u{fffd}");
    let c = one(Shape::Verify(&r), TOP);
    assert_eq!(
        args(&c),
        [
            "rev-parse",
            "--verify",
            "--quiet",
            "refs/remotes/origin/HEAD^{commit}",
            "--"
        ]
    );
    // A UTF-8 name still names its own ref.
    let r = RefName::from_symref(b"refs/remotes/origin/d\xc3\xa9v\n").unwrap();
    assert_eq!(r.as_str(), "refs/remotes/origin/d\u{e9}v");
}

#[test]
fn remote_head_reads_the_symbolic_ref_only() {
    let c = one(Shape::RemoteHead, TOP);
    assert_eq!(
        args(&c),
        ["symbolic-ref", "--quiet", "--", "refs/remotes/origin/HEAD"]
    );
    assert_eq!(c.cwd, TOP);
    assert_eq!(c.timeout_s, 20);
}

#[test]
fn verify_names_a_commit() {
    for (r, want) in [
        (RefName::local(0), "refs/heads/main^{commit}"),
        (RefName::local(1), "refs/heads/master^{commit}"),
        (
            RefName::from_symref(b"refs/remotes/origin/trunk\n").unwrap(),
            "refs/remotes/origin/trunk^{commit}",
        ),
    ] {
        let c = one(Shape::Verify(&r), TOP);
        assert_eq!(args(&c), ["rev-parse", "--verify", "--quiet", want, "--"]);
        assert_eq!(c.timeout_s, 20);
    }
}

#[test]
fn merge_base_count_and_log() {
    let b = oid(P1);
    let c = one(Shape::MergeBase(&b, &oid(ID)), TOP);
    assert_eq!(args(&c), ["merge-base", P1, ID, "--"]);
    assert_eq!(c.timeout_s, 30);
    let range = format!("{P1}..{ID}");
    let c = one(Shape::Count(&b, &oid(ID)), TOP);
    assert_eq!(args(&c), ["rev-list", "--count", range.as_str(), "--"]);
    assert_eq!(c.timeout_s, 30);
    let c = one(
        Shape::Log {
            base: &b,
            head: &oid(ID),
            first_parent: true,
            subjects: true,
        },
        TOP,
    );
    let max = format!("--max-count={}", COMMITS_MAX + 1);
    assert_eq!(
        args(&c),
        [
            "log",
            "--no-show-signature",
            "--no-renames",
            "--diff-merges=first-parent",
            "--root",
            "--no-ext-diff",
            "--no-textconv",
            "--shortstat",
            "--format=%x00%H%x00%P%x00%at%x00%<(202,trunc)%s",
            max.as_str(),
            range.as_str(),
            "--"
        ]
    );
    assert_eq!(c.timeout_s, 30);
}

#[test]
fn commit_files_against_the_first_parent_or_the_empty_tree() {
    let tree_args = |from: &str, to: &str| -> Vec<String> {
        [
            "diff-tree",
            "-r",
            "--raw",
            "--numstat",
            "-z",
            "--no-renames",
            "--no-ext-diff",
            "--no-textconv",
            from,
            to,
            "--",
        ]
        .map(str::to_owned)
        .to_vec()
    };
    let plain = commit(ID, &[P1]);
    let merge = commit(ID, &[P1, P2]);
    let root = commit(ID, &[]);
    let root256 = commit(ID256, &[]);
    for (c, from, to) in [
        (&plain, P1, ID),
        (&merge, P1, ID),
        (&root, "4b825dc642cb6eb9a060e54bf8d69288fbee4904", ID),
        (
            &root256,
            "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321",
            ID256,
        ),
    ] {
        let call = one(Shape::CommitFiles(c), TOP);
        assert_eq!(args(&call), tree_args(from, to));
        assert_eq!(call.timeout_s, 30);
        assert_eq!(kudde_changes::commit_files_call(TOP, c), call);
    }
    assert!(merge.is_merge() && !plain.is_merge() && !root.is_merge());
}

#[test]
fn a_commit_diff_puts_the_path_after_the_options() {
    let c = commit(ID, &[P1, P2]);
    for name in [
        &b"src/main.rs"[..],
        b"HEAD",
        b"--output=x",
        b":(glob)*",
        b"-n",
    ] {
        let p = &paths(&[name])[0];
        let call = one(Shape::CommitDiff(&c, p), TOP);
        assert_eq!(
            args(&call),
            [
                "diff",
                P1,
                ID,
                "--no-ext-diff",
                "--no-textconv",
                "--no-color",
                "--submodule=short",
                "--",
                std::str::from_utf8(name).unwrap()
            ]
        );
        assert_eq!(call.timeout_s, 30);
    }
    let bad = &paths(&[b"caf\xe9.txt"])[0];
    assert!(build(Shape::CommitDiff(&c, bad), TOP).is_empty());
}

/// The owner's rule (3 December): the desk only reads. Every shape, old and
/// new, runs a reading subcommand, holds no word that fetches, pushes,
/// checks out, resets, collects garbage or writes a ref, and ends its
/// options with `--`; the one `symbolic-ref` names a single ref, so it can
/// never set one.
#[test]
fn every_shape_only_reads_and_never_fetches() {
    let ps = paths(&[b"--output=x", b"a.txt"]);
    let refs: Vec<&Path> = ps.iter().collect();
    let r = RefName::local(0);
    let b = oid(P1);
    let head = oid(ID);
    let plain = commit(ID, &[P1]);
    let root = commit(ID, &[]);
    let shapes = [
        Shape::Top,
        Shape::Head,
        Shape::Status,
        Shape::Counts(Base::Head),
        Shape::NewFileCounts(&refs),
        Shape::Diff(Base::Head, &ps[1]),
        Shape::NewFile(&ps[1]),
        Shape::Version,
        Shape::PartialClone,
        Shape::RemoteHead,
        Shape::Verify(&r),
        Shape::MergeBase(&b, &head),
        Shape::Log {
            base: &b,
            head: &head,
            first_parent: true,
            subjects: true,
        },
        Shape::Count(&b, &head),
        Shape::Log {
            base: &b,
            head: &head,
            first_parent: false,
            subjects: false,
        },
        Shape::Subject(&head),
        Shape::MergeStat(&plain),
        Shape::CommitFiles(&plain),
        Shape::CommitFiles(&root),
        Shape::CommitDiff(&plain, &ps[0]),
    ];
    const READING: [&str; 12] = [
        "rev-parse",
        "status",
        "diff",
        "grep",
        "symbolic-ref",
        "merge-base",
        "log",
        "rev-list",
        "diff-tree",
        "version",
        "config",
        "show",
    ];
    const NEVER: [&str; 22] = [
        "fetch",
        "pull",
        "push",
        "checkout",
        "switch",
        "restore",
        "reset",
        "gc",
        "maintenance",
        "repack",
        "prune",
        "update-ref",
        "update-index",
        "commit",
        "merge",
        "rebase",
        "stash",
        "remote",
        "--delete",
        "-d",
        "--write",
        "--refresh",
    ];
    for s in shapes {
        let calls = build(s, TOP);
        assert!(!calls.is_empty(), "{s:?}");
        for c in calls {
            let a = args(&c);
            assert!(READING.contains(&a[0]), "{s:?}: {}", a[0]);
            let dd = a.iter().position(|x| *x == "--").expect("--");
            for opt in &a[..dd] {
                assert!(!NEVER.contains(opt), "{s:?}: {opt}");
                assert!(!opt.starts_with("--output"), "{s:?}: {opt}");
                assert!(!opt.starts_with("--write"), "{s:?}: {opt}");
            }
            if a[0] == "config" {
                assert_eq!(&a[..dd], ["config", "--null", "--get-regexp"]);
            }
            if a[0] == "symbolic-ref" {
                assert_eq!(a.len(), dd + 2, "reading form: one ref after --");
                assert!(!a.contains(&"-d") && !a.contains(&"--delete"));
            }
            // Never a fetch, pull or push anywhere in the call, paths included
            // only after `--` (where they are paths, not subcommands).
            for w in ["fetch", "pull", "push"] {
                assert!(!a[..dd].contains(&w), "{s:?}: {w}");
            }
            let p = c.params();
            assert_eq!(p["env"]["GIT_OPTIONAL_LOCKS"], "0");
            assert_eq!(p["env"]["GIT_NO_LAZY_FETCH"], "1");
            assert!(p["line"].is_null(), "argv only, never a shell line");
            assert_eq!(&c.argv[1..=PREFIX.len()], PREFIX);
        }
    }
}

/// Codex 283: `args` checks the history guards only on a call that has them;
/// this says which calls must. Every call of the section and of a commit
/// ignores replacements and grafts, cancels the order file and pins UTF-8;
/// the uncommitted list's calls keep their earlier form.
#[test]
fn every_history_call_carries_the_history_guards() {
    let ps = paths(&[b"a.txt"]);
    let refs: Vec<&Path> = ps.iter().collect();
    let r = RefName::local(0);
    let b = oid(P1);
    let head = oid(ID);
    let plain = commit(ID, &[P1]);
    let history = [
        Shape::Version,
        Shape::PartialClone,
        Shape::RemoteHead,
        Shape::Verify(&r),
        Shape::MergeBase(&b, &head),
        Shape::Log {
            base: &b,
            head: &head,
            first_parent: true,
            subjects: true,
        },
        Shape::Log {
            base: &b,
            head: &head,
            first_parent: false,
            subjects: false,
        },
        Shape::Count(&b, &head),
        Shape::Subject(&head),
        Shape::MergeStat(&plain),
        Shape::CommitFiles(&plain),
        Shape::CommitDiff(&plain, &ps[0]),
    ];
    let guards = [
        "-c",
        "diff.orderFile=/dev/null",
        "-c",
        "i18n.logOutputEncoding=UTF-8",
    ];
    for s in history {
        for c in build(s, TOP) {
            assert!(c.env().contains(&("GIT_NO_REPLACE_OBJECTS", "1")), "{s:?}");
            assert!(c.env().contains(&("GIT_GRAFT_FILE", "/dev/null")), "{s:?}");
            let after = &c.argv[1 + PREFIX.len()..];
            assert_eq!(&after[..guards.len()], guards, "{s:?}");
        }
    }
    for s in [
        Shape::Top,
        Shape::Head,
        Shape::Status,
        Shape::Counts(Base::Head),
        Shape::NewFileCounts(&refs),
        Shape::Diff(Base::Head, &ps[0]),
        Shape::NewFile(&ps[0]),
    ] {
        for c in build(s, TOP) {
            assert!(!c.env().contains(&("GIT_NO_REPLACE_OBJECTS", "1")), "{s:?}");
            assert_ne!(c.argv[1 + PREFIX.len()], "-c", "{s:?}");
        }
    }
}
