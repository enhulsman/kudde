//! Renaming a space, tab or pane in the `herdr-app` document
//! (rename-from-phone tasks 2.1, design D1, spaces spec "Panes, tabs and
//! spaces can be renamed from the phone"), and the pane `title` read.

use herdr_proto::layout::{RenameTarget, desk, pane_titles, set_name, set_name_text};
use serde_json::{Value, json};

/// A layout with fields and node types Kudde does not know, which a rename
/// must keep exactly as read.
fn doc() -> Value {
    json!({
        "format": 3,
        "extra": {"theme": "dark", "list": [1, "two", null]},
        "spaces": [
            {"id": "sp-web", "name": "website", "folder": "~/src/website", "color": "teal", "tabs": [
                {"id": "tb-main", "name": "main", "zoom": false, "root":
                    {"id": "n-row", "type": "row", "children": [
                        {"id": "p-1", "type": "block", "title": "server",
                         "content": {"terminal": "t1"}, "size": {"weight": 2}},
                        {"id": "n-col", "type": "column", "children": [
                            {"id": "p-2", "type": "block", "content": {"terminal": "workstation/t2"}},
                            {"id": "p-3", "type": "block", "content": {"mod": "notes", "props": {"x": 1}}}
                        ]},
                        {"id": "n-odd", "type": "spiral", "future": [1, 2], "children": [
                            {"id": "p-4", "type": "block", "content": {"terminal": "t4"}, "pinned": true}
                        ]}
                    ]}},
                {"id": "tb-2", "name": "", "root":
                    {"id": "p-5", "type": "block", "title": 7, "content": {"terminal": "t5"}}}
            ]},
            {"id": "sp-api", "name": "", "folder": "~/src/api", "tabs": [
                {"id": "tb-test", "name": "test", "root":
                    {"id": "p-6", "type": "block", "content": {"terminal": "t6"}}}
            ]}
        ]
    })
}

/// `out` is `before` with only the value at `pointer` changed to `want`
/// (None: the key removed). Compared as JSON values, so every other field,
/// node and unknown type is as read.
fn only_changed(before: &Value, out: &Value, pointer: &str, want: Option<Value>) {
    assert_eq!(out.pointer(pointer).cloned(), want, "{pointer} in {out}");
    let (parent, key) = pointer.rsplit_once('/').unwrap();
    let mut back = out.clone();
    let object = back.pointer_mut(parent).unwrap().as_object_mut().unwrap();
    match before.pointer(pointer) {
        Some(old) => {
            object.insert(key.to_owned(), old.clone());
        }
        None => {
            object.remove(key);
        }
    }
    assert_eq!(&back, before, "something besides {pointer} changed");
}

fn space(id: &str) -> RenameTarget {
    RenameTarget::Space(id.into())
}
fn tab(id: &str) -> RenameTarget {
    RenameTarget::Tab(id.into())
}
fn pane(id: &str) -> RenameTarget {
    RenameTarget::Pane(id.into())
}

// ---- set a name by id ----

#[test]
fn a_space_is_renamed_by_its_id() {
    let d = doc();
    let out = set_name(&d, &space("sp-api"), "backend").unwrap();
    only_changed(&d, &out, "/spaces/1/name", Some(json!("backend")));
}

#[test]
fn a_tab_is_renamed_by_its_id() {
    // Scenario "Renaming a tab": the tab called "2" becomes "tests".
    let d = doc();
    let out = set_name(&d, &tab("tb-2"), "tests").unwrap();
    only_changed(&d, &out, "/spaces/0/tabs/1/name", Some(json!("tests")));
    let read = desk(&out).unwrap();
    assert_eq!(read.spaces[0].tabs[1].name, "tests");
}

#[test]
fn a_pane_gets_a_title_by_its_id() {
    let d = doc();
    let out = set_name(&d, &pane("p-2"), "logs").unwrap();
    only_changed(
        &d,
        &out,
        "/spaces/0/tabs/0/root/children/1/children/0/title",
        Some(json!("logs")),
    );
    let out = set_name(&d, &pane("p-1"), "api server").unwrap();
    only_changed(
        &d,
        &out,
        "/spaces/0/tabs/0/root/children/0/title",
        Some(json!("api server")),
    );
}

#[test]
fn a_pane_inside_an_unknown_node_type_is_found() {
    let d = doc();
    let out = set_name(&d, &pane("p-4"), "worker").unwrap();
    only_changed(
        &d,
        &out,
        "/spaces/0/tabs/0/root/children/2/children/0/title",
        Some(json!("worker")),
    );
}

