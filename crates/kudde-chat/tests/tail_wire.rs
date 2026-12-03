//! Wire filtering runs through the same shell script used by remote reads.
use kudde_chat::{Agent, Parser, tail};
use std::process::Command;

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
    let path = std::env::temp_dir().join(format!("tail-wire-{}-{name}.jsonl", std::process::id()));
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
