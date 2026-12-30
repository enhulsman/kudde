//! Where build.rs finds libghostty-vt for the `vt` feature: the
//! KUDDE_GHOSTTY_DIR override first, then this checkout's build/ghostty, then
//! (in a git worktree) the main checkout's, but only while both checkouts
//! build the same library. build.rs includes the same source file.

#[path = "../build_support/ghostty_dir.rs"]
mod ghostty_dir;

use std::fs;
use std::path::{Path, PathBuf};

use ghostty_dir::{Source, find};

const ABI: &str = "host";
const TARGET: &str = "x86_64-linux-gnu";
const SCRIPT: &str = "ghostty_hash=1111\n";

/// An empty scratch folder per test.
fn scratch(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("kgd-{}-{name}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    dir.canonicalize().unwrap()
}

/// A folder laid out like build/ghostty, with the library for ABI.
fn ghostty_tree(root: &Path) -> PathBuf {
    let dir = root.join(ABI);
    fs::create_dir_all(&dir).unwrap();
    fs::write(dir.join("libghostty-vt.a"), b"!<arch>\n").unwrap();
    root.to_path_buf()
}

fn write_script(checkout: &Path, text: &str) {
    fs::create_dir_all(checkout.join("scripts")).unwrap();
    fs::write(checkout.join("scripts/build-ghostty.sh"), text).unwrap();
}

/// A main checkout (a .git folder) with a linked worktree `wt`, laid out as
/// `git worktree add` does: the worktree's .git file points at
/// .git/worktrees/wt, whose commondir leads back to .git.
fn main_and_worktree(root: &Path, gitdir_line: impl Fn(&Path) -> String) -> (PathBuf, PathBuf) {
    let main = root.join("main");
    let wt = root.join("wt");
    let admin = main.join(".git/worktrees/wt");
    fs::create_dir_all(&admin).unwrap();
    fs::write(admin.join("commondir"), "../..\n").unwrap();
    fs::create_dir_all(&wt).unwrap();
    fs::write(wt.join(".git"), gitdir_line(&admin)).unwrap();
    write_script(&main, SCRIPT);
    write_script(&wt, SCRIPT);
    (main, wt)
}

fn absolute_gitdir(admin: &Path) -> String {
    format!("gitdir: {}\n", admin.display())
}

#[test]
fn the_override_is_called_kudde_ghostty_dir() {
    // Contributor docs and scripts name it; renaming it breaks their setups.
    assert_eq!(ghostty_dir::OVERRIDE, "KUDDE_GHOSTTY_DIR");
}

#[test]
fn the_override_wins_over_the_checkout() {
    let root = scratch("override");
    let over = ghostty_tree(&root.join("elsewhere"));
    let checkout = root.join("checkout");
    ghostty_tree(&checkout.join("build/ghostty"));

    let found = find(ABI, TARGET, Some(&over), &checkout).unwrap();
    assert_eq!(found.dir, over.join(ABI));
    assert_eq!(found.source, Source::Override);
}

#[test]
fn an_override_without_the_library_fails_instead_of_falling_back() {
    let root = scratch("override-missing");
    let over = root.join("empty");
    fs::create_dir_all(&over).unwrap();
    let checkout = root.join("checkout");
    ghostty_tree(&checkout.join("build/ghostty"));

    let err = find(ABI, TARGET, Some(&over), &checkout).unwrap_err();
    assert!(err.contains("KUDDE_GHOSTTY_DIR"), "{err}");
    assert!(
        err.contains(&over.join("host/libghostty-vt.a").display().to_string()),
        "{err}"
    );
    assert!(err.contains("laid out like build/ghostty"), "{err}");
}

#[test]
fn a_relative_override_is_refused() {
    let root = scratch("override-relative");
    let checkout = root.join("checkout");
    ghostty_tree(&checkout.join("build/ghostty"));

    let err = find(ABI, TARGET, Some(Path::new("build/ghostty")), &checkout).unwrap_err();
    assert!(err.contains("KUDDE_GHOSTTY_DIR"), "{err}");
    assert!(err.contains("absolute"), "{err}");
}

#[test]
fn the_checkouts_own_build_folder_comes_first() {
    let root = scratch("own");
    let checkout = root.join("checkout");
    fs::create_dir_all(checkout.join(".git")).unwrap();
    ghostty_tree(&checkout.join("build/ghostty"));

    let found = find(ABI, TARGET, None, &checkout).unwrap();
    assert_eq!(found.dir, checkout.join("build/ghostty").join(ABI));
    assert_eq!(found.source, Source::Checkout);
}

#[test]
fn a_worktree_uses_the_main_checkouts_library() {
    let root = scratch("worktree");
    let (main, wt) = main_and_worktree(&root, absolute_gitdir);
    ghostty_tree(&main.join("build/ghostty"));

    let found = find(ABI, TARGET, None, &wt).unwrap();
    assert_eq!(found.dir, main.join("build/ghostty").join(ABI));
    assert_eq!(found.source, Source::MainCheckout);
}

#[test]
fn a_relative_gitdir_line_is_resolved_from_the_worktree() {
    let root = scratch("worktree-relative");
    let (main, wt) = main_and_worktree(&root, |_| "gitdir: ../main/.git/worktrees/wt\n".into());
    ghostty_tree(&main.join("build/ghostty"));

    let found = find(ABI, TARGET, None, &wt).unwrap();
    assert_eq!(found.dir, main.join("build/ghostty").join(ABI));
    assert_eq!(found.source, Source::MainCheckout);
}

#[test]
fn a_worktree_with_its_own_build_folder_keeps_it() {
    let root = scratch("worktree-own");
    let (main, wt) = main_and_worktree(&root, absolute_gitdir);
    ghostty_tree(&main.join("build/ghostty"));
    ghostty_tree(&wt.join("build/ghostty"));

    let found = find(ABI, TARGET, None, &wt).unwrap();
    assert_eq!(found.dir, wt.join("build/ghostty").join(ABI));
    assert_eq!(found.source, Source::Checkout);
}

#[test]
fn a_worktree_that_changes_the_build_script_skips_the_main_checkout() {
    let root = scratch("worktree-drift");
    let (main, wt) = main_and_worktree(&root, absolute_gitdir);
    ghostty_tree(&main.join("build/ghostty"));
    write_script(&wt, "ghostty_hash=hash-b\n");

    let err = find(ABI, TARGET, None, &wt).unwrap_err();
    assert!(err.contains("scripts/build-ghostty.sh differs"), "{err}");
    assert!(err.contains("KUDDE_GHOSTTY_DIR"), "{err}");
}

#[test]
fn a_bare_common_repository_has_no_main_checkout() {
    let root = scratch("bare");
    let bare = root.join("repo.git");
    let admin = bare.join("worktrees/wt");
    fs::create_dir_all(&admin).unwrap();
    fs::write(admin.join("commondir"), "../..\n").unwrap();
    // A build/ghostty beside the bare repository is not a checkout's.
    ghostty_tree(&root.join("build/ghostty"));
    let wt = root.join("wt");
    fs::create_dir_all(&wt).unwrap();
    fs::write(wt.join(".git"), absolute_gitdir(&admin)).unwrap();
    write_script(&wt, SCRIPT);

    assert!(find(ABI, TARGET, None, &wt).is_err());
}

#[test]
fn nothing_found_names_the_script_and_the_override() {
    let root = scratch("nothing");
    let checkout = root.join("checkout");
    fs::create_dir_all(checkout.join(".git")).unwrap();

    let err = find(ABI, TARGET, None, &checkout).unwrap_err();
    let lib = checkout.join("build/ghostty/host/libghostty-vt.a");
    assert!(
        err.contains(&format!("{} is missing", lib.display())),
        "{err}"
    );
    assert!(
        err.contains("run scripts/build-ghostty.sh x86_64-linux-gnu"),
        "{err}"
    );
    assert!(err.contains("KUDDE_GHOSTTY_DIR"), "{err}");
}

#[test]
fn a_worktree_without_any_library_says_where_it_looked() {
    let root = scratch("worktree-nothing");
    let (main, wt) = main_and_worktree(&root, absolute_gitdir);

    let err = find(ABI, TARGET, None, &wt).unwrap_err();
    let main_lib = main.join("build/ghostty/host/libghostty-vt.a");
    assert!(err.contains(&main_lib.display().to_string()), "{err}");
    assert!(err.contains("KUDDE_GHOSTTY_DIR"), "{err}");
}
