//! Files the agent sends with Claude Code's SendUserFile (sent-files spec,
//! "Files the agent sends show in the chat"). The records are shaped as the
//! probed logs (design, "What the log holds"); names and paths are invented.

use kudde_chat::sent::{Display, Kind, SentFile};
use kudde_chat::{Agent, Health, Item, Parser};
use serde_json::{Value, json};

fn line(v: Value) -> String {
    v.to_string()
}

fn said(id: &str, text: &str) -> String {
    line(json!({"type":"assistant","sessionId":"s","message":{
        "id": format!("m-{id}"), "role":"assistant",
        "content":[{"type":"text","text":text}]}}))
}

fn bash(id: &str, cmd: &str) -> String {
    line(json!({"type":"assistant","sessionId":"s","message":{
        "id": format!("m-{id}"), "role":"assistant",
        "content":[{"type":"tool_use","id":id,"name":"Bash","input":{"command":cmd}}]}}))
}

fn bash_result(id: &str, out: &str) -> String {
    line(
        json!({"type":"user","sessionId":"s","message":{"role":"user",
        "content":[{"type":"tool_result","tool_use_id":id,"content":out}]}}),
    )
}

/// The assistant record's call; `display` left out when `None` (older logs).
fn send(id: &str, files: &[&str], caption: &str, display: Option<&str>) -> String {
    let mut input = json!({"files": files, "caption": caption, "status": "normal"});
    if let Some(d) = display {
        input["display"] = json!(d);
    }
    line(json!({"type":"assistant","sessionId":"s","message":{
        "id": format!("m-{id}"), "role":"assistant",
        "content":[{"type":"tool_use","id":id,"name":"SendUserFile","input":input}]}}))
}

/// The user record with the result and its sibling `toolUseResult`
/// (`None`: a record without one).
fn sent(id: &str, text: &str, result: Option<Value>) -> String {
    let mut v = json!({"type":"user","sessionId":"s","message":{"role":"user",
        "content":[{"type":"tool_result","tool_use_id":id,
            "content":[{"type":"text","text":text}]}]}});
    if let Some(r) = result {
        v["toolUseResult"] = r;
    }
    line(v)
}

fn attachment(path: &str, size: u64, media_type: &str, uuid: &str) -> Value {
    json!({"path": path, "size": size, "isImage": media_type.starts_with("image/"),
        "media_type": media_type, "pathValidated": true, "file_uuid": uuid})
}

fn parse(lines: &[String]) -> Parser {
    let mut p = Parser::new(Agent::Claude);
    for l in lines {
        p.feed(&format!("{l}\n"));
    }
    p
}

/// The rows the view shows, as short strings.
fn shown(p: &Parser) -> Vec<String> {
    p.items()
        .iter()
        .filter(|i| i.is_shown())
        .map(|i| match i {
            Item::Assistant { text } => format!("said {text}"),
            Item::Tools { calls } => format!(
                "tools {}",
                calls
                    .iter()
                    .map(|c| c.name.as_str())
                    .collect::<Vec<_>>()
                    .join(",")
            ),
            Item::SentFiles { caption, files, .. } => format!("files {caption} {}", files.len()),
            other => format!("{other:?}"),
        })
        .collect()
}

fn the_item(p: &Parser) -> (&str, Display, &[SentFile], bool) {
    let found: Vec<_> = p
        .items()
        .iter()
        .filter_map(|i| match i {
            Item::SentFiles {
                caption,
                display,
                files,
                done,
            } => Some((caption.as_str(), *display, files.as_slice(), *done)),
            _ => None,
        })
        .collect();
    assert_eq!(found.len(), 1, "one item per call: {:?}", p.items());
    found[0]
}

const PNG: &str = "/srv/work/website/shots/before.png";
const MP4: &str = "/tmp/clip.mp4";

