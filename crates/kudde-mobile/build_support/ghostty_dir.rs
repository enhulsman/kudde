//! Finds the folder holding libghostty-vt for one ABI, for build.rs (and
//! tests/ghostty_dir.rs, which includes this file). Std only and no git
//! process: a worktree's main checkout is read from the `.git` file and the
//! `commondir` file that `git worktree add` writes.

use std::fs;
use std::path::{Path, PathBuf};

/// Names a folder laid out like build/ghostty (one folder per ABI) to use instead.
pub const OVERRIDE: &str = "KUDDE_GHOSTTY_DIR";
const LIB: &str = "libghostty-vt.a";
const SCRIPT: &str = "scripts/build-ghostty.sh";

#[derive(Debug, PartialEq, Eq)]
pub enum Source {
    /// The folder KUDDE_GHOSTTY_DIR names.
    Override,
    /// This checkout's build/ghostty.
    Checkout,
    /// The main checkout's build/ghostty, seen from a git worktree.
    MainCheckout,
}

#[derive(Debug)]
pub struct Found {
    /// The folder holding libghostty-vt.a.
    pub dir: PathBuf,
    pub source: Source,
}

/// The override when it is given (and then nothing else), else this checkout's
/// build/ghostty, else, from a git worktree, the main checkout's, as long as
/// both checkouts have the same scripts/build-ghostty.sh (so the same library).
pub fn find(
    abi: &str,
    script_target: &str,
    override_dir: Option<&Path>,
    checkout: &Path,
) -> Result<Found, String> {
    if let Some(over) = override_dir {
        if !over.is_absolute() {
            return Err(format!(
                "{OVERRIDE} must be an absolute path, not {}",
                over.display()
            ));
        }
        let dir = over.join(abi);
        if dir.join(LIB).is_file() {
            return Ok(Found {
                dir,
                source: Source::Override,
            });
        }
        return Err(format!(
            "{OVERRIDE} is set, but {} is missing: point it at a folder laid out like \
             build/ghostty (one folder per ABI), or unset it and run {SCRIPT} {script_target}",
            dir.join(LIB).display()
        ));
    }

    let own = checkout.join("build/ghostty").join(abi);
    if own.join(LIB).is_file() {
        return Ok(Found {
            dir: own,
            source: Source::Checkout,
        });
    }
    let mut message = format!(
        "{} is missing: run {SCRIPT} {script_target}, or set {OVERRIDE} to the absolute path \
         of a folder laid out like build/ghostty (one folder per ABI)",
        own.join(LIB).display()
    );
    if let Some(main) = main_checkout(checkout) {
        let dir = main.join("build/ghostty").join(abi);
        if !dir.join(LIB).is_file() {
            message += &format!(
                "; the main checkout's {} is missing too",
                dir.join(LIB).display()
            );
        } else if !same_contents(&checkout.join(SCRIPT), &main.join(SCRIPT)) {
            message += &format!(
                "; the main checkout has {}, but {SCRIPT} differs between the two \
                 checkouts, so it may be a different libghostty-vt",
                dir.join(LIB).display()
            );
        } else {
            return Ok(Found {
                dir,
                source: Source::MainCheckout,
            });
        }
    }
    Err(message)
}

/// The main checkout when `checkout` is a linked git worktree: its `.git` file
/// says `gitdir: <main>/.git/worktrees/<name>`, whose `commondir` leads back to
/// `<main>/.git`. None for a main checkout (`.git` is a folder), a submodule
/// (no commondir) or a bare repository (the common dir is not called `.git`).
fn main_checkout(checkout: &Path) -> Option<PathBuf> {
    let text = fs::read_to_string(checkout.join(".git")).ok()?;
    let gitdir = checkout.join(text.lines().next()?.strip_prefix("gitdir:")?.trim());
    let common = fs::read_to_string(gitdir.join("commondir")).ok()?;
    let common = gitdir.join(common.trim()).canonicalize().ok()?;
    if common.file_name()? != ".git" {
        return None;
    }
    let main = common.parent()?.to_path_buf();
    (main != checkout.canonicalize().ok()?).then_some(main)
}

fn same_contents(a: &Path, b: &Path) -> bool {
    matches!((fs::read(a), fs::read(b)), (Ok(a), Ok(b)) if a == b)
}