#[test]
fn the_target_is_found_by_id_never_by_position() {
    // The same ids in another order: the rename follows the id.
    let mut d = doc();
    let tabs = d["spaces"][0]["tabs"].as_array_mut().unwrap();
    tabs.reverse();
    let spaces = d["spaces"].as_array_mut().unwrap();
    spaces.reverse();
    let out = set_name(&d, &tab("tb-2"), "tests").unwrap();
    only_changed(&d, &out, "/spaces/1/tabs/0/name", Some(json!("tests")));
    let out = set_name(&d, &space("sp-web"), "site").unwrap();
    only_changed(&d, &out, "/spaces/1/name", Some(json!("site")));
    let row = d["spaces"][1]["tabs"][1]["root"]["children"]
        .as_array_mut()
        .unwrap();
    row.reverse();
    let out = set_name(&d, &pane("p-1"), "db").unwrap();
    only_changed(
        &d,
        &out,
        "/spaces/1/tabs/1/root/children/2/title",
        Some(json!("db")),
    );
}

// ---- empty names ----

#[test]
fn an_empty_name_removes_a_panes_title() {
    let d = doc();
    let out = set_name(&d, &pane("p-1"), "").unwrap();
    only_changed(&d, &out, "/spaces/0/tabs/0/root/children/0/title", None);
    // A pane without a title stays without one.
    let out = set_name(&d, &pane("p-2"), "").unwrap();
    assert_eq!(out, d);
}

#[test]
fn an_empty_name_is_written_empty_for_a_tab_or_a_space() {
    // Scenario "An empty tab name": called by its number again.
    let d = doc();
    let out = set_name(&d, &tab("tb-main"), "").unwrap();
    only_changed(&d, &out, "/spaces/0/tabs/0/name", Some(json!("")));
    assert_eq!(desk(&out).unwrap().spaces[0].tabs[0].name, "1");
    let out = set_name(&d, &space("sp-web"), "").unwrap();
    only_changed(&d, &out, "/spaces/0/name", Some(json!("")));
    assert_eq!(desk(&out).unwrap().spaces[0].name, "website");
}

#[test]
fn a_name_of_only_whitespace_counts_as_empty() {
    // The dialog compares cleaned text; whitespace cleans to nothing.
    let d = doc();
    let out = set_name(&d, &tab("tb-main"), " \t ").unwrap();
    only_changed(&d, &out, "/spaces/0/tabs/0/name", Some(json!("")));
    let out = set_name(&d, &pane("p-1"), "  ").unwrap();
    only_changed(&d, &out, "/spaces/0/tabs/0/root/children/0/title", None);
}

#[test]
fn a_tab_or_space_without_a_name_key_gets_one() {
    let mut d = doc();
    d["spaces"][1]["tabs"][0]
        .as_object_mut()
        .unwrap()
        .remove("name");
    let out = set_name(&d, &tab("tb-test"), "unit").unwrap();
    only_changed(&d, &out, "/spaces/1/tabs/0/name", Some(json!("unit")));
}

// ---- nothing to write ----

#[test]
fn a_missing_target_writes_nothing() {
    let d = doc();
    for target in [
        space("sp-gone"),
        tab("tb-gone"),
        pane("p-gone"),
        // Kinds are not mixed up: a tab id is not a space, a space id not a tab.
        space("tb-main"),
        tab("sp-web"),
        // A container is not a pane, a tab is not a pane.
        pane("n-row"),
        pane("tb-main"),
        space(""),
        tab(""),
        pane(""),
    ] {
        assert_eq!(set_name(&d, &target, "x"), None, "{target:?}");
    }
}

#[test]
fn a_document_of_another_shape_writes_nothing() {
    for d in [
        Value::Null,
        json!("text"),
        json!([]),
        json!({}),
        json!({"spaces": 3}),
    ] {
        for target in [space("sp-web"), tab("tb-main"), pane("p-1")] {
            assert_eq!(set_name(&d, &target, "x"), None, "{d} {target:?}");
        }
    }
    // Tabs that are not a list hold no tab or pane; the space itself reads.
    let d = json!({"spaces": [{"id": "sp-web", "tabs": 3}]});
    for target in [tab("tb-main"), pane("p-1")] {
        assert_eq!(set_name(&d, &target, "x"), None, "{target:?}");
    }
    let out = set_name(&d, &space("sp-web"), "x").unwrap();
    only_changed(&d, &out, "/spaces/0/name", Some(json!("x")));
}