#[test]
fn a_screenshot_and_a_clip_show_as_one_item_where_the_call_happened() {
    let lines = vec![
        said("a", "Recording the change now."),
        send("toolu_1", &[PNG, MP4], "Before and after", Some("render")),
        sent(
            "toolu_1",
            "2 files delivered to user.",
            Some(
                json!({"caption":"Before and after","display":"render","attachments":[
                    attachment(PNG, 48_213, "image/png", "6f1c2a40-0000-4000-8000-000000000001"),
                    attachment(MP4, 4_812_345, "video/mp4", "6f1c2a40-0000-4000-8000-000000000002"),
                ]}),
            ),
        ),
        said("b", "Done."),
    ];
    let p = parse(&lines);
    assert_eq!(
        shown(&p),
        [
            "said Recording the change now.",
            "files Before and after 2",
            "said Done."
        ]
    );
    let (caption, display, files, done) = the_item(&p);
    assert_eq!(caption, "Before and after");
    assert_eq!(display, Display::Render);
    assert!(done);
    assert_eq!(
        files,
        [
            SentFile {
                path: PNG.into(),
                name: "before.png".into(),
                size: Some(48_213),
                media_type: Some("image/png".into()),
                delivered: true,
                file_id: Some("6f1c2a40-0000-4000-8000-000000000001".into()),
            },
            SentFile {
                path: MP4.into(),
                name: "clip.mp4".into(),
                size: Some(4_812_345),
                media_type: Some("video/mp4".into()),
                delivered: true,
                file_id: Some("6f1c2a40-0000-4000-8000-000000000002".into()),
            },
        ]
    );
    assert_eq!(files[0].kind(), Kind::Image);
    assert_eq!(files[1].kind(), Kind::Video);
    assert_eq!(p.health(), Health::Ok);
}

#[test]
fn the_item_is_never_a_tool_row() {
    let lines = vec![
        send("toolu_1", &[PNG], "", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"","display":"render","attachments":[
                attachment(PNG, 10, "image/png", "u-1")]})),
        ),
    ];
    let p = parse(&lines);
    assert!(
        !p.items().iter().any(|i| matches!(i, Item::Tools { .. })),
        "{:?}",
        p.items()
    );
    assert_eq!(shown(&p), ["files  1"]);
}

#[test]
fn the_item_keeps_attach_and_a_missing_display() {
    let attach = parse(&[
        send("toolu_1", &[PNG], "As files", Some("attach")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(
                json!({"caption":"As files","display":"attach","attachments":[
                attachment(PNG, 10, "image/png", "u-1")]}),
            ),
        ),
    ]);
    assert_eq!(the_item(&attach).1, Display::Attach);
    // An older Claude Code writes no display in the call or the result.
    let older = parse(&[
        send("toolu_1", &[PNG], "Older", None),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Older","attachments":[
                attachment(PNG, 10, "image/png", "u-1")]})),
        ),
    ]);
    assert_eq!(the_item(&older).1, Display::Missing);
}

#[test]
fn a_file_over_the_limit_is_not_delivered_and_has_no_id() {
    let zip = "/srv/work/website/dist/site.zip";
    let p = parse(&[
        send("toolu_1", &[PNG, zip], "Build output", Some("attach")),
        sent(
            "toolu_1",
            "1 file delivered to user. 1 file could not be sent.",
            Some(
                json!({"caption":"Build output","display":"attach","attachments":[
                    attachment(PNG, 10, "image/png", "u-1"),
                    {"path": zip, "size": 58_000_000u64, "isImage": false,
                     "media_type": "application/zip", "pathValidated": true,
                     "upload_error": "File exceeds the 30 MiB limit",
                     "upload_error_code": "file_too_large"},
                ]}),
            ),
        ),
    ]);
    let (_, _, files, _) = the_item(&p);
    assert!(files[0].delivered);
    assert_eq!(
        files[1],
        SentFile {
            path: zip.into(),
            name: "site.zip".into(),
            size: Some(58_000_000),
            media_type: Some("application/zip".into()),
            delivered: false,
            file_id: None,
        }
    );
    assert_eq!(files[1].kind(), Kind::Other);
}

