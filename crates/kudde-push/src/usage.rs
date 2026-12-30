//! Opt-in Claude Code status-line chaining, with local-only usage readings.

use std::env;
use std::ffi::OsString;
use std::fs::{self, File, OpenOptions, Permissions};
use std::io::{self, Read, Write};
use std::ops::Range;
use std::os::unix::fs::{DirBuilderExt, OpenOptionsExt, PermissionsExt};
use std::os::unix::process::ExitStatusExt;
use std::path::{Path, PathBuf};
use std::process::{ChildStdin, Command, ExitCode, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde_json::{Value, json};

const NESTED: &str = "KUDDE_USAGE_SENSOR";
const CAPTURE_LIMIT: usize = 1024 * 1024;
/// The phone reads a reading's first 4,096 bytes (design D1).
const READING_LIMIT: usize = 4096;
const MAX_WINDOWS: usize = 8;

pub fn run(mut args: impl Iterator<Item = OsString>) -> ExitCode {
    let verb = args.next();
    if verb.as_deref().is_some_and(|verb| verb == "sensor") {
        let original = match (args.next(), args.next(), args.next()) {
            (Some(flag), Some(path), None) if flag == "--original" => PathBuf::from(path),
            _ => return ExitCode::SUCCESS,
        };
        return ExitCode::from(sensor(&original));
    }
    let result = match (verb.as_deref().and_then(|verb| verb.to_str()), args.next()) {
        (Some(verb @ ("on" | "off" | "status")), None) => desk(verb),
        _ => Err("Usage: kudde-push usage on|off|status".into()),
    };
    match result {
        Ok(message) => {
            println!("{message}");
            ExitCode::SUCCESS
        }
        Err(message) => {
            eprintln!("{message}");
            ExitCode::from(2)
        }
    }
}

type Span = Range<usize>;
type Member = (String, Span, Span);

/// Scan already validated JSON, recording each decoded key, entry and value.
fn object_members(source: &str) -> Vec<Member> {
    let bytes = source.as_bytes();
    let mut at = source.find('{').unwrap() + 1;
    let mut result = Vec::new();
    loop {
        at = skip_space(bytes, at);
        if bytes[at] == b'}' {
            break;
        }
        let key_end = string_end(bytes, at);
        let key = serde_json::from_str(&source[at..key_end]).unwrap();
        let colon = skip_space(bytes, key_end);
        let start = skip_space(bytes, colon + 1);
        let end = value_end(bytes, start);
        result.push((key, at..end, start..end));
        at = skip_space(bytes, end);
        if bytes[at] != b',' {
            break;
        }
        at += 1;
    }
    result
}

#[cfg(test)]
fn members(source: &str) -> Option<Vec<Member>> {
    let parsed: Value = serde_json::from_str(source).ok()?;
    parsed.is_object().then(|| object_members(source))
}

fn skip_space(bytes: &[u8], mut at: usize) -> usize {
    while bytes.get(at).is_some_and(u8::is_ascii_whitespace) {
        at += 1;
    }
    at
}

fn string_end(bytes: &[u8], mut at: usize) -> usize {
    at += 1;
    loop {
        match bytes[at] {
            b'"' => return at + 1,
            b'\\' => at += 2,
            _ => at += 1,
        }
    }
}

fn value_end(bytes: &[u8], mut at: usize) -> usize {
    let mut depth = 0;
    match bytes[at] {
        b'"' => return string_end(bytes, at),
        b'{' | b'[' => {}
        _ => {
            while !matches!(bytes[at], b',' | b'}' | b']') && !bytes[at].is_ascii_whitespace() {
                at += 1;
            }
            return at;
        }
    }
    loop {
        match bytes[at] {
            b'"' => {
                at = string_end(bytes, at);
                continue;
            }
            b'{' | b'[' => depth += 1,
            b'}' | b']' => depth -= 1,
            _ => {}
        }
        at += 1;
        if depth == 0 {
            return at;
        }
    }
}

/// Split literal shell words. Operators and expansions cannot name a literal
/// sensor invocation. Single and double quotes can concatenate with bare text.
fn sensor_words(command: &str) -> Option<Vec<String>> {
    let mut chars = command.chars().peekable();
    let mut words = Vec::new();
    'words: while chars.peek().is_some() {
        if matches!(chars.peek(), Some(' ' | '\t')) {
            chars.next();
            continue;
        }
        let mut word = String::new();
        let mut started = false;
        while let Some(c) = chars.next_if(|c| !matches!(c, ' ' | '\t')) {
            match c {
                '\'' => {
                    started = true;
                    loop {
                        match chars.next()? {
                            '\'' => break,
                            c => word.push(c),
                        }
                    }
                }
                '"' => {
                    started = true;
                    loop {
                        match chars.next()? {
                            '"' => break,
                            '$' | '`' => return None,
                            '\\' => match chars.next()? {
                                '\n' => {}
                                c @ ('"' | '\\' | '$' | '`') => word.push(c),
                                c => {
                                    word.push('\\');
                                    word.push(c);
                                }
                            },
                            c => word.push(c),
                        }
                    }
                }
                '\\' => {
                    let escaped = chars.next()?;
                    if escaped != '\n' {
                        started = true;
                        word.push(escaped);
                    }
                }
                // A comment ends the command only when nothing follows it on
                // another line: a later line is a command the shell runs.
                '#' if !started => {
                    if chars.any(|c| matches!(c, '\n' | '\r')) {
                        return None;
                    }
                    break 'words;
                }
                '\n' | '\r' | '\0' | ';' | '&' | '|' | '<' | '>' | '(' | ')' | '$' | '`' | '*'
                | '?' | '[' | '~' => return None,
                c => {
                    started = true;
                    word.push(c);
                }
            }
        }
        if started {
            words.push(word);
        }
    }
    // `NAME=value` first is an assignment: the shell runs the next word.
    let assignment = |word: &String| {
        word.split_once('=').is_some_and(|(name, _)| {
            name.bytes().next().is_some_and(|c| !c.is_ascii_digit())
                && name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_')
        })
    };
    if words.first().is_some_and(assignment) {
        return None;
    }
    if words.first().is_some_and(|word| word == "exec") {
        words.remove(0);
    }
    if words.first().is_some_and(assignment) {
        return None;
    }
    (words.len() >= 3
        && Path::new(&words[0])
            .file_name()
            .is_some_and(|name| name == "kudde-push")
        && words[1] == "usage"
        && words[2] == "sensor")
        .then_some(words)
}

