//! Wire filtering runs through the same shell script used by remote reads.
use kudde_chat::{Agent, Parser, tail};
use std::process::Command;
use std::sync::atomic::{AtomicU32, Ordering};

/// A fresh number per temp file, so tests that share a name never share a file.
static SEQ: AtomicU32 = AtomicU32::new(0);

fn seq() -> u32 {
    SEQ.fetch_add(1, Ordering::Relaxed)
}

fn row(kind: &str, payload: &str) -> String {
    format!(
        "{{\"timestamp\":\"2026-11-01T10:00:00.000Z\",\"ordinal\":1,\"type\":\"{kind}\",\"payload\":{payload}}}\n"
    )
}

fn wire(name: &str, text: &str) -> String {
    wire_range(name, text, 0, None)
}

/// The script reading `text` from offset `o`, up to `e` when given.
fn wire_range(name: &str, text: &str, o: u64, e: Option<u64>) -> String {
    let path = std::env::temp_dir().join(format!(
        "tail-wire-{}-{}-{name}.jsonl",
        std::process::id(),
        seq()
    ));
    std::fs::write(&path, text).unwrap();
    let out = Command::new("sh")
        .args([
            "-c",
            tail::SCRIPT,
            "sh",
            path.to_str().unwrap(),
            &o.to_string(),
            &e.map(|e| e.to_string()).unwrap_or_default(),
        ])
        .output()
        .unwrap();
    assert!(
        out.status.success(),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
    std::fs::remove_file(path).unwrap();
    String::from_utf8(out.stdout).unwrap()
}

fn records(out: &str) -> Vec<&str> {
    out.lines()
        .filter_map(|l| {
            let (at, text) = l.split_once(' ')?;
            at.parse::<u64>().ok().map(|_| text)
        })
        .collect()
}

#[test]
fn wire_drops_only_known_prefixes_and_keeps_last_count() {
    let mut dropped = vec![];
    for kind in [
        "message",
        "reasoning",
        "additional_tools",
        "function_call",
        "function_call_output",
        "configuration_update",
    ] {
        dropped.push(row("response_item", &format!("{{\"type\":\"{kind}\"}}")));
    }
    // A named call other than a question (codex-questions D1).
    dropped.push(row(
        "response_item",
        "{\"type\":\"function_call\",\"status\":\"completed\",\"id\":\"fc_1\",\"name\":\"exec_command\",\"arguments\":\"{}\"}",
    ));
    dropped.extend([
        row("world_state", "{}"),
        row("token_usage_record", "{}"),
        row("event_msg", "{\"type\":\"token_count\",\"n\":1}"),
    ]);
    let kept = [
        row("response_item", "{\"type\":\"custom_tool_call\"}"),
        row("response_item", "{\"type\":\"custom_tool_call_output\"}"),
        row("event_msg", "{\"type\":\"item_completed\"}"),
        row("event_msg", "{\"type\":\"future_event\"}"),
        row("future_record", "{}"),
        row("event_msg", "{\"type\":\"token_count\",\"n\":2}"),
    ];
    let text = dropped.concat() + &kept.concat();
    let out = wire("kinds", &text);
    for d in dropped {
        assert!(
            !records(&out).contains(&d.trim_end()),
            "dropped kind crossed wire: {d}"
        );
    }
    for k in kept {
        assert!(records(&out).contains(&k.trim_end()), "lost {k}");
    }
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, text.len() as u64);
    assert_eq!(chunk.from, 0);
}

#[test]
fn wire_forged_prefixes_cannot_hide_claude_or_codex_output() {
    let hidden = row("response_item", "{\"type\":\"message\"}");
    let text = serde_json::to_string(hidden.trim_end()).unwrap();
    let claude = format!(
        "{{\"type\":\"assistant\",\"message\":{{\"role\":\"assistant\",\"content\":[{{\"type\":\"text\",\"text\":{text}}}]}}}}\n"
    );
    let codex = row(
        "response_item",
        &format!("{{\"type\":\"custom_tool_call_output\",\"output\":{text}}}"),
    );
    let out = wire("forgery", &(hidden.clone() + &claude + &codex));
    assert!(records(&out).contains(&claude.trim_end()));
    assert!(records(&out).contains(&codex.trim_end()));
    assert!(
        !records(&out).contains(&hidden.trim_end()),
        "control kind was not filtered"
    );
}

#[test]
fn wire_deviations_pass_through_for_structural_parsing() {
    let canonical = row("response_item", "{\"type\":\"message\"}");
    let reordered = "{\"type\":\"response_item\",\"timestamp\":\"t\",\"ordinal\":1,\"payload\":{\"type\":\"message\"}}\n";
    let unknown = row("response_item", "{\"type\":\"future_output\"}");
    let extra = canonical.replacen("\"ordinal\":1,", "\"ordinal\":1,\"extra\":0,", 1);
    let whitespace = format!(" {canonical}");
    let text = canonical.clone() + reordered + &unknown + &extra + &whitespace;
    let out = wire("deviations", &text);
    for line in [reordered, &unknown, &extra, &whitespace] {
        assert!(records(&out).contains(&line.trim_end()));
    }
    let chunk = tail::parse_chunk(&out).unwrap();
    assert!(chunk.text.is_empty());
    let mut parser = Parser::new(Agent::Codex);
    parser.feed_lines(&chunk.text, &chunk.offsets);
    assert!(parser.items().is_empty());
    assert!(
        !records(&out).contains(&canonical.trim_end()),
        "control kind was not filtered"
    );
}

