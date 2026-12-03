//! Renaming through a fake core (rename-from-phone tasks 2.2-2.3, D1-D3):
//! one write with the version read, a conflict read again and retried at most
//! three tries in all, nothing written for a target that is gone, no retry on
//! other refusals; and the pane's name in the agents list.

use super::desk::{answer, barrier, connect, held, read, ready};
use super::*;
use crate::hub::rename::{RenameOutcome, RenameTarget};

fn block(id: &str, terminal: &str) -> Value {
    json!({"id": id, "type": "block", "content": {"terminal": terminal}})
}

fn doc() -> Value {
    json!({"format": 3, "spaces": [
        {"id": "sp-web", "name": "website", "folder": "~/src/website", "tabs": [
            {"id": "tb-main", "name": "main", "root": {"id": "n-row", "type": "row", "children": [
                {"id": "p-1", "type": "block", "title": "server", "content": {"terminal": "t1"}},
                block("p-2", "t2")]}},
            {"id": "tb-2", "name": "", "root": block("p-3", "t3")}]},
        {"id": "sp-api", "name": "", "folder": "~/src/api", "tabs": []}]})
}

/// `doc()` after the desk split the pane `p-2` (the app's own write).
fn split_doc() -> Value {
    let mut d = doc();
    d["spaces"][0]["tabs"][0]["root"]["children"][1] = json!({"id": "n-col", "type": "column",
        "children": [block("p-2", "t2"), block("p-9", "t9")]});
    d
}

fn agent(address: &str, title: &str) -> Value {
    json!({"address": address, "state": "live", "reported": true, "parent": null, "turn": 0,
           "name": null, "title": title, "status": {"state": "idle", "app": "claude"}})
}

fn tab(id: &str) -> RenameTarget {
    RenameTarget::Tab { id: id.into() }
}

/// A connected workstation whose layout is `doc()`, read once.
async fn desk_up(r: &mut Rig, terminals: Vec<Value>) -> Core {
    let mut core = connect(r, terminals).await;
    ready(r, &mut core, doc()).await;
    barrier(r, &mut core).await;
    core
}

fn start(r: &Rig, target: RenameTarget, name: &str) -> tokio::task::JoinHandle<RenameOutcome> {
    let hub = r.hub.clone();
    let name = name.to_owned();
    tokio::spawn(async move { hub.rename(WS, target, name).await })
}

/// The next write of the layout document.
async fn write(core: &mut Core) -> Value {
    let req = core.expect("doc.set").await;
    assert_eq!(req["params"]["name"], "herdr-app", "{req}");
    req
}

fn renamed(value: &Value, tab_index: usize, name: &str) -> Value {
    let mut v = value.clone();
    v["spaces"][0]["tabs"][tab_index]["name"] = json!(name);
    v
}