fn utf8_path(path: &Path) -> io::Result<&str> {
    path.to_str()
        .ok_or_else(|| io::Error::other("path is not valid UTF-8"))
}

fn shell_quote(path: &str) -> String {
    format!("'{}'", path.replace('\'', "'\\''"))
}

fn original_command(entry: &Value) -> Option<&str> {
    (entry["type"] == "command")
        .then(|| entry["command"].as_str())
        .flatten()
}

struct Backup {
    settings: String,
    text: Option<String>,
}

impl Backup {
    fn load(path: &Path) -> Option<Self> {
        if !private_folder(path.parent()?) {
            return None;
        }
        let data: Value = serde_json::from_slice(&read_private(path, CAPTURE_LIMIT)?).ok()?;
        if data["v"] != 1 {
            return None;
        }
        let settings = data["settings"].as_str()?;
        if !Path::new(settings).is_absolute() {
            return None;
        }
        let text = if data["present"].as_bool()? {
            let text = data["text"].as_str()?;
            serde_json::from_str::<Value>(text).ok()?;
            Some(text.to_owned())
        } else {
            None
        };
        Some(Self {
            settings: settings.into(),
            text,
        })
    }

    /// The kept file's content, refused when `load` could not read it back.
    fn record(settings: &Path, original: Option<&str>) -> io::Result<String> {
        let settings = utf8_path(settings)?;
        let mut data = json!({"v":1, "settings":settings, "present":original.is_some()});
        if let Some(original) = original {
            data["text"] = json!(original);
        }
        let data = data.to_string();
        if data.len() > CAPTURE_LIMIT {
            return Err(io::Error::other("the status line is too large to keep."));
        }
        Ok(data)
    }

    fn keep(path: &Path, data: &str) -> io::Result<()> {
        let staged = TempFile::write_next_to(path, data.as_bytes(), 0o600)?;
        // Create the backup only if no kept file has taken its place.
        fs::hard_link(&staged.0, path)
    }
}

/// Read a plain file nobody else can write: not a link, FIFO or device. The
/// open is checked against the earlier look, so a swap in between is refused
/// too. Over `limit` bytes counts as unreadable.
fn read_private(path: &Path, limit: usize) -> Option<Vec<u8>> {
    use std::os::unix::fs::MetadataExt;
    let seen = fs::symlink_metadata(path).ok()?;
    if !seen.file_type().is_file() || seen.mode() & 0o022 != 0 {
        return None;
    }
    let file = File::open(path).ok()?;
    let opened = file.metadata().ok()?;
    if (opened.dev(), opened.ino()) != (seen.dev(), seen.ino()) {
        return None;
    }
    let mut bytes = Vec::new();
    file.take(limit as u64 + 1).read_to_end(&mut bytes).ok()?;
    (bytes.len() <= limit).then_some(bytes)
}

