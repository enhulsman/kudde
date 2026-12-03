//! Files the agent sent (sent-files): their bridge record, and the fetch
//! that brings one from the machine into the app's cache in pieces
//! ([`kudde_chat::sent::RANGE_SCRIPT`] over `machine.exec`, design 3). The
//! cache folder is the app's (`<cache dir>/sent-files`, passed by the app);
//! a file in it is keyed by session and Claude Code's file id, else by path
//! (design 2), and is written under a temporary name, renamed into place
//! only when complete.

use kudde_chat::sent::{self, Kind, Reply, SentFile};
use std::future::Future;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

/// One file of a sent-files row (`ChatRow.files`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ChatSentFile {
    /// Where it was on the machine when sent.
    pub path: String,
    /// The path's last part: the row's text and the save dialog's name.
    pub name: String,
    /// The size Claude Code logged; none for an older log without a list.
    pub size: Option<u64>,
    /// As logged, else from the extension; none when unknown (the app falls
    /// back to `application/octet-stream`).
    pub media_type: Option<String>,
    /// What a tap opens (design 7): "image", "video", "markdown" or "other".
    pub kind: String,
    /// False: Claude Code did not deliver it; "Not delivered", no fetch, no Save.
    pub delivered: bool,
    pub file_id: Option<String>,
    /// Where it is kept in the cache folder, relative to it.
    pub cache_key: String,
}

/// What [`super::chat::Chat::sent_file`] got.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ChatFileFetch {
    /// The whole file, in the cache at this path.
    Ready { path: String },
    /// Claude Code did not deliver it: nothing fetched.
    NotDelivered,
    /// Gone from the machine and not in the cache: "No longer on the machine".
    Gone,
    /// Its size is not the logged one (or it changed during the fetch):
    /// "Changed since it was sent"; nothing kept.
    Changed,
    /// Over 30 MiB: not fetched.
    TooLarge,
    /// The progress listener stopped it; the partial file is discarded.
    Stopped,
    /// No connection, or a read that failed or was cut: may be tried again.
    Failed,
}

/// Told of each piece of a fetch, on the fetching thread. Implemented in
/// Kotlin.
#[uniffi::export(foreign)]
pub trait SentFileProgress: Send + Sync {
    /// `done` of `total` bytes are in the cache; false stops the fetch.
    fn on_piece(&self, done: u64, total: u64) -> bool;
}

/// The bridge record of the `n`th file of the row keyed `row`. A file
/// without Claude Code's id is cached by its path and its place (row and
/// position), so a path sent again later is another file (two sends of one
/// path never share a cached copy, a thumbnail or a Save).
pub(crate) fn chat_sent_file(f: &SentFile, session: &str, row: &str, n: usize) -> ChatSentFile {
    ChatSentFile {
        path: f.path.clone(),
        name: f.name.clone(),
        size: f.size,
        media_type: f.media_type.clone(),
        kind: match f.kind() {
            Kind::Image => "image",
            Kind::Video => "video",
            Kind::Markdown => "markdown",
            Kind::Other => "other",
        }
        .into(),
        delivered: f.delivered,
        file_id: f.file_id.clone(),
        cache_key: cache_key(
            session,
            f.file_id.as_deref(),
            &format!("{row}#{n}:{}", f.path),
        ),
    }
}

/// `<session>/<file id>`, or `<session>/p-<hash of the place>` without an
/// id; a part that is not a plain name (ids are UUIDs) is hashed too, so a
/// key never leads out of the cache folder.
pub(crate) fn cache_key(session: &str, file_id: Option<&str>, path: &str) -> String {
    let part = |s: &str, prefix: &str| {
        let plain = !s.is_empty()
            && s != "."
            && s != ".."
            && s.len() <= 100
            && s.bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_' || b == b'.');
        if plain {
            s.to_owned()
        } else {
            format!("{prefix}{:016x}", fnv(s))
        }
    };
    let file = match file_id {
        Some(id) => part(id, "i-"),
        None => format!("p-{:016x}", fnv(path)),
    };
    format!("{}/{file}", part(session, "s-"))
}

/// FNV-1a: stable across builds, so a cached file is found after an update.
fn fnv(s: &str) -> u64 {
    s.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    })
}

/// The cached file's path: the file's own name, so another app sees its
/// extension; a name that is not one becomes `file`.
pub(crate) fn cache_path(dir: &Path, key: &str, name: &str) -> PathBuf {
    let plain = !name.is_empty()
        && name != "."
        && name != ".."
        && !name.contains(['/', '\0'])
        && name.len() <= 200;
    dir.join(key).join(if plain { name } else { "file" })
}