#[tokio::test(start_paused = true)]
async fn one_write_with_the_version_read() {
    // Scenario "Renaming a tab": one write, the rest of the document unchanged.
    let mut r = rig("rename-one");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    assert_eq!(set["params"]["version"], 7, "{set}");
    assert_eq!(set["params"]["value"], renamed(&doc(), 1, "tests"));
    core.reply(&set, json!({"version": 8})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Renamed);
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_conflict_reads_again_and_keeps_the_desks_change() {
    // Scenario "The desk wrote in between": the split stays.
    let mut r = rig("rename-conflict");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    assert_eq!(set["params"]["version"], 7);
    core.refuse(&set, "conflict", "version mismatch").await;
    let req = read(&mut core).await;
    answer(&mut core, &req, split_doc(), 8).await;
    let set = write(&mut core).await;
    assert_eq!(set["params"]["version"], 8, "{set}");
    assert_eq!(set["params"]["value"], renamed(&split_doc(), 1, "tests"));
    core.reply(&set, json!({"version": 9})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Renamed);
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn three_conflicts_in_a_row_give_up() {
    // Scenario "The desk kept changing".
    let mut r = rig("rename-three");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, tab("tb-main"), "build");
    for version in [7, 8, 9] {
        let req = read(&mut core).await;
        answer(&mut core, &req, doc(), version).await;
        let set = write(&mut core).await;
        assert_eq!(set["params"]["version"], version);
        assert_eq!(set["params"]["value"], renamed(&doc(), 0, "build"));
        core.refuse(&set, "conflict", "version mismatch").await;
    }
    assert_eq!(task.await.unwrap(), RenameOutcome::DeskKeptChanging);
    // No fourth read or write.
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_target_gone_after_a_conflict_is_not_written() {
    let mut r = rig("rename-gone-later");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    core.refuse(&set, "conflict", "version mismatch").await;
    let mut closed = doc();
    closed["spaces"][0]["tabs"].as_array_mut().unwrap().pop();
    let req = read(&mut core).await;
    answer(&mut core, &req, closed, 8).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Gone);
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_missing_target_is_not_written() {
    let mut r = rig("rename-missing");
    let mut core = desk_up(&mut r, vec![]).await;
    for target in [
        tab("tb-gone"),
        RenameTarget::Space {
            id: "sp-gone".into(),
        },
        RenameTarget::Pane {
            id: "p-gone".into(),
        },
    ] {
        let task = start(&r, target.clone(), "x");
        let req = read(&mut core).await;
        answer(&mut core, &req, doc(), 7).await;
        assert_eq!(task.await.unwrap(), RenameOutcome::Gone, "{target:?}");
        barrier(&r, &mut core).await;
    }
}

#[tokio::test(start_paused = true)]
async fn other_refusals_are_not_retried() {
    let mut r = rig("rename-refused");
    let mut core = desk_up(&mut r, vec![]).await;
    // The write refused otherwise.
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    core.refuse(&set, "failed", "disk full").await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Failed);
    barrier(&r, &mut core).await;
    // The read refused: nothing written.
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    core.refuse(&req, "failed", "cannot read").await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Failed);
    barrier(&r, &mut core).await;
    assert!(
        std::fs::read_to_string(r.dir.join(LOG_FILE))
            .unwrap()
            .contains("herdr-app")
    );
}

#[tokio::test(start_paused = true)]
async fn not_connected() {
    let r = rig("rename-offline");
    r.add_trusted(WS, WS_KEY);
    // Listed but paused: no connection, no call.
    assert_eq!(
        r.hub.rename(WS, tab("tb-2"), "tests".into()).await,
        RenameOutcome::NotConnected
    );
    assert_eq!(
        r.hub.rename("nowhere", tab("tb-2"), "tests".into()).await,
        RenameOutcome::NotConnected
    );
}

#[tokio::test(start_paused = true)]
async fn the_connection_going_mid_rename_is_not_connected() {
    let mut r = rig("rename-lost");
    let mut core = desk_up(&mut r, vec![]).await;
    r.dialer.fail(WS, Some(Fail::Unreachable));
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    write(&mut core).await;
    core.exit(0, "");
    assert_eq!(task.await.unwrap(), RenameOutcome::NotConnected);
}