/// A real folder (not a link) that nobody else can write to.
fn private_folder(path: &Path) -> bool {
    fs::symlink_metadata(path)
        .is_ok_and(|meta| meta.is_dir() && meta.permissions().mode() & 0o022 == 0)
}

struct TempFile(PathBuf);

impl TempFile {
    fn write_next_to(path: &Path, bytes: &[u8], mode: u32) -> io::Result<Self> {
        static NEXT: AtomicU64 = AtomicU64::new(0);
        loop {
            let sequence = NEXT.fetch_add(1, Ordering::Relaxed);
            let name = path.with_file_name(format!(
                ".kudde-usage-{}-{sequence}.tmp",
                std::process::id()
            ));
            let mut file = match OpenOptions::new()
                .write(true)
                .create_new(true)
                .mode(0o600)
                .open(&name)
            {
                Ok(file) => file,
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => continue,
                Err(error) => return Err(error),
            };
            let temp = Self(name);
            file.write_all(bytes)?;
            file.set_permissions(Permissions::from_mode(mode))?;
            return Ok(temp);
        }
    }

    fn rename_to(&self, path: &Path) -> io::Result<()> {
        fs::rename(&self.0, path)
    }
}

impl Drop for TempFile {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn private_dir(path: &Path) -> io::Result<()> {
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(path)?;
    // Never adopt a link: setting the mode would follow it to a folder
    // kudde-push does not own.
    if !fs::symlink_metadata(path)?.is_dir() {
        return Err(io::Error::other(format!(
            "{} is a link or not a folder.",
            path.display()
        )));
    }
    fs::set_permissions(path, Permissions::from_mode(0o700))
}

/// The readings folder as `off` finds it, not followed if a link.
fn readings_lookup(path: &Path) -> io::Result<fs::Metadata> {
    #[cfg(feature = "usage-test-faults")]
    if env::var_os("KUDDE_TEST_USAGE_READINGS_LOOKUP").is_some_and(|value| value == "error") {
        return Err(io::Error::other("injected readings lookup error"));
    }
    fs::symlink_metadata(path)
}

fn readings_dir(home: &Path) -> PathBuf {
    home.join(".local/state/kudde-push/usage/claude")
}

fn backup_path(directory: &Path, target: &Path) -> PathBuf {
    let key = target
        .as_os_str()
        .as_encoded_bytes()
        .iter()
        .fold(0xcbf29ce484222325_u64, |hash, byte| {
            (hash ^ u64::from(*byte)).wrapping_mul(0x100000001b3)
        });
    directory.join(format!("statusline-{key:016x}.json"))
}

struct Settings {
    target: PathBuf,
    text: String,
    mode: u32,
    members: Vec<Member>,
    entry: Option<usize>,
    sensor: Option<Vec<String>>,
}

impl Settings {
    fn load(path: &Path) -> Option<Self> {
        let target = path.canonicalize().ok()?;
        let mut file = File::open(&target).ok()?;
        let mode = file.metadata().ok()?.permissions().mode();
        let mut text = String::new();
        file.read_to_string(&mut text).ok()?;
        let value: Value = serde_json::from_str(&text).ok()?;
        if !value.is_object() {
            return None;
        }
        let members = object_members(&text);
        let entry = members.iter().rposition(|(key, _, _)| key == "statusLine");
        let sensor = original_command(&value["statusLine"]).and_then(sensor_words);
        Some(Self {
            target,
            text,
            mode,
            members,
            entry,
            sensor,
        })
    }

    fn original(&self) -> Option<&str> {
        self.entry
            .map(|index| &self.text[self.members[index].2.clone()])
    }

    fn edit(&self, value: Option<&str>) -> String {
        let mut text = self.text.clone();
        match (self.entry, value) {
            (Some(index), Some(value)) => text.replace_range(self.members[index].2.clone(), value),
            (None, Some(value)) => {
                let comma = if self.members.is_empty() { "" } else { "," };
                let insert = text.find('{').unwrap() + 1;
                text.insert_str(insert, &format!("\"statusLine\":{value}{comma}"));
            }
            (Some(index), None) => {
                let entry = &self.members[index].1;
                let range = if index + 1 < self.members.len() {
                    let comma = skip_space(text.as_bytes(), entry.end);
                    entry.start..comma + 1
                } else if index > 0 {
                    let comma = skip_space(text.as_bytes(), self.members[index - 1].1.end);
                    comma..entry.end
                } else {
                    entry.clone()
                };
                text.replace_range(range, "");
            }
            (None, None) => {}
        }
        text
    }

