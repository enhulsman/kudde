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