#[test]
fn a_missing_media_type_comes_from_the_extension() {
    let apk = "/srv/work/api/build/app-release.apk";
    let notes = "/srv/work/docs/notes.md";
    let blob = "/tmp/blob.bin";
    let p = parse(&[
        send("toolu_1", &[apk, notes, blob], "", Some("attach")),
        sent(
            "toolu_1",
            "3 files delivered to user.",
            Some(json!({"caption":"","display":"attach","attachments":[
                {"path": apk, "size": 2_048u64, "isImage": false,
                 "pathValidated": true, "file_uuid": "u-1"},
                {"path": notes, "size": 300u64, "isImage": false,
                 "pathValidated": true, "file_uuid": "u-2"},
                {"path": blob, "size": 1u64, "isImage": false,
                 "pathValidated": true, "file_uuid": "u-3"},
            ]})),
        ),
    ]);
    let (_, _, files, _) = the_item(&p);
    assert_eq!(
        files[0].media_type.as_deref(),
        Some("application/vnd.android.package-archive")
    );
    assert_eq!(files[1].media_type.as_deref(), Some("text/markdown"));
    assert_eq!(files[1].kind(), Kind::Markdown);
    assert_eq!(files[2].media_type, None);
    assert_eq!(files[2].kind(), Kind::Other);
}

#[test]
fn a_result_without_its_structured_part_falls_back_to_the_call() {
    let notes = "/srv/work/docs/notes.md";
    let p = parse(&[
        send(
            "toolu_1",
            &[PNG, MP4, notes],
            "Three things",
            Some("render"),
        ),
        sent("toolu_1", "3 files delivered to user.", None),
    ]);
    let (caption, display, files, done) = the_item(&p);
    assert_eq!(caption, "Three things");
    assert_eq!(display, Display::Render);
    assert!(done);
    let got: Vec<_> = files
        .iter()
        .map(|f| {
            (
                f.name.as_str(),
                f.size,
                f.media_type.as_deref(),
                f.delivered,
                f.file_id.clone(),
                f.kind(),
            )
        })
        .collect();
    assert_eq!(
        got,
        [
            (
                "before.png",
                None,
                Some("image/png"),
                true,
                None,
                Kind::Image
            ),
            ("clip.mp4", None, Some("video/mp4"), true, None, Kind::Video),
            (
                "notes.md",
                None,
                Some("text/markdown"),
                true,
                None,
                Kind::Markdown
            ),
        ]
    );
}

#[test]
fn a_malformed_structured_part_falls_back_to_the_call() {
    for bad in [
        json!("Error: something the harness wrote"),
        json!({"caption":"x","attachments":"not a list"}),
        json!({"caption":"x","attachments":[{"size": 3}]}),
    ] {
        let p = parse(&[
            send("toolu_1", &[PNG], "Shot", Some("render")),
            sent("toolu_1", "1 file delivered to user.", Some(bad.clone())),
        ]);
        let (caption, _, files, done) = the_item(&p);
        assert!(done, "{bad}");
        assert_eq!(caption, "Shot", "{bad}");
        assert_eq!(files.len(), 1, "{bad}");
        assert_eq!(files[0].path, PNG, "{bad}");
        assert_eq!(files[0].size, None, "{bad}");
        assert_eq!(files[0].media_type.as_deref(), Some("image/png"), "{bad}");
    }
}

#[test]
fn a_failed_call_delivered_nothing() {
    let p = parse(&[
        send("toolu_1", &[PNG], "Shot", Some("render")),
        line(
            json!({"type":"user","sessionId":"s","message":{"role":"user",
            "content":[{"type":"tool_result","tool_use_id":"toolu_1","is_error":true,
                "content":"File does not exist."}]},
            "toolUseResult":"Error: File does not exist."}),
        ),
    ]);
    let (_, _, files, done) = the_item(&p);
    assert!(done);
    assert!(files.iter().all(|f| !f.delivered), "{files:?}");
    assert!(shown(&p).iter().all(|r| !r.starts_with("tools")));
}