    fn unchanged(&self, path: &Path) -> io::Result<bool> {
        use std::os::unix::fs::MetadataExt;
        if path.canonicalize()? != self.target {
            return Ok(false);
        }
        let mut file = File::open(&self.target)?;
        let opened = file.metadata()?;
        let mut text = Vec::new();
        file.read_to_end(&mut text)?;
        #[cfg(feature = "usage-test-faults")]
        {
            static FIRED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
            if let Some(text) = env::var_os("KUDDE_TEST_USAGE_REPLACE_IN_READ")
                && !FIRED.swap(true, Ordering::Relaxed)
            {
                let swap = self.target.with_extension("swap");
                fs::write(&swap, text.as_encoded_bytes())?;
                fs::rename(&swap, &self.target)?;
            }
            static IN_PLACE: std::sync::atomic::AtomicBool =
                std::sync::atomic::AtomicBool::new(false);
            if let Some(text) = env::var_os("KUDDE_TEST_USAGE_REWRITE_IN_READ")
                && !IN_PLACE.swap(true, Ordering::Relaxed)
            {
                fs::write(&self.target, text.as_encoded_bytes())?;
            }
        }
        // A file renamed into place while it was read is another file: the
        // bytes read are the old one's (review 156). One written in place
        // after its bytes were read is the same file with the old bytes read:
        // only its size and times tell.
        let now = fs::metadata(&self.target)?;
        let stamp = |m: &fs::Metadata| {
            (
                m.dev(),
                m.ino(),
                m.len(),
                m.mtime(),
                m.mtime_nsec(),
                m.ctime(),
                m.ctime_nsec(),
            )
        };
        Ok(opened.permissions().mode() == self.mode
            && text == self.text.as_bytes()
            && stamp(&now) == stamp(&opened))
    }
}

fn new_entry(original: Option<&str>, command: &str, already_sensor: bool) -> String {
    let command = json!(command);
    if already_sensor {
        let mut text = original.unwrap().to_owned();
        let members = object_members(&text);
        let value_span = &members
            .iter()
            .rfind(|(key, _, _)| key == "command")
            .unwrap()
            .2;
        text.replace_range(value_span.clone(), &command.to_string());
        return text;
    }
    let mut entry = format!("{{\"type\":\"command\",\"command\":{command}");
    if let Some(text) = original.filter(|text| text.starts_with('{')) {
        for (key, span, _) in object_members(text) {
            if key != "type" && key != "command" {
                entry.push(',');
                entry.push_str(&text[span]);
            }
        }
    }
    entry.push('}');
    entry
}

fn desk(verb: &str) -> Result<String, String> {
    let home = PathBuf::from(env::var_os("HOME").ok_or("HOME is not set")?);
    let path = env::var_os("CLAUDE_CONFIG_DIR")
        .filter(|value| !value.is_empty())
        .map_or_else(|| home.join(".claude"), PathBuf::from)
        .join("settings.json");
    let directory = home.join(".config/kudde-push/usage");
    let settings = path.display();
    let invalid = || format!("Not changed: {settings} is not valid JSON.");
    let io_message = |error| format!("Not changed: {settings}: {error}");
    let first = Settings::load(&path).ok_or_else(invalid)?;
    if verb == "status" {
        return Ok(status(&first, &path, &directory));
    }
    let not_on = || format!("Usage sensor is not on for {settings}.");
    // Never open a FIFO or follow a link to lock or keep files in.
    if fs::symlink_metadata(&directory).is_ok_and(|meta| !meta.is_dir()) {
        return Err(io_message(io::Error::other(format!(
            "{} is a link or not a folder.",
            directory.display()
        ))));
    }
    // Serialize the desk commands across settings files to keep backup creation
    // and last-backup cleanup consistent. Status-line draws take no such lock.
    if verb == "on" {
        private_dir(&directory).map_err(io_message)?;
    }
    let lock = match File::open(&directory) {
        Ok(lock) => Some(lock),
        Err(error) if error.kind() == io::ErrorKind::NotFound => None,
        Err(error) => return Err(io_message(error)),
    };
    if let Some(lock) = &lock {
        lock.lock().map_err(io_message)?;
    }

    for attempt in 1..=2 {
        let current = Settings::load(&path).ok_or_else(invalid)?;
        let kept = backup_path(&directory, &current.target);
        let backup = matching_backup(&kept, &current.target);
        let keep_name = kept.display();
        let is_sensor = current.sensor.is_some();
        let restored = backup
            .as_ref()
            .is_some_and(|b| b.text.as_deref() == current.original());
        let lost = || {
            format!(
                "Not changed: the earlier status line kept in {keep_name} is missing or unreadable, so it cannot be put back. Change statusLine in {settings} by hand."
            )
        };

        if verb == "off" {
            if is_sensor && backup.is_none() {
                return Err(lost());
            }
            if !is_sensor && !restored {
                if kept.exists() {
                    return Err(format!(
                        "Not changed: the status line in {settings} is no longer the sensor. Your earlier status line is kept in {keep_name}."
                    ));
                }
                return Ok(not_on());
            }
            // Hold the lock a draw saves under before the settings change, so
            // a draw past its kept-file check finishes first and none after
            // off writes (review 160). A folder draws never save in (none, a
            // link, or one others can write) needs no lock.
            let readings = readings_dir(&home);
            let cannot = |error: io::Error| {
                io_message(io::Error::other(format!(
                    "{} cannot be locked: {error}",
                    readings.display()
                )))
            };
            // No lock only for a folder known to be missing or one draws
            // refuse to save in; any other lookup error stops here, before
            // anything changes (review 174).
            let _guard = match readings_lookup(&readings) {
                Err(error) if error.kind() == io::ErrorKind::NotFound => None,
                Err(error) => return Err(cannot(error)),
                Ok(meta) if meta.is_dir() && meta.permissions().mode() & 0o022 == 0 => {
                    let guard = File::open(&readings).map_err(cannot)?;
                    guard.lock().map_err(cannot)?;
                    Some(guard)
                }
                Ok(_) => None,
            };
            let staged = if is_sensor {
                let restored_text = current.edit(backup.as_ref().unwrap().text.as_deref());
                Some(
                    TempFile::write_next_to(
                        &current.target,
                        restored_text.as_bytes(),
                        current.mode,
                    )
                    .map_err(io_message)?,
                )
            } else {
                None
            };
            if !check_settings(&current, &path, attempt).map_err(io_message)? {
                continue;
            }
            if let Some(staged) = staged {
                staged.rename_to(&current.target).map_err(io_message)?;
            }
            // A draw saves while holding the readings lock, held here since
            // before the restore, and only with its kept file there, so once
            // off returns no draw writes (reviews 156 and 160).
            fs::remove_file(&kept).map_err(io_message)?;
            if no_backups(&directory) {
                remove_readings(&readings);
            }
            return Ok(if is_sensor {
                format!("Usage sensor off for {settings}. Your status line is back as it was.")
            } else {
                not_on()
            });
        }

        if is_sensor && backup.is_none() {
            return Err(lost());
        }
        if !is_sensor && !restored && kept.exists() {
            return Err(format!(
                "Not changed: an earlier status line from a previous usage on is kept in {keep_name}. Delete that file if you no longer need it, then run kudde-push usage on again."
            ));
        }
        let record = if backup.is_none() {
            Some(Backup::record(&current.target, current.original()).map_err(io_message)?)
        } else {
            None
        };
        let exe = env::current_exe().map_err(io_message)?;
        let command = format!(
            "{} usage sensor --original {}",
            shell_quote(utf8_path(&exe).map_err(io_message)?),
            shell_quote(utf8_path(&kept).map_err(io_message)?)
        );
        if is_sensor
            && current.sensor.as_ref().is_some_and(|words| {
                words.len() == 5
                    && words[0] == exe.to_string_lossy()
                    && words[3] == "--original"
                    && words[4] == kept.to_string_lossy()
            })
        {
            return Ok(format!("Usage sensor is already on for {settings}."));
        }
        let entry = new_entry(current.original(), &command, is_sensor);
        let text = current.edit(Some(&entry));
        let staged = TempFile::write_next_to(&current.target, text.as_bytes(), current.mode)
            .map_err(io_message)?;
        if !check_settings(&current, &path, attempt).map_err(io_message)? {
            continue;
        }
        private_dir(&readings_dir(&home)).map_err(io_message)?;
        let new_backup = backup.is_none();
        if let Some(record) = &record {
            Backup::keep(&kept, record).map_err(io_message)?;
        }
        let applied = current.unchanged(&path).and_then(|unchanged| {
            if unchanged {
                staged.rename_to(&current.target)?;
            }
            Ok(unchanged)
        });
        if !matches!(applied, Ok(true)) && new_backup {
            fs::remove_file(&kept).map_err(io_message)?;
        }
        if !applied.map_err(io_message)? {
            continue;
        }
        return Ok(if is_sensor {
            format!(
                "Usage sensor on for {settings}, now run from {}.",
                exe.display()
            )
        } else {
            format!(
                "Usage sensor on for {settings}. Claude Code's status line now runs through kudde-push and shows what it showed before. Undo: kudde-push usage off"
            )
        });
    }
    Err(format!(
        "Not changed: {settings} kept changing while kudde-push wrote it. Try again."
    ))
}

fn matching_backup(path: &Path, target: &Path) -> Option<Backup> {
    Backup::load(path).filter(|backup| Path::new(&backup.settings) == target)
}

fn no_backups(directory: &Path) -> bool {
    fs::read_dir(directory).is_ok_and(|mut entries| {
        !entries.any(|entry| {
            entry.map_or(true, |entry| {
                let name = entry.file_name();
                let name = name.to_string_lossy();
                name.starts_with("statusline-") && name.ends_with(".json")
            })
        })
    })
}

fn check_settings(current: &Settings, path: &Path, attempt: usize) -> io::Result<bool> {
    #[cfg(feature = "usage-test-faults")]
    if let Some(rewrite) = env::var_os(format!("KUDDE_TEST_USAGE_REWRITE_{attempt}")) {
        fs::write(&current.target, rewrite.as_encoded_bytes())?;
    }
    let _ = attempt;
    current.unchanged(path)
}

fn status(current: &Settings, path: &Path, directory: &Path) -> String {
    let settings = path.display();
    let Some(words) = &current.sensor else {
        return format!("off: {settings}");
    };
    let exe = Path::new(&words[0]);
    let executable = |path: &Path| {
        fs::metadata(path)
            .is_ok_and(|meta| meta.is_file() && meta.permissions().mode() & 0o111 != 0)
    };
    let found = if exe.components().count() == 1 && !words[0].contains('/') {
        env::var_os("PATH")
            .is_some_and(|path| env::split_paths(&path).any(|p| executable(&p.join(exe))))
    } else {
        executable(exe)
    };
    if !found {
        return format!(
            "on: {settings}, but it runs {}, which is missing. Run kudde-push usage on to repair it.",
            exe.display()
        );
    }
    // The sensor draws only with exactly `--original <file>` (see `run`),
    // and off restores only the kept file at its expected place.
    let foreign = || {
        format!(
            "on: {settings}, but its command is not the one kudde-push usage on writes. Run kudde-push usage on to repair it."
        )
    };
    if words.len() != 5 || words[3] != "--original" {
        return foreign();
    }
    let expected = backup_path(directory, &current.target);
    if matching_backup(&expected, &current.target).is_none() {
        return format!(
            "on: {settings}, but the kept status line {} is missing. kudde-push usage off cannot put it back.",
            expected.display()
        );
    }
    // The exact spelling on writes: path equality ignores a trailing `/`,
    // which the draw's open does not (review 160).
    if words[4] != expected.to_string_lossy() {
        return foreign();
    }
    format!("on: {settings}")
}

fn sensor(original: &Path) -> u8 {
    if env::var_os(NESTED).is_some_and(|value| value == "1") {
        return 0;
    }
    // This is a separate, silent CLI process. Catching a panic alone still
    // calls the default (stderr) hook.
    std::panic::set_hook(Box::new(|_| {}));
    // The kept file is the opt-in: without it a draw (for example one left
    // over after off) runs nothing and saves nothing.
    let backup = Backup::load(original);
    let entry = backup
        .as_ref()
        .and_then(|backup| backup.text.as_deref())
        .and_then(|text| serde_json::from_str::<Value>(text).ok())
        .unwrap_or(Value::Null);
    let mut child = original_command(&entry).and_then(|command| {
        Command::new("/bin/sh")
            .args(["-c", command])
            .env(NESTED, "1")
            .stdin(Stdio::piped())
            .spawn()
            .ok()
    });
    let mut pipe = child.as_mut().and_then(|child| child.stdin.take());
    let capture = std::thread::scope(|scope| {
        std::thread::Builder::new()
            .spawn_scoped(scope, || copy_input(pipe.take()))
            .map(|writer| writer.join().ok().flatten())
    });
    let capture = capture.unwrap_or_else(|_| copy_input(pipe));
    if let Some(capture) = capture.filter(|_| backup.is_some()) {
        let _ = std::panic::catch_unwind(|| save_reading(&capture, original));
    }
    child.map_or(0, |mut child| {
        child.wait().map_or(0, |status| {
            status
                .code()
                .unwrap_or_else(|| 128 + status.signal().unwrap_or(0)) as u8
        })
    })
}

fn copy_input(mut pipe: Option<ChildStdin>) -> Option<Vec<u8>> {
    let mut input = io::stdin().lock();
    let mut capture = Some(Vec::new());
    let mut buf = [0; 8192];
    loop {
        let read = match input.read(&mut buf) {
            Ok(read) => read,
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(_) => return None,
        };
        if read == 0 {
            return capture;
        }
        let bytes = &buf[..read];
        if pipe
            .as_mut()
            .is_some_and(|pipe| pipe.write_all(bytes).is_err())
        {
            pipe = None;
        }
        if let Some(kept) = &mut capture {
            if kept.len() + bytes.len() <= CAPTURE_LIMIT {
                kept.extend_from_slice(bytes);
            } else {
                capture = None;
            }
        }
    }
}

fn valid_session(id: &str) -> bool {
    (1..=64).contains(&id.len()) && id.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'-')
}

