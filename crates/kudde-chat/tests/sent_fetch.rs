//! The ranged fetch script (sent-files design 3), run over temp files with
//! the local `sh`: a size line, then bytes `[offset, offset+len)`.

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

#[test]
fn the_size_comes_first_then_the_first_piece() {
    let d = dir("first");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    let out = run(&f, 0, 4, Some(10));
    assert_eq!(out, b"10\n0123");
    assert_eq!(
        reply(&out),
        Reply::Size {
            size: 10,
            bytes: b"0123".to_vec()
        }
    );
}

#[test]
fn pieces_follow_in_order_and_the_last_is_short() {
    let d = dir("pieces");
    let f = d.join("clip.mp4");
    std::fs::write(&f, b"0123456789").unwrap();
    assert_eq!(run(&f, 4, 4, Some(10)), b"10\n4567");
    assert_eq!(run(&f, 8, 4, Some(10)), b"10\n89");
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
        let Reply::Size { size, bytes } = reply(&run(&f, off, 300, None)) else {
            panic!("missing");
        };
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
    assert_eq!(run(&f, 0, 4, Some(11)), b"10\n");
    assert_eq!(
        reply(b"10\n"),
        Reply::Size {
            size: 10,
            bytes: vec![]
        }
    );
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
    let out = run(&f, 0, 4, Some(sent::MAX + 1));
    assert_eq!(out, format!("{}\n", sent::MAX + 1).as_bytes());
    let out = run(&f, 0, 4, None);
    assert_eq!(out, format!("{}\n", sent::MAX + 1).as_bytes());
}

#[test]
fn an_empty_file_is_its_size_line() {
    let d = dir("empty");
    let f = d.join("empty.md");
    std::fs::write(&f, b"").unwrap();
    assert_eq!(
        reply(&run(&f, 0, 4, Some(0))),
        Reply::Size {
            size: 0,
            bytes: vec![]
        }
    );
}

#[test]
fn a_reply_that_is_not_one_is_none() {
    assert_eq!(sent::range_reply(b""), None);
    assert_eq!(sent::range_reply(b"ten\nabc"), None);
    assert_eq!(sent::range_reply(b"10"), None);
}

#[test]
fn limits_are_claude_codes_and_fit_one_exec() {
    assert_eq!(sent::MAX, 30 * 1024 * 1024);
    assert_eq!(sent::PIECE, 7_000_000);
    const { assert!(sent::PIECE + 64 < kudde_chat::image::FILE_MAX) };
}
