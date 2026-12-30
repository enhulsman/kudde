//! D2 against the fake core: layout reads never write documents.
use super::*;

fn doc(name: &str) -> Value {
    json!({"spaces":[
        {"id":"s1","name":name,"folder":"~/website","tabs":[
            {"id":"main","name":"main","root":{"type":"row","children":[
                {"content":{"terminal":"t1"}},{"content":{"terminal":"t2"}}]}},
            {"id":"build","root":{"content":{"mod":"notes"}}}]},
        {"id":"s2","name":"api","tabs":[]}]})
}
fn shell(address: &str) -> Value {
    json!({"address":address,"state":"live","reported":false,"status":null})
}
pub(super) async fn read(core: &mut Core) -> Value {
    loop {
        let req = core.request().await;
        assert_ne!(req["method"], "doc.set");
        match req["method"].as_str() {
            Some("doc.get") => {
                assert_eq!(req["params"]["name"], "herdr-app");
                return req;
            }
            Some("machine.exec") => core.reply(&req, starting::quiet_answer(&req)).await,
            _ => panic!("unexpected request: {req}"),
        }
    }
}
pub(super) async fn answer(core: &mut Core, req: &Value, value: Value, version: u64) {
    core.reply(req, json!({"value":value,"version":version}))
        .await;
}
pub(super) async fn ready(r: &mut Rig, core: &mut Core, value: Value) -> HubSnapshot {
    let req = read(core).await;
    answer(core, &req, value, 1).await;
    r.until("desk answered", |s| view(s, WS).desk.is_some())
        .await
}
pub(super) async fn connect(r: &mut Rig, terminals: Vec<Value>) -> Core {
    r.add_trusted(WS, WS_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    core.serve_start = true;
    core.connect("0.1.15", terminals).await;
    core
}
pub(super) fn held(s: &HubSnapshot) -> &DeskView {
    view(s, WS).desk.as_ref().unwrap()
}
fn first_name(s: &HubSnapshot) -> &str {
    &held(s).spaces[0].name
}

#[tokio::test(start_paused = true)]
async fn pane_less_sub_agents_are_grouped_under_their_parent() {
    let child = |address, parent, word| {
        let mut record = agent(address, word, 1);
        record["parent"] = json!(parent);
        record
    };
    let mut ended = child("t8", "t1", "idle");
    ended["state"] = json!("finished");
    let mut self_parent = shell("t5");
    self_parent["parent"] = json!("t5");
    let mut r = rig("desk-sub-agents");
    r.add_trusted(WS, WS_KEY);
    r.add_trusted(SRV, SRV_KEY);
    r.hub.resume();
    let mut core = r.core().await;
    let mut server = r.core().await;
    if core.host != WS {
        std::mem::swap(&mut core, &mut server);
    }
    core.serve_start = true;
    server.serve_start = true;
    core.connect(
        "0.1.15",
        vec![
            agent("t1", "working", 1),
            child("t2", "t1", "working"), // In the raw desk document.
            child("t3", "t1", "working"),
            child("t4", "t1", "idle"),
            self_parent,
            child("t6", "t5", "idle"),
            child("t7", "t3", "working"),
            ended,
        ],
    )
    .await;
    server
        .connect(
            "0.1.15",
            vec![
                agent("t1", "working", 1),
                child("t3", "t1", "idle"),
                shell("t5"),
                child("t6", "t5", "working"),
            ],
        )
        .await;
    let req = read(&mut core).await;
    let before = r.until_state(WS, connected).await;
    assert!(before.agents.iter().all(|row| row.sub_agents.is_empty()));
    answer(&mut core, &req, doc("website"), 1).await;
    let req = read(&mut server).await;
    answer(&mut server, &req, doc("api"), 1).await;
    let s = r
        .until("both desks answered", |s| {
            view(s, WS).desk.is_some() && view(s, SRV).desk.is_some()
        })
        .await;
    fn children(rows: &[SubAgent]) -> Vec<(&str, &str, bool)> {
        rows.iter()
            .map(|child| (child.address.as_str(), child.parent.as_str(), child.working))
            .collect()
    }
    let mut agents: Vec<_> = s
        .agents
        .iter()
        .map(|row| {
            (
                row.machine.as_str(),
                row.address.as_str(),
                children(&row.sub_agents),
            )
        })
        .collect();
    agents.sort_unstable();
    assert_eq!(
        agents,
        [
            (SRV, "t1", vec![("t3", "t1", false)]),
            (WS, "t1", vec![("t3", "t1", true), ("t4", "t1", false)]),
        ]
    );
    let mut others: Vec<_> = s
        .others
        .iter()
        .map(|row| {
            (
                row.machine.as_str(),
                row.address.as_str(),
                children(&row.sub_agents),
            )
        })
        .collect();
    others.sort_unstable();
    assert_eq!(
        others,
        [
            (SRV, "t5", vec![("t6", "t5", true)]),
            (WS, "t5", vec![("t6", "t5", false)]),
        ]
    );
}
fn sub_agent(address: &str, parent: &str) -> Value {
    let mut record = agent(address, "working", 1);
    record["parent"] = json!(parent);
    record
}
fn offered(s: &HubSnapshot) -> Vec<&str> {
    s.agents
        .iter()
        .flat_map(|row| &row.sub_agents)
        .map(|child| child.address.as_str())
        .collect()
}
fn live_children(s: &HubSnapshot) -> Option<Vec<&str>> {
    view(s, WS)
        .live_children
        .as_ref()
        .map(|all| all.iter().map(String::as_str).collect())
}

/// A peek follows the child's lifetime, not its place in the parent's list:
/// a child given a pane leaves the list but stays live, and a list kept from
/// before a lost connection says nothing either way.
#[tokio::test(start_paused = true)]
async fn live_children_cover_placed_children_and_are_unknown_while_disconnected() {
    let mut r = rig("desk-live-children");
    let mut c = connect(
        &mut r,
        vec![
            agent("t1", "working", 1),
            sub_agent("t2", "t1"), // Placed by doc("website").
            sub_agent("t3", "t1"),
        ],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);
    assert_eq!(live_children(&s), Some(vec!["t2", "t3"]));
    barrier(&r, &mut c).await;

    r.dialer.fail(WS, Some(Fail::Unreachable));
    c.exit(0, "");
    let s = r
        .until_state(WS, |s| matches!(s, MachineState::Unreachable { .. }))
        .await;
    assert_eq!(live_children(&s), None, "a stale list is no proof");

    r.dialer.fail(WS, None);
    r.hub.retry();
    let mut c = r.core().await;
    c.serve_start = true;
    // Both the parent and t2 ended while the phone was away.
    c.connect("0.1.15", vec![sub_agent("t3", "t1")]).await;
    let s = r.until_state(WS, connected).await;
    assert_eq!(live_children(&s), Some(vec!["t3"]));
    let req = read(&mut c).await;
    answer(&mut c, &req, doc("website"), 2).await;
    barrier(&r, &mut c).await;
}

/// Only a document that was read can prove a child has no pane: an unreadable
/// one, or a tab the phone cannot draw, may still assign it one.
#[tokio::test(start_paused = true)]
async fn children_are_offered_only_when_the_document_proves_them_pane_less() {
    let mut r = rig("desk-placement-unknown");
    let mut c = connect(
        &mut r,
        vec![
            agent("t1", "working", 1),
            sub_agent("t2", "t1"),
            sub_agent("t3", "t1"),
        ],
    )
    .await;
    // One tab over the 64-cell limit, with t2 in its last pane.
    let mut blocks: Vec<Value> = (0..64)
        .map(|i| json!({"content":{"terminal":format!("p{i}")}}))
        .collect();
    blocks.push(json!({"content":{"terminal":"t2"}}));
    let wide = json!({"spaces":[{"id":"s1","name":"website","tabs":[
        {"id":"wide","root":{"type":"row","children":blocks}}]}]});
    let s = ready(&mut r, &mut c, wide).await;
    assert_eq!(held(&s).spaces[0].unreadable_tabs, 1);
    assert_eq!(offered(&s), ["t3"], "t2 has a pane in the rejected tab");

    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let req = read(&mut c).await;
    answer(&mut c, &req, json!({"spaces":3}), 2).await;
    // The readable desk stays (rename-from-phone), but placement is unknown.
    let s = r.until("unreadable", |s| offered(s).is_empty()).await;
    assert!(
        offered(&s).is_empty(),
        "placement unknown: {:?}",
        offered(&s)
    );

    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let req = read(&mut c).await;
    answer(&mut c, &req, Value::Null, 3).await;
    let s = r
        .until("no document", |s| {
            held(s).note == Some(DeskNoteView::NoDocument)
        })
        .await;
    assert_eq!(offered(&s), ["t2", "t3"], "no document: no panes at all");
    barrier(&r, &mut c).await;
}

/// Building a snapshot looks each pane-less child up once; it does not walk
/// the desk again per child.
#[tokio::test(start_paused = true)]
async fn snapshots_do_not_rescan_a_large_desk_per_child() {
    let mut r = rig("desk-placement-work");
    let children: Vec<_> = (0..8).map(|i| format!("c{i}")).collect();
    let mut terminals = vec![agent("t1", "working", 1)];
    terminals.extend(children.iter().map(|a| sub_agent(a, "t1")));
    let mut c = connect(&mut r, terminals).await;
    let tab = |n: usize| {
        let blocks: Vec<Value> = (0..64)
            .map(|i| json!({"content":{"terminal":format!("p{n}-{i}")}}))
            .collect();
        json!({"id":format!("tab{n}"),"root":{"type":"row","children":blocks}})
    };
    let big = json!({"spaces":[{"id":"s1","name":"website","tabs":(0..20).map(tab).collect::<Vec<_>>()}]});
    let s = ready(&mut r, &mut c, big).await;
    assert_eq!(offered(&s).len(), children.len());
    let work = r.hub.with(|_, st| {
        super::super::desk::PLACEMENT_WORK.with(|w| w.set(0));
        let _ = super::super::build_snapshot(st);
        super::super::desk::PLACEMENT_WORK.with(|w| w.get())
    });
    assert!(
        work <= children.len(),
        "{work} placement checks for {} children on a 1280-pane desk",
        children.len()
    );
    barrier(&r, &mut c).await;
}
fn places(s: &HubSnapshot, value: &Value) {
    let expected = herdr_proto::layout::spaces(value);
    let start = view(s, WS).start.as_ref().unwrap();
    assert_eq!(start.from_spaces, !expected.is_empty());
    if !expected.is_empty() {
        assert_eq!(
            start
                .places
                .iter()
                .map(|p| p.space_id.as_deref().unwrap())
                .collect::<Vec<_>>(),
            expected.iter().map(|s| s.id.as_str()).collect::<Vec<_>>()
        );
    }
}
// A barrier request proves all prior frames have been processed and rejects
// any doc.set or unexpected doc.get queued after the tested operation.
pub(super) async fn barrier(r: &Rig, core: &mut Core) {
    let conn = r.hub.live_conn(WS).unwrap();
    let call = tokio::spawn(async move { conn.client.call("machine.info", json!({})).await });
    loop {
        let req = core.request().await;
        assert_ne!(req["method"], "doc.set");
        if req["method"] == "machine.exec" {
            core.reply(&req, starting::quiet_answer(&req)).await;
            continue;
        }
        assert_eq!(req["method"], "machine.info");
        core.reply(&req, json!({})).await;
        break;
    }
    call.await.unwrap().unwrap();
}
#[tokio::test(start_paused = true)]
async fn ordered_snapshot_and_none_before_answer() {
    let mut r = rig("desk-order");
    let mut c = connect(&mut r, vec![shell("t1"), shell("t2")]).await;
    let req = read(&mut c).await;
    r.until_state(WS, connected).await;
    assert!(view(&r.hub.snapshot(), WS).desk.is_none());
    answer(&mut c, &req, doc("website"), 1).await;
    let s = r.until("desk", |s| view(s, WS).desk.is_some()).await;
    let d = held(&s);
    assert_eq!(
        d.spaces.iter().map(|s| s.id.as_str()).collect::<Vec<_>>(),
        ["s1", "s2"]
    );
    let tabs = &d.spaces[0].tabs;
    assert_eq!(
        tabs.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(),
        ["main", "build"]
    );
    assert_eq!(
        tabs[0].cells[0].pane,
        DeskPaneView::Terminal {
            address: "t1".into()
        }
    );
    assert_eq!(
        tabs[0].cells[1].pane,
        DeskPaneView::Terminal {
            address: "t2".into()
        }
    );
    assert_eq!(tabs[0].cells[1].x, 0.5);
    assert_eq!(
        tabs[1].cells[0].pane,
        DeskPaneView::Placeholder {
            label: "notes".into()
        }
    );
    places(&s, &doc("website"));
    barrier(&r, &mut c).await;
}
#[tokio::test(start_paused = true)]
async fn events_versions_equal_and_error() {
    let mut r = rig("desk-version");
    let mut c = connect(&mut r, vec![]).await;
    let s = ready(&mut r, &mut c, doc("initial")).await;
    places(&s, &doc("initial"));
    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let early = read(&mut c).await;
    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let late = read(&mut c).await;
    answer(&mut c, &late, doc("nine"), 9).await;
    let s = r.until("nine", |s| first_name(s) == "nine").await;
    places(&s, &doc("nine"));
    answer(&mut c, &early, doc("eight"), 8).await;
    barrier(&r, &mut c).await;
    assert_eq!(first_name(&r.hub.snapshot()), "nine");
    c.event(3, "doc", "", json!({"name":"herdr-app"})).await;
    let eq = read(&mut c).await;
    answer(&mut c, &eq, doc("equal"), 9).await;
    r.until("equal", |s| first_name(s) == "equal").await;
    c.event(4, "doc", "", json!({"name":"herdr-app"})).await;
    let req = read(&mut c).await;
    c.refuse(&req, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert_eq!(first_name(&r.hub.snapshot()), "equal");
    assert!(
        std::fs::read_to_string(r.dir.join(LOG_FILE))
            .unwrap()
            .contains("reading herdr-app")
    );
    // The sheet still takes every answer, including late reads and errors.
    assert!(
        !view(&r.hub.snapshot(), WS)
            .start
            .as_ref()
            .unwrap()
            .from_spaces
    );
}
#[tokio::test(start_paused = true)]
async fn reconnect_retains_then_refreshes_and_removal_drops() {
    let mut r = rig("desk-reconnect");
    let mut c = connect(&mut r, vec![]).await;
    let s = ready(&mut r, &mut c, doc("initial")).await;
    places(&s, &doc("initial"));
    barrier(&r, &mut c).await;
    r.dialer.fail(WS, Some(Fail::Unreachable));
    c.exit(0, "");
    let s = r
        .until_state(WS, |s| matches!(s, MachineState::Unreachable { .. }))
        .await;
    assert_eq!(first_name(&s), "initial");
    assert!(view(&s, WS).start.is_none());
    r.dialer.fail(WS, None);
    r.hub.retry();
    let mut c = r.core().await;
    c.serve_start = true;
    c.connect("0.1.15", vec![]).await;
    let req = read(&mut c).await;
    assert_eq!(first_name(&r.hub.snapshot()), "initial");
    answer(&mut c, &req, doc("reconnected"), 2).await;
    let s = r
        .until("reconnected desk", |s| first_name(s) == "reconnected")
        .await;
    places(&s, &doc("reconnected"));
    barrier(&r, &mut c).await;
    r.hub.remove_machine(WS).unwrap();
    assert!(r.hub.snapshot().machines.is_empty());
    // There is no rename API: a changed name is remove + add.
    r.hub.add_machine("renamed", WS, 22, "dev").unwrap();
    assert!(view(&r.hub.snapshot(), "renamed").desk.is_none());
    r.hub.remove_machine("renamed").unwrap();
    r.hub.add_machine(WS, WS, 22, "dev").unwrap();
    assert!(view(&r.hub.snapshot(), WS).desk.is_none());
}
#[tokio::test(start_paused = true)]
async fn terminal_events_reseat_without_layout_read_and_keep_others() {
    let mut r = rig("desk-seating");
    let mut child = shell("t2");
    child["parent"] = json!("t1");
    let mut c = connect(&mut r, vec![shell("t1"), child]).await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    places(&s, &doc("website"));
    assert_eq!(
        held(&s).spaces[0].tabs[0].cells[1].pane,
        DeskPaneView::Vacant
    );
    assert!(held(&s).loose.is_empty());
    assert!(s.others.iter().any(|t| t.address == "t2"));
    c.event(1, "created", "t3", shell("t3")).await;
    let s = r.until("loose created", |s| held(s).loose == ["t3"]).await;
    places(&s, &doc("website"));
    barrier(&r, &mut c).await;
}
#[tokio::test(start_paused = true)]
async fn notes_include_all_eligible_loose_and_missed_reads_again() {
    let mut r = rig("desk-notes");
    let mut child = shell("t9");
    child["parent"] = json!("t1");
    let mut c = connect(&mut r, vec![shell("t1"), child, shell("t2")]).await;
    let s = ready(&mut r, &mut c, Value::Null).await;
    assert_eq!(held(&s).note, Some(DeskNoteView::NoDocument));
    assert_eq!(held(&s).loose, ["t1", "t2"]);
    assert!(held(&s).spaces.is_empty());
    places(&s, &Value::Null);
    let missed = json!({"jsonrpc":"2.0","method":"missed","params":{"seq":1,"terminals":[shell("t1"),shell("t2")]}});
    c.send(1, wire::DATA, format!("{missed}\n").as_bytes())
        .await;
    let req = read(&mut c).await;
    answer(&mut c, &req, json!({"spaces":3}), 2).await;
    let s = r
        .until("unreadable", |s| {
            held(s).note == Some(DeskNoteView::Unreadable)
        })
        .await;
    assert!(held(&s).spaces.is_empty());
    assert_eq!(held(&s).loose, ["t1", "t2"]);
    places(&s, &json!({"spaces":3}));
    barrier(&r, &mut c).await;
}

async fn replacement_endpoint(host: &str, port: u16, user: &str, case: &str) {
    let mut r = rig(case);
    let mut old = connect(&mut r, vec![shell("t1")]).await;
    let req = read(&mut old).await;
    answer(&mut old, &req, doc("old"), 100).await;
    r.until("old desk", |s| view(s, WS).desk.is_some()).await;
    barrier(&r, &mut old).await;
    r.hub.suspend();
    // An unchanged endpoint must keep its held desk.
    r.hub.update_machine(WS, WS, 22, "dev").unwrap();
    assert_eq!(first_name(&r.hub.snapshot()), "old");
    r.hub.update_machine(WS, host, port, user).unwrap();
    assert!(
        view(&r.hub.snapshot(), WS).desk.is_none(),
        "old desk leaked to replacement"
    );
    let key = if host == SRV { SRV_KEY } else { WS_KEY };
    r.hub.confirm_host_key(WS, key).unwrap();
    r.hub.resume();
    let mut core = r.core().await;
    core.serve_start = true;
    assert_eq!(core.host, host);
    core.connect("0.1.15", vec![shell("t1")]).await;
    let req = read(&mut core).await;
    assert!(view(&r.hub.snapshot(), WS).desk.is_none());
    answer(&mut core, &req, doc("replacement"), 1).await;
    let s = r
        .until("replacement desk", |s| {
            view(s, WS)
                .desk
                .as_ref()
                .is_some_and(|d| d.spaces[0].name == "replacement")
        })
        .await;
    assert_eq!(first_name(&s), "replacement");
    places(&s, &doc("replacement"));
    barrier(&r, &mut core).await;
}
#[tokio::test(start_paused = true)]
async fn changed_host_drops_old_desk_and_version() {
    replacement_endpoint(SRV, 22, "dev", "desk-new-host").await;
}
#[tokio::test(start_paused = true)]
async fn changed_port_drops_old_desk_and_version() {
    replacement_endpoint(WS, 23, "dev", "desk-new-port").await;
}
#[tokio::test(start_paused = true)]
async fn changed_user_drops_old_desk_and_version() {
    replacement_endpoint(WS, 22, "other", "desk-new-user").await;
}

async fn parsing_rechecks_identity(change_epoch: bool) {
    let mut r = rig(if change_epoch {
        "desk-parse-epoch"
    } else {
        "desk-parse-version"
    });
    let mut core = connect(&mut r, vec![]).await;
    ready(&mut r, &mut core, doc("initial")).await;
    barrier(&r, &mut core).await;
    let hub = r.hub.clone();
    let conn = hub.live_conn(WS).unwrap();
    let link = hub.state.lock().unwrap().desk_reads[WS].link();
    let task = tokio::spawn(async move {
        let during_parse = hub.clone();
        super::super::start::read_layout_with(
            hub,
            WS.into(),
            conn.epoch,
            conn.client,
            link,
            move |value| {
                assert!(
                    during_parse.state.try_lock().is_ok(),
                    "parser holds the hub lock"
                );
                during_parse.with(|_, st| {
                    if change_epoch {
                        st.live.get_mut(WS).unwrap().epoch += 1;
                    } else {
                        let newer = st.desks.get_mut(WS).unwrap();
                        newer.version = 9;
                        newer.seated.spaces[0].name = "newer".into();
                    }
                });
                herdr_proto::layout::desk(value)
            },
        )
        .await;
    });
    let req = read(&mut core).await;
    answer(&mut core, &req, doc("late"), 8).await;
    task.await.unwrap();
    assert_eq!(
        first_name(&r.hub.snapshot()),
        if change_epoch { "initial" } else { "newer" }
    );
}
#[tokio::test(start_paused = true)]
async fn parser_is_unlocked_and_rechecks_epoch() {
    parsing_rechecks_identity(true).await;
}
#[tokio::test(start_paused = true)]
async fn parser_is_unlocked_and_rechecks_version() {
    parsing_rechecks_identity(false).await;
}

/// Review 141 (medium): after a layout change, a refresh that fails leaves
/// the child's placement unknown. The drawn desk stays, but the old index no
/// longer offers the child; a later good read offers it again, and a failure
/// that started before a newer good read changes nothing.
#[tokio::test(start_paused = true)]
async fn a_failed_refresh_stops_offering_children_until_a_newer_read() {
    let mut r = rig("desk-failed-refresh");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    // The desk gives t3 a pane; the read that would show it fails.
    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let req = read(&mut c).await;
    c.refuse(&req, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    let s = r.hub.snapshot();
    assert_eq!(first_name(&s), "website", "the drawn desk stays");
    assert!(
        offered(&s).is_empty(),
        "placement unknown after a failed refresh"
    );

    // A good read proves it pane-less again.
    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let req = read(&mut c).await;
    answer(&mut c, &req, doc("website"), 3).await;
    let s = r.until("offered again", |s| offered(s) == ["t3"]).await;
    assert_eq!(first_name(&s), "website");

    // An older read fails after a newer one answered: the newer index stands.
    c.event(3, "doc", "", json!({"name":"herdr-app"})).await;
    let older = read(&mut c).await;
    c.event(4, "doc", "", json!({"name":"herdr-app"})).await;
    let newer = read(&mut c).await;
    answer(&mut c, &newer, doc("newer"), 4).await;
    r.until("newer", |s| first_name(s) == "newer").await;
    c.refuse(&older, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "a late failure keeps the newer index"
    );

    // A newer read fails after an older one answers late: still unknown.
    c.event(5, "doc", "", json!({"name":"herdr-app"})).await;
    let older = read(&mut c).await;
    c.event(6, "doc", "", json!({"name":"herdr-app"})).await;
    let newer = read(&mut c).await;
    c.refuse(&newer, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert!(offered(&r.hub.snapshot()).is_empty());
    answer(&mut c, &older, doc("older"), 5).await;
    r.until("older drawn", |s| first_name(s) == "older").await;
    assert!(
        offered(&r.hub.snapshot()).is_empty(),
        "an answer older than the failure proves nothing about now"
    );
}

/// Review 147 (medium 2): a late answer at the same version as a newer good
/// read must not replace it. Reads A, B, C asked in order; C answers first.
#[tokio::test(start_paused = true)]
async fn a_late_answer_at_the_same_version_keeps_the_newer_read() {
    let mut r = rig("desk-same-version");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    // C answers, then A at the same version, then B fails.
    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let a = read(&mut c).await;
    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let b = read(&mut c).await;
    c.event(3, "doc", "", json!({"name":"herdr-app"})).await;
    let newest = read(&mut c).await;
    answer(&mut c, &newest, doc("newest"), 4).await;
    r.until("newest", |s| first_name(s) == "newest").await;
    answer(&mut c, &a, doc("late"), 4).await;
    barrier(&r, &mut c).await;
    assert_eq!(first_name(&r.hub.snapshot()), "newest", "A replaced C");
    c.refuse(&b, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "B is older than C, which proved placement"
    );

    // B fails first, then C answers, then A at C's version.
    c.event(4, "doc", "", json!({"name":"herdr-app"})).await;
    let a = read(&mut c).await;
    c.event(5, "doc", "", json!({"name":"herdr-app"})).await;
    let b = read(&mut c).await;
    c.event(6, "doc", "", json!({"name":"herdr-app"})).await;
    let newest = read(&mut c).await;
    c.refuse(&b, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert!(offered(&r.hub.snapshot()).is_empty());
    answer(&mut c, &newest, doc("again"), 5).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;
    answer(&mut c, &a, doc("late"), 5).await;
    barrier(&r, &mut c).await;
    let s = r.hub.snapshot();
    assert_eq!(first_name(&s), "again");
    assert_eq!(
        offered(&s),
        ["t3"],
        "A predates B's failure: it proves nothing"
    );
}

/// Review 147 (medium 3): a link lost while a refresh is pending leaves
/// placement unknown, also after the reconnect until its own read answers.
#[tokio::test(start_paused = true)]
async fn a_lost_link_leaves_placement_unknown_until_the_new_read() {
    let mut r = rig("desk-lost-refresh");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    // The desk changes; the link drops before the refresh answers.
    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let _pending = read(&mut c).await;
    r.dialer.fail(WS, Some(Fail::Unreachable));
    c.exit(0, "");
    r.until_state(WS, |s| matches!(s, MachineState::Unreachable { .. }))
        .await;

    r.dialer.fail(WS, None);
    r.hub.retry();
    let mut c = r.core().await;
    c.serve_start = true;
    c.connect(
        "0.1.15",
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let req = read(&mut c).await;
    let s = r.hub.snapshot();
    assert_eq!(first_name(&s), "website", "the drawn desk stays");
    assert!(
        offered(&s).is_empty(),
        "the old index proves nothing after a lost refresh: {:?}",
        offered(&s)
    );
    answer(&mut c, &req, doc("website"), 2).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;
    barrier(&r, &mut c).await;
}

/// Review 164 (medium 1): a `Lost` for a read asked on the old link, handled
/// after the new link's first read proved placement, leaves that proof alone.
#[tokio::test(start_paused = true)]
async fn a_late_lost_from_the_old_link_keeps_the_new_links_placement() {
    let mut r = rig("desk-late-lost");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);
    let old = r.hub.live_conn(WS).unwrap().client;

    r.dialer.fail(WS, Some(Fail::Unreachable));
    c.exit(0, "");
    r.until_state(WS, |s| matches!(s, MachineState::Unreachable { .. }))
        .await;
    r.dialer.fail(WS, None);
    r.hub.retry();
    let mut c = r.core().await;
    c.serve_start = true;
    c.connect(
        "0.1.15",
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let req = read(&mut c).await;
    answer(&mut c, &req, doc("website"), 2).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;

    // The old link's read comes back Lost only now.
    let epoch = r.hub.state.lock().unwrap().live[WS].epoch;
    let new_link = r.hub.state.lock().unwrap().desk_reads[WS].link();
    super::super::start::read_layout(r.hub.clone(), WS.to_owned(), epoch, old, new_link - 1).await;
    barrier(&r, &mut c).await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "the old link's Lost cleared the new link's proof"
    );
}

/// Review 164 (medium 2): a suspend ends the link without the machine task's
/// cleanup; on resume the old index proves nothing until the new read.
#[tokio::test(start_paused = true)]
async fn after_a_suspend_placement_is_unknown_until_the_new_read() {
    let mut r = rig("desk-suspend");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    r.hub.suspend();
    r.hub.resume();
    let mut c = r.core().await;
    c.serve_start = true;
    c.connect(
        "0.1.15",
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let req = read(&mut c).await;
    let s = r.hub.snapshot();
    assert_eq!(first_name(&s), "website", "the drawn desk stays");
    assert!(
        offered(&s).is_empty(),
        "the desk may have seated the child while suspended: {:?}",
        offered(&s)
    );
    answer(&mut c, &req, doc("website"), 2).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;
    barrier(&r, &mut c).await;
}

/// Review 164 (medium 3): A asked first, B fails, C proves placement at
/// version 4, then A answers at version 5. A's document is newer than C's
/// proven one, so it proves placement too.
#[tokio::test(start_paused = true)]
async fn a_newer_version_after_a_proven_read_keeps_placement_known() {
    let mut r = rig("desk-newer-version");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let a = read(&mut c).await;
    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let b = read(&mut c).await;
    c.event(3, "doc", "", json!({"name":"herdr-app"})).await;
    let newest = read(&mut c).await;
    c.refuse(&b, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert!(offered(&r.hub.snapshot()).is_empty());
    answer(&mut c, &newest, doc("proven"), 4).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;
    answer(&mut c, &a, doc("later"), 5).await;
    r.until("A's newer document", |s| first_name(s) == "later")
        .await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "a version above a proven read is proven too"
    );
}

/// Review 200 (R3): A, B and C asked in order; C proves placement at version
/// 4, A answers at version 5 and inherits that proof, and only then B fails.
/// B was asked before C, so its failure says nothing about C's proof.
#[tokio::test(start_paused = true)]
async fn an_older_failure_after_an_inherited_proof_keeps_placement_known() {
    let mut r = rig("desk-inherited-proof");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);

    c.event(1, "doc", "", json!({"name":"herdr-app"})).await;
    let a = read(&mut c).await;
    c.event(2, "doc", "", json!({"name":"herdr-app"})).await;
    let b = read(&mut c).await;
    c.event(3, "doc", "", json!({"name":"herdr-app"})).await;
    let newest = read(&mut c).await;
    answer(&mut c, &newest, doc("proven"), 4).await;
    r.until("C's document", |s| first_name(s) == "proven").await;
    answer(&mut c, &a, doc("later"), 5).await;
    r.until("A's newer document", |s| first_name(s) == "later")
        .await;
    assert_eq!(offered(&r.hub.snapshot()), ["t3"]);
    c.refuse(&b, "failed", "cannot read").await;
    barrier(&r, &mut c).await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "B was asked before C, which proved placement"
    );
}

/// Review 200 (R1): an attempt replaced before it began its link (its worker
/// paused between subscribing and `begin_link`) must not clear the placement
/// the newer attempt has proven since.
#[tokio::test(start_paused = true)]
async fn a_replaced_attempt_beginning_its_link_late_keeps_the_new_placement() {
    let mut r = rig("desk-late-begin");
    let mut c = connect(
        &mut r,
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let s = ready(&mut r, &mut c, doc("website")).await;
    assert_eq!(offered(&s), ["t3"]);
    let old_epoch = r.hub.state.lock().unwrap().live[WS].epoch;

    // The same endpoint saved again: a new attempt replaces the old one.
    r.hub.update_machine(WS, WS, 22, "dev").unwrap();
    let mut c = r.core().await;
    c.serve_start = true;
    c.connect(
        "0.1.15",
        vec![agent("t1", "working", 1), sub_agent("t3", "t1")],
    )
    .await;
    let req = read(&mut c).await;
    answer(&mut c, &req, doc("website"), 2).await;
    r.until("offered again", |s| offered(s) == ["t3"]).await;
    assert_ne!(r.hub.state.lock().unwrap().live[WS].epoch, old_epoch);

    // The replaced attempt reaches begin_link only now.
    assert_eq!(r.hub.begin_link(WS, old_epoch), None);
    barrier(&r, &mut c).await;
    assert_eq!(
        offered(&r.hub.snapshot()),
        ["t3"],
        "a replaced attempt cleared the new link's proof"
    );
}