fn save_reading(input: &[u8], original: &Path) -> Option<()> {
    #[cfg(feature = "usage-test-faults")]
    match env::var("KUDDE_TEST_USAGE_SAVE").as_deref() {
        Ok("error") => return None,
        Ok("panic") => panic!("injected usage save panic"),
        _ => {}
    }
    let (session, mut reading) = parse_reading(input)?;
    let dir = readings_dir(Path::new(&env::var_os("HOME")?));
    // The opt-in command creates this directory. A draw after off may still
    // finish, but it must never recreate storage or write through a link.
    if !private_folder(&dir) {
        return None;
    }
    let directory = File::open(&dir).ok()?;
    // Never wait for it: a draw that finds it held skips this reading, so
    // the status line shows as fast as without the sensor.
    directory.try_lock().ok()?;
    // Under the lock off takes to remove it: the kept file still there means
    // off has not finished, so this save is not after it.
    Backup::load(original)?;
    let path = dir.join(format!("{session}.json"));
    // Replace only a reading: never a file kudde-push did not write.
    if fs::symlink_metadata(&path).is_ok() && !is_reading(&path) {
        return None;
    }
    let now = SystemTime::now();
    let at = now.duration_since(UNIX_EPOCH).ok()?.as_secs();
    if let Some(bytes) = read_private(&path, READING_LIMIT)
        && let Ok(Value::Object(mut prior)) = serde_json::from_slice::<Value>(&bytes)
        && let Some(previous_at) = prior.remove("at").and_then(|value| value.as_u64())
        && at >= previous_at
        && at - previous_at < 60
        && Value::Object(prior) == reading
    {
        return Some(());
    }
    reading["at"] = json!(at);
    let bytes = reading.to_string();
    if bytes.len() > READING_LIMIT {
        return None;
    }
    let staged = TempFile::write_next_to(&path, bytes.as_bytes(), 0o600).ok()?;
    staged.rename_to(&path).ok()?;
    for entry in fs::read_dir(&dir).ok()?.flatten() {
        let path = entry.path();
        if entry
            .metadata()
            .and_then(|meta| meta.modified())
            .is_ok_and(|modified| {
                now.duration_since(modified)
                    .is_ok_and(|age| age > Duration::from_secs(7 * 86400))
            })
            && is_reading(&path)
        {
            let _ = fs::remove_file(&path);
        }
    }
    Some(())
}