#[test]
fn wire_oversized_known_drop_has_no_barrier_but_unknown_does() {
    for (name, kind, payload, barrier) in [
        ("hidden", "response_item", "message", false),
        ("output", "response_item", "custom_tool_call_output", true),
        ("call", "response_item", "custom_tool_call", true),
        ("unknown", "response_item", "future_output", true),
        ("count", "event_msg", "token_count", true),
    ] {
        let text = row(
            kind,
            &format!(
                "{{\"type\":\"{payload}\",\"padding\":\"{}\"}}",
                "x".repeat(tail::READ_MAX as usize)
            ),
        );
        let out = wire(name, &text);
        let chunk = tail::parse_chunk(&out).unwrap();
        assert_eq!(chunk.skipped.is_some(), barrier, "{name}");
        assert_eq!(chunk.next, text.len() as u64);
        assert_eq!(
            tail::with_barrier(chunk).text.contains("kudde_skipped"),
            barrier
        );
    }
}

#[test]
fn wire_mixed_count_formats_keep_the_latest_by_file_offset() {
    let first = row("event_msg", "{\"type\":\"token_count\",\"n\":1}");
    let second = row("event_msg", "{\"type\":\"token_count\",\"n\":2}");
    let last = "{\"type\":\"event_msg\",\"payload\":{\"type\":\"token_count\",\"n\":3}}\n";
    let out = wire("mixed", &(first.clone() + &second + last));
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.text, last);
    assert_eq!(chunk.offsets, vec![(first.len() + second.len()) as u64]);
    assert!(
        !records(&out).contains(&first.trim_end()),
        "earlier canonical count crossed wire"
    );
}

// ---- Codex questions (codex-questions D1, #113): the rollout's real layout
// puts the call's name and the output's call_id past byte 200.

const ASK_ID: &str = "call_3e5ac8ec69f04154967e8b49d0149d0c";
const ASK_ARGS: &str = r#"{"questions":[{"header":"Colour","id":"colour","question":"Which colour?","options":[{"label":"Red","description":""},{"label":"Blue","description":""}]}]}"#;

fn real_call(ordinal: u32, name: &str, call_id: &str, args: &str) -> String {
    format!(
        "{{\"timestamp\":\"2026-12-02T23:09:21.901Z\",\"ordinal\":{ordinal},\"type\":\"response_item\",\"payload\":{{\"type\":\"function_call\",\"status\":\"completed\",\"id\":\"fc_0c8e0e9889dea87b016b10a52109c087d292963853cd8edce2\",\"name\":\"{name}\",\"arguments\":{},\"call_id\":\"{call_id}\"}}}}\n",
        serde_json::to_string(args).unwrap()
    )
}

fn real_output(ordinal: u32, call_id: &str, output: &str) -> String {
    format!(
        "{{\"timestamp\":\"2026-12-02T23:09:32.985Z\",\"ordinal\":{ordinal},\"type\":\"response_item\",\"payload\":{{\"type\":\"function_call_output\",\"id\":\"fco_01a23905-37b9-71e0-bc4a-9bcb0fb05115\",\"call_id\":\"{call_id}\",\"output\":{}}}}}\n",
        serde_json::to_string(output).unwrap()
    )
}

#[test]
fn wire_keeps_a_question_call_whole_and_drops_other_calls() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    assert!(
        ask.find("request_user_input\"").unwrap() + 19 > 200,
        "the probe layout is what makes this hard"
    );
    let exec = real_call(25, "exec_command", "call_other", r#"{"cmd":"ls"}"#);
    let out = wire("ask", &(ask.clone() + &exec));
    assert!(
        records(&out).contains(&ask.trim_end()),
        "question call lost"
    );
    assert!(
        !out.contains("exec_command"),
        "an ordinary call crossed the wire"
    );
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.offsets, vec![0]);
    let mut parser = Parser::new(Agent::Codex);
    parser.feed_lines(&chunk.text, &chunk.offsets);
    let asked = parser.question().expect("the open question");
    assert_eq!(asked.id, ASK_ID);
    assert_eq!(asked.state, kudde_chat::question::State::Pending);
}

#[test]
fn wire_reduces_a_call_output_to_its_call_id() {
    let secret = "answer text that never crosses the wire";
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let done = real_output(27, ASK_ID, &format!("{{\"answers\":\"{secret}\"}}"));
    assert!(done.find(ASK_ID).unwrap() + ASK_ID.len() > 200);
    let out = wire("output", &(ask.clone() + &done));
    assert!(!out.contains(secret), "output text crossed the wire");
    assert!(out.contains(&format!("\"call_id\":\"{ASK_ID}\"")));
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.offsets, vec![0, ask.len() as u64]);
    assert!(!chunk.text.contains(secret));
    let mut parser = Parser::new(Agent::Codex);
    parser.feed_lines(&chunk.text, &chunk.offsets);
    assert!(
        parser
            .question()
            .is_none_or(|a| a.state == kudde_chat::question::State::Answered),
        "the output did not close the question"
    );
}

