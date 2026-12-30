// Links libghostty-vt statically when the `vt` feature is on. The library comes
// from scripts/build-ghostty.sh, one directory per target under build/ghostty/;
// build_support/ghostty_dir.rs says where else it may be found
// (KUDDE_GHOSTTY_DIR, or a git worktree's main checkout).
use std::env;
use std::path::PathBuf;

#[path = "build_support/ghostty_dir.rs"]
mod ghostty_dir;

use ghostty_dir::{OVERRIDE, Source};

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if env::var_os("CARGO_FEATURE_VT").is_none() {
        return;
    }
    println!("cargo:rerun-if-changed=build_support/ghostty_dir.rs");
    println!("cargo:rerun-if-env-changed={OVERRIDE}");
    let target = env::var("TARGET").expect("cargo sets TARGET");
    let (abi, script_target) = match target.as_str() {
        "aarch64-linux-android" => ("arm64-v8a", "aarch64-linux-android"),
        "x86_64-linux-android" => ("x86_64", "x86_64-linux-android"),
        "x86_64-unknown-linux-gnu" => ("host", "x86_64-linux-gnu"),
        other => panic!("the vt feature has no libghostty-vt build for {other}"),
    };
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("cargo sets it"));
    let checkout = manifest
        .join("../..")
        .canonicalize()
        .expect("the crate sits two folders below the checkout");
    let over = env::var_os(OVERRIDE)
        .filter(|v| !v.is_empty())
        .map(PathBuf::from);
    let found = ghostty_dir::find(abi, script_target, over.as_deref(), &checkout)
        .unwrap_or_else(|message| panic!("{message}"));
    if found.source == Source::MainCheckout {
        println!(
            "cargo:warning=libghostty-vt from the main checkout: {} ({OVERRIDE} or this \
             checkout's own build/ghostty takes precedence)",
            found.dir.display()
        );
        // A changed build script here may mean a different library: look again.
        println!(
            "cargo:rerun-if-changed={}",
            checkout.join("scripts/build-ghostty.sh").display()
        );
    }
    println!(
        "cargo:rerun-if-changed={}",
        found.dir.join("libghostty-vt.a").display()
    );
    println!("cargo:rustc-link-search=native={}", found.dir.display());
    println!("cargo:rustc-link-lib=static=ghostty-vt");
}