/// A file the sensor wrote: a session-named JSON file holding only a
/// reading's fields, version 1.
fn is_reading(path: &Path) -> bool {
    path.extension().is_some_and(|ext| ext == "json")
        && path
            .file_stem()
            .and_then(|id| id.to_str())
            .is_some_and(valid_session)
        && read_private(path, READING_LIMIT)
            .and_then(|bytes| serde_json::from_slice::<Value>(&bytes).ok())
            .and_then(|value| value.as_object().cloned())
            .is_some_and(|fields| {
                fields.get("v") == Some(&json!(1))
                    && fields.get("at").is_some_and(Value::is_u64)
                    && fields
                        .keys()
                        .all(|key| matches!(key.as_str(), "v" | "at" | "window" | "windows"))
            })
}

/// Remove what the sensor wrote, then the folder if nothing else is in it.
/// Files kudde-push did not write stay, and the folder with them. What stays
/// is inert: a draw saves only while its kept file exists.
fn remove_readings(dir: &Path) {
    if !fs::symlink_metadata(dir).is_ok_and(|meta| meta.is_dir()) {
        return;
    }
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        let path = entry.path();
        let name = entry.file_name();
        let name = name.to_string_lossy();
        // Exactly the names TempFile makes: `.kudde-usage-<pid>-<n>.tmp`.
        let staged = name
            .strip_prefix(".kudde-usage-")
            .and_then(|rest| rest.strip_suffix(".tmp"))
            .and_then(|rest| rest.split_once('-'))
            .is_some_and(|(pid, n)| {
                [pid, n]
                    .iter()
                    .all(|part| !part.is_empty() && part.bytes().all(|c| c.is_ascii_digit()))
            })
            && entry.file_type().is_ok_and(|kind| kind.is_file());
        if staged || is_reading(&path) {
            let _ = fs::remove_file(&path);
        }
    }
    let _ = fs::remove_dir(dir);
}