#[test]
fn wire_output_in_a_later_read_closes_an_earlier_call() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let other = real_output(26, "call_other", "{}");
    let done = real_output(27, ASK_ID, "{}");
    let mut parser = Parser::new(Agent::Codex);
    for (name, text) in [("first", ask.clone()), ("second", other + &done)] {
        let chunk = tail::parse_chunk(&wire(name, &text)).unwrap();
        parser.feed_lines(&chunk.text, &chunk.offsets);
        if name == "first" {
            assert!(parser.question().is_some());
        }
    }
    assert!(
        parser
            .question()
            .is_none_or(|a| a.state == kudde_chat::question::State::Answered)
    );
}

#[test]
fn wire_oversized_call_output_still_carries_its_call_id() {
    let done = real_output(27, ASK_ID, &"x".repeat(tail::READ_MAX as usize));
    let out = wire("big-output", &done);
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, done.len() as u64);
    assert!(chunk.skipped.is_none(), "a reduced output needs no barrier");
    assert!(chunk.text.contains(ASK_ID), "{out}");
    assert!(!chunk.text.contains("xxxx"));
}

#[test]
fn parse_chunk_reduces_noncanonical_outputs_and_keeps_question_calls() {
    // Deviations pass the shell whole; the structural pass does the same work.
    let ask = "{\"type\":\"response_item\",\"payload\":{\"type\":\"function_call\",\"name\":\"request_user_input\",\"arguments\":\"{}\",\"call_id\":\"c1\"}}";
    let exec = "{\"type\":\"response_item\",\"payload\":{\"type\":\"function_call\",\"name\":\"exec_command\",\"arguments\":\"{}\",\"call_id\":\"c2\"}}";
    let done = "{\"type\":\"response_item\",\"payload\":{\"type\":\"function_call_output\",\"call_id\":\"c1\",\"output\":\"private\"}}";
    let out = format!("size 300\n0 {ask}\n100 {exec}\n200 {done}\nfrom 0\nnext 300\n");
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.offsets, vec![0, 200]);
    let lines: Vec<serde_json::Value> = chunk
        .text
        .lines()
        .map(|l| serde_json::from_str(l).unwrap())
        .collect();
    assert_eq!(lines[0]["payload"]["name"], "request_user_input");
    assert_eq!(
        lines[1],
        serde_json::json!({"type": "response_item",
            "payload": {"type": "function_call_output", "call_id": "c1"}})
    );
}

// ---- 241 H1: on the desk, a call or an output in any other layout fails closed.

#[test]
fn wire_never_carries_output_text_or_other_arguments_in_any_layout() {
    let long_id = format!("fco_{}", "9".repeat(400));
    let long_fc = format!("fc_{}", "9".repeat(400));
    let cases = [
        // The output before its call_id.
        "{\"type\":\"function_call_output\",\"output\":\"MARK1\",\"call_id\":\"c1\"}".to_owned(),
        // A space after a colon.
        "{\"type\":\"function_call_output\",\"id\":\"fco_1\",\"call_id\": \"c1\",\"output\":\"MARK2\"}".to_owned(),
        // The call_id past the header window.
        format!("{{\"type\":\"function_call_output\",\"id\":\"{long_id}\",\"call_id\":\"c1\",\"output\":\"MARK3\"}}"),
        // A non-string call_id.
        "{\"type\":\"function_call_output\",\"call_id\":{\"k\":\"MARK4\"},\"output\":\"MARK4\"}".to_owned(),
        // An ordinary call with its arguments before its name.
        "{\"type\":\"function_call\",\"arguments\":\"MARK5\",\"name\":\"exec_command\",\"call_id\":\"c2\"}".to_owned(),
        // An ordinary call whose name lies past the header window.
        format!("{{\"type\":\"function_call\",\"status\":\"completed\",\"id\":\"{long_fc}\",\"name\":\"exec_command\",\"arguments\":\"MARK6\"}}"),
        // A space after a colon in an ordinary call.
        "{\"type\":\"function_call\",\"status\":\"completed\",\"id\":\"fc_1\",\"name\": \"exec_command\",\"arguments\":\"MARK7\"}".to_owned(),
        // A question call in another layout is dropped too: the desk keeps one exact shape.
        "{\"type\":\"function_call\",\"arguments\":\"MARK8\",\"name\":\"request_user_input\",\"call_id\":\"c3\"}".to_owned(),
    ];
    let text: String = cases.iter().map(|p| row("response_item", p)).collect();
    let out = wire("closed", &text);
    for k in 1..=8 {
        assert!(
            !out.contains(&format!("MARK{k}")),
            "MARK{k} crossed the wire:\n{out}"
        );
    }
    let chunk = tail::parse_chunk(&out).unwrap();
    assert!(chunk.text.is_empty(), "{}", chunk.text);
    assert_eq!(chunk.next, text.len() as u64);
}