#[test]
fn a_call_without_a_result_shows_nothing_yet() {
    let p = parse(&[
        said("a", "Sending it."),
        send("toolu_1", &[PNG], "Shot", Some("render")),
    ]);
    assert_eq!(shown(&p), ["said Sending it."]);
    assert!(!p.items().iter().any(|i| matches!(i, Item::Tools { .. })));
}

#[test]
fn the_item_splits_the_tool_calls_around_it_and_records_both_lines() {
    let lines = vec![
        bash("toolu_a", "ls"),
        bash_result("toolu_a", "ok"),
        send("toolu_1", &[PNG], "Shot", Some("render")),
        bash("toolu_b", "pwd"),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment(PNG, 10, "image/png", "u-1")]})),
        ),
        bash_result("toolu_b", "ok"),
    ];
    let p = parse(&lines);
    assert_eq!(shown(&p), ["tools Bash", "files Shot 1", "tools Bash"]);
    let mut at = Vec::new();
    let mut pos = 0u64;
    for l in &lines {
        at.push(pos);
        pos += l.len() as u64 + 1;
    }
    let i = p
        .items()
        .iter()
        .position(|i| matches!(i, Item::SentFiles { .. }))
        .unwrap();
    assert_eq!(p.sources()[i], vec![at[2], at[4]]);
    assert_eq!(p.first_keys()[i], (at[2], 0));
}

#[test]
fn a_read_from_the_result_alone_shows_nothing() {
    // A read that starts after the call (the tail's window) sees a result
    // with no call to place it at.
    let p = parse(&[sent(
        "toolu_1",
        "1 file delivered to user.",
        Some(json!({"caption":"Shot","display":"render","attachments":[
            attachment(PNG, 10, "image/png", "u-1")]})),
    )]);
    assert!(shown(&p).is_empty(), "{:?}", p.items());
}

// ---- Fix round 245: the result must name the call's files.

/// [`send`] with the record's working folder, as Claude Code writes it.
fn send_in(cwd: &str, id: &str, files: &[&str], caption: &str) -> String {
    let mut v: Value = serde_json::from_str(&send(id, files, caption, Some("render"))).unwrap();
    v["cwd"] = json!(cwd);
    line(v)
}

#[test]
fn a_result_path_the_call_did_not_name_is_not_delivered() {
    let other = "/srv/work/api/secrets.png";
    let p = parse(&[
        send("toolu_1", &[PNG, MP4], "Before and after", Some("render")),
        sent(
            "toolu_1",
            "2 files delivered to user.",
            Some(
                json!({"caption":"Before and after","display":"render","attachments":[
                attachment(PNG, 10, "image/png", "u-1"),
                attachment(other, 20, "image/png", "u-2")]}),
            ),
        ),
    ]);
    let (_, _, files, _) = the_item(&p);
    let got: Vec<_> = files
        .iter()
        .map(|f| (f.path.as_str(), f.delivered))
        .collect();
    assert_eq!(got, [(PNG, true), (other, false)]);
}

#[test]
fn a_path_claude_code_did_not_validate_is_not_delivered() {
    let p = parse(&[
        send("toolu_1", &[PNG], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                {"path": PNG, "size": 10u64, "isImage": true, "media_type": "image/png",
                 "pathValidated": false, "file_uuid": "u-1"}]})),
        ),
    ]);
    assert!(!the_item(&p).2[0].delivered);
}

#[test]
fn a_relative_call_path_matches_the_result_resolved_in_the_working_folder() {
    // Claude Code resolves a relative path against the session's folder.
    let p = parse(&[
        send_in(
            "/srv/work/website",
            "toolu_1",
            &["shots/before.png", "./dist/site.zip"],
            "Build",
        ),
        sent(
            "toolu_1",
            "2 files delivered to user.",
            Some(json!({"caption":"Build","display":"render","attachments":[
                attachment("/srv/work/website/shots/before.png", 10, "image/png", "u-1"),
                attachment("/srv/work/website/dist/site.zip", 20, "application/zip", "u-2")]})),
        ),
    ]);
    let (_, _, files, _) = the_item(&p);
    assert!(files.iter().all(|f| f.delivered), "{files:?}");
    assert_eq!(files[0].path, "/srv/work/website/shots/before.png");
}

