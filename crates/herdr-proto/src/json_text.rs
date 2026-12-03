//! Reading and changing JSON text in place: a value found by its pointer
//! keeps its bytes, and an edit changes only the one member it names. A
//! rename writes the desk's document back as the core sent it, so a number a
//! `serde_json::Value` cannot hold exactly (beyond `u64`, more digits than an
//! `f64`) is never rounded (rename-from-phone D1).
//!
//! The text is checked as JSON first (`serde_json`); the scan after that only
//! finds where values start and end.

use serde_json::Value;

/// The text of the value at `pointer` (`/spaces/0/name`; "" for the whole
/// text). A key held twice is found at its last place, as `Value` reads it.
/// None when the text is not JSON or holds nothing there.
pub fn at<'a>(text: &'a str, pointer: &str) -> Option<&'a str> {
    let (start, end) = span(text, pointer)?;
    Some(&text[start..end])
}

/// `text` with the member `key` of the object at `pointer` set to the JSON
/// text `value` (every place it is held, when held twice), added after the
/// object's last member when it has none, or removed when `value` is None.
/// Every other byte is kept, except the spacing between that object's
/// members when one is removed. None when there is no object at `pointer`.
pub fn set_member(text: &str, pointer: &str, key: &str, value: Option<&str>) -> Option<String> {
    let (start, _) = span(text, pointer)?;
    let (members, close) = members(text.as_bytes(), start)?;
    let held: Vec<&Member> = members.iter().filter(|m| m.key(text) == key).collect();
    let mut out = String::with_capacity(text.len() + key.len() + value.map_or(0, str::len) + 4);
    match value {
        Some(value) if !held.is_empty() => {
            let mut from = 0;
            for m in held {
                out.push_str(&text[from..m.value.0]);
                out.push_str(value);
                from = m.value.1;
            }
            out.push_str(&text[from..]);
        }
        Some(value) => {
            let at = members.last().map_or(close, |m| m.value.1);
            let comma = if members.is_empty() { "" } else { "," };
            out.push_str(&text[..at]);
            out.push_str(comma);
            out.push_str(&Value::from(key).to_string());
            out.push(':');
            out.push_str(value);
            out.push_str(&text[at..]);
        }
        None if held.is_empty() => out.push_str(text),
        None => {
            let kept: Vec<&str> = members
                .iter()
                .filter(|m| m.key(text) != key)
                .map(|m| &text[m.key.0..m.value.1])
                .collect();
            out.push_str(&text[..start]);
            out.push('{');
            out.push_str(&kept.join(","));
            out.push('}');
            out.push_str(&text[close + 1..]);
        }
    }
    Some(out)
}

/// Where the value at `pointer` starts and ends in `text`.
fn span(text: &str, pointer: &str) -> Option<(usize, usize)> {
    serde_json::from_str::<Value>(text).ok()?;
    let b = text.as_bytes();
    let start = ws(b, 0);
    let mut at = (start, skip(b, start)?);
    for part in pointer.split('/').skip(1) {
        let part = part.replace("~1", "/").replace("~0", "~");
        at = match b[at.0] {
            b'{' => {
                let (members, _) = members(b, at.0)?;
                members.iter().rev().find(|m| m.key(text) == part)?.value
            }
            b'[' => {
                let i: usize = part.parse().ok()?;
                *elements(b, at.0)?.get(i)?
            }
            _ => return None,
        };
    }
    Some(at)
}

/// An object member: where its key and its value are.
struct Member {
    key: (usize, usize),
    value: (usize, usize),
}
impl Member {
    fn key(&self, text: &str) -> String {
        serde_json::from_str(&text[self.key.0..self.key.1]).unwrap_or_default()
    }
}

/// The members of the object starting at `at`, and where it closes.
fn members(b: &[u8], at: usize) -> Option<(Vec<Member>, usize)> {
    if b.get(at) != Some(&b'{') {
        return None;
    }
    let mut out = vec![];
    let mut i = ws(b, at + 1);
    if b.get(i) == Some(&b'}') {
        return Some((out, i));
    }
    loop {
        if b.get(i) != Some(&b'"') {
            return None;
        }
        let key = (i, skip_string(b, i)?);
        i = ws(b, key.1);
        if b.get(i) != Some(&b':') {
            return None;
        }
        i = ws(b, i + 1);
        let value = (i, skip(b, i)?);
        out.push(Member { key, value });
        i = ws(b, value.1);
        match b.get(i)? {
            b',' => i = ws(b, i + 1),
            b'}' => return Some((out, i)),
            _ => return None,
        }
    }
}

