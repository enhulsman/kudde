//! The ranged fetch script (sent-files design 3), run over temp files with
//! the local `sh`: a line with the size and the file's version, then bytes
//! `[offset, offset+len)`, then the version again after the read.

use kudde_chat::sent::{self, Reply};
use std::path::PathBuf;
use std::process::Command;

fn dir(name: &str) -> PathBuf {
    let d = std::env::temp_dir().join(format!("kudde-sent-fetch-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&d);
    std::fs::create_dir_all(&d).unwrap();
    d
}

fn run(path: &std::path::Path, off: u64, len: u64, want: Option<u64>) -> Vec<u8> {
    let argv = sent::range_argv(path.to_str().unwrap(), off, len, want);
    assert_eq!(argv[0], "sh");
    assert_eq!(argv[2], sent::RANGE_SCRIPT);
    let out = Command::new(&argv[0]).args(&argv[1..]).output().unwrap();
    assert!(
        out.status.success(),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
    out.stdout
}

fn reply(out: &[u8]) -> Reply {
    sent::range_reply(out).expect("a reply")
}

/// The size and bytes of a [`Reply::Size`], its version checked present.
fn sized(r: Reply) -> (u64, Vec<u8>) {
    let Reply::Size {
        size,
        version,
        bytes,
    } = r
    else {
        panic!("{r:?}");
    };
    assert!(!version.is_empty());
    (size, bytes)
}

#[test]
fn the_size_comes_first_then_the_first_piece() {
    let d = dir("first");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    let out = run(&f, 0, 4, Some(10));
    assert!(out.starts_with(b"10 "), "{}", String::from_utf8_lossy(&out));
    assert_eq!(sized(reply(&out)), (10, b"0123".to_vec()));
}

#[test]
fn pieces_follow_in_order_and_the_last_is_short() {
    let d = dir("pieces");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    assert_eq!(
        sized(reply(&run(&f, 4, 4, Some(10)))),
        (10, b"4567".to_vec())
    );
    assert_eq!(sized(reply(&run(&f, 8, 4, Some(10)))), (10, b"89".to_vec()));
}

#[test]
fn bytes_are_kept_as_they_are() {
    let d = dir("binary");
    let f = d.join("shot.png");
    let data: Vec<u8> = (0..=255u8).cycle().take(1000).collect();
    std::fs::write(&f, &data).unwrap();
    let mut got = Vec::new();
    let mut off = 0;
    while off < 1000 {
        let (size, bytes) = sized(reply(&run(&f, off, 300, None)));
        assert_eq!(size, 1000);
        off += bytes.len() as u64;
        got.extend(bytes);
    }
    assert_eq!(got, data);
}

#[test]
fn a_size_other_than_the_logged_one_sends_no_bytes() {
    let d = dir("changed");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    let out = run(&f, 0, 4, Some(11));
    assert_eq!(
        out.iter().filter(|&&b| b == b'\n').count(),
        1,
        "the size line alone"
    );
    assert_eq!(sized(reply(&out)), (10, vec![]));
}

#[test]
fn a_missing_file_says_so() {
    let d = dir("missing");
    let out = run(&d.join("gone.mp4"), 0, 4, Some(10));
    assert_eq!(out, b"missing\n");
    assert_eq!(reply(&out), Reply::Missing);
}

#[test]
fn a_directory_or_unreadable_path_is_a_failure_not_missing() {
    let d = dir("notfile");
    let argv = sent::range_argv(d.to_str().unwrap(), 0, 4, None);
    let out = Command::new(&argv[0]).args(&argv[1..]).output().unwrap();
    assert!(!out.status.success());
}

#[test]
fn a_file_over_30_mib_sends_no_bytes() {
    let d = dir("large");
    let f = d.join("huge.mp4");
    let file = std::fs::File::create(&f).unwrap();
    file.set_len(sent::MAX + 1).unwrap();
    for want in [Some(sent::MAX + 1), None] {
        let out = run(&f, 0, 4, want);
        assert!(out.starts_with(format!("{} ", sent::MAX + 1).as_bytes()));
        assert_eq!(
            out.iter().filter(|&&b| b == b'\n').count(),
            1,
            "the size line alone"
        );
        assert_eq!(sized(reply(&out)), (sent::MAX + 1, vec![]));
    }
}

#[test]
fn an_empty_file_is_its_size_line() {
    let d = dir("empty");
    let f = d.join("empty.md");
    std::fs::write(&f, b"").unwrap();
    assert_eq!(sized(reply(&run(&f, 0, 4, Some(0)))), (0, vec![]));
}

#[test]
fn a_reply_that_is_not_one_is_none() {
    assert_eq!(sent::range_reply(b""), None);
    assert_eq!(sent::range_reply(b"ten\nabc"), None);
    assert_eq!(sent::range_reply(b"10"), None);
    // A size without the file's version binds no piece to the others.
    assert_eq!(sent::range_reply(b"10\n"), None);
    // Bytes without the version after them: cut short.
    assert_eq!(sent::range_reply(b"10 1:2 a b\nabc"), None);
}

#[test]
fn limits_are_claude_codes_and_fit_one_exec() {
    assert_eq!(sent::MAX, 30 * 1024 * 1024);
    assert_eq!(sent::PIECE, 7_000_000);
    const { assert!(sent::PIECE + 64 < kudde_chat::image::FILE_MAX) };
}

// ---- Fix round 245: one version per fetch, no link followed.

#[test]
fn the_version_is_the_same_until_the_file_is_replaced() {
    let d = dir("version");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    let version = |r: Reply| match r {
        Reply::Size { version, .. } => version,
        other => panic!("{other:?}"),
    };
    let a = version(reply(&run(&f, 0, 4, Some(10))));
    assert_eq!(a, version(reply(&run(&f, 4, 4, Some(10)))));
    // The same size, other bytes, a new file at the path.
    let next = d.join("next.mp4");
    std::fs::write(&next, b"abcdefghij").unwrap();
    std::fs::rename(&next, &f).unwrap();
    let b = version(reply(&run(&f, 4, 4, Some(10))));
    assert_ne!(a, b);
    // Rewritten in place, the same size.
    std::thread::sleep(std::time::Duration::from_millis(50));
    std::fs::write(&f, b"ABCDEFGHIJ").unwrap();
    assert_ne!(b, version(reply(&run(&f, 4, 4, Some(10)))));
}

#[test]
fn a_file_that_changed_while_read_is_moved() {
    // The version line before the bytes and the one after them differ.
    assert_eq!(
        sent::range_reply(b"4 1:2 a b\n0123\n4 1:2 a c\n"),
        Some(Reply::Moved)
    );
    assert_eq!(
        sent::range_reply(b"4 1:2 a b\n01\n3\n4 1:2 a b\n"),
        Some(Reply::Size {
            size: 4,
            version: "1:2 a b".into(),
            bytes: b"01\n3".to_vec()
        })
    );
}

#[test]
fn a_link_is_not_followed() {
    let d = dir("link");
    let target = d.join("clip.mp4");
    std::fs::write(&target, b"0123456789").unwrap();
    let link = d.join("sent.mp4");
    std::os::unix::fs::symlink(&target, &link).unwrap();
    assert_eq!(reply(&run(&link, 0, 4, Some(10))), Reply::Link);
}

#[test]
fn a_file_named_like_an_option_or_stdin_is_read_as_a_file() {
    let d = dir("dash");
    std::fs::write(d.join("-"), b"0123").unwrap();
    std::fs::write(d.join("-n"), b"4567").unwrap();
    for (name, data) in [("-", b"0123"), ("-n", b"4567")] {
        let argv = sent::range_argv(name, 0, 4, Some(4));
        let out = Command::new(&argv[0])
            .args(&argv[1..])
            .current_dir(&d)
            .output()
            .unwrap();
        assert!(out.status.success(), "{name}");
        assert_eq!(sized(reply(&out.stdout)), (4, data.to_vec()), "{name}");
    }
}