#[test]
fn a_relative_call_path_without_a_result_list_is_fetched_from_the_working_folder() {
    let p = parse(&[
        send_in(
            "/srv/work/website",
            "toolu_1",
            &["shots/before.png"],
            "Shot",
        ),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    let (_, _, files, _) = the_item(&p);
    assert_eq!(files[0].path, "/srv/work/website/shots/before.png");
    assert_eq!(files[0].name, "before.png");
}

#[test]
fn a_path_sent_twice_is_matched_twice_but_not_three_times() {
    let p = parse(&[
        send("toolu_1", &[PNG, PNG], "Twice", Some("render")),
        sent(
            "toolu_1",
            "3 files delivered to user.",
            Some(json!({"caption":"Twice","display":"render","attachments":[
                attachment(PNG, 10, "image/png", "u-1"),
                attachment(PNG, 10, "image/png", "u-2"),
                attachment(PNG, 10, "image/png", "u-3")]})),
        ),
    ]);
    let got: Vec<_> = the_item(&p).2.iter().map(|f| f.delivered).collect();
    assert_eq!(got, [true, true, false]);
}

#[test]
fn an_empty_path_is_no_file() {
    // In the result: as an entry without a path, the call's paths stand.
    let p = parse(&[
        send("toolu_1", &[PNG], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment("", 10, "image/png", "u-1")]})),
        ),
    ]);
    let (_, _, files, _) = the_item(&p);
    assert_eq!(files.len(), 1);
    assert_eq!(files[0].path, PNG);
    assert_eq!(files[0].size, None);
    // In the call: left out.
    let p = parse(&[
        send("toolu_1", &["", PNG], "Shot", Some("render")),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    let paths: Vec<_> = the_item(&p).2.iter().map(|f| f.path.as_str()).collect();
    assert_eq!(paths, [PNG]);
}

// ---- Fix round 247: `..`, the call's own folder, refusals, one result.

/// The paths and their delivery, in order.
fn delivery(p: &Parser) -> Vec<(String, bool)> {
    the_item(p)
        .2
        .iter()
        .map(|f| (f.path.clone(), f.delivered))
        .collect()
}

#[test]
fn a_path_with_dot_dot_is_not_delivered() {
    // The folder before `..` may be a link the machine follows first, so
    // `..` is never removed as text: such a path is never fetched.
    let linked = "/srv/work/website/link/../shots/before.png";
    let p = parse(&[
        send("toolu_1", &[linked], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment(PNG, 10, "image/png", "u-1")]})),
        ),
    ]);
    assert_eq!(delivery(&p), [(PNG.to_owned(), false)]);
    // Listed as the call wrote it.
    let p = parse(&[
        send("toolu_1", &[linked], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment(linked, 10, "image/png", "u-1")]})),
        ),
    ]);
    assert_eq!(delivery(&p), [(linked.to_owned(), false)]);
    // Without a list, the call's own path.
    let p = parse(&[
        send("toolu_1", &[linked], "Shot", Some("render")),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
    // Relative, in the call's folder.
    let p = parse(&[
        send_in(
            "/srv/work/website",
            "toolu_1",
            &["../api/notes.md"],
            "Notes",
        ),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Notes","display":"render","attachments":[
                attachment("/srv/work/api/notes.md", 30, "text/markdown", "u-1")]})),
        ),
    ]);
    assert_eq!(delivery(&p), [("/srv/work/api/notes.md".to_owned(), false)]);
    let p = parse(&[
        send_in(
            "/srv/work/website",
            "toolu_1",
            &["../api/notes.md"],
            "Notes",
        ),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
}

#[test]
fn a_relative_call_path_needs_the_calls_own_working_folder() {
    // An earlier record's folder is not the call's.
    let earlier = {
        let mut v: Value = serde_json::from_str(&bash("toolu_0", "ls")).unwrap();
        v["cwd"] = json!("/srv/work/website");
        line(v)
    };
    let listed = || {
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment("/srv/work/website/shots/before.png", 10, "image/png", "u-1")]})),
        )
    };
    let p = parse(&[
        earlier.clone(),
        send("toolu_1", &["shots/before.png"], "Shot", Some("render")),
        listed(),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
    let p = parse(&[
        earlier,
        send("toolu_1", &["shots/before.png"], "Shot", Some("render")),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
    // No folder anywhere: not the desk command's own folder either.
    let p = parse(&[
        send("toolu_1", &["shots/before.png"], "Shot", Some("render")),
        sent("toolu_1", "1 file delivered to user.", None),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
    let p = parse(&[
        send("toolu_1", &["shots/before.png"], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                attachment("shots/before.png", 10, "image/png", "u-1")]})),
        ),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
    // A folder that is not absolute is no folder.
    for cwd in ["", "srv/work/website"] {
        let p = parse(&[
            send_in(cwd, "toolu_1", &["shots/before.png"], "Shot"),
            sent("toolu_1", "1 file delivered to user.", None),
        ]);
        assert!(delivery(&p).iter().all(|(_, d)| !d), "{cwd:?}");
    }
}

#[test]
fn a_refusal_holds_when_a_sibling_entry_is_unreadable() {
    let refused = json!({"path": PNG, "size": 10u64, "isImage": true,
        "media_type": "image/png", "pathValidated": false, "file_uuid": "u-1"});
    for sibling in [json!({"size": 3u64}), json!({"path": "", "size": 3u64})] {
        let p = parse(&[
            send("toolu_1", &[PNG, MP4], "Two", Some("render")),
            sent(
                "toolu_1",
                "2 files delivered to user.",
                Some(json!({"caption":"Two","display":"render",
                    "attachments":[refused.clone(), sibling.clone()]})),
            ),
        ]);
        let got = delivery(&p);
        assert!(
            got.iter().all(|(path, d)| path != PNG || !d),
            "{sibling}: {got:?}"
        );
    }
    // A refusal by upload error, without a path to tell which file.
    let p = parse(&[
        send("toolu_1", &[PNG], "Shot", Some("render")),
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Shot","display":"render","attachments":[
                {"size": 10u64, "upload_error": "too large"}]})),
        ),
    ]);
    assert!(delivery(&p).iter().all(|(_, d)| !d), "{:?}", delivery(&p));
}