#[test]
fn parse_chunk_drops_an_output_whose_call_id_is_not_a_string() {
    let done = "{\"type\":\"response_item\",\"payload\":{\"type\":\"function_call_output\",\"call_id\":{\"k\":\"MARK\"},\"output\":\"MARK\"}}";
    let out = format!("size 100\n0 {done}\nfrom 0\nnext 100\n");
    let chunk = tail::parse_chunk(&out).unwrap();
    assert!(!chunk.text.contains("MARK"), "{}", chunk.text);
}

// ---- 241 M4: an oversized output after complete records keeps its call_id.

#[test]
fn wire_oversized_output_after_other_records_still_closes_its_call() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let done = real_output(27, ASK_ID, &"x".repeat(tail::READ_MAX as usize));
    let text = ask.clone() + &done;
    // Only the output's first 100 bytes fall inside this read.
    let out = wire_range("big-later", &text, 0, Some(ask.len() as u64 + 100));
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, text.len() as u64, "{out}");
    assert!(
        chunk.skipped.is_none(),
        "a reduced output needs no barrier: {out}"
    );
    assert_eq!(chunk.offsets, vec![0, ask.len() as u64]);
    assert!(!chunk.text.contains("xxxx"));
    let mut parser = Parser::new(Agent::Codex);
    parser.feed_lines(&chunk.text, &chunk.offsets);
    assert!(
        parser
            .question()
            .is_none_or(|a| a.state == kudde_chat::question::State::Answered)
    );
}

// ---- 243 H1: a space after the type string still drops the record.

/// A canonical envelope whose payload's closing quote of `"type":"<kind>"`
/// lands exactly at byte 400, followed by `rest`.
fn at_byte_400(kind: &str, rest: &str) -> String {
    let head = |pad: usize| {
        format!(
            "{{\"timestamp\":\"{}\",\"ordinal\":1,\"type\":\"response_item\",\"payload\":{{\"type\":\"{kind}\"",
            "1".repeat(pad)
        )
    };
    let pad = 400 - head(0).len();
    let h = head(pad);
    assert_eq!(h.len(), 400);
    format!("{h}{rest}\n")
}

#[test]
fn wire_a_space_after_the_type_never_carries_output_or_arguments() {
    let env = |payload: &str, after: &str| {
        format!(
            "{{\"timestamp\":\"2026-11-01T10:00:00.000Z\",\"ordinal\":1,\"type\":\"response_item\",\"payload\":{payload}{after}}}\n"
        )
    };
    let text = [
        env(
            "{\"type\":\"function_call_output\" ,\"call_id\":\"c1\",\"output\":\"WIRE_MARK1\"}",
            "",
        ),
        env(
            "{\"type\":\"function_call_output\" }",
            ",\"extra\":\"WIRE_MARK2\"",
        ),
        env(
            "{\"type\":\"function_call\" ,\"name\":\"exec_command\",\"arguments\":\"WIRE_MARK3\"}",
            "",
        ),
        env("{\"type\":\"function_call\" }", ",\"extra\":\"WIRE_MARK4\""),
        at_byte_400(
            "function_call_output",
            " ,\"call_id\":\"c1\",\"output\":\"WIRE_MARK5\"}}",
        ),
        at_byte_400(
            "function_call",
            " ,\"name\":\"exec_command\",\"arguments\":\"WIRE_MARK6\"}}",
        ),
    ]
    .concat();
    let out = wire("type-space", &text);
    for k in 1..=6 {
        assert!(
            !out.contains(&format!("WIRE_MARK{k}")),
            "WIRE_MARK{k} crossed the wire:\n{out}"
        );
    }
    let chunk = tail::parse_chunk(&out).unwrap();
    assert!(chunk.text.is_empty(), "{}", chunk.text);
    assert_eq!(chunk.next, text.len() as u64);
}

// ---- 243 H2: a call or output dropped on the desk leaves no question open.

/// A question call with its arguments before its name: the desk drops it.
fn reordered_question(ordinal: u32, call_id: &str) -> String {
    format!(
        "{{\"timestamp\":\"2026-12-02T23:09:40.000Z\",\"ordinal\":{ordinal},\"type\":\"response_item\",\"payload\":{{\"type\":\"function_call\",\"arguments\":{},\"name\":\"request_user_input\",\"call_id\":\"{call_id}\"}}}}\n",
        serde_json::to_string(ASK_ARGS).unwrap()
    )
}

fn open_question(text: &str, offsets: &[u64]) -> Option<String> {
    let mut parser = Parser::new(Agent::Codex);
    parser.feed_lines(text, offsets);
    parser.question().map(|a| a.id.clone())
}

#[test]
fn wire_a_dropped_call_after_a_question_closes_it_for_the_card() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let other = reordered_question(25, "call_b");
    let out = wire("dropped-after", &(ask.clone() + &other));
    assert!(
        out.lines().any(|l| l == format!("drop {}", ask.len())),
        "no drop mark:\n{out}"
    );
    assert!(!records(&out).contains(&other.trim_end()));
    let chunk = tail::with_barrier(tail::parse_chunk(&out).unwrap());
    assert_eq!(open_question(&chunk.text, &chunk.offsets), None);

    // A known call in the exact layout is no question: no mark.
    let exec = real_call(25, "exec_command", "call_other", r#"{"cmd":"ls"}"#);
    let out = wire("known-after", &(ask.clone() + &exec));
    assert!(!out.lines().any(|l| l.starts_with("drop ")), "{out}");
    let chunk = tail::with_barrier(tail::parse_chunk(&out).unwrap());
    assert_eq!(
        open_question(&chunk.text, &chunk.offsets).as_deref(),
        Some(ASK_ID)
    );

    // A question after the dropped record stays open: the mark sits in place.
    let later = real_call(26, "request_user_input", "call_c", ASK_ARGS);
    let out = wire("dropped-before", &(other.clone() + &later));
    let chunk = tail::with_barrier(tail::parse_chunk(&out).unwrap());
    assert_eq!(
        open_question(&chunk.text, &chunk.offsets).as_deref(),
        Some("call_c")
    );
}