#[test]
fn an_id_held_twice_is_not_a_target() {
    // Two tabs (or panes, or spaces) share an id: the phone cannot tell which
    // one it showed, so neither is written; nor is the id the reading made up
    // for the second ("tb-x#2").
    let block = |id: &str, t: &str| json!({"id": id, "type": "block", "content": {"terminal": t}});
    let d = json!({"spaces": [
        {"id": "sp-x", "name": "a", "tabs": [
            {"id": "tb-x", "name": "one", "root": block("p-x", "t1")},
            {"id": "tb-x", "name": "two", "root": block("p-x", "t2")},
            {"name": "no id", "root": block("p-y", "t3")}
        ]},
        {"id": "sp-x", "name": "b", "tabs": []}
    ]});
    let read = desk(&d).unwrap();
    let ids: Vec<_> = read.spaces[0].tabs.iter().map(|t| t.id.clone()).collect();
    for target in [
        tab("tb-x"),
        tab(&ids[1]),
        tab(&ids[2]),
        space("sp-x"),
        space(&read.spaces[1].id),
        pane("p-x"),
    ] {
        assert_eq!(set_name(&d, &target, "x"), None, "{target:?}");
    }
    // The pane with an id of its own still can be.
    assert!(set_name(&d, &pane("p-y"), "x").is_some());
}

// ---- the pane title read ----

#[test]
fn a_panes_title_is_read_as_its_name() {
    // Scenario "A named pane": a block for t1 titled "server", one for t2 without.
    let d = doc();
    let read = desk(&d).unwrap();
    let cells = &read.spaces[0].tabs[0].cells;
    assert_eq!(cells[0].title.as_deref(), Some("server"));
    assert_eq!(cells[0].id.as_deref(), Some("p-1"));
    assert_eq!(cells[1].title, None);
    assert_eq!(cells[1].id.as_deref(), Some("p-2"));
    // A title that is not a string is no name.
    assert_eq!(read.spaces[0].tabs[1].cells[0].title, None);
    // A block without an id has none.
    let d = json!({"spaces": [{"id": "s", "tabs": [{"root": {"content": {"terminal": "t1"}, "title": "x"}}]}]});
    let cell = &desk(&d).unwrap().spaces[0].tabs[0].cells[0];
    assert_eq!(cell.id, None);
    assert_eq!(cell.title.as_deref(), Some("x"));
}

#[test]
fn a_tab_and_a_space_keep_the_name_they_were_given() {
    let read = desk(&doc()).unwrap();
    assert_eq!(read.spaces[0].own_name, "website");
    assert_eq!(read.spaces[1].own_name, "");
    assert_eq!(read.spaces[1].name, "api");
    assert_eq!(read.spaces[0].tabs[0].own_name, "main");
    assert_eq!(read.spaces[0].tabs[1].own_name, "");
    assert_eq!(read.spaces[0].tabs[1].name, "2");
}

#[test]
fn pane_titles_name_the_terminals_in_them() {
    let titles = pane_titles(&desk(&doc()).unwrap());
    assert_eq!(titles.get("t1").map(String::as_str), Some("server"));
    assert_eq!(titles.len(), 1, "{titles:?}");
}

#[test]
fn a_terminal_in_two_panes_takes_its_first_panes_title() {
    let block = |id: &str, t: &str, title: Option<&str>| {
        let mut b = json!({"id": id, "type": "block", "content": {"terminal": t}});
        if let Some(title) = title {
            b["title"] = json!(title);
        }
        b
    };
    let d = json!({"spaces": [{"id": "s", "tabs": [
        {"id": "a", "root": {"type": "row", "children": [
            block("p1", "t7", None), block("p2", "t8", Some("first"))]}},
        {"id": "b", "root": {"type": "row", "children": [
            block("p3", "workstation/t7", Some("second")), block("p4", "t8", Some("later"))]}}
    ]}]});
    let titles = pane_titles(&desk(&d).unwrap());
    assert_eq!(titles.get("t7"), None);
    assert_eq!(titles.get("t8").map(String::as_str), Some("first"));
}

// ---- offered only where it can work (D4) ----