#[test]
fn a_second_result_for_a_finished_call_changes_nothing() {
    let other = "/srv/work/api/secrets.png";
    let first = sent(
        "toolu_1",
        "2 files delivered to user.",
        Some(json!({"caption":"Shot","display":"render","attachments":[
            attachment(PNG, 10, "image/png", "u-1"),
            attachment(other, 20, "image/png", "u-2")]})),
    );
    let once = parse(&[
        send("toolu_1", &[PNG], "Shot", Some("render")),
        first.clone(),
    ]);
    assert_eq!(
        delivery(&once),
        [(PNG.to_owned(), true), (other.to_owned(), false)]
    );
    for again in [
        // The earlier list's undelivered path, listed alone.
        sent(
            "toolu_1",
            "1 file delivered to user.",
            Some(json!({"caption":"Other","display":"attach","attachments":[
                attachment(other, 20, "image/png", "u-3")]})),
        ),
        // A failure after the fact.
        line(
            json!({"type":"user","sessionId":"s","message":{"role":"user",
            "content":[{"type":"tool_result","tool_use_id":"toolu_1","is_error":true,
                "content":"Error"}]},"toolUseResult":"Error"}),
        ),
    ] {
        let twice = parse(&[
            send("toolu_1", &[PNG], "Shot", Some("render")),
            first.clone(),
            again.clone(),
        ]);
        assert_eq!(twice.items(), once.items(), "{again}");
    }
}