/// A rate-limit id kept in a reading: short, plain characters.
fn valid_window(id: &str) -> bool {
    (1..=64).contains(&id.len())
        && id
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || c == b'-' || c == b'_')
}

fn parse_reading(input: &[u8]) -> Option<(String, Value)> {
    let text = std::str::from_utf8(input).ok()?;
    let payload: Value = serde_json::from_str(text).ok()?;
    let session = payload["session_id"]
        .as_str()
        .filter(|id| valid_session(id))?;
    let mut reading = json!({"v":1});
    let window = &payload["context_window"]["context_window_size"];
    if window.is_number() {
        reading["window"] = window.clone();
    }
    // serde_json's object map sorts keys. Use the validated spans to keep the
    // order in which the source payload reported its rate limits.
    if let Some(limits) = payload["rate_limits"].as_object() {
        let members = object_members(text);
        let (_, _, span) = members.iter().rfind(|(key, _, _)| key == "rate_limits")?;
        let windows: Vec<_> = object_members(&text[span.clone()])
            .into_iter()
            .filter(|(id, _, _)| valid_window(id))
            .filter_map(|(id, _, _)| {
                let entry = &limits[&id];
                let share = &entry["used_percentage"];
                if !share.is_number() {
                    return None;
                }
                let mut window = json!({"id":id, "used_percent":share});
                if entry["resets_at"].is_number() {
                    window["resets_at"] = entry["resets_at"].clone();
                }
                Some(window)
            })
            .take(MAX_WINDOWS)
            .collect();
        if !windows.is_empty() {
            reading["windows"] = json!(windows);
        }
    }
    Some((session.to_owned(), reading))
}
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usage_member_spans() {
        for (source, expected) in [
            (
                r#" { "statusLine" : {"command":"say \"}\"","nested":[{},["{"]]}, "other" : true } "#,
                Some(r#"{"command":"say \"}\"","nested":[{},["{"]]}"#),
            ),
            (
                "{\r\n\t\"env\":{\"statusLine\":8}, \"status\\u004cine\" \t: null }",
                Some("null"),
            ),
            (
                r#"{"statusLine" : [1,{"quoted":"}"}]}"#,
                Some(r#"[1,{"quoted":"}"}]"#),
            ),
            (r#"{"env":{"statusLine":1}}"#, None),
        ] {
            let entries = members(source).unwrap();
            let entry = entries.iter().find(|(key, _, _)| key == "statusLine");
            assert_eq!(entry.map(|(_, _, value)| &source[value.clone()]), expected);
            if let Some((_, span, value)) = entry {
                assert!(source[span.clone()].starts_with('"'));
                assert_eq!(span.end, value.end);
            }
        }
        assert!(members("[]").is_none());
        assert!(members("{\"key\":}").is_none());
    }

    #[test]
    fn usage_shell_words() {
        for (command, path) in [
            ("kudde-push usage sensor", "kudde-push"),
            (
                "  '/my tools/kudde-push' \tusage   sensor   ",
                "/my tools/kudde-push",
            ),
            (
                "\"/my tools/kudde-push\" usage sensor",
                "/my tools/kudde-push",
            ),
            (
                r"'/a'\''b/kudde-push' usage sensor --original 'x y'",
                "/a'b/kudde-push",
            ),
            (
                r"/my\ tools/kudde-push usage sensor",
                "/my tools/kudde-push",
            ),
            ("kudde-push usage sensor --original x # note", "kudde-push"),
            ("exec kudde-push usage sensor --original x", "kudde-push"),
        ] {
            assert_eq!(
                sensor_words(command).unwrap()[..3],
                [path, "usage", "sensor"]
            );
        }
        for command in [
            "kudde-push-old usage sensor",
            "kudde-push usage on",
            "kudde-push usage sensor; echo extra",
            "'kudde-push usage sensor",
            "kudde-push usage sensor --original x # note\necho extra",
            "kudde-push usage sensor --original x #\r\necho extra",
            "TOOL=/opt/kudde-push usage sensor",
            "exec TOOL=/opt/kudde-push usage sensor",
        ] {
            assert!(sensor_words(command).is_none(), "{command}");
        }
    }
}
