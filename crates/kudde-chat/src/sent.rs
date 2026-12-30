//! Files the agent sends with Claude Code's SendUserFile (sent-files). The
//! log holds no bytes: each file is fetched from the machine by its path
//! when the view needs it, in pieces of [`PIECE`] with [`RANGE_SCRIPT`]
//! through `machine.exec` (whose output is capped at 8 MB).

use serde_json::Value;

/// Claude Code's SendUserFile tool.
pub const TOOL: &str = "SendUserFile";

/// The largest file fetched: Claude Code's own limit (30 MiB).
pub const MAX: u64 = 30 * 1024 * 1024;

/// The bytes one [`RANGE_SCRIPT`] run sends.
pub const PIECE: u64 = 7_000_000;

/// How the agent asked for the files to be shown.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Display {
    /// Inline: images as thumbnails, videos as tiles.
    Render,
    /// As attachments: every file as a row.
    Attach,
    /// Not in the log (older Claude Code) or a value this parser does not
    /// know: shown as for [`Display::Render`].
    Missing,
}

impl Display {
    pub(crate) fn read(v: &Value) -> Option<Self> {
        match v.as_str()? {
            "render" => Some(Display::Render),
            "attach" => Some(Display::Attach),
            _ => None,
        }
    }
}

/// One file of a call.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SentFile {
    /// Where it was on the agent's machine when sent.
    pub path: String,
    /// The path's last part.
    pub name: String,
    /// The size Claude Code logged; none when the result has no list.
    pub size: Option<u64>,
    /// As logged, else from the name's extension; none when unknown.
    pub media_type: Option<String>,
    /// False: Claude Code did not deliver it (over its limit, or the call
    /// failed); it is never fetched.
    pub delivered: bool,
    /// Claude Code's `file_uuid`.
    pub file_id: Option<String>,
}

/// What a tap on a file opens (design 7): it follows the type, not the display.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Image,
    Video,
    Markdown,
    Other,
}

impl SentFile {
    pub fn kind(&self) -> Kind {
        let t = self.media_type.as_deref().unwrap_or("");
        if t.starts_with("image/") {
            Kind::Image
        } else if t.starts_with("video/") {
            Kind::Video
        } else if t == "text/markdown" || by_extension(&self.name) == Some("text/markdown") {
            Kind::Markdown
        } else {
            Kind::Other
        }
    }

    /// A file from the call's path alone (no result list).
    pub(crate) fn from_path(path: &str, delivered: bool) -> Self {
        SentFile {
            path: path.to_owned(),
            name: name_of(path),
            size: None,
            media_type: by_extension(path).map(str::to_owned),
            delivered,
            file_id: None,
        }
    }

    /// One entry of `toolUseResult.attachments`; none without a path. A
    /// path Claude Code did not validate (`pathValidated: false`) was not
    /// delivered.
    pub(crate) fn from_attachment(a: &Value) -> Option<Self> {
        let path = a["path"].as_str().filter(|p| !p.is_empty())?;
        let refused = refused(a);
        Some(SentFile {
            path: path.to_owned(),
            name: name_of(path),
            size: a["size"].as_u64(),
            media_type: a["media_type"]
                .as_str()
                .filter(|t| !t.is_empty())
                .or_else(|| by_extension(path))
                .map(str::to_owned),
            delivered: !refused,
            file_id: a["file_uuid"]
                .as_str()
                .filter(|s| !s.is_empty())
                .map(str::to_owned),
        })
    }
}

/// An entry of `toolUseResult.attachments` Claude Code did not deliver.
pub(crate) fn refused(a: &Value) -> bool {
    a.get("upload_error").is_some()
        || a.get("upload_error_code").is_some()
        || a["pathValidated"] == false
}

/// A call's path as Claude Code reads it: a relative one is resolved in
/// the call record's own working folder `cwd`, as the result lists it.
/// None when it cannot be told which file is meant: a relative path
/// without an absolute `cwd`, or a `..` (see [`normal`]).
pub(crate) fn resolve(cwd: &str, path: &str) -> Option<String> {
    if path.starts_with('/') {
        normal(path)
    } else if cwd.starts_with('/') {
        normal(&format!("{}/{path}", cwd.trim_end_matches('/')))
    } else {
        None
    }
}

/// `path` with `.` and empty parts dropped, by its text alone; a relative
/// path is left as it is. None with a `..` part: the folder before it may
/// be a link the machine follows first, so `..` is never applied as text.
pub(crate) fn normal(path: &str) -> Option<String> {
    if path.split('/').any(|p| p == "..") {
        return None;
    }
    if !path.starts_with('/') {
        return Some(path.to_owned());
    }
    let parts: Vec<&str> = path
        .split('/')
        .filter(|p| !p.is_empty() && *p != ".")
        .collect();
    Some(format!("/{}", parts.join("/")))
}

fn name_of(path: &str) -> String {
    let p = path.trim_end_matches('/');
    p.rsplit('/').next().unwrap_or(p).to_owned()
}

