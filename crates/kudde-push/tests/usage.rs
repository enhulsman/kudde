use std::fs;
use std::io::Write;
use std::os::unix::fs::{PermissionsExt, symlink};
use std::path::{Path, PathBuf};
use std::process::{Command, Output, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde_json::{Value, json};

const BIN: &str = env!("CARGO_BIN_EXE_kudde-push");
const PAYLOAD: &[u8] = br#"{"session_id":"Sample-9","prompt":"private prompt","cwd":"private cwd","transcript_path":"private transcript","model":{"display_name":"private model"},"cost":{"total_cost_usd":42},"context_window":{"context_window_size":1000000,"used_percentage":28},"rate_limits":{"seven_day":{"used_percentage":70,"resets_at":1795500000},"five_hour":{"used_percentage":15,"resets_at":1795208400},"other":{"used_percentage":12.5,"ignored":"secret"},"broken":{"used_percentage":"bad"},"static":5}}"#;
const SESSION: &str = "Sample-9.json";

struct Desk {
    home: PathBuf,
    bin: PathBuf,
}

impl Desk {
    fn new() -> Self {
        static NEXT: AtomicUsize = AtomicUsize::new(0);
        let home = std::env::temp_dir().join(format!(
            "usage-{}-{}",
            std::process::id(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        fs::create_dir(&home).unwrap();
        fs::create_dir(home.join(".claude")).unwrap();
        Self {
            home,
            bin: BIN.into(),
        }
    }

    fn copy_binary(&mut self, tools: &str) {
        let directory = self.home.join(tools);
        fs::create_dir(&directory).unwrap();
        self.bin = directory.join("kudde-push");
        // Open the destination in a separate process, so another parallel
        // test cannot inherit its writable descriptor when it spawns a CLI.
        assert!(
            self.cmd("cp")
                .arg(BIN)
                .arg(&self.bin)
                .status()
                .unwrap()
                .success()
        );
    }

    fn settings(&self) -> PathBuf {
        self.home.join(".claude/settings.json")
    }

    fn backups(&self) -> PathBuf {
        self.home.join(".config/kudde-push/usage")
    }

    fn readings(&self) -> PathBuf {
        self.home.join(".local/state/kudde-push/usage/claude")
    }

    fn cmd(&self, bin: impl AsRef<Path>) -> Command {
        let mut cmd = Command::new(bin.as_ref());
        cmd.env_clear()
            .env("HOME", &self.home)
            .env("PATH", "/usr/bin:/bin")
            .env("XDG_CONFIG_HOME", self.home.join("xdg-config"))
            .env("XDG_STATE_HOME", self.home.join("xdg-state"))
            .env("MARKER", "same environment")
            .current_dir(&self.home);
        cmd
    }

    fn cli(&self, verb: &str) -> Command {
        let mut cmd = self.cmd(&self.bin);
        cmd.args(["usage", verb]);
        cmd
    }

    fn run(&self, verb: &str) -> Output {
        self.cli(verb).output().unwrap()
    }

    fn on(&self) {
        desk_message(self.run("on"), 0, &on_message(&self.settings()));
    }

    fn off(&self) {
        desk_message(self.run("off"), 0, &off_message(&self.settings()));
    }

    fn install(&self, original: Option<Value>) -> String {
        let settings = original.map_or_else(|| json!({}), |value| json!({"statusLine": value}));
        fs::write(self.settings(), settings.to_string()).unwrap();
        self.on();
        command(&self.settings())
    }

    fn backup(&self) -> PathBuf {
        let mut entries = fs::read_dir(self.backups()).unwrap();
        let path = entries.next().unwrap().unwrap().path();
        assert!(entries.next().is_none());
        path
    }

    fn draw(&self, command: &str, input: &[u8]) -> Output {
        // The observed status-line parent is /bin/sh -c <command>.
        let mut cmd = self.cmd("timeout");
        cmd.args(["8", "/bin/sh", "-c", command]);
        with_input(cmd, input)
    }
}

impl Drop for Desk {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.home);
    }
}

fn with_input(mut cmd: Command, input: &[u8]) -> Output {
    let mut child = cmd
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    let mut stdin = child.stdin.take().unwrap();
    std::thread::scope(|scope| {
        let writer = scope.spawn(move || stdin.write_all(input));
        let out = child.wait_with_output().unwrap();
        let write = writer.join().unwrap();
        if out.status.success() {
            write.unwrap();
        }
        out
    })
}

fn desk_message(out: Output, code: i32, message: &str) {
    let line = format!("{message}\n");
    if code == 0 {
        streams(out, code, line.as_bytes(), b"");
    } else {
        streams(out, code, b"", line.as_bytes());
    }
}

fn streams(out: Output, code: i32, stdout: &[u8], stderr: &[u8]) {
    assert_eq!(out.status.code(), Some(code), "{out:?}");
    assert_eq!(out.stdout, stdout);
    assert_eq!(out.stderr, stderr);
}

fn on_message(settings: &Path) -> String {
    format!(
        "Usage sensor on for {}. Claude Code's status line now runs through kudde-push and shows what it showed before. Undo: kudde-push usage off",
        settings.display()
    )
}

fn off_message(settings: &Path) -> String {
    format!(
        "Usage sensor off for {}. Your status line is back as it was.",
        settings.display()
    )
}

fn not_on(settings: &Path) -> String {
    format!("Usage sensor is not on for {}.", settings.display())
}

fn read(path: impl AsRef<Path>) -> Value {
    serde_json::from_slice(&fs::read(path).unwrap()).unwrap()
}

fn command(settings: &Path) -> String {
    read(settings)["statusLine"]["command"]
        .as_str()
        .unwrap()
        .to_owned()
}

fn original(command: &str) -> Value {
    json!({"type": "command", "command": command})
}

fn mode(path: impl AsRef<Path>) -> u32 {
    fs::metadata(path).unwrap().permissions().mode() & 0o777
}

fn epoch() -> u64 {
    UNIX_EPOCH.elapsed().unwrap().as_secs()
}

#[test]
fn usage_install_exact_spans_and_modes() {
    let d = Desk::new();
    let raw = "{\r\n \"other\": { \"t\" : \"}\\\"\" }, \r\n \"status\\u004cine\"\t: VALUE, \"tail\":2\r\n}";
    let value = r#"{ "command" : "echo ready", "refreshInterval"  : 2, "type":"command", "padding":  1, "other" : {"keep":[true]} }"#;
    fs::write(d.settings(), raw.replace("VALUE", value)).unwrap();
    d.on();
    let kept = d.backup();
    assert_eq!(
        read(&kept),
        json!({"v":1,"settings":d.settings().canonicalize().unwrap(),
        "present":true,"text":value})
    );
    let installed = fs::read_to_string(d.settings()).unwrap();
    let (prefix, suffix) = raw.split_once("VALUE").unwrap();
    let installed_entry = installed
        .strip_prefix(prefix)
        .unwrap()
        .strip_suffix(suffix)
        .unwrap();
    for member in [
        r#""refreshInterval"  : 2"#,
        r#""padding":  1"#,
        r#""other" : {"keep":[true]}"#,
    ] {
        assert!(installed_entry.contains(member));
    }
    assert_eq!(
        command(&d.settings()),
        format!(
            "'{}' usage sensor --original '{}'",
            d.bin.display(),
            kept.display()
        )
    );
    assert_eq!(mode(d.backups()), 0o700);
    assert_eq!(mode(d.readings()), 0o700);
    assert_eq!(mode(kept), 0o600);
    assert!(!d.home.join("xdg-config").exists());
    assert!(!d.home.join("xdg-state").exists());
}

#[test]
fn usage_canonical_settings_identity_and_last_backup_cleanup() {
    let d = Desk::new();
    let linked = d.home.join("linked");
    fs::create_dir(&linked).unwrap();
    let target = linked.join("settings.json");
    fs::write(&target, r#"{"statusLine":null}"#).unwrap();
    fs::set_permissions(&target, fs::Permissions::from_mode(0o640)).unwrap();
    symlink(&target, d.settings()).unwrap();
    d.on();
    let default_backup = d.backup();
    let expected_key = target
        .canonicalize()
        .unwrap()
        .as_os_str()
        .as_encoded_bytes()
        .iter()
        .fold(0xcbf29ce484222325_u64, |hash, byte| {
            (hash ^ u64::from(*byte)).wrapping_mul(0x100000001b3)
        });
    assert_eq!(
        default_backup.file_name().unwrap(),
        format!("statusline-{expected_key:016x}.json").as_str()
    );
    assert_eq!(
        read(&default_backup)["settings"],
        json!(target.canonicalize().unwrap())
    );
    assert!(d.settings().is_symlink());
    assert_eq!(mode(&target), 0o640);
    desk_message(
        d.cli("on")
            .env("CLAUDE_CONFIG_DIR", &linked)
            .output()
            .unwrap(),
        0,
        &format!(
            "Usage sensor is already on for {}.",
            linked.join("settings.json").display()
        ),
    );
    assert_eq!(d.backup(), default_backup);
    let alternate = d.home.join("alternate 'profile");
    fs::create_dir(&alternate).unwrap();
    let alternate_settings = alternate.join("settings.json");
    fs::write(&alternate_settings, r#"{"statusLine":{"type":"static"}}"#).unwrap();
    desk_message(
        d.cli("on")
            .env("CLAUDE_CONFIG_DIR", &alternate)
            .output()
            .unwrap(),
        0,
        &on_message(&alternate_settings),
    );
    assert_ne!(command(&alternate_settings), command(&d.settings()));
    let backups: Vec<_> = fs::read_dir(d.backups())
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    assert_eq!(backups.len(), 2);
    let alternate_backup = backups
        .iter()
        .find(|file| **file != default_backup)
        .unwrap();
    assert_eq!(read(alternate_backup)["text"], r#"{"type":"static"}"#);
    streams(d.draw(&command(&d.settings()), PAYLOAD), 0, b"", b"");
    d.off();
    assert!(d.settings().is_symlink());
    assert_eq!(mode(&target), 0o640);
    assert_eq!(
        fs::read_to_string(&target).unwrap(),
        r#"{"statusLine":null}"#
    );
    assert!(d.readings().join(SESSION).exists());
    assert_eq!(d.backup(), *alternate_backup);
    desk_message(
        d.cli("off")
            .env("CLAUDE_CONFIG_DIR", &alternate)
            .output()
            .unwrap(),
        0,
        &off_message(&alternate_settings),
    );
    assert!(!d.readings().exists());
}

#[test]
fn usage_already_on_moved_and_status_diagnostics() {
    let mut d = Desk::new();
    d.copy_binary("my tools");
    let settings = d.settings();
    fs::write(&settings, "{}").unwrap();
    desk_message(d.run("status"), 0, &format!("off: {}", settings.display()));
    desk_message(d.run("off"), 0, &not_on(&settings));
    d.on();
    let saved = fs::read(&settings).unwrap();
    let keep = d.backup();
    let backup = fs::read(&keep).unwrap();
    desk_message(d.run("status"), 0, &format!("on: {}", settings.display()));
    desk_message(
        d.run("on"),
        0,
        &format!("Usage sensor is already on for {}.", settings.display()),
    );
    assert_eq!(fs::read(&settings).unwrap(), saved);
    assert_eq!(fs::read(&keep).unwrap(), backup);
    let old = d.bin.clone();
    d.bin = d.home.join("kudde-push");
    fs::rename(&old, &d.bin).unwrap();
    desk_message(
        d.run("status"),
        0,
        &format!(
            "on: {}, but it runs {}, which is missing. Run kudde-push usage on to repair it.",
            settings.display(),
            old.display()
        ),
    );
    desk_message(
        d.run("on"),
        0,
        &format!(
            "Usage sensor on for {}, now run from {}.",
            settings.display(),
            d.bin.display()
        ),
    );
    assert_eq!(fs::read(&keep).unwrap(), backup);
    assert!(command(&settings).contains(d.bin.to_str().unwrap()));
    fs::remove_file(&keep).unwrap();
    desk_message(
        d.run("status"),
        0,
        &format!(
            "on: {}, but the kept status line {} is missing. kudde-push usage off cannot put it back.",
            settings.display(),
            keep.display()
        ),
    );
    for corrupt in [false, true] {
        if corrupt {
            fs::write(&keep, "{").unwrap();
        }
        let installed = fs::read(&settings).unwrap();
        desk_message(
            d.run("off"),
            2,
            &format!(
                "Not changed: the earlier status line kept in {} is missing or unreadable, so it cannot be put back. Change statusLine in {} by hand.",
                keep.display(),
                settings.display()
            ),
        );
        assert_eq!(fs::read(&settings).unwrap(), installed);
    }
}

#[test]
fn usage_conflicting_and_hand_restored_original() {
    let d = Desk::new();
    let original = r#"{ "statusLine" : {"type":"command","command":"echo old"} }"#;
    let settings = d.settings();
    fs::write(&settings, original).unwrap();
    d.on();
    let keep = d.backup();
    let backup = fs::read(&keep).unwrap();
    let replacement = r#"{"statusLine":{"type":"command","command":"echo new"}}"#;
    fs::write(&settings, replacement).unwrap();
    desk_message(
        d.run("on"),
        2,
        &format!(
            "Not changed: an earlier status line from a previous usage on is kept in {}. Delete that file if you no longer need it, then run kudde-push usage on again.",
            keep.display()
        ),
    );
    desk_message(
        d.run("off"),
        2,
        &format!(
            "Not changed: the status line in {} is no longer the sensor. Your earlier status line is kept in {}.",
            settings.display(),
            keep.display()
        ),
    );
    assert_eq!(fs::read_to_string(&settings).unwrap(), replacement);
    assert_eq!(fs::read(&keep).unwrap(), backup);
    fs::write(&settings, original).unwrap();
    d.on();
    assert_eq!(fs::read(&keep).unwrap(), backup);
    fs::write(&settings, original).unwrap();
    desk_message(d.run("off"), 0, &not_on(&settings));
    assert_eq!(fs::read_to_string(&settings).unwrap(), original);
    assert!(!keep.exists());
    assert!(!d.readings().exists());
}

#[test]
fn usage_invalid_settings_leave_no_writes() {
    let d = Desk::new();
    for invalid in ["{\"statusLine\":", "[]"] {
        fs::write(d.settings(), invalid).unwrap();
        for verb in ["on", "off", "status"] {
            desk_message(
                d.run(verb),
                2,
                &format!("Not changed: {} is not valid JSON.", d.settings().display()),
            );
        }
        assert_eq!(fs::read_to_string(d.settings()).unwrap(), invalid);
        assert!(!d.backups().exists());
        assert!(!d.readings().exists());
    }
}

#[test]
fn usage_round_trip_exact_and_reformatted_or_extended() {
    let d = Desk::new();
    for settings in [
        "{}",
        " {\r\n\t }\r\n",
        r#"{"env":true}"#,
        " {\n \"env\" : 1, \"nested\" : {} }\n",
        r#"{"statusLine":null}"#,
        r#"{"statusLine":false,"after":4}"#,
        r#"{"before":4,"statusLine":{"type":"static","text":"hi"}}"#,
        "{\r\n \"before\" : 1, \"statusLine\" : { \"command\": \"echo text\", \"type\":\"command\" }, \"after\":2\r\n}",
        r#"{"status\u004cine" : [], "env" : {"statusLine": true}}"#,
        r#"{"statusLine":{"type":"command","command":"kudde-push-old usage sensor","padding":0}}"#,
    ] {
        fs::write(d.settings(), settings).unwrap();
        d.on();
        assert_eq!(read(d.settings())["statusLine"]["type"], "command");
        d.off();
        assert_eq!(fs::read_to_string(d.settings()).unwrap(), settings);
        assert!(fs::read_dir(d.backups()).unwrap().next().is_none());
        assert!(!d.readings().exists());
    }
    let old = r#"{"type": "command", "command": "echo original"}"#;
    fs::write(
        d.settings(),
        format!(r#"{{"statusLine":{old},"env":{{}}}}"#),
    )
    .unwrap();
    d.on();
    let installed = json!(command(&d.settings()));
    fs::write(d.settings(), format!(r#"{{ "env":{{}}, "statusLine":{{ "command" : {installed}, "type":"command" }}, "theme":"dark" }}"#)).unwrap();
    d.off();
    assert_eq!(
        fs::read_to_string(d.settings()).unwrap(),
        format!(r#"{{ "env":{{}}, "statusLine":{old}, "theme":"dark" }}"#)
    );
    fs::write(d.settings(), "{}").unwrap();
    d.on();
    let cmd = json!(command(&d.settings()));
    fs::write(
        d.settings(),
        format!(r#"{{"theme":"dark", "statusLine":{{"command":{cmd},"type":"command"}}}}"#),
    )
    .unwrap();
    d.off();
    assert_eq!(read(d.settings()), json!({"theme":"dark"}));
}

#[test]
fn usage_passes_streams_cwd_environment_signals_and_shell_syntax() {
    let mut d = Desk::new();
    d.copy_binary("my tools 'with quotes");
    let old = r#"printf '\033[32mready\033[0m\000\377\n'; printf '%s\n' "$PWD" "$HOME" "$MARKER" "$KUDDE_USAGE_SENSOR"; cat; printf oops >&2; exit 3"#;
    let installed = d.install(Some(original(old)));
    let input = b"stdin\x00\xff bytes\n";
    let mut baseline = d.cmd("/bin/sh");
    baseline.args(["-c", old]).env("KUDDE_USAGE_SENSOR", "1");
    let expected = with_input(baseline, input);
    assert_eq!(expected.status.code(), Some(3));
    assert_eq!(expected.stderr, b"oops");
    assert!(
        expected
            .stdout
            .starts_with(b"\x1b[32mready\x1b[0m\x00\xff\n")
    );
    streams(
        d.draw(&installed, input),
        3,
        &expected.stdout,
        &expected.stderr,
    );
    d.off();
    let installed = d.install(Some(original("kill -TERM $$")));
    streams(d.draw(&installed, b""), 143, b"", b"");
    d.off();
    let installed = d.install(Some(original(
        r#"x=$(cat); printf '%s\n' "${#x}" | sed 's/^/len: /'; echo "a \"quoted\" word""#,
    )));
    streams(
        d.draw(&installed, &[b'x'; 2000]),
        0,
        b"len: 2000\na \"quoted\" word\n",
        b"",
    );
}

#[test]
fn usage_drains_early_exit_and_passes_full_oversize_stdin() {
    let d = Desk::new();
    let installed = d.install(Some(original("echo ready")));
    let mut input = PAYLOAD.to_vec();
    input.resize(200_000, b' ');
    streams(d.draw(&installed, &input), 0, b"ready\n", b"");
    assert!(d.readings().join(SESSION).exists());
    d.off();
    let installed = d.install(Some(original("wc -c")));
    input.resize(1_500_000, b' ');
    streams(d.draw(&installed, &input), 0, b"1500000\n", b"");
    assert!(!d.readings().join(SESSION).exists());
}

#[test]
fn usage_absent_static_missing_and_recursive_originals() {
    let d = Desk::new();
    for before in [
        None,
        Some(Value::Null),
        Some(json!({"type":"static","text":"hi"})),
    ] {
        let installed = d.install(before);
        streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
        assert!(d.readings().join(SESSION).exists());
        d.off();
    }
    let installed = d.install(None);
    let keep = d.backup();
    let mut backup = read(&keep);
    backup["present"] = json!(true);
    backup["text"] = json!(original(&installed).to_string());
    fs::write(&keep, backup.to_string()).unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    let mut nested = d.cmd("timeout");
    nested
        .args(["8", "/bin/sh", "-c", &installed])
        .env("KUDDE_USAGE_SENSOR", "1");
    streams(nested.output().unwrap(), 0, b"", b"");
    fs::remove_file(d.readings().join(SESSION)).unwrap();
    let mut nested = d.cmd("timeout");
    nested
        .args(["8", "/bin/sh", "-c", &installed])
        .env("KUDDE_USAGE_SENSOR", "1");
    streams(nested.output().unwrap(), 0, b"", b"");
    assert!(!d.readings().join(SESSION).exists());
    fs::remove_file(&keep).unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    fs::write(&keep, "{").unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
}

#[test]
fn usage_storage_failure_is_silent() {
    let d = Desk::new();
    let installed = d.install(Some(original("printf draw; printf warning >&2; exit 3")));
    fs::remove_dir(d.readings()).unwrap();
    fs::write(d.readings(), "not a directory").unwrap();
    streams(d.draw(&installed, PAYLOAD), 3, b"draw", b"warning");
    assert_eq!(fs::read_to_string(d.readings()).unwrap(), "not a directory");
}

#[cfg(feature = "usage-test-faults")]
#[test]
fn usage_injected_save_error_and_panic_are_silent() {
    let d = Desk::new();
    let installed = d.install(Some(original("printf draw; printf warning >&2; exit 3")));
    for fault in ["error", "panic"] {
        let mut cmd = d.cmd("timeout");
        cmd.args(["8", "/bin/sh", "-c", &installed])
            .env("KUDDE_TEST_USAGE_SAVE", fault);
        streams(with_input(cmd, PAYLOAD), 3, b"draw", b"warning");
        assert!(!d.readings().join(SESSION).exists());
    }
}

#[test]
fn usage_v1_allowlist_all_partial_cases_and_session_validation() {
    let d = Desk::new();
    let installed = d.install(Some(original("cat")));
    let start = epoch();
    streams(d.draw(&installed, PAYLOAD), 0, PAYLOAD, b"");
    let path = d.readings().join(SESSION);
    let data = read(&path);
    let at = data["at"].as_u64().unwrap();
    assert!((start..=epoch()).contains(&at));
    assert_eq!(
        data,
        json!({"v":1,"at":at,"window":1000000,"windows":[
            {"id":"seven_day","used_percent":70,"resets_at":1795500000},
            {"id":"five_hour","used_percent":15,"resets_at":1795208400},
            {"id":"other","used_percent":12.5}
        ]})
    );
    assert_eq!(mode(&path), 0o600);
    for (fields, expected) in [
        (
            r#","context_window":{"context_window_size":200000}"#,
            json!({"v":1,"window":200000}),
        ),
        (
            r#","rate_limits":{"five_hour":{"used_percentage":9,"resets_at":"bad"}}"#,
            json!({"v":1,"windows":[{"id":"five_hour","used_percent":9}]}),
        ),
        ("", json!({"v":1})),
    ] {
        let payload = format!("{{\"session_id\":\"Sample-9\"{fields}}}");
        streams(
            d.draw(&installed, payload.as_bytes()),
            0,
            payload.as_bytes(),
            b"",
        );
        let mut got = read(&path);
        assert!(got.as_object_mut().unwrap().remove("at").unwrap().is_u64());
        assert_eq!(got, expected);
    }
    let invalid = b"{broken \x00\xff";
    streams(d.draw(&installed, invalid), 0, invalid, b"");
    for id in [
        "../../.bashrc".into(),
        "".into(),
        "has_underscore".into(),
        "é".into(),
        "A".repeat(65),
    ] {
        let input = json!({"session_id":id}).to_string();
        streams(
            d.draw(&installed, input.as_bytes()),
            0,
            input.as_bytes(),
            b"",
        );
    }
    assert_eq!(fs::read_dir(d.readings()).unwrap().count(), 1);
    for id in ["-".into(), "A".repeat(64)] {
        let input = json!({"session_id":id}).to_string();
        streams(
            d.draw(&installed, input.as_bytes()),
            0,
            input.as_bytes(),
            b"",
        );
        assert!(d.readings().join(format!("{id}.json")).is_file());
    }
}

#[test]
fn usage_atomic_replacement_idle_throttle_and_pruning() {
    use std::os::unix::fs::MetadataExt;

    let d = Desk::new();
    let installed = d.install(None);
    let reading = d.readings().join(SESSION);
    let aged = |path: &Path, days: u64| {
        let mut file = fs::File::create(path).unwrap();
        file.set_permissions(fs::Permissions::from_mode(0o600))
            .unwrap();
        file.write_all(br#"{"v":1,"at":1}"#).unwrap();
        file.set_modified(SystemTime::now() - Duration::from_secs(days * 86400))
            .unwrap();
    };
    let old = d.readings().join("old.json");
    let yesterday = d.readings().join("yesterday.json");
    aged(&old, 8);
    aged(&yesterday, 1);
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert!(!old.exists());
    assert!(yesterday.exists());
    let first = fs::metadata(&reading).unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert_eq!(
        fs::metadata(&reading).unwrap().modified().unwrap(),
        first.modified().unwrap()
    );
    assert_eq!(fs::metadata(&reading).unwrap().ino(), first.ino());
    let mut changed: Value = serde_json::from_slice(PAYLOAD).unwrap();
    changed["context_window"]["context_window_size"] = json!(42);
    let input = changed.to_string();
    streams(d.draw(&installed, input.as_bytes()), 0, b"", b"");
    assert_eq!(read(&reading)["window"], 42);
    assert_ne!(fs::metadata(&reading).unwrap().ino(), first.ino());
    let mut data = read(&reading);
    data["at"] = json!(epoch() - 61);
    fs::write(&reading, data.to_string()).unwrap();
    streams(d.draw(&installed, input.as_bytes()), 0, b"", b"");
    assert!(read(&reading)["at"].as_u64().unwrap() > data["at"].as_u64().unwrap());
    assert_eq!(fs::read_dir(d.readings()).unwrap().count(), 2);
}

#[cfg(feature = "usage-test-faults")]
#[test]
fn usage_settings_changed_before_the_last_compare_retries_once_on_and_off() {
    // The fault hook rewrites the file just before the first compare (for
    // off the only one; on compares again just before its rename). A write
    // between the last compare and the rename is not caught: design.md,
    // Risks, "A write in the last instant".
    let d = Desk::new();
    let original = r#"{"statusLine":null,"other":0}"#;
    let settings = d.settings();
    for verb in ["on", "off"] {
        for races in [2, 1] {
            fs::write(&settings, original).unwrap();
            if verb == "off" {
                d.on();
            }
            let before = fs::read_to_string(&settings).unwrap();
            let first = before.replace("\"other\":0", "\"other\":1");
            let second = before.replace("\"other\":0", "\"other\":2");
            let mut cmd = d.cli(verb);
            cmd.env("KUDDE_TEST_USAGE_REWRITE_1", &first);
            if races == 2 {
                cmd.env("KUDDE_TEST_USAGE_REWRITE_2", &second);
                desk_message(
                    cmd.output().unwrap(),
                    2,
                    &format!(
                        "Not changed: {} kept changing while kudde-push wrote it. Try again.",
                        settings.display()
                    ),
                );
                assert_eq!(fs::read_to_string(&settings).unwrap(), second);
                assert_eq!(
                    d.backups().exists() && fs::read_dir(d.backups()).unwrap().next().is_some(),
                    verb == "off"
                );
                if verb == "off" {
                    d.off();
                }
            } else if verb == "on" {
                desk_message(cmd.output().unwrap(), 0, &on_message(&settings));
                assert_eq!(read(&settings)["other"], 1);
                d.off();
                assert_eq!(fs::read_to_string(&settings).unwrap(), first);
            } else {
                desk_message(cmd.output().unwrap(), 0, &off_message(&settings));
                assert_eq!(read(&settings)["statusLine"], Value::Null);
                assert_eq!(read(&settings)["other"], 1);
            }
        }
    }
}

#[test]
fn usage_offline_without_core() {
    let d = Desk::new();
    let available = d.cmd("unshare").args(["-rn", "true"]).output();
    let namespaced = available.as_ref().is_ok_and(|out| out.status.success());
    if !namespaced {
        eprintln!("skipped unshare -rn: {available:?}; running with no configured core");
    }
    let installed = d.install(Some(original("echo ready")));
    let out = if namespaced {
        let mut cmd = d.cmd("unshare");
        cmd.args(["-rn", "timeout", "8", "/bin/sh", "-c", &installed]);
        with_input(cmd, PAYLOAD)
    } else {
        d.draw(&installed, PAYLOAD)
    };
    streams(out, 0, b"ready\n", b"");
    assert_eq!(read(d.readings().join(SESSION))["window"], 1_000_000);
}

#[tokio::test(flavor = "multi_thread")]
async fn usage_alert_service_does_not_install_sensor() {
    use herdr_proto::{compat, wire};
    use kudde_push::deliver::{Allowlist, Post};
    use kudde_push::watch::{Settings, Watcher};
    use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
    use tokio::net::UnixListener;

    struct Recorder(tokio::sync::mpsc::UnboundedSender<()>);
    impl Post for Recorder {
        fn post(&mut self, _: &str, _: &str, _: Vec<u8>) -> Result<u16, String> {
            self.0.send(()).unwrap();
            Ok(200)
        }
    }

    let d = Desk::new();
    let before = br#"{"statusLine":{"type":"command","command":"echo desk"}}"#;
    fs::write(d.settings(), before).unwrap();
    let socket = d.home.join("fake-core");
    let listener = match UnixListener::bind(&socket) {
        Ok(listener) => listener,
        Err(error) if error.kind() == std::io::ErrorKind::PermissionDenied => {
            eprintln!("skipped fake core: Unix socket bind denied: {error}");
            return;
        }
        Err(error) => panic!("bind fake core: {error}"),
    };
    let core = tokio::spawn(async move {
        let (client, _) = listener.accept().await.unwrap();
        let (r, mut w) = client.into_split();
        let mut r = BufReader::new(r);
        let mut line = String::new();
        r.read_line(&mut line).await.unwrap();
        let hello: Value = serde_json::from_str(&line).unwrap();
        assert_eq!(hello["method"], "hello");
        let reply = json!({"jsonrpc":"2.0","id":hello["id"],"result":{
            "generation":1,"version":compat::MIN_CORE,"methods":compat::USES
        }});
        w.write_all(format!("Welcome\n{reply}\n").as_bytes())
            .await
            .unwrap();
        while let Some(frame) = wire::read_frame(&mut r).await.unwrap() {
            if frame.channel != 0 || frame.kind != wire::DATA {
                continue;
            }
            let req: Value = serde_json::from_slice(&frame.payload).unwrap();
            let result = match req["method"].as_str().unwrap() {
                "events.subscribe" => json!({"channel":1,"seq":0,"terminals":[]}),
                "doc.get" if req["params"]["name"] == "kudde-push" => json!({"value":{"phones":[{
                    "endpoint":"https://ntfy.example.org/upEXAMPLE",
                    "p256dh":"BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4",
                    "auth":"BTBZMqHH6r4Tts7J_aSIgg",
                    "machine":"workstation","test":"example"
                }]}}),
                "doc.get" => json!({"value":null}),
                "doc.set" => json!({}),
                other => panic!("unexpected RPC {other}"),
            };
            let reply = json!({"jsonrpc":"2.0","id":req["id"],"result":result});
            w.write_all(&wire::encode(0, wire::DATA, reply.to_string().as_bytes()))
                .await
                .unwrap();
        }
    });
    let (posts, mut observed) = tokio::sync::mpsc::unbounded_channel();
    let state_file = d.home.join("state.json");
    let service = tokio::spawn(async move {
        Watcher::new(
            Settings {
                socket,
                allow: Allowlist::parse(&["https://ntfy.example.org".into()]).unwrap(),
                token: "example".into(),
                grace_ms: 10,
                state_file,
            },
            Box::new(Recorder(posts)),
        )
        .connection()
        .await
        .unwrap();
    });
    tokio::time::timeout(Duration::from_secs(3), observed.recv())
        .await
        .expect("test alert")
        .expect("post recorder");
    assert_eq!(fs::read(d.settings()).unwrap(), before);
    assert!(!d.backups().exists());
    assert!(!d.readings().exists());
    service.abort();
    core.abort();
}

fn aged_file(path: &Path, bytes: &[u8], days: u64) {
    // The sensor writes its readings 600.
    let mut file = fs::File::create(path).unwrap();
    file.set_permissions(fs::Permissions::from_mode(0o600))
        .unwrap();
    file.write_all(bytes).unwrap();
    file.set_modified(SystemTime::now() - Duration::from_secs(days * 86400))
        .unwrap();
}

fn mkfifo(d: &Desk, path: &Path) {
    assert!(d.cmd("mkfifo").arg(path).status().unwrap().success());
}

fn missing_message(d: &Desk, keep: &Path) -> String {
    format!(
        "Not changed: the earlier status line kept in {} is missing or unreadable, so it cannot be put back. Change statusLine in {} by hand.",
        keep.display(),
        d.settings().display()
    )
}

#[test]
fn usage_kept_original_must_be_a_private_plain_file() {
    let d = Desk::new();
    let installed = d.install(Some(original("printf kept")));
    let keep = d.backup();
    let reading = d.readings().join(SESSION);
    let aside = d.home.join("aside.json");
    let settings = fs::read(d.settings()).unwrap();
    let draws = |shown: &[u8], saved: bool| {
        let _ = fs::remove_file(&reading);
        streams(d.draw(&installed, PAYLOAD), 0, shown, b"");
        assert_eq!(reading.exists(), saved);
    };
    draws(b"kept", true);

    // A link to an identical private copy is not the kept file: the draw
    // runs nothing and saves nothing, off and status call it missing.
    let copy = d.home.join("copy.json");
    fs::copy(&keep, &copy).unwrap();
    fs::set_permissions(&copy, fs::Permissions::from_mode(0o600)).unwrap();
    fs::rename(&keep, &aside).unwrap();
    symlink(&copy, &keep).unwrap();
    draws(b"", false);
    desk_message(d.run("off"), 2, &missing_message(&d, &keep));
    assert_eq!(fs::read(d.settings()).unwrap(), settings);
    desk_message(
        d.run("status"),
        0,
        &format!(
            "on: {}, but the kept status line {} is missing. kudde-push usage off cannot put it back.",
            d.settings().display(),
            keep.display()
        ),
    );
    fs::remove_file(&keep).unwrap();
    fs::rename(&aside, &keep).unwrap();
    draws(b"kept", true);

    // Writable by others, or in a folder others can write to.
    fs::set_permissions(&keep, fs::Permissions::from_mode(0o620)).unwrap();
    draws(b"", false);
    fs::set_permissions(&keep, fs::Permissions::from_mode(0o600)).unwrap();
    fs::set_permissions(d.backups(), fs::Permissions::from_mode(0o770)).unwrap();
    draws(b"", false);
    fs::set_permissions(d.backups(), fs::Permissions::from_mode(0o700)).unwrap();
    draws(b"kept", true);

    // A FIFO in its place does not hang the draw (timeout 8 gives 124).
    fs::rename(&keep, &aside).unwrap();
    mkfifo(&d, &keep);
    draws(b"", false);
    desk_message(d.run("off"), 2, &missing_message(&d, &keep));
    fs::remove_file(&keep).unwrap();
    fs::rename(&aside, &keep).unwrap();
    d.off();
}

#[test]
fn usage_readings_folder_holds_only_what_the_sensor_wrote() {
    let d = Desk::new();
    let reading = d.readings().join(SESSION);

    // A draw left over after off saves nothing, even into a folder made since.
    let installed = d.install(None);
    d.off();
    fs::create_dir_all(d.readings()).unwrap();
    fs::set_permissions(d.readings(), fs::Permissions::from_mode(0o700)).unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert!(!reading.exists());

    // on keeps a folder it finds; pruning and off remove only readings.
    let notes = d.readings().join("notes.json");
    let hello = d.readings().join("Hello.json");
    let old = d.readings().join("Old-1.json");
    aged_file(&notes, br#"{"mine":true}"#, 8);
    aged_file(&hello, b"hello", 8);
    let installed = d.install(None);
    aged_file(&old, br#"{"v":1,"at":1,"window":5}"#, 8);
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert!(reading.exists());
    assert!(!old.exists());
    assert!(notes.exists() && hello.exists());
    d.off();
    assert!(!reading.exists());
    assert_eq!(fs::read(&notes).unwrap(), br#"{"mine":true}"#);
    assert_eq!(fs::read(&hello).unwrap(), b"hello");
    fs::remove_dir_all(d.readings()).unwrap();

    // A linked readings folder: on refuses it, a draw never writes through it.
    let elsewhere = d.home.join("elsewhere");
    fs::create_dir(&elsewhere).unwrap();
    fs::set_permissions(&elsewhere, fs::Permissions::from_mode(0o755)).unwrap();
    let foreign = elsewhere.join("Foreign-1.json");
    aged_file(&foreign, br#"{"v":1,"at":1}"#, 8);
    symlink(&elsewhere, d.readings()).unwrap();
    fs::write(d.settings(), "{}").unwrap();
    desk_message(
        d.run("on"),
        2,
        &format!(
            "Not changed: {}: {} is a link or not a folder.",
            d.settings().display(),
            d.readings().display()
        ),
    );
    assert_eq!(fs::read_to_string(d.settings()).unwrap(), "{}");
    assert_eq!(fs::read_dir(d.backups()).unwrap().count(), 0);
    fs::remove_file(d.readings()).unwrap();
    let installed = d.install(None);
    fs::remove_dir_all(d.readings()).unwrap();
    symlink(&elsewhere, d.readings()).unwrap();
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert_eq!(fs::read_dir(&elsewhere).unwrap().count(), 1);
    assert!(foreign.exists());
    assert_eq!(mode(&elsewhere), 0o755);
    fs::remove_file(d.readings()).unwrap();
    d.off();
}

#[test]
fn usage_a_fifo_reading_does_not_hang_the_draw() {
    let d = Desk::new();
    let installed = d.install(Some(original("printf kept")));
    let reading = d.readings().join(SESSION);
    mkfifo(&d, &reading);
    streams(d.draw(&installed, PAYLOAD), 0, b"kept", b"");
    // Not a reading, so not replaced either (review 156).
    use std::os::unix::fs::FileTypeExt;
    assert!(
        fs::symlink_metadata(&reading)
            .unwrap()
            .file_type()
            .is_fifo()
    );
}

#[test]
fn usage_a_reading_never_replaces_a_file_it_did_not_write() {
    // Astra (156, high): session id `notes` renamed its reading over notes.json.
    let d = Desk::new();
    let installed = d.install(None);
    let notes = d.readings().join("notes.json");
    aged_file(&notes, b"my own notes", 0);
    let input =
        json!({"session_id":"notes","context_window":{"context_window_size":5}}).to_string();
    streams(d.draw(&installed, input.as_bytes()), 0, b"", b"");
    assert_eq!(fs::read(&notes).unwrap(), b"my own notes");
    // A file without the `at` every reading has is not one.
    let bare = d.readings().join("Old-2.json");
    aged_file(&bare, br#"{"v":1}"#, 8);
    streams(d.draw(&installed, PAYLOAD), 0, b"", b"");
    assert!(bare.exists());
    // A temporary name the sensor never makes stays through off.
    let odd = d.readings().join(".kudde-usage-notes.tmp");
    aged_file(&odd, b"x", 0);
    d.off();
    assert!(odd.exists() && notes.exists() && bare.exists());
}

#[test]
fn usage_a_draw_in_flight_saves_nothing_once_off_returns() {
    // Astra (156, high): a draw that loaded its kept file before off wrote after it.
    let d = Desk::new();
    let alternate = d.home.join("alternate");
    fs::create_dir(&alternate).unwrap();
    fs::write(alternate.join("settings.json"), "{}").unwrap();
    assert!(
        d.cli("on")
            .env("CLAUDE_CONFIG_DIR", &alternate)
            .status()
            .unwrap()
            .success()
    );
    let started = d.home.join("started");
    let installed = d.install(Some(original(&format!(
        "touch '{}'; cat >/dev/null",
        started.display()
    ))));
    let mut child = d
        .cmd("timeout")
        .args(["8", "/bin/sh", "-c", &installed])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    for _ in 0..500 {
        if started.exists() {
            break;
        }
        std::thread::sleep(Duration::from_millis(10));
    }
    assert!(started.exists(), "the draw never started its original");
    d.off();
    let mut stdin = child.stdin.take().unwrap();
    stdin.write_all(PAYLOAD).unwrap();
    drop(stdin);
    streams(child.wait_with_output().unwrap(), 0, b"", b"");
    assert!(!d.readings().join(SESSION).exists());
    assert!(d.readings().exists(), "the other profile keeps the folder");
}

#[test]
fn usage_a_too_large_status_line_is_not_kept() {
    // Astra (156, high): on kept a file its own draw and off then refused.
    let d = Desk::new();
    let settings = d.settings();
    let entry = json!({"type":"command","command":"printf kept","note":"x".repeat(1024 * 1024)});
    fs::write(&settings, json!({"statusLine": entry}).to_string()).unwrap();
    let before = fs::read(&settings).unwrap();
    desk_message(
        d.run("on"),
        2,
        &format!(
            "Not changed: {}: the status line is too large to keep.",
            settings.display()
        ),
    );
    assert_eq!(fs::read(&settings).unwrap(), before);
    assert_eq!(fs::read_dir(d.backups()).unwrap().count(), 0);
}

#[test]
fn usage_desk_commands_refuse_a_kept_folder_that_is_no_folder() {
    // Astra (156, medium): off opened a FIFO in the kept folder's place to lock it.
    let d = Desk::new();
    fs::write(d.settings(), "{}").unwrap();
    fs::create_dir_all(d.backups().parent().unwrap()).unwrap();
    mkfifo(&d, &d.backups());
    let mut cmd = d.cmd("timeout");
    cmd.args(["8"]).arg(&d.bin).args(["usage", "off"]);
    desk_message(
        cmd.output().unwrap(),
        2,
        &format!(
            "Not changed: {}: {} is a link or not a folder.",
            d.settings().display(),
            d.backups().display()
        ),
    );
}

#[cfg(feature = "usage-test-faults")]
#[test]
fn usage_a_settings_file_replaced_during_the_last_read_retries() {
    // Astra (156): a replacement while the final read ran passed the compare,
    // which read the old open file.
    let d = Desk::new();
    let settings = d.settings();
    for verb in ["on", "off"] {
        fs::write(&settings, r#"{"statusLine":null,"other":0}"#).unwrap();
        if verb == "off" {
            d.on();
        }
        let first = fs::read_to_string(&settings)
            .unwrap()
            .replace("\"other\":0", "\"other\":1");
        let out = d
            .cli(verb)
            .env("KUDDE_TEST_USAGE_REPLACE_IN_READ", &first)
            .output()
            .unwrap();
        if verb == "on" {
            desk_message(out, 0, &on_message(&settings));
            assert_eq!(read(&settings)["other"], 1);
            d.off();
        } else {
            desk_message(out, 0, &off_message(&settings));
            assert_eq!(read(&settings)["other"], 1);
            assert_eq!(read(&settings)["statusLine"], Value::Null);
        }
    }
}

#[test]
fn usage_reading_fits_the_phone_read() {
    let d = Desk::new();
    let installed = d.install(None);
    let mut limits = serde_json::Map::new();
    // Unusable members first (keys sort): they must not take the 8 places.
    for n in 0..8 {
        limits.insert(format!("bad{n}"), json!({"used_percentage": "x"}));
    }
    limits.insert("x".repeat(65), json!({"used_percentage": 1}));
    limits.insert("has space".into(), json!({"used_percentage": 1}));
    for n in 0..40 {
        limits.insert(
            format!("w{n:02}-{}", "y".repeat(56)),
            json!({"used_percentage": n, "resets_at": 1795500000}),
        );
    }
    let input = json!({"session_id": "Sample-9", "rate_limits": limits}).to_string();
    streams(d.draw(&installed, input.as_bytes()), 0, b"", b"");
    let bytes = fs::read(d.readings().join(SESSION)).unwrap();
    assert!(bytes.len() <= 4096, "{} bytes", bytes.len());
    let windows = read(d.readings().join(SESSION))["windows"].clone();
    let ids: Vec<_> = windows
        .as_array()
        .unwrap()
        .iter()
        .map(|w| w["id"].as_str().unwrap().to_owned())
        .collect();
    let expected: Vec<_> = (0..8)
        .map(|n| format!("w{n:02}-{}", "y".repeat(56)))
        .collect();
    assert_eq!(ids, expected);
}

#[test]
fn usage_recognises_only_the_command_it_wrote() {
    let d = Desk::new();
    let installed = d.install(Some(original("printf kept")));
    let keep = d.backup();
    let settings = d.settings();
    let with_command = |command: &str| {
        let mut data = read(&settings);
        data["statusLine"]["command"] = json!(command);
        fs::write(&settings, data.to_string()).unwrap();
    };

    // Without its kept file the command draws nothing: status says so, on repairs it.
    let bare = installed.split(" --original").next().unwrap().to_owned();
    with_command(&bare);
    desk_message(
        d.run("status"),
        0,
        &format!(
            "on: {}, but its command is not the one kudde-push usage on writes. Run kudde-push usage on to repair it.",
            settings.display()
        ),
    );
    desk_message(
        d.run("on"),
        0,
        &format!(
            "Usage sensor on for {}, now run from {}.",
            settings.display(),
            d.bin.display()
        ),
    );
    assert_eq!(command(&settings), installed);

    // A line added by hand after a comment is the person's, not the sensor's.
    with_command(&format!("{installed} # note\nprintf mine"));
    desk_message(
        d.run("off"),
        2,
        &format!(
            "Not changed: the status line in {} is no longer the sensor. Your earlier status line is kept in {}.",
            settings.display(),
            keep.display()
        ),
    );
    assert!(command(&settings).ends_with("printf mine"));

    // A private copy named by the command while the expected kept file is
    // gone: off looks for the expected one, so status says it is missing.
    let copy = d.backups().join("statusline-copy.json");
    fs::copy(&keep, &copy).unwrap();
    fs::set_permissions(&copy, fs::Permissions::from_mode(0o600)).unwrap();
    fs::rename(&keep, d.home.join("aside.json")).unwrap();
    with_command(&installed.replace(keep.to_str().unwrap(), copy.to_str().unwrap()));
    desk_message(
        d.run("status"),
        0,
        &format!(
            "on: {}, but the kept status line {} is missing. kudde-push usage off cannot put it back.",
            settings.display(),
            keep.display()
        ),
    );
    fs::remove_file(&copy).unwrap();
    fs::rename(d.home.join("aside.json"), &keep).unwrap();

    // The sensor run through exec is still the sensor.
    with_command(&format!("exec {installed}"));
    desk_message(d.run("status"), 0, &format!("on: {}", settings.display()));
    d.off();
    assert_eq!(read(&settings)["statusLine"], original("printf kept"));
}

#[test]
fn usage_off_takes_the_readings_lock_before_it_puts_the_status_line_back() {
    // Astra (160, F3): off restored the settings before it held the lock a
    // draw saves under, so a draw past its check could still write after off.
    let d = Desk::new();
    let installed = d.install(Some(original("printf kept")));
    let held = fs::File::open(d.readings()).unwrap();
    held.lock().unwrap();
    let mut cmd = d.cmd("timeout");
    cmd.args(["8"]).arg(&d.bin).args(["usage", "off"]);
    let child = cmd
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    std::thread::sleep(Duration::from_millis(500));
    assert_eq!(
        command(&d.settings()),
        installed,
        "off put the status line back while a draw held the readings lock"
    );
    drop(held);
    desk_message(
        child.wait_with_output().unwrap(),
        0,
        &off_message(&d.settings()),
    );
    assert_eq!(read(d.settings())["statusLine"], original("printf kept"));
}

#[test]
fn usage_off_changes_nothing_when_the_readings_folder_cannot_be_locked() {
    // Astra (160, F3): off ignored a failed open or lock of the readings
    // folder, then restored, removed the kept file and reported success.
    let d = Desk::new();
    d.install(Some(original("printf kept")));
    let keep = d.backup();
    let before = fs::read(d.settings()).unwrap();
    fs::set_permissions(d.readings(), fs::Permissions::from_mode(0o300)).unwrap();
    let out = d.run("off");
    // Before the fix off went on and removed the folder, so this may find none.
    let _ = fs::set_permissions(d.readings(), fs::Permissions::from_mode(0o700));
    desk_message(
        out,
        2,
        &format!(
            "Not changed: {}: {} cannot be locked: Permission denied (os error 13)",
            d.settings().display(),
            d.readings().display()
        ),
    );
    assert_eq!(fs::read(d.settings()).unwrap(), before);
    assert!(keep.exists());
    d.off();
    assert_eq!(read(d.settings())["statusLine"], original("printf kept"));
}

#[test]
fn usage_status_wants_the_kept_file_spelled_as_on_writes_it() {
    // Astra (160, F4): status compared paths, which ignore a trailing `/`, so
    // it said on while every draw failed to open the kept file.
    let d = Desk::new();
    let installed = d.install(Some(original("printf kept")));
    let keep = d.backup();
    let settings = d.settings();
    desk_message(d.run("status"), 0, &format!("on: {}", settings.display()));
    let keep_text = keep.to_str().unwrap();
    let parent = keep.parent().unwrap().to_str().unwrap();
    let name = keep.file_name().unwrap().to_str().unwrap();
    for spelling in [format!("{keep_text}/"), format!("{parent}//{name}")] {
        let mut data = read(&settings);
        data["statusLine"]["command"] = json!(installed.replace(keep_text, &spelling));
        fs::write(&settings, data.to_string()).unwrap();
        desk_message(
            d.run("status"),
            0,
            &format!(
                "on: {}, but its command is not the one kudde-push usage on writes. Run kudde-push usage on to repair it.",
                settings.display()
            ),
        );
    }
}

#[cfg(feature = "usage-test-faults")]
#[test]
fn usage_off_changes_nothing_when_the_readings_folder_cannot_be_looked_up() {
    // Astra (174, F3 remainder): any lookup error counted as "no folder", so
    // off skipped the lock, restored, removed the kept file and said so.
    let d = Desk::new();
    d.install(Some(original("printf kept")));
    let keep = d.backup();
    let before = fs::read(d.settings()).unwrap();
    let out = d
        .cli("off")
        .env("KUDDE_TEST_USAGE_READINGS_LOOKUP", "error")
        .output()
        .unwrap();
    desk_message(
        out,
        2,
        &format!(
            "Not changed: {}: {} cannot be locked: injected readings lookup error",
            d.settings().display(),
            d.readings().display()
        ),
    );
    assert_eq!(fs::read(d.settings()).unwrap(), before);
    assert!(keep.exists());
    assert!(d.readings().exists());
    d.off();
}

#[test]
fn usage_sensor_code_holds_no_network_or_core_call() {
    // Task 3.1: besides the unshare run above, which some hosts skip, the
    // sensor's module may not reach for a socket, an HTTP client or the core.
    let source = include_str!("../src/usage.rs");
    for call in [
        "std::net",
        "TcpStream",
        "UdpSocket",
        "UnixStream",
        "UnixDatagram",
        "tokio",
        "ureq",
        "herdr_proto",
        "kudde_push::",
        "crate::",
    ] {
        assert!(!source.contains(call), "usage.rs mentions {call}");
    }
}

#[cfg(feature = "usage-test-faults")]
#[test]
fn usage_a_settings_file_rewritten_in_place_during_the_last_read_retries() {
    // An editor that writes the file in place, after the last read took its
    // bytes, leaves the same file and the bytes read equal to the first read:
    // only its size and times show the edit, which the rename would lose.
    let d = Desk::new();
    let settings = d.settings();
    for verb in ["on", "off"] {
        fs::write(&settings, r#"{"statusLine":null,"other":0}"#).unwrap();
        if verb == "off" {
            d.on();
        }
        let edited = fs::read_to_string(&settings)
            .unwrap()
            .replace("\"other\":0", "\"other\":10");
        let out = d
            .cli(verb)
            .env("KUDDE_TEST_USAGE_REWRITE_IN_READ", &edited)
            .output()
            .unwrap();
        if verb == "on" {
            desk_message(out, 0, &on_message(&settings));
            assert_eq!(read(&settings)["other"], 10);
            d.off();
        } else {
            desk_message(out, 0, &off_message(&settings));
            assert_eq!(read(&settings)["other"], 10);
            assert_eq!(read(&settings)["statusLine"], Value::Null);
        }
    }
}

#[test]
fn usage_a_held_readings_lock_does_not_hold_up_the_draw() {
    // Whoever holds the readings folder's lock, the draw ends with the
    // original's output and status; it skips that reading instead of waiting.
    let d = Desk::new();
    let installed = d.install(Some(original("printf drawn; exit 3")));
    let held = fs::File::open(d.readings()).unwrap();
    held.lock().unwrap();
    let started = std::time::Instant::now();
    streams(d.draw(&installed, PAYLOAD), 3, b"drawn", b"");
    assert!(
        started.elapsed() < Duration::from_secs(4),
        "the draw waited for the lock"
    );
    assert!(!d.readings().join(SESSION).exists());
    drop(held);
    streams(d.draw(&installed, PAYLOAD), 3, b"drawn", b"");
    assert!(d.readings().join(SESSION).exists());
}
