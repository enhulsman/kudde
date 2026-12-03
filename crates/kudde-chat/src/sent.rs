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

    /// One entry of `toolUseResult.attachments`; none without a path.
    pub(crate) fn from_attachment(a: &Value) -> Option<Self> {
        let path = a["path"].as_str()?;
        let refused = a.get("upload_error").is_some() || a.get("upload_error_code").is_some();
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

/// `sh -c RANGE_SCRIPT sh <path> <offset> <len> [<want>]`: the file's size
/// on a line, then its bytes `[offset, offset+len)`; only the size when it is
/// over [`MAX`] or differs from `want`. `missing` when the file is gone
/// (only "No such file" proves that); any other failure exits unsuccessfully.
pub const RANGE_SCRIPT: &str = r#"f=$1; off=$2; len=$3; want=$4
if s=$(LC_ALL=C stat -L -c %s -- "$f" 2>&1); then
  [ -f "$f" ] && [ -r "$f" ] || exit 1
else
  case "$s" in
    *": No such file or directory") printf 'missing\n'; exit 0 ;;
    *) exit 1 ;;
  esac
fi
printf '%s\n' "$s"
[ "$s" -le 31457280 ] || exit 0
[ -z "$want" ] || [ "$s" = "$want" ] || exit 0
[ "$len" -gt 0 ] || exit 0
tail -c +$((off + 1)) -- "$f" | head -c "$len"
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
    /// The file's size now, and the bytes sent (none when refused).
    Size {
        size: u64,
        bytes: Vec<u8>,
    },
}

/// [`RANGE_SCRIPT`]'s output read; none when it is not one.
pub fn range_reply(out: &[u8]) -> Option<Reply> {
    let nl = out.iter().position(|&b| b == b'\n')?;
    let head = std::str::from_utf8(&out[..nl]).ok()?;
    if head == "missing" && nl + 1 == out.len() {
        return Some(Reply::Missing);
    }
    let size = head.trim().parse().ok()?;
    Some(Reply::Size {
        size,
        bytes: out[nl + 1..].to_vec(),
    })
}