#[tokio::test(start_paused = true)]
async fn a_pane_is_renamed_and_named_by_it_on_the_phone() {
    // Scenario "Renaming a pane", then an empty name removing it again.
    let mut r = rig("rename-pane");
    let mut core = desk_up(
        &mut r,
        vec![
            agent("t1", "Pricing page copy"),
            agent("t2", "Fix login redirect"),
        ],
    )
    .await;
    let s = r.hub.snapshot();
    let cells = &held(&s).spaces[0].tabs[0].cells;
    assert_eq!(cells[0].pane_id.as_deref(), Some("p-1"));
    assert_eq!(cells[0].title.as_deref(), Some("server"));
    assert_eq!(cells[1].pane_id.as_deref(), Some("p-2"));
    assert_eq!(cells[1].title, None);
    assert_eq!(held(&s).spaces[0].tabs[1].own_name, "");
    assert_eq!(held(&s).spaces[0].tabs[1].name, "2");
    assert_eq!(held(&s).spaces[1].own_name, "");
    assert_eq!(held(&s).spaces[0].own_name, "website");
    // D4: the ids are the document's own, so all can be renamed.
    assert!(held(&s).spaces.iter().all(|sp| sp.renamable));
    assert!(held(&s).spaces[0].tabs.iter().all(|t| t.renamable));
    let name = |s: &HubSnapshot, a: &str| {
        s.agents
            .iter()
            .find(|row| row.address == a)
            .map(|row| row.name.clone())
    };
    assert_eq!(name(&s, "t1").as_deref(), Some("server"));
    assert_eq!(name(&s, "t2").as_deref(), Some("Fix login redirect"));

    let task = start(&r, RenameTarget::Pane { id: "p-2".into() }, "api");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    let mut want = doc();
    want["spaces"][0]["tabs"][0]["root"]["children"][1]["title"] = json!("api");
    assert_eq!(set["params"]["value"], want);
    core.reply(&set, json!({"version": 8})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Renamed);
    // The core announces the change; the phone reads it and names t2 "api".
    core.event(1, "doc", "", json!({"name": "herdr-app"})).await;
    let req = read(&mut core).await;
    answer(&mut core, &req, want.clone(), 8).await;
    r.until("t2 named by its pane", |s| {
        name(s, "t2").as_deref() == Some("api")
    })
    .await;

    let task = start(&r, RenameTarget::Pane { id: "p-1".into() }, "");
    let req = read(&mut core).await;
    answer(&mut core, &req, want.clone(), 8).await;
    let set = write(&mut core).await;
    let mut cleared = want.clone();
    cleared["spaces"][0]["tabs"][0]["root"]["children"][0]
        .as_object_mut()
        .unwrap()
        .remove("title");
    assert_eq!(set["params"]["value"], cleared);
    core.reply(&set, json!({"version": 9})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Renamed);
    core.event(2, "doc", "", json!({"name": "herdr-app"})).await;
    let req = read(&mut core).await;
    answer(&mut core, &req, cleared, 9).await;
    r.until("t1 named by its title again", |s| {
        name(s, "t1").as_deref() == Some("Pricing page copy")
    })
    .await;
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn an_other_terminal_is_named_by_its_pane() {
    let mut r = rig("rename-other");
    let shell = json!({"address": "t3", "state": "live", "reported": false, "status": null,
                       "argv": ["/usr/bin/zsh"], "title": "dev@workstation: ~"});
    let mut core = connect(&mut r, vec![shell]).await;
    let mut d = doc();
    d["spaces"][0]["tabs"][1]["root"]["title"] = json!("logs");
    ready(&mut r, &mut core, d).await;
    let s = r
        .until("t3 named by its pane", |s| {
            s.others
                .iter()
                .any(|o| o.address == "t3" && o.name == "logs")
        })
        .await;
    assert_eq!(
        held(&s).spaces[0].tabs[1].cells[0].title.as_deref(),
        Some("logs")
    );
    barrier(&r, &mut core).await;
}

// ---- fix round, Codex 253 ----

fn pane(id: &str) -> RenameTarget {
    RenameTarget::Pane { id: id.into() }
}

#[tokio::test(start_paused = true)]
async fn a_pane_replaced_by_another_node_is_gone() {
    // Finding 1: after a conflict the desk holds a node of another type with
    // the pane's id; it is no pane, so nothing is written a second time.
    let mut r = rig("rename-not-a-block");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, pane("p-2"), "api");
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 7).await;
    let set = write(&mut core).await;
    core.refuse(&set, "conflict", "version mismatch").await;
    let mut replaced = doc();
    replaced["spaces"][0]["tabs"][0]["root"]["children"][1] =
        json!({"id": "p-2", "type": "future", "content": {"metadata": true}});
    let req = read(&mut core).await;
    answer(&mut core, &req, replaced, 8).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Gone);
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn numbers_are_written_back_as_read() {
    // Finding 2: a number no `Value` holds exactly (beyond u64, more digits
    // than an f64) goes back to the desk as the desk wrote it.
    let mut r = rig("rename-raw");
    let mut core = desk_up(&mut r, vec![]).await;
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    let value = r#"{"format":3,"futureCounter":18446744073709551617,"ratio":0.1000000000000000055511151231257827,"spaces":[{"id":"sp-web","name":"website","tabs":[{"id":"tb-2","name":"","root":{"id":"p-3","type":"block","content":{"terminal":"t3"}}}]}]}"#;
    let reply = format!(
        r#"{{"jsonrpc":"2.0","id":{},"result":{{"value":{value},"version":7}}}}"#,
        req["id"]
    );
    core.send(0, wire::DATA, reply.as_bytes()).await;
    let (set, text) = core.request_text().await;
    assert_eq!(set["method"], "doc.set", "{text}");
    assert_eq!(set["params"]["version"], 7, "{text}");
    let want = value.replace(r#""name":"","#, r#""name":"tests","#);
    assert!(text.contains(&format!(r#""value":{want}"#)), "{text}");
    assert!(
        text.contains(r#""futureCounter":18446744073709551617,"#),
        "{text}"
    );
    core.reply(&set, json!({"version": 8})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Renamed);
    barrier(&r, &mut core).await;
}

#[tokio::test(start_paused = true)]
async fn a_read_without_a_version_writes_nothing() {
    // Finding 5: no version from the read, no write.
    let mut r = rig("rename-no-version");
    let mut core = desk_up(&mut r, vec![]).await;
    for version in [
        None,
        Some(json!(null)),
        Some(json!("7")),
        Some(json!({"n": 7})),
    ] {
        let task = start(&r, tab("tb-2"), "tests");
        let req = read(&mut core).await;
        let mut result = json!({"value": doc()});
        if let Some(v) = &version {
            result["version"] = v.clone();
        }
        core.reply(&req, result).await;
        assert_eq!(task.await.unwrap(), RenameOutcome::Failed, "{version:?}");
        barrier(&r, &mut core).await;
    }
}

/// Whether the held desk offers Rename anywhere: (spaces, tabs, panes).
fn offered(s: &HubSnapshot) -> (bool, bool, bool) {
    let d = held(s);
    let tabs = || d.spaces.iter().flat_map(|sp| &sp.tabs);
    (
        d.spaces.iter().any(|sp| sp.renamable),
        tabs().any(|t| t.renamable),
        tabs().flat_map(|t| &t.cells).any(|c| c.pane_id.is_some()),
    )
}

#[tokio::test(start_paused = true)]
async fn rename_is_offered_only_from_a_read_on_this_connection() {
    // Finding 3: the held layout stays for browsing, but Rename is offered
    // only while it came from a good read on the connection there is now.
    let mut r = rig("rename-fresh");
    let mut core = desk_up(&mut r, vec![]).await;
    assert_eq!(offered(&r.hub.snapshot()), ALL);
    // A refresh refused on the same connection.
    core.event(1, "doc", "", json!({"name": "herdr-app"})).await;
    let req = read(&mut core).await;
    core.refuse(&req, "failed", "cannot read").await;
    barrier(&r, &mut core).await;
    let s = r.hub.snapshot();
    assert_eq!(held(&s).spaces[0].name, "website");
    assert_eq!(offered(&s), NONE);
    // A good read offers it again.
    core.event(2, "doc", "", json!({"name": "herdr-app"})).await;
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 2).await;
    r.until("offered again", |s| offered(s) == ALL).await;
    barrier(&r, &mut core).await;
    // Reconnected: connected before the new read lands.
    r.dialer.fail(WS, Some(Fail::Unreachable));
    core.exit(0, "");
    r.until_state(WS, |s| matches!(s, MachineState::Unreachable { .. }))
        .await;
    r.dialer.fail(WS, None);
    r.hub.retry();
    let mut core = r.core().await;
    core.serve_start = true;
    core.connect("0.1.15", vec![]).await;
    let req = read(&mut core).await;
    let s = r.until_state(WS, connected).await;
    assert_eq!(held(&s).spaces[0].name, "website");
    assert_eq!(offered(&s), NONE);
    // The new connection's read refused: still none.
    core.refuse(&req, "failed", "cannot read").await;
    barrier(&r, &mut core).await;
    assert_eq!(offered(&r.hub.snapshot()), NONE);
    // Its next good read offers it.
    core.event(1, "doc", "", json!({"name": "herdr-app"})).await;
    let req = read(&mut core).await;
    answer(&mut core, &req, doc(), 3).await;
    r.until("offered on the new connection", |s| offered(s) == ALL)
        .await;
    barrier(&r, &mut core).await;
}

const ALL: (bool, bool, bool) = (true, true, true);
const NONE: (bool, bool, bool) = (false, false, false);

/// A doc event, its read answered with `result`, and every frame handled.
async fn refresh(r: &Rig, core: &mut Core, seq: u64, result: Value) {
    core.event(seq, "doc", "", json!({"name": "herdr-app"}))
        .await;
    let req = read(core).await;
    core.reply(&req, result).await;
    barrier(r, core).await;
}

#[tokio::test(start_paused = true)]
async fn a_rename_read_that_fails_withdraws_the_offer() {
    // Codex 271 finding 2: the rename's own read counts like a background
    // one; the held desk stays for browsing (D4).
    let mut r = rig("rename-read-fails");
    let mut core = desk_up(&mut r, vec![]).await;
    assert_eq!(offered(&r.hub.snapshot()), ALL);
    // Refused.
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    core.refuse(&req, "failed", "cannot read").await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Failed);
    barrier(&r, &mut core).await;
    let s = r.hub.snapshot();
    assert_eq!(held(&s).spaces[0].name, "website");
    assert_eq!(offered(&s), NONE);
    refresh(&r, &mut core, 1, json!({"value": doc(), "version": 2})).await;
    assert_eq!(offered(&r.hub.snapshot()), ALL);
    // Answered without a version.
    let task = start(&r, tab("tb-2"), "tests");
    let req = read(&mut core).await;
    core.reply(&req, json!({"value": doc()})).await;
    assert_eq!(task.await.unwrap(), RenameOutcome::Failed);
    barrier(&r, &mut core).await;
    assert_eq!(offered(&r.hub.snapshot()), NONE);
    refresh(&r, &mut core, 2, json!({"value": doc(), "version": 3})).await;
    assert_eq!(offered(&r.hub.snapshot()), ALL);
}

#[tokio::test(start_paused = true)]
async fn a_read_without_a_numeric_version_is_not_fresh() {
    // Codex 271 finding 2: browsing may use it, Rename is not offered.
    let mut r = rig("rename-unversioned");
    let mut core = connect(&mut r, vec![]).await;
    let req = read(&mut core).await;
    core.reply(&req, json!({"value": doc()})).await;
    let s = r.until("desk shown", |s| view(s, WS).desk.is_some()).await;
    assert_eq!(held(&s).spaces[0].name, "website");
    assert_eq!(offered(&s), NONE);
    barrier(&r, &mut core).await;
    let mut seq = 1;
    for (good, version) in [json!(null), json!("9"), json!(2.5), json!({"n": 9})]
        .into_iter()
        .enumerate()
    {
        refresh(
            &r,
            &mut core,
            seq,
            json!({"value": doc(), "version": version}),
        )
        .await;
        let s = r.hub.snapshot();
        assert_eq!(held(&s).spaces[0].name, "website", "{version}");
        assert_eq!(offered(&s), NONE, "{version}");
        let result = json!({"value": doc(), "version": good + 2});
        refresh(&r, &mut core, seq + 1, result).await;
        assert_eq!(offered(&r.hub.snapshot()), ALL, "after {version}");
        seq += 2;
    }
}

#[tokio::test(start_paused = true)]
async fn an_unreadable_read_keeps_the_desk_and_withdraws_the_offer() {
    // Codex 271 finding 2: like a refusal, not a new desk.
    let mut r = rig("rename-unreadable");
    let mut core = desk_up(&mut r, vec![]).await;
    refresh(
        &r,
        &mut core,
        1,
        json!({"value": {"spaces": 3}, "version": 5}),
    )
    .await;
    let s = r.hub.snapshot();
    assert_eq!(held(&s).note, None);
    assert_eq!(held(&s).spaces[0].name, "website");
    assert_eq!(offered(&s), NONE);
    refresh(&r, &mut core, 2, json!({"value": doc(), "version": 6})).await;
    assert_eq!(offered(&r.hub.snapshot()), ALL);
}

#[tokio::test(start_paused = true)]
async fn a_long_pane_name_reaches_the_editor_whole() {
    // Finding 4: the rename starts from the title as the desk holds it; only
    // the name shown is cut.
    let long = "Pricing page copy for the spring launch, with the new tiers, \
                the annual discount and the FAQ"
        .to_owned();
    assert!(long.chars().count() > 80);
    let mut r = rig("rename-long");
    let mut core = connect(&mut r, vec![agent("t1", "Pricing page copy")]).await;
    let mut d = doc();
    d["spaces"][0]["tabs"][0]["root"]["children"][0]["title"] = json!(long);
    ready(&mut r, &mut core, d).await;
    let s = r
        .until("t1 named by its pane", |s| {
            s.agents
                .iter()
                .any(|row| row.address == "t1" && row.name.ends_with('…'))
        })
        .await;
    assert_eq!(
        held(&s).spaces[0].tabs[0].cells[0].title.as_deref(),
        Some(long.as_str())
    );
    let row = s.agents.iter().find(|row| row.address == "t1").unwrap();
    assert_eq!(row.name.chars().count(), 80, "{}", row.name);
    barrier(&r, &mut core).await;
}