/// Where each element of the array starting at `at` starts and ends.
fn elements(b: &[u8], at: usize) -> Option<Vec<(usize, usize)>> {
    let mut out = vec![];
    let mut i = ws(b, at + 1);
    if b.get(i) == Some(&b']') {
        return Some(out);
    }
    loop {
        let end = skip(b, i)?;
        out.push((i, end));
        i = ws(b, end);
        match b.get(i)? {
            b',' => i = ws(b, i + 1),
            b']' => return Some(out),
            _ => return None,
        }
    }
}

fn ws(b: &[u8], mut i: usize) -> usize {
    while matches!(b.get(i), Some(b' ' | b'\t' | b'\n' | b'\r')) {
        i += 1;
    }
    i
}

/// The end of the value starting at `i`.
fn skip(b: &[u8], i: usize) -> Option<usize> {
    match *b.get(i)? {
        b'"' => skip_string(b, i),
        b'{' | b'[' => {
            let mut depth = 0usize;
            let mut j = i;
            loop {
                match *b.get(j)? {
                    b'"' => {
                        j = skip_string(b, j)?;
                        continue;
                    }
                    b'{' | b'[' => depth += 1,
                    b'}' | b']' => {
                        depth -= 1;
                        if depth == 0 {
                            return Some(j + 1);
                        }
                    }
                    _ => {}
                }
                j += 1;
            }
        }
        _ => {
            let mut j = i;
            while j < b.len() && !matches!(b[j], b',' | b'}' | b']' | b' ' | b'\t' | b'\n' | b'\r')
            {
                j += 1;
            }
            (j > i).then_some(j)
        }
    }
}

/// The end of the string starting at `i` (its opening quote).
fn skip_string(b: &[u8], i: usize) -> Option<usize> {
    let mut j = i + 1;
    loop {
        match *b.get(j)? {
            b'\\' => j += 2,
            b'"' => return Some(j + 1),
            _ => j += 1,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const TEXT: &str = r#" { "a" : 18446744073709551617 , "b":[1, {"c":"x\"}"}, []],
        "ab":{}, "d":{"e":1E2},"b":"last" } "#;

    #[test]
    fn values_are_found_as_written() {
        assert_eq!(at(TEXT, "/a"), Some("18446744073709551617"));
        assert_eq!(
            at(TEXT, "/b"),
            Some(r#""last""#),
            "a key held twice: its last"
        );
        assert_eq!(at(TEXT, "/ab"), Some("{}"), "a key written with an escape");
        assert_eq!(at(TEXT, "/d/e"), Some("1E2"));
        assert_eq!(at("[1, {\"c\":\"x\\\"}\"}]", "/1/c"), Some(r#""x\"}""#));
        assert_eq!(at(TEXT, "").map(str::trim), Some(TEXT.trim()));
        for missing in ["/z", "/a/0", "/d/e/f", "/b/0"] {
            assert_eq!(at(TEXT, missing), None, "{missing}");
        }
        assert_eq!(at("[1, 2", ""), None, "not JSON");
        assert_eq!(at("[0, [1, 2]]", "/1/1"), Some("2"));
        assert_eq!(at("[0, [1, 2]]", "/2"), None);
    }

    #[test]
    fn a_member_is_set_added_or_removed_in_place() {
        let set = set_member(TEXT, "/d", "e", Some("7")).unwrap();
        assert_eq!(set, TEXT.replace("1E2", "7"));
        let added = set_member(TEXT, "/d", "f", Some(r#""y""#)).unwrap();
        assert_eq!(added, TEXT.replace("1E2}", r#"1E2,"f":"y"}"#));
        let added = set_member(TEXT, "/ab", "f", Some("1")).unwrap();
        assert_eq!(added, TEXT.replace(r#""ab":{}"#, r#""ab":{"f":1}"#));
        let removed = set_member(r#"{"a":1, "t":"x" ,"b":2}"#, "", "t", None).unwrap();
        assert_eq!(removed, r#"{"a":1,"b":2}"#);
        let removed = set_member(r#"[{"t":1}]"#, "/0", "t", None).unwrap();
        assert_eq!(removed, r#"[{}]"#);
        assert_eq!(
            set_member(r#"{"a":1}"#, "", "t", None).as_deref(),
            Some(r#"{"a":1}"#)
        );
        // Held twice: every place, so any reader sees the new value.
        let twice = set_member(r#"{"t":1,"t":2}"#, "", "t", Some("3")).unwrap();
        assert_eq!(twice, r#"{"t":3,"t":3}"#);
        assert_eq!(set_member(r#"{"t":1,"t":2}"#, "", "t", None).unwrap(), "{}");
        // Not an object there: nothing.
        assert_eq!(set_member(TEXT, "/a", "t", Some("1")), None);
        assert_eq!(set_member(TEXT, "/z", "t", Some("1")), None);
    }
}