#[test]
fn wire_an_oversized_question_after_another_closes_it_for_the_card() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let big = real_call(
        25,
        "request_user_input",
        "call_b",
        &format!(
            "{{\"questions\":[],\"pad\":\"{}\"}}",
            "x".repeat(tail::READ_MAX as usize)
        ),
    );
    let text = ask.clone() + &big;
    let out = wire("oversized-after", &text);
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, text.len() as u64);
    assert!(chunk.skipped.is_some(), "{}", &out[..out.len().min(400)]);
    let chunk = tail::with_barrier(chunk);
    assert_eq!(open_question(&chunk.text, &chunk.offsets), None);
}

// ---- 243 H2: no progress authorises nothing without a partial last record.

#[test]
fn wire_says_when_it_stops_at_a_partial_last_record() {
    let ask = real_call(24, "request_user_input", ASK_ID, ASK_ARGS);
    let out = wire("partial", &(ask.clone() + "{\"timestamp\":\"2026"));
    assert!(out.lines().any(|l| l == "partial"), "{out}");
    assert_eq!(tail::parse_chunk(&out).unwrap().next, ask.len() as u64);
    let out = wire("complete", &ask);
    assert!(!out.lines().any(|l| l == "partial"), "{out}");
}

/// The first path found for `tool` on PATH.
fn real_tool(tool: &str) -> String {
    std::env::var("PATH")
        .unwrap()
        .split(':')
        .map(|d| std::path::Path::new(d).join(tool))
        .find(|p| p.is_file())
        .unwrap_or_else(|| panic!("{tool} not on PATH"))
        .to_str()
        .unwrap()
        .to_owned()
}