/// Every space and tab the reading marks renamable is one `set_name` finds,
/// and every one it does not is one `set_name` refuses; a pane carries its
/// id only when `set_name` finds it by that id.
fn renamable_matches_set_name(d: &Value) {
    let read = desk(d).unwrap();
    for s in &read.spaces {
        let found = set_name(d, &space(&s.id), "x").is_some();
        assert_eq!(s.renamable, found, "space {}", s.id);
        for t in &s.tabs {
            let found = set_name(d, &tab(&t.id), "x").is_some();
            assert_eq!(t.renamable, found, "tab {}", t.id);
            for c in &t.cells {
                if let Some(id) = &c.id {
                    assert!(set_name(d, &pane(id), "x").is_some(), "pane {id}");
                }
            }
        }
    }
}

#[test]
fn only_ids_of_the_documents_own_are_renamable() {
    // A clean document: every space, tab and pane can be renamed.
    let d = doc();
    let read = desk(&d).unwrap();
    assert!(read.spaces.iter().all(|s| s.renamable));
    assert!(
        read.spaces
            .iter()
            .flat_map(|s| &s.tabs)
            .all(|t| t.renamable)
    );
    assert_eq!(read.spaces[0].tabs[0].cells[0].id.as_deref(), Some("p-1"));
    renamable_matches_set_name(&d);

    // Ids held twice, made up by the reading, or missing: not offered.
    let block = |id: &str, t: &str| json!({"id": id, "type": "block", "content": {"terminal": t}});
    let d = json!({"spaces": [
        {"id": "sp-x", "name": "a", "tabs": [
            {"id": "tb-x", "name": "one", "root": block("p-x", "t1")},
            {"id": "tb-x", "name": "two", "root": block("p-x", "t2")},
            {"name": "no id", "root": block("p-y", "t3")},
            {"id": "tb-ok", "root": block("p-z", "t4")}
        ]},
        {"id": "sp-x", "name": "b", "tabs": []},
        {"id": "sp-ok", "tabs": []}
    ]});
    let read = desk(&d).unwrap();
    let flags: Vec<_> = read.spaces.iter().map(|s| s.renamable).collect();
    assert_eq!(flags, [false, false, true]);
    let tabs = &read.spaces[0].tabs;
    let flags: Vec<_> = tabs.iter().map(|t| t.renamable).collect();
    assert_eq!(flags, [false, false, false, true]);
    let ids: Vec<_> = tabs.iter().map(|t| t.cells[0].id.as_deref()).collect();
    assert_eq!(ids, [None, None, Some("p-y"), Some("p-z")]);
    renamable_matches_set_name(&d);

    // A tab whose own id looks like one the reading makes up.
    let d = json!({"spaces": [{"id": "s", "tabs": [
        {"id": "a", "root": block("p1", "t1")},
        {"id": "a", "root": block("p2", "t2")},
        {"id": "a#2", "root": block("p3", "t3")}
    ]}]});
    renamable_matches_set_name(&d);
}

// ---- only a block is a pane (Codex 253, finding 1) ----

#[test]
fn only_a_block_is_a_pane() {
    // A node of another type with an id and object content is no pane: it is
    // not counted, offered or written, and its id does not make a block's id
    // look held twice. A block inside an unknown container still is one
    // (a_pane_inside_an_unknown_node_type_is_found).
    let d = json!({"spaces": [{"id": "s", "tabs": [
        {"id": "a", "root": {"id": "n-row", "type": "row", "children": [
            {"id": "p-f", "type": "future", "content": {"terminal": "t8"}},
            {"id": "p-g", "content": {"metadata": true}},
            {"id": "p-1", "type": "block", "content": {"terminal": "t1"}},
            {"id": "p-1", "type": "future", "content": {"metadata": true}}
        ]}}
    ]}]});
    for id in ["p-f", "p-g"] {
        assert_eq!(set_name(&d, &pane(id), "x"), None, "{id}");
    }
    let out = set_name(&d, &pane("p-1"), "x").unwrap();
    only_changed(
        &d,
        &out,
        "/spaces/0/tabs/0/root/children/2/title",
        Some(json!("x")),
    );
    let read = desk(&d).unwrap();
    let ids: Vec<_> = read.spaces[0].tabs[0]
        .cells
        .iter()
        .map(|c| c.id.as_deref())
        .collect();
    assert_eq!(ids, [None, None, Some("p-1"), None]);
    renamable_matches_set_name(&d);
}

// ---- the document's text kept as read (Codex 253, finding 2) ----