static PART: AtomicU64 = AtomicU64::new(0);

/// Brings `f` into the cache under `dir`, `piece` bytes per `exec` run
/// ([`sent::PIECE`] in the app). `exec` runs an argv on the machine and
/// gives its stdout, or `Err` for a failed, cut or timed-out run. A cached
/// copy is used without a fetch.
pub(crate) async fn fetch<E, Fut>(
    dir: &Path,
    f: &ChatSentFile,
    piece: u64,
    mut exec: E,
    progress: Option<&dyn SentFileProgress>,
) -> ChatFileFetch
where
    E: FnMut(Vec<String>) -> Fut,
    Fut: Future<Output = Result<Vec<u8>, ()>>,
{
    if !f.delivered {
        return ChatFileFetch::NotDelivered;
    }
    let done = cache_path(dir, &f.cache_key, &f.name);
    // The row's own earlier fetch: at the logged size, or within the limit
    // when the log has none (its key is the row's, see `chat_sent_file`).
    if let Ok(m) = std::fs::metadata(&done)
        && m.is_file()
        && m.len() <= sent::MAX
        && f.size.is_none_or(|s| s == m.len())
    {
        return ready(&done);
    }
    if f.size.is_some_and(|s| s > sent::MAX) {
        return ChatFileFetch::TooLarge;
    }
    let Some(folder) = done.parent() else {
        return ChatFileFetch::Failed;
    };
    if std::fs::create_dir_all(folder).is_err() {
        return ChatFileFetch::Failed;
    }
    let part = folder.join(format!(
        ".{}.{}-{}.part",
        done.file_name().and_then(|n| n.to_str()).unwrap_or("file"),
        std::process::id(),
        PART.fetch_add(1, Ordering::Relaxed)
    ));
    let got = pieces(&part, f, piece, &mut exec, progress).await;
    if !matches!(got, ChatFileFetch::Ready { .. }) {
        let _ = std::fs::remove_file(&part);
        return got;
    }
    if std::fs::rename(&part, &done).is_err() {
        let _ = std::fs::remove_file(&part);
        return ChatFileFetch::Failed;
    }
    ready(&done)
}

fn ready(p: &Path) -> ChatFileFetch {
    ChatFileFetch::Ready {
        path: p.to_string_lossy().into_owned(),
    }
}