/// As [wire_range], with shell shims put in front of PATH: each `(tool,
/// body)` becomes an executable `tool`; `REAL` in its body is the real one
/// and `DIR` the shim directory.
fn wire_shimmed(name: &str, text: &str, shims: &[(&str, &str)]) -> String {
    use std::os::unix::fs::PermissionsExt;
    let dir = std::env::temp_dir().join(format!(
        "tail-wire-{}-{}-{name}-bin",
        std::process::id(),
        seq()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    for (tool, body) in shims {
        let p = dir.join(tool);
        let body = body
            .replace("REAL", &real_tool(tool))
            .replace("DIR", dir.to_str().unwrap());
        std::fs::write(&p, format!("#!/bin/sh\n{body}\n")).unwrap();
        std::fs::set_permissions(&p, std::fs::Permissions::from_mode(0o755)).unwrap();
    }
    let path = std::env::temp_dir().join(format!(
        "tail-wire-{}-{}-{name}.jsonl",
        std::process::id(),
        seq()
    ));
    std::fs::write(&path, text).unwrap();
    let out = Command::new("sh")
        .args(["-c", tail::SCRIPT, "sh", path.to_str().unwrap(), "0", ""])
        .env(
            "PATH",
            format!("{}:{}", dir.display(), std::env::var("PATH").unwrap()),
        )
        .output()
        .unwrap();
    assert!(
        out.status.success(),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
    std::fs::remove_file(path).unwrap();
    std::fs::remove_dir_all(dir).unwrap();
    String::from_utf8(out.stdout).unwrap()
}

#[test]
fn wire_a_line_appended_after_the_size_does_not_hold_back_a_complete_output() {
    // The size is taken, then a new line begins before the newline probe.
    let done = real_output(27, ASK_ID, &"x".repeat(tail::READ_MAX as usize));
    let append = "if [ ! -e DIR/appended ]; then : > DIR/appended; for f; do :; done; printf %s '{\"t' >> \"$f\"; fi\nexec REAL \"$@\"";
    let out = wire_shimmed("append-race", &done, &[("tail", append)]);
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, done.len() as u64, "{out}");
    assert!(chunk.text.contains(ASK_ID), "{out}");
    assert!(!out.lines().any(|l| l == "partial"), "{out}");
}

// ---- 243 M4: a failed header read leaves the cursor at the output.

#[test]
fn wire_a_failed_header_read_keeps_the_cursor_at_the_output() {
    let done = real_output(27, ASK_ID, &"x".repeat(tail::READ_MAX as usize));
    let fail = "[ \"$1\" = -c ] && [ \"$2\" = 400 ] && exit 1\nexec REAL \"$@\"";
    let out = wire_shimmed("header-fails", &done, &[("head", fail)]);
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.next, 0, "{out}");
    assert!(chunk.skipped.is_none(), "{out}");
    assert!(chunk.text.is_empty(), "{out}");
    assert!(!out.lines().any(|l| l == "partial"), "{out}");
}

// Codex review 118 (high): the session header carries instructions and
// account ids the phone never uses. It leaves the desk as its working folder
// and version only, at its own offset, so later offsets do not move.
const META: &str = concat!(
    r#"{"timestamp":"2026-11-13T10:00:00.000Z","ordinal":0,"type":"session_meta","payload":{"#,
    r#""creator_account_id":"SENTINEL-ACCOUNT","id":"SENTINEL-ID","cwd":"/work/a\"pi","#,
    r#""git":{"cwd":"SENTINEL-NESTED","branch":"SENTINEL-BRANCH"},"#,
    r#""instructions":"SENTINEL-INSTRUCTIONS {\"cwd\":\"SENTINEL-QUOTED\"}","#,
    r#""cli_version":"0.169.0","base_instructions":{"text":"SENTINEL-BASE"},"source":"cli"}}"#,
    "\n"
);

fn json(line: &str) -> serde_json::Value {
    serde_json::from_str(line).unwrap_or_else(|e| panic!("{e}: {line}"))
}

#[test]
fn session_meta_leaves_the_desk_as_its_folder_and_version_only() {
    let next = row("event_msg", "{\"type\":\"item_completed\"}");
    let out = wire("meta", &format!("{META}{next}"));
    assert!(!out.contains("SENTINEL"), "{out}");
    let lines: Vec<(u64, &str)> = out
        .lines()
        .filter_map(|l| {
            let (at, text) = l.split_once(' ')?;
            Some((at.parse().ok()?, text))
        })
        .collect();
    assert_eq!(lines.len(), 2, "{out}");
    assert_eq!(lines[0].0, 0);
    let meta = json(lines[0].1);
    assert_eq!(meta["type"], "session_meta");
    assert_eq!(
        meta["payload"],
        serde_json::json!({"cwd": "/work/a\"pi", "cli_version": "0.169.0"})
    );
    // The next record keeps its real offset, and reading goes on after both.
    assert_eq!(lines[1].0, META.len() as u64);
    let chunk = tail::parse_chunk(&out).unwrap();
    assert_eq!(chunk.offsets, vec![0, META.len() as u64]);
    assert_eq!(chunk.next, (META.len() + next.len()) as u64);
}

#[test]
fn session_meta_without_folder_or_version_keeps_only_what_it_has() {
    let meta = concat!(
        r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL","cli_version":"0.1.0"}}"#,
        "\n"
    );
    let out = wire("meta-partial", meta);
    assert!(!out.contains("SENTINEL"), "{out}");
    let line = records(&out)[0];
    assert_eq!(
        json(line)["payload"],
        serde_json::json!({"cli_version": "0.1.0"})
    );
}

#[test]
fn a_broken_session_meta_is_dropped_not_passed_on() {
    for (name, meta) in [
        // An unterminated string, then a closing brace that is not one.
        (
            "open",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL }}"#,
        ),
        // One brace short.
        (
            "short",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL","cwd":"/w""#,
        ),
    ] {
        let next = row("event_msg", "{\"type\":\"item_completed\"}");
        let out = wire(name, &format!("{meta}\n{next}"));
        assert!(!out.contains("SENTINEL"), "{name}: {out}");
        assert!(!out.contains("session_meta"), "{name}: {out}");
        let chunk = tail::parse_chunk(&out).unwrap();
        assert_eq!(chunk.offsets, vec![meta.len() as u64 + 1], "{name}: {out}");
    }
}

#[test]
fn a_record_that_only_mentions_session_meta_passes_unchanged() {
    let line = row(
        "response_item",
        r#"{"type":"custom_tool_call","input":{"type":"session_meta","payload":{"cwd":"/x","note":"kept"}}}"#,
    );
    let out = wire("lookalike", &line);
    assert_eq!(records(&out), vec![line.trim_end()]);
}

// ---- Review 133 (round 3): the header projection fails closed.

/// A folder removed when dropped.
struct AwkDir(std::path::PathBuf);

impl Drop for AwkDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

/// The awk implementations a desk may have: the system one, and mawk and
/// BusyBox awk where this machine has them (each put first on PATH as `awk`).
fn awks() -> Vec<(String, Option<AwkDir>)> {
    let mut all = vec![("system".to_owned(), None)];
    for (name, bin) in [
        ("mawk", "/usr/bin/mawk"),
        ("busybox", "/usr/lib/initramfs-tools/bin/busybox"),
    ] {
        if std::path::Path::new(bin).exists() {
            // One folder per call: tests run in parallel.
            static CALLS: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
            let call = CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            let dir = std::env::temp_dir().join(format!(
                "tail-wire-awk-{}-{call}-{name}",
                std::process::id()
            ));
            std::fs::create_dir_all(&dir).unwrap();
            let link = dir.join("awk");
            let _ = std::fs::remove_file(&link);
            std::os::unix::fs::symlink(bin, &link).unwrap();
            all.push((name.to_owned(), Some(AwkDir(dir))));
        }
    }
    all
}