/// A media type from a file name's extension, for the types agents send.
pub fn by_extension(path: &str) -> Option<&'static str> {
    let ext = path.rsplit_once('.')?.1.to_ascii_lowercase();
    if ext.contains('/') {
        return None;
    }
    Some(match ext.as_str() {
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "svg" => "image/svg+xml",
        "mp4" | "m4v" => "video/mp4",
        "webm" => "video/webm",
        "mov" => "video/quicktime",
        "md" | "markdown" => "text/markdown",
        "txt" | "log" => "text/plain",
        "html" | "htm" => "text/html",
        "csv" => "text/csv",
        "json" => "application/json",
        "pdf" => "application/pdf",
        "zip" => "application/zip",
        "gz" | "tgz" => "application/gzip",
        "apk" => "application/vnd.android.package-archive",
        _ => return None,
    })
}

/// `sh -c RANGE_SCRIPT sh <path> <offset> <len> [<want>]`: a line with the
/// file's size and version, then its bytes `[offset, offset+len)`, then a
/// newline and the size and version again, read after the bytes. Only the
/// first line when the size is over [`MAX`] or differs from `want`, or
/// `len` is 0. `missing` when the file is gone (only "No such file" proves
/// that); `link` when the path is a symbolic link, which is never
/// followed; any other failure exits unsuccessfully.
///
/// The file is opened once and its size, version and bytes are all read
/// from that open file. The version is its device and inode with its
/// modification and change times to the nanosecond: a rename puts another
/// inode at the path, a write in place moves the change time. A relative
/// path is read as `./<path>`, so a name like `-` is a file, not stdin.
pub const RANGE_SCRIPT: &str = r#"f=$1; off=$2; len=$3; want=$4
case $f in /*) ;; *) f=./$f ;; esac
if t=$(LC_ALL=C stat -c %F -- "$f" 2>&1); then
  case $t in
    "symbolic link") printf 'link\n'; exit 0 ;;
    "regular file"|"regular empty file") ;;
    *) exit 1 ;;
  esac
else
  case "$t" in
    *": No such file or directory") printf 'missing\n'; exit 0 ;;
    *) exit 1 ;;
  esac
fi
exec 3<"$f" || exit 1
v() { LC_ALL=C stat -L -c '%s %d:%i %y %z' /dev/fd/3; }
h=$(v) || exit 1
i=$(LC_ALL=C stat -c '%d:%i' -- "$f") || exit 1
case $h in *" $i "*) ;; *) printf 'link\n'; exit 0 ;; esac
printf '%s\n' "$h"
s=${h%% *}
[ "$s" -le 31457280 ] || exit 0
[ -z "$want" ] || [ "$s" = "$want" ] || exit 0
[ "$len" -gt 0 ] || exit 0
tail -c +$((off + 1)) <&3 | head -c "$len"
printf '\n%s\n' "$(v)"
"#;

/// The argv for one [`RANGE_SCRIPT`] run.
pub fn range_argv(path: &str, off: u64, len: u64, want: Option<u64>) -> Vec<String> {
    vec![
        "sh".into(),
        "-c".into(),
        RANGE_SCRIPT.into(),
        "sh".into(),
        path.into(),
        off.to_string(),
        len.to_string(),
        want.map(|w| w.to_string()).unwrap_or_default(),
    ]
}

/// [`RANGE_SCRIPT`]'s output.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Reply {
    Missing,
    /// The path is a symbolic link: not followed, nothing sent.
    Link,
    /// The file's version after the bytes is not the one before them: it
    /// changed while it was read.
    Moved,
    /// The file's size and version now, and the bytes sent (none when
    /// refused). Every piece of one fetch must carry the same version.
    Size {
        size: u64,
        version: String,
        bytes: Vec<u8>,
    },
}

/// [`RANGE_SCRIPT`]'s output read; none when it is not one.
pub fn range_reply(out: &[u8]) -> Option<Reply> {
    let nl = out.iter().position(|&b| b == b'\n')?;
    let head = std::str::from_utf8(&out[..nl]).ok()?;
    let rest = &out[nl + 1..];
    match head {
        "missing" if rest.is_empty() => return Some(Reply::Missing),
        "link" if rest.is_empty() => return Some(Reply::Link),
        _ => {}
    }
    let (size, version) = head.split_once(' ')?;
    let size = size.parse().ok()?;
    if version.is_empty() {
        return None;
    }
    let bytes = if rest.is_empty() {
        Vec::new()
    } else {
        // `<bytes>\n<size> <version>\n`: the last line is read after the bytes.
        let body = rest.strip_suffix(b"\n")?;
        let sep = body.iter().rposition(|&b| b == b'\n')?;
        if &body[sep + 1..] != head.as_bytes() {
            return Some(Reply::Moved);
        }
        body[..sep].to_vec()
    };
    Some(Reply::Size {
        size,
        version: version.to_owned(),
        bytes,
    })
}