/// The pieces written to `part`; `Ready` with an empty path when all are in.
async fn pieces<E, Fut>(
    part: &Path,
    f: &ChatSentFile,
    piece: u64,
    exec: &mut E,
    progress: Option<&dyn SentFileProgress>,
) -> ChatFileFetch
where
    E: FnMut(Vec<String>) -> Fut,
    Fut: Future<Output = Result<Vec<u8>, ()>>,
{
    use std::io::Write;
    let Ok(mut out) = std::fs::File::create(part) else {
        return ChatFileFetch::Failed;
    };
    let mut want = f.size;
    // Every piece is read from one version of the file (design, Build notes).
    let mut first: Option<String> = None;
    let mut off = 0u64;
    loop {
        let Ok(reply) = exec(sent::range_argv(&f.path, off, piece, want)).await else {
            return ChatFileFetch::Failed;
        };
        let (size, version, bytes) = match sent::range_reply(&reply) {
            Some(Reply::Missing) if off == 0 => return ChatFileFetch::Gone,
            // Deleted between pieces: what was sent is not the whole file.
            Some(Reply::Missing) => return ChatFileFetch::Changed,
            // A link is never followed: what it points at now is not known
            // to be what was sent. Moved: written to while read.
            Some(Reply::Link | Reply::Moved) => return ChatFileFetch::Changed,
            Some(Reply::Size {
                size,
                version,
                bytes,
            }) => (size, version, bytes),
            None => return ChatFileFetch::Failed,
        };
        // A size other than the logged or the first piece's: changed, also
        // when the new one is over the limit.
        if want.is_some_and(|w| w != size) {
            return ChatFileFetch::Changed;
        }
        if size > sent::MAX {
            return ChatFileFetch::TooLarge;
        }
        match &first {
            Some(v) if *v != version => return ChatFileFetch::Changed,
            Some(_) => {}
            None => first = Some(version),
        }
        want = Some(size);
        // Fewer bytes than the size promised: the file shrank while read.
        if bytes.len() as u64 != piece.min(size - off.min(size)) {
            return ChatFileFetch::Changed;
        }
        if out.write_all(&bytes).is_err() {
            return ChatFileFetch::Failed;
        }
        off += bytes.len() as u64;
        if progress.is_some_and(|p| !p.on_piece(off, size)) {
            return ChatFileFetch::Stopped;
        }
        if off >= size {
            break;
        }
    }
    if out.sync_all().is_err() {
        return ChatFileFetch::Failed;
    }
    ChatFileFetch::Ready {
        path: String::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::{Path, PathBuf};
    use std::sync::Mutex;

    fn dir(name: &str) -> PathBuf {
        let d = std::env::current_dir()
            .unwrap()
            .join(format!("../../target/mobile-sent-files-test/{name}"));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    fn file(path: &Path, size: Option<u64>, id: Option<&str>) -> ChatSentFile {
        let p = path.to_str().unwrap();
        ChatSentFile {
            path: p.into(),
            name: path.file_name().unwrap().to_str().unwrap().into(),
            size,
            media_type: Some("video/mp4".into()),
            kind: "video".into(),
            delivered: true,
            file_id: id.map(str::to_owned),
            cache_key: cache_key("session-a", id, p),
        }
    }

    /// Runs each argv with the local `sh`, as `machine.exec` would on the
    /// desk, recording the offsets asked for.
    fn local(
        asked: &Mutex<Vec<u64>>,
    ) -> impl FnMut(Vec<String>) -> std::future::Ready<Result<Vec<u8>, ()>> + '_ {
        move |argv: Vec<String>| {
            assert_eq!(argv[2], kudde_chat::sent::RANGE_SCRIPT);
            asked.lock().unwrap().push(argv[5].parse().unwrap());
            let out = std::process::Command::new(&argv[0])
                .args(&argv[1..])
                .output()
                .unwrap();
            std::future::ready(if out.status.success() {
                Ok(out.stdout)
            } else {
                Err(())
            })
        }
    }

    fn never(_: Vec<String>) -> std::future::Ready<Result<Vec<u8>, ()>> {
        panic!("no fetch expected")
    }

    fn block<F: std::future::Future>(f: F) -> F::Output {
        tokio::runtime::Builder::new_current_thread()
            .build()
            .unwrap()
            .block_on(f)
    }

    /// No file but the finished one in the cache: partial pieces are gone.
    fn cache_files(cache: &Path) -> Vec<String> {
        fn walk(d: &Path, out: &mut Vec<String>) {
            for e in std::fs::read_dir(d).into_iter().flatten().flatten() {
                if e.file_type().unwrap().is_dir() {
                    walk(&e.path(), out);
                } else {
                    out.push(e.file_name().to_str().unwrap().into());
                }
            }
        }
        let mut out = Vec::new();
        walk(cache, &mut out);
        out.sort();
        out
    }

    struct Seen(Mutex<Vec<(u64, u64)>>, Option<usize>);
    impl SentFileProgress for Seen {
        fn on_piece(&self, done: u64, total: u64) -> bool {
            let mut s = self.0.lock().unwrap();
            s.push((done, total));
            self.1.is_none_or(|stop| s.len() < stop)
        }
    }

    #[test]
    fn a_file_is_keyed_by_session_and_id_else_by_path() {
        assert_eq!(
            cache_key(
                "session-a",
                Some("6f1c2a40-0000-4000-8000-000000000001"),
                "/tmp/a.png"
            ),
            "session-a/6f1c2a40-0000-4000-8000-000000000001"
        );
        let by_path = cache_key("session-a", None, "/tmp/a.png");
        assert!(by_path.starts_with("session-a/p-"), "{by_path}");
        assert_eq!(by_path, cache_key("session-a", None, "/tmp/a.png"));
        assert_ne!(by_path, cache_key("session-a", None, "/tmp/b.png"));
        assert_ne!(by_path, cache_key("session-b", None, "/tmp/a.png"));
        // Never a way out of the cache folder.
        for (s, id) in [("..", Some("x")), ("s", Some("../../etc")), ("a/b", None)] {
            let k = cache_key(s, id, "/tmp/a.png");
            assert_eq!(k.matches('/').count(), 1, "{k}");
            assert!(
                k.split('/').all(|p| !p.is_empty() && p != "." && p != ".."),
                "{k}"
            );
        }
    }

    #[test]
    fn a_cached_name_stays_inside_its_folder() {
        let root = Path::new("/cache/sent-files");
        assert_eq!(
            cache_path(root, "s/u", "clip.mp4"),
            root.join("s/u/clip.mp4")
        );
        for bad in ["..", ".", "", "a\0b"] {
            let p = cache_path(root, "s/u", bad);
            assert_eq!(p.parent().unwrap(), root.join("s/u"), "{bad:?}");
            assert_ne!(p.file_name().unwrap(), "..");
        }
    }

    #[test]
    fn pieces_are_assembled_in_order_and_renamed_into_place_when_complete() {
        let d = dir("assemble");
        let src = d.join("clip.mp4");
        let data: Vec<u8> = (0..=255u8).cycle().take(10).collect();
        std::fs::write(&src, &data).unwrap();
        let cache = d.join("cache");
        let f = file(&src, Some(10), Some("u-1"));
        let done = cache_path(&cache, &f.cache_key, &f.name);
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let got = block(fetch(
            &cache,
            &f,
            4,
            |argv| {
                assert!(!done.exists(), "renamed only when complete");
                run(argv)
            },
            None,
        ));
        assert_eq!(
            got,
            ChatFileFetch::Ready {
                path: done.to_str().unwrap().into()
            }
        );
        assert_eq!(std::fs::read(&done).unwrap(), data);
        assert_eq!(*asked.lock().unwrap(), [0, 4, 8]);
        assert_eq!(cache_files(&cache), ["clip.mp4"]);
    }

    #[test]
    fn progress_is_told_each_piece_and_can_stop_the_fetch() {
        let d = dir("progress");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let f = file(&src, Some(10), Some("u-1"));
        let asked = Mutex::new(Vec::new());
        let seen = Seen(Mutex::new(Vec::new()), None);
        block(fetch(&cache, &f, 4, local(&asked), Some(&seen)));
        assert_eq!(*seen.0.lock().unwrap(), [(4, 10), (8, 10), (10, 10)]);

        let cache = d.join("cache-stopped");
        let stop = Seen(Mutex::new(Vec::new()), Some(1));
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(&cache, &f, 4, local(&asked), Some(&stop)));
        assert_eq!(got, ChatFileFetch::Stopped);
        assert_eq!(*asked.lock().unwrap(), [0]);
        assert!(
            cache_files(&cache).is_empty(),
            "the partial file is discarded"
        );
    }

    #[test]
    fn a_cached_copy_is_used_without_a_fetch() {
        let d = dir("cached");
        let cache = d.join("cache");
        // Gone from the machine since: the copy still opens.
        let f = file(&d.join("clip.mp4"), Some(3), Some("u-1"));
        let done = cache_path(&cache, &f.cache_key, &f.name);
        std::fs::create_dir_all(done.parent().unwrap()).unwrap();
        std::fs::write(&done, b"abc").unwrap();
        assert_eq!(
            block(fetch(&cache, &f, 4, never, None)),
            ChatFileFetch::Ready {
                path: done.to_str().unwrap().into()
            }
        );
    }

    #[test]
    fn a_size_other_than_the_logged_one_is_changed_and_fetches_nothing() {
        let d = dir("changed");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(
            &cache,
            &file(&src, Some(11), Some("u-1")),
            4,
            local(&asked),
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert_eq!(*asked.lock().unwrap(), [0]);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_rewritten_during_the_fetch_is_changed_and_nothing_is_kept() {
        let d = dir("rewritten");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let s2 = src.clone();
        let got = block(fetch(
            &cache,
            &file(&src, None, None),
            4,
            move |argv| {
                let out = run(argv);
                std::fs::write(&s2, b"0123456789AB").unwrap();
                out
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_gone_from_the_machine_is_gone() {
        let d = dir("gone");
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(
            &cache,
            &file(&d.join("clip.mp4"), Some(10), None),
            4,
            local(&asked),
            None,
        ));
        assert_eq!(got, ChatFileFetch::Gone);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_over_30_mib_is_refused() {
        let d = dir("large");
        let src = d.join("huge.mp4");
        std::fs::File::create(&src)
            .unwrap()
            .set_len(kudde_chat::sent::MAX + 1)
            .unwrap();
        let cache = d.join("cache");
        // Logged over the limit: not even asked.
        let got = block(fetch(
            &cache,
            &file(&src, Some(kudde_chat::sent::MAX + 1), None),
            4,
            never,
            None,
        ));
        assert_eq!(got, ChatFileFetch::TooLarge);
        // No logged size: the machine's size refuses it.
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(
            &cache,
            &file(&src, None, None),
            4,
            local(&asked),
            None,
        ));
        assert_eq!(got, ChatFileFetch::TooLarge);
        assert_eq!(*asked.lock().unwrap(), [0]);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_not_delivered_is_never_fetched() {
        let d = dir("refused");
        let mut f = file(&d.join("site.zip"), Some(58_000_000), None);
        f.delivered = false;
        assert_eq!(
            block(fetch(&d.join("cache"), &f, 4, never, None)),
            ChatFileFetch::NotDelivered
        );
    }

    #[test]
    fn a_failed_piece_fails_and_leaves_no_partial_file() {
        let d = dir("failed");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let mut n = 0;
        let got = block(fetch(
            &cache,
            &file(&src, Some(10), Some("u-1")),
            4,
            move |argv| {
                n += 1;
                if n == 2 {
                    std::future::ready(Err(()))
                } else {
                    run(argv)
                }
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Failed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_without_a_logged_size_is_fetched_at_its_size_now() {
        let d = dir("unsized");
        let src = d.join("notes.md");
        std::fs::write(&src, b"# Notes\n\nText.\n").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let f = file(&src, None, None);
        let got = block(fetch(&cache, &f, 4, local(&asked), None));
        let done = cache_path(&cache, &f.cache_key, &f.name);
        assert_eq!(
            got,
            ChatFileFetch::Ready {
                path: done.to_str().unwrap().into()
            }
        );
        assert_eq!(std::fs::read(&done).unwrap(), b"# Notes\n\nText.\n");
    }

    #[test]
    fn an_empty_file_is_fetched_as_empty() {
        let d = dir("empty");
        let src = d.join("empty.md");
        std::fs::write(&src, b"").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let f = file(&src, Some(0), None);
        assert!(matches!(
            block(fetch(&cache, &f, 4, local(&asked), None)),
            ChatFileFetch::Ready { .. }
        ));
        assert_eq!(*asked.lock().unwrap(), [0]);
    }

    // ---- Fix round 245.

    /// Replaces the file at `path` with `data` under a new inode, as an
    /// editor or a tool's atomic write does.
    fn replace(path: &Path, data: &[u8]) {
        let next = path.with_extension("next");
        std::fs::write(&next, data).unwrap();
        std::fs::rename(&next, path).unwrap();
    }

    #[test]
    fn an_equal_size_replacement_between_pieces_is_changed() {
        let d = dir("equal-replace");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let s2 = src.clone();
        let mut n = 0;
        let got = block(fetch(
            &cache,
            &file(&src, Some(10), Some("u-1")),
            4,
            move |argv| {
                let out = run(argv);
                n += 1;
                if n == 1 {
                    replace(&s2, b"abcdefghij");
                }
                out
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn an_equal_size_rewrite_in_place_between_pieces_is_changed() {
        let d = dir("equal-rewrite");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let s2 = src.clone();
        let mut n = 0;
        let got = block(fetch(
            &cache,
            &file(&src, Some(10), Some("u-1")),
            4,
            move |argv| {
                let out = run(argv);
                n += 1;
                if n == 2 {
                    // Past the file system's clock tick, then the same length.
                    std::thread::sleep(std::time::Duration::from_millis(50));
                    std::fs::write(&s2, b"abcdefghij").unwrap();
                }
                out
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_file_changed_during_the_read_of_a_piece_is_changed() {
        let d = dir("moved");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let mut n = 0;
        let got = block(fetch(
            &cache,
            &file(&src, Some(10), Some("u-1")),
            4,
            move |_argv: Vec<String>| {
                n += 1;
                // The version before the bytes is not the one after them.
                std::future::ready(Ok(if n == 1 {
                    b"10 1:2 a b\n0123\n10 1:2 a c\n".to_vec()
                } else {
                    b"10 1:2 a c\n4567\n10 1:2 a c\n".to_vec()
                }))
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn a_link_at_the_path_is_changed_and_not_followed() {
        let d = dir("link");
        let target = d.join("other.mp4");
        std::fs::write(&target, b"0123456789").unwrap();
        let src = d.join("clip.mp4");
        std::os::unix::fs::symlink(&target, &src).unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(
            &cache,
            &file(&src, Some(10), Some("u-1")),
            4,
            local(&asked),
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn an_unsized_cached_copy_over_the_limit_is_not_used() {
        let d = dir("cached-large");
        let src = d.join("notes.md");
        std::fs::write(&src, b"# Notes\n").unwrap();
        let cache = d.join("cache");
        let f = file(&src, None, None);
        let done = cache_path(&cache, &f.cache_key, &f.name);
        std::fs::create_dir_all(done.parent().unwrap()).unwrap();
        std::fs::File::create(&done)
            .unwrap()
            .set_len(kudde_chat::sent::MAX + 1)
            .unwrap();
        let asked = Mutex::new(Vec::new());
        let got = block(fetch(&cache, &f, 4, local(&asked), None));
        assert_eq!(
            got,
            ChatFileFetch::Ready {
                path: done.to_str().unwrap().into()
            }
        );
        assert_eq!(std::fs::read(&done).unwrap(), b"# Notes\n");
    }

    #[test]
    fn a_cached_copy_of_another_size_than_the_logged_one_is_not_used() {
        let d = dir("cached-other");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let f = file(&src, Some(10), Some("u-1"));
        let done = cache_path(&cache, &f.cache_key, &f.name);
        std::fs::create_dir_all(done.parent().unwrap()).unwrap();
        std::fs::write(&done, b"abc").unwrap();
        let asked = Mutex::new(Vec::new());
        block(fetch(&cache, &f, 4, local(&asked), None));
        assert_eq!(std::fs::read(&done).unwrap(), b"0123456789");
    }

    #[test]
    fn an_unsized_file_growing_past_the_limit_mid_fetch_is_changed() {
        let d = dir("grows");
        let src = d.join("clip.mp4");
        std::fs::write(&src, b"0123456789").unwrap();
        let cache = d.join("cache");
        let asked = Mutex::new(Vec::new());
        let mut run = local(&asked);
        let s2 = src.clone();
        let got = block(fetch(
            &cache,
            &file(&src, None, None),
            4,
            move |argv| {
                let out = run(argv);
                std::fs::OpenOptions::new()
                    .write(true)
                    .open(&s2)
                    .unwrap()
                    .set_len(kudde_chat::sent::MAX + 1)
                    .unwrap();
                out
            },
            None,
        ));
        assert_eq!(got, ChatFileFetch::Changed);
        assert!(cache_files(&cache).is_empty());
    }

    #[test]
    fn the_same_path_in_two_rows_has_two_cache_keys() {
        use kudde_chat::sent::SentFile;
        let f = |id: Option<&str>| SentFile {
            path: "/srv/work/website/shots/before.png".into(),
            name: "before.png".into(),
            size: None,
            media_type: Some("image/png".into()),
            delivered: true,
            file_id: id.map(str::to_owned),
        };
        let a = chat_sent_file(&f(None), "session-a", "512:0", 0);
        let b = chat_sent_file(&f(None), "session-a", "900:0", 0);
        let twice = chat_sent_file(&f(None), "session-a", "512:0", 1);
        assert_ne!(a.cache_key, b.cache_key);
        assert_ne!(a.cache_key, twice.cache_key);
        assert_eq!(
            a.cache_key,
            chat_sent_file(&f(None), "session-a", "512:0", 0).cache_key,
            "stable across reads"
        );
        assert!(a.cache_key.starts_with("session-a/p-"), "{}", a.cache_key);
        // Claude Code's file id is the file's own: the row does not matter.
        assert_eq!(
            chat_sent_file(&f(Some("u-1")), "session-a", "512:0", 0).cache_key,
            "session-a/u-1"
        );
    }

    #[test]
    fn the_bridge_record_carries_the_kind_and_the_cache_key() {
        use kudde_chat::sent::SentFile;
        let f = chat_sent_file(
            &SentFile {
                path: "/srv/work/docs/notes.md".into(),
                name: "notes.md".into(),
                size: Some(300),
                media_type: Some("text/markdown".into()),
                delivered: true,
                file_id: Some("u-2".into()),
            },
            "session-a",
            "512:0",
            0,
        );
        assert_eq!(f.kind, "markdown");
        assert_eq!(f.cache_key, "session-a/u-2");
        assert_eq!(f.size, Some(300));
        let kinds: Vec<_> = ["image/png", "video/mp4", "application/pdf"]
            .iter()
            .map(|t| {
                chat_sent_file(
                    &SentFile {
                        path: "/tmp/x".into(),
                        name: "x".into(),
                        size: None,
                        media_type: Some((*t).into()),
                        delivered: true,
                        file_id: None,
                    },
                    "s",
                    "512:0",
                    0,
                )
                .kind
            })
            .collect();
        assert_eq!(kinds, ["image", "video", "other"]);
    }
}