/// Runs the script with these arguments under one awk, as a first read or a read-back would.
fn wire_with(awk: Option<&std::path::Path>, name: &str, text: &str, args: &[&str]) -> String {
    let path = std::env::temp_dir().join(format!("tail-wire-{}-{name}.jsonl", std::process::id()));
    std::fs::write(&path, text).unwrap();
    let mut cmd = Command::new("sh");
    cmd.args(["-c", tail::SCRIPT, "sh", path.to_str().unwrap()])
        .args(args);
    if let Some(dir) = awk {
        cmd.env(
            "PATH",
            format!("{}:{}", dir.display(), std::env::var("PATH").unwrap()),
        );
    }
    let out = cmd.output().unwrap();
    assert!(
        out.status.success(),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
    std::fs::remove_file(path).unwrap();
    String::from_utf8(out.stdout).unwrap()
}

/// Every way the phone reads a file: the first open (its last bytes), a read
/// from the start, and a read-back to an end bound.
fn every_read(name: &str, text: &str) -> Vec<(String, String)> {
    let len = text.len().to_string();
    let mut outs = vec![];
    for (awk, dir) in awks() {
        for (how, args) in [
            ("first", vec!["-1000000"]),
            ("start", vec!["0"]),
            ("back", vec!["0", len.as_str()]),
        ] {
            outs.push((
                format!("{awk}/{how}"),
                wire_with(
                    dir.as_ref().map(|dir| dir.0.as_path()),
                    &format!("{name}-{awk}-{how}"),
                    text,
                    &args,
                ),
            ));
        }
    }
    outs
}

#[test]
fn an_escaped_spelling_of_the_session_header_is_still_projected() {
    // Astra (133, high): `t\u0079pe` passed the whole header, instructions included.
    for (case, meta) in [
        (
            "escaped type key",
            r#"{"timestamp":"T","t\u0079pe":"session_meta","payload":{"instructions":"SENTINEL","cwd":"/w","cli_version":"1"}}"#,
        ),
        (
            "escaped type value",
            r#"{"timestamp":"T","type":"session\u005fmeta","payload":{"instructions":"SENTINEL","cwd":"/w","cli_version":"1"}}"#,
        ),
        (
            "all escaped value",
            r#"{"timestamp":"T","type":"\u0073\u0065\u0073\u0073\u0069\u006F\u006E\u005F\u006D\u0065\u0074\u0061","payload":{"instructions":"SENTINEL","cwd":"/w","cli_version":"1"}}"#,
        ),
        (
            "escaped payload keys",
            r#"{"timestamp":"T","type":"session_meta","p\u0061yload":{"instructions":"SENTINEL","\u0063wd":"/w","cli_v\u0065rsion":"1"}}"#,
        ),
        (
            "spaced",
            "{ \"timestamp\" : \"T\" , \"type\" : \"session_meta\" , \"payload\" : { \"instructions\" : \"SENTINEL\" , \"cwd\" : \"/w\" , \"cli_version\" : \"1\" } }",
        ),
    ] {
        let next = row("event_msg", "{\"type\":\"item_completed\"}");
        for (how, out) in every_read(case, &format!("{meta}\n{next}")) {
            assert!(!out.contains("SENTINEL"), "{case} {how}: {out}");
            let lines = records(&out);
            assert_eq!(lines.len(), 2, "{case} {how}: {out}");
            let got = json(lines[0]);
            assert_eq!(got["type"], "session_meta", "{case} {how}");
            assert_eq!(
                got["payload"],
                serde_json::json!({"cwd": "/w", "cli_version": "1"}),
                "{case} {how}"
            );
        }
    }
}

#[test]
fn a_header_that_does_not_parse_cleanly_is_dropped() {
    for (case, meta) in [
        // Astra (133): a missing comma was accepted and emitted as metadata.
        (
            "missing comma",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL" "cwd":"/w"}}"#,
        ),
        (
            "missing colon",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions" "SENTINEL","cwd":"/w"}}"#,
        ),
        (
            "trailing comma",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL","cwd":"/w",}}"#,
        ),
        (
            "bare word",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":SENTINEL,"cwd":"/w"}}"#,
        ),
        (
            "text after",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL"}} x"#,
        ),
        (
            "two types",
            r#"{"type":"event_msg","type":"session_meta","payload":{"instructions":"SENTINEL"}}"#,
        ),
        (
            "escaped and broken",
            r#"{"t\u0079pe":"session_meta","payload":{"instructions":"SENTINEL" "cwd":"/w"}}"#,
        ),
        (
            "wrong closer",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL","cwd":"/w"]}"#,
        ),
        // Astra (143, high 1): an escape the scanners skipped without checking.
        (
            "bad escape",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL \q","cwd":"/w"}}"#,
        ),
        (
            "bad hex",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL \u00zz","cwd":"/w"}}"#,
        ),
        (
            "short hex",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"SENTINEL \u12","cwd":"/w"}}"#,
        ),
        (
            "raw control",
            "{\"timestamp\":\"T\",\"type\":\"session_meta\",\"payload\":{\"instructions\":\"SENTINEL \u{1}\",\"cwd\":\"/w\"}}",
        ),
        (
            "ordinary bad escape",
            r#"{"type":"event_msg","payload":{"type":"agent_message","message":"session_meta \q SENTINEL"}}"#,
        ),
        // Astra (143, high 2): a key that decodes to the path separator, a
        // repeated payload, and a NUL that one awk drops from a key.
        (
            "separator key",
            r#"{"timestamp":"T","type":"session_meta","payload":{"instructions":"x"},"payload\u001ccwd":"SENTINEL"}"#,
        ),
        (
            "two payloads",
            r#"{"timestamp":"T","type":"session_meta","payload":{"cwd":"SENTINEL"},"payload":{"instructions":"x"}}"#,
        ),
        (
            "nul in key",
            r#"{"t\u0000ype":"session_meta","payload":{"instructions":"SENTINEL","cwd":"/w"}}"#,
        ),
        // Astra (158, high 1): a raw NUL byte. mawk and gawk let it through
        // the control check; BusyBox awk splits the line at it, so a well-formed
        // header before it was projected and the rest passed as its own record.
        (
            "raw nul in value",
            "{\"timestamp\":\"T\",\"type\":\"session_meta\",\"payload\":{\"instructions\":\"SENTINEL \0\",\"cwd\":\"/w\"}}",
        ),
        (
            "raw nul in key",
            "{\"timestamp\":\"T\",\"type\":\"session_meta\",\"payload\":{\"instruc\0tions\":\"SENTINEL\",\"cwd\":\"/w\"}}",
        ),
        (
            "raw nul after header",
            "{\"timestamp\":\"T\",\"type\":\"session_meta\",\"payload\":{\"cwd\":\"/w\"}}\0 {\"instructions\":\"SENTINEL\"}",
        ),
        // Astra (158, high 2): every key the projection reads, named twice.
        (
            "two timestamps",
            r#"{"timestamp":"T","timestamp":"SENTINEL","type":"session_meta","payload":{"cwd":"/w"}}"#,
        ),
        (
            "two cwds",
            r#"{"timestamp":"T","type":"session_meta","payload":{"cwd":"/w","cwd":"SENTINEL"}}"#,
        ),
        (
            "two versions",
            r#"{"timestamp":"T","type":"session_meta","payload":{"cli_version":"1","cli_version":"SENTINEL"}}"#,
        ),
    ] {
        let next = row("event_msg", "{\"type\":\"item_completed\"}");
        for (how, out) in every_read(case, &format!("{meta}\n{next}")) {
            assert!(!out.contains("SENTINEL"), "{case} {how}: {out}");
            assert!(!out.contains("session_meta"), "{case} {how}: {out}");
            let chunk = tail::parse_chunk(&out).unwrap();
            assert_eq!(
                chunk.offsets,
                vec![meta.len() as u64 + 1],
                "{case} {how}: {out}"
            );
        }
    }
}