/// A layout as a core sends it, with numbers no `f64` or `u64` holds exactly
/// and spacing of its own.
const TEXT: &str = r#"{"format":3,"futureCounter":18446744073709551617,"ratio":0.1000000000000000055511151231257827,"big":1E2,
 "spaces":[{"id":"sp-web","name":"website","tabs":[
  {"id":"tb-main","name":"main","root":{"id":"p-1","type":"block","title":"server","content":{"terminal":"t1"},"n":-0.0}},
  {"id":"tb-2","name":"","root":{"id":"p-2","type":"block","content":{"terminal":"t2"}, "w": 1.50}}]}]}"#;

#[test]
fn a_rename_changes_only_its_field_in_the_text() {
    let out = set_name_text(TEXT, &tab("tb-2"), "tests").unwrap();
    assert_eq!(out, TEXT.replace(r#""name":"","#, r#""name":"tests","#));
    let out = set_name_text(TEXT, &space("sp-web"), "site").unwrap();
    assert_eq!(out, TEXT.replace(r#""name":"website""#, r#""name":"site""#));
    // A pane without a title gets one after its last field.
    let out = set_name_text(TEXT, &pane("p-2"), "logs").unwrap();
    assert_eq!(
        out,
        TEXT.replace(r#""w": 1.50}"#, r#""w": 1.50,"title":"logs"}"#)
    );
    // An empty name removes a pane's title.
    let out = set_name_text(TEXT, &pane("p-1"), " ").unwrap();
    assert_eq!(out, TEXT.replace(r#""title":"server","#, ""));
    // A name is written as a JSON string, whatever it holds.
    let out = set_name_text(TEXT, &pane("p-1"), "a \"b\" \\ ü").unwrap();
    assert_eq!(
        out,
        TEXT.replace(r#""title":"server""#, r#""title":"a \"b\" \\ ü""#)
    );
    // Nothing to write: a missing target, or text that is not JSON.
    assert_eq!(set_name_text(TEXT, &pane("p-gone"), "x"), None);
    assert_eq!(set_name_text("{\"spaces\":", &space("sp-web"), "x"), None);
}

#[test]
fn the_text_edit_agrees_with_the_value_edit() {
    // Every target of `doc()`, compact and pretty: the text written reads
    // back as the value `set_name` gives.
    let d = doc();
    let targets = [
        space("sp-web"),
        space("sp-api"),
        tab("tb-main"),
        tab("tb-2"),
        tab("tb-test"),
        pane("p-1"),
        pane("p-2"),
        pane("p-3"),
        pane("p-4"),
        pane("p-5"),
        pane("p-6"),
        pane("p-gone"),
        pane("n-row"),
    ];
    for text in [d.to_string(), serde_json::to_string_pretty(&d).unwrap()] {
        for target in &targets {
            for name in ["x", ""] {
                let want = set_name(&d, target, name);
                let got = set_name_text(&text, target, name)
                    .map(|t| serde_json::from_str::<Value>(&t).unwrap());
                assert_eq!(got, want, "{target:?} {name:?}");
            }
        }
    }
}

#[test]
fn clearing_a_pane_name_keeps_every_other_byte() {
    // Codex 271 finding 3: compared as text, never reparsed.
    let text = r#"{"spaces":[{"id":"s", "name":"a","tabs":[{"id":"t","name":"b",
  "root":{ "id":"p",   "type":"block", "content":{}, "title":"x" }}]}]}"#;
    let out = set_name_text(text, &pane("p"), "").unwrap();
    assert_eq!(out, text.replace(r#", "title":"x""#, ""));
    // Pretty, the title between two fields: its line is emptied, no other.
    let pretty = serde_json::to_string_pretty(&doc()).unwrap();
    assert!(pretty.contains(r#""title": "server","#), "{pretty}");
    let out = set_name_text(&pretty, &pane("p-1"), "").unwrap();
    assert_eq!(out, pretty.replacen(r#""title": "server","#, "", 1));
    // A title held twice: both copies go.
    let twice = r#"{"spaces":[{"id":"s","tabs":[{"id":"t","root":
  {"id":"p", "title":"shadow" ,"type":"block","content":{},"title":"live"}}]}]}"#;
    let out = set_name_text(twice, &pane("p"), "").unwrap();
    assert_eq!(
        out,
        twice
            .replace(r#""title":"shadow" ,"#, "")
            .replace(r#","title":"live""#, "")
    );
    let out = set_name_text(twice, &pane("p"), "logs").unwrap();
    assert_eq!(out, twice.replace("shadow", "logs").replace("live", "logs"));
}