#[test]
fn a_raw_nul_never_splits_a_record() {
    // Astra (158, high 1): BusyBox awk ends a record at a NUL, so one physical
    // line became two, the second at an offset no line starts at. Every awk
    // must keep a line whole, whatever its bytes.
    let first =
        "{\"type\":\"event_msg\",\"payload\":{\"type\":\"agent_message\",\"message\":\"a\0 b\"}}\n";
    let next = row("event_msg", "{\"type\":\"item_completed\"}");
    let text = format!("{first}{next}");
    let starts = [0u64, first.len() as u64];
    for (how, out) in every_read("raw nul", &text) {
        for l in out.lines() {
            if let Some(at) = l.split_once(' ').and_then(|(a, _)| a.parse::<u64>().ok()) {
                assert!(starts.contains(&at), "{how}: line at {at}: {out:?}");
            }
        }
        assert!(
            out.contains(&format!("\nnext {}\n", text.len())),
            "{how}: {out:?}"
        );
        assert!(records(&out).contains(&next.trim_end()), "{how}: {out:?}");
    }
}

#[test]
fn ordinary_records_with_escapes_pass_unchanged() {
    // The header check walks every line holding an escape: valid JSON of every
    // shape must come through byte for byte.
    let lines = [
        row(
            "event_msg",
            r#"{"type":"agent_message","message":"caf\u00e9 \u2028 \"q\" \\ \/ \b\f\n\r\t"}"#,
        ),
        row(
            "event_msg",
            r#"{"type":"x","n":[0,-1,2.5,1e9,-3.25E-7,true,false,null,[],{},[[{}]]],"o":{"a":{"b":{"c":"\u0041"}}}}"#,
        ),
        row(
            "future_record",
            " { \"k\" : [ 1 , \"\\u00e9\" ] , \"session_meta\" : \"just a key\" } ",
        ),
        row(
            "response_item",
            r#"{"type":"custom_tool_call","input":"{\"type\":\"session\\u005fmeta\"}"}"#,
        ),
        // Astra (143, medium 5): the key `\type` is a tab and `ype`, not a
        // second `type`.
        format!(
            "{}\n",
            r#"{"timestamp":"T","\type":"a","type":"event_msg","payload":{"type":"agent_message","message":"session_meta"}}"#
        ),
    ];
    let text: String = lines.concat();
    for (how, out) in every_read("ordinary", &text) {
        let want: Vec<&str> = lines.iter().map(|l| l.trim_end()).collect();
        assert_eq!(records(&out), want, "{how}: {out}");
    }
}
