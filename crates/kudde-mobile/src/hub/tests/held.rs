//! A machine listed from a scanned code is held (qr-pairing design D3): its
//! key is pinned, and the hub makes no connection to it until step 2's
//! "Connect" or the password way's run releases it.
use super::*;
use crate::ssh::ReachKind;

/// A host no listed machine uses: where an unpinned machine waits to retry.
const NOWHERE: &str = "nowhere";

fn held(s: &HubSnapshot, machine: &str) -> bool {
    view(s, machine).held
}

/// Tries every way a connection could start: listing, the foreground, a
/// retry, the background and back, confirming and forgetting the key.
async fn nudge(rig: &Rig, name: &str) {
    rig.hub.resume();
    rig.hub.retry();
    rig.hub.foreground();
    rig.hub.suspend();
    rig.hub.resume();
    rig.hub.confirm_host_key(name, WS_KEY).unwrap();
    rig.hub.forget_host_key(name).unwrap();
    rig.hub.confirm_host_key(name, WS_KEY).unwrap();
    tokio::time::sleep(Duration::from_secs(120)).await;
}

/// An unpinned machine that has never connected, waiting out a backoff
/// after "No answer" at [`NOWHERE`].
async fn waiting_to_retry(rig: &mut Rig, name: &str) {
    rig.hub.add_machine(name, NOWHERE, 22, "dev").unwrap();
    rig.dialer.fail(NOWHERE, Some(Fail::Unreachable));
    rig.hub.resume();
    rig.until("a waiting retry", |s| {
        matches!(state(s, name), Some(MachineState::Unreachable { .. }))
            && view(s, name).next_retry_ms.is_some()
    })
    .await;
}

fn stored(rig: &Rig) -> Value {
    serde_json::from_slice(&std::fs::read(rig.dir.join(LIST_FILE)).unwrap()).unwrap()
}

#[tokio::test(start_paused = true)]
async fn a_scanned_machine_is_listed_held_with_its_key_and_never_dialed() {
    let mut rig = rig("held-new");
    rig.hub
        .add_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    let s = rig.hub.snapshot();
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    assert!(held(&s, WS));

    nudge(&rig, WS).await;
    // An import starts the machines it adds, never a held one.
    let mut other = MachineList::default();
    other.add(SRV, SRV, 22, "ops").unwrap();
    rig.hub.import_machines(&other.export()).unwrap();
    rig.until_state(SRV, |st| {
        matches!(st, MachineState::HostKeyUnconfirmed { .. })
    })
    .await;
    tokio::time::sleep(Duration::from_secs(120)).await;

    assert!(
        rig.dialer.dials(WS).is_empty(),
        "a held machine is never dialed"
    );
    let s = rig.hub.snapshot();
    assert!(held(&s, WS));
    assert!(!held(&s, SRV), "an imported machine is never held");
    assert_eq!(view(&s, WS).next_retry_ms, None);
}

#[tokio::test(start_paused = true)]
async fn a_held_machine_stays_held_in_a_new_hub_over_the_same_file() {
    let rig = rig("held-restart");
    rig.hub
        .add_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.shutdown();

    let restored = rig_in(rig.dir.clone());
    let s = restored.hub.snapshot();
    assert!(held(&s, WS));
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    nudge(&restored, WS).await;
    assert!(restored.dialer.dials(WS).is_empty());
}

#[tokio::test(start_paused = true)]
async fn release_starts_one_attempt_with_the_startup_allowance() {
    let mut rig = rig("held-release");
    rig.hub
        .add_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.resume();
    tokio::time::sleep(Duration::from_secs(5)).await;
    assert!(rig.dialer.dials(WS).is_empty());

    rig.hub.release_machine(WS).unwrap();
    assert!(!held(&rig.hub.snapshot(), WS));
    assert!(
        !stored(&rig)["machines"][0]
            .as_object()
            .unwrap()
            .contains_key("held"),
        "the release is saved"
    );
    // A quiet close before the core's hello is held back for one retry, as
    // after "Trust and connect".
    rig.core().await.exit(0, "  \n");
    let s = rig
        .until("startup close", |s| {
            matches!(
                state(s, WS),
                Some(MachineState::Unreachable {
                    kind: ReachKind::CoreStartupClosed,
                    ..
                })
            ) && view(s, WS).next_retry_ms.is_some()
        })
        .await;
    assert!(view(&s, WS).startup_retry_pending);
    assert_eq!(rig.dialer.dials(WS).len(), 1, "one attempt so far");

    let mut core = rig.core().await;
    core.connect("0.1.15", vec![]).await;
    let s = rig.until_state(WS, connected).await;
    assert!(view(&s, WS).last_connected_ms.is_some());
}

#[tokio::test(start_paused = true)]
async fn releasing_in_the_background_waits_for_the_resume() {
    let mut rig = rig("held-release-paused");
    rig.hub
        .add_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.release_machine(WS).unwrap();
    tokio::time::sleep(Duration::from_secs(5)).await;
    assert!(rig.dialer.dials(WS).is_empty());
    assert!(!held(&rig.hub.snapshot(), WS));
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![]).await;
    rig.until_state(WS, connected).await;
}

#[tokio::test(start_paused = true)]
async fn release_of_a_machine_not_held_changes_nothing() {
    let mut rig = rig("held-release-twice");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![]).await;
    rig.until_state(WS, connected).await;

    rig.hub.release_machine(WS).unwrap();
    assert!(
        !core.closed_by_app(Duration::from_secs(5)).await,
        "a connected machine keeps its connection"
    );
    assert_eq!(rig.dialer.dials(WS).len(), 1);
    assert!(matches!(
        rig.hub.release_machine("unlisted"),
        Err(HubError::NotFound { .. })
    ));
}

// Scenario "Held while a retry was waiting".
#[tokio::test(start_paused = true)]
async fn holding_stops_a_retry_that_was_waiting() {
    let mut rig = rig("held-backoff");
    waiting_to_retry(&mut rig, WS).await;
    let before = rig.dialer.dials(NOWHERE).len();

    let got = rig
        .hub
        .update_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    assert_eq!(got, PinOutcome::Pinned);
    let s = rig.hub.snapshot();
    assert!(held(&s, WS));
    assert_eq!(view(&s, WS).host, WS);
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    assert_eq!(view(&s, WS).next_retry_ms, None, "no retry is waiting");

    tokio::time::sleep(Duration::from_secs(600)).await;
    assert_eq!(rig.dialer.dials(NOWHERE).len(), before);
    assert!(rig.dialer.dials(WS).is_empty());
}

#[tokio::test(start_paused = true)]
async fn replacing_an_unpinned_machine_lists_the_new_one_held() {
    let mut rig = rig("held-replace");
    waiting_to_retry(&mut rig, NOWHERE).await;
    let before = rig.dialer.dials(NOWHERE).len();

    rig.hub
        .replace_machine_pinned(NOWHERE, WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    let s = rig.hub.snapshot();
    let names: Vec<&str> = s.machines.iter().map(|m| m.name.as_str()).collect();
    assert_eq!(names, [WS]);
    assert!(held(&s, WS));
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));

    tokio::time::sleep(Duration::from_secs(600)).await;
    assert_eq!(
        rig.dialer.dials(NOWHERE).len(),
        before,
        "the old task stopped"
    );
    assert!(rig.dialer.dials(WS).is_empty());
}

#[tokio::test(start_paused = true)]
async fn replacing_needs_an_unpinned_machine_that_never_connected() {
    let rig = rig("held-replace-refused");
    rig.add_trusted(SRV, SRV_KEY);
    let pinned = rig
        .hub
        .replace_machine_pinned(SRV, WS, WS, 22, "dev", WS_KEY);
    assert!(
        matches!(pinned, Err(HubError::Invalid { .. })),
        "{pinned:?}"
    );

    rig.hub.add_machine("old", NOWHERE, 22, "dev").unwrap();
    let taken = rig
        .hub
        .replace_machine_pinned("old", SRV, WS, 22, "dev", WS_KEY);
    assert!(
        matches!(taken, Err(HubError::Duplicate { .. })),
        "{taken:?}"
    );
    let gone = rig
        .hub
        .replace_machine_pinned("unlisted", WS, WS, 22, "dev", WS_KEY);
    assert!(matches!(gone, Err(HubError::NotFound { .. })), "{gone:?}");

    let s = rig.hub.snapshot();
    let names: Vec<&str> = s.machines.iter().map(|m| m.name.as_str()).collect();
    assert_eq!(names, [SRV, "old"], "nothing changed");
    assert_eq!(view(&s, SRV).host_key.as_deref(), Some(SRV_KEY));
    assert!(!held(&s, SRV) && !held(&s, "old"));
}

#[tokio::test(start_paused = true)]
async fn a_machine_that_connected_before_is_not_replaced() {
    let mut rig = rig("held-replace-before");
    rig.hub.add_machine(WS, WS, 22, "dev").unwrap();
    rig.hub.confirm_host_key(WS, WS_KEY).unwrap();
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![]).await;
    rig.until_state(WS, connected).await;
    rig.hub.forget_host_key(WS).unwrap();
    let got = rig
        .hub
        .replace_machine_pinned(WS, "after", WS, 22, "dev", WS_KEY);
    assert!(matches!(got, Err(HubError::Invalid { .. })), "{got:?}");
    let s = rig.hub.snapshot();
    assert_eq!(s.machines.len(), 1);
    assert!(!held(&s, WS));
}

// Scenario "The derived name is taken".
#[tokio::test(start_paused = true)]
async fn a_taken_name_lists_nothing() {
    let rig = rig("held-taken");
    rig.hub.add_machine(WS, NOWHERE, 22, "dev").unwrap();
    let got = rig.hub.add_machine_pinned(WS, WS, 22, "dev", WS_KEY);
    assert!(matches!(got, Err(HubError::Duplicate { .. })), "{got:?}");
    let s = rig.hub.snapshot();
    assert_eq!(s.machines.len(), 1);
    assert_eq!(view(&s, WS).host, NOWHERE);
    assert_eq!(view(&s, WS).host_key, None);
    assert!(!held(&s, WS));
}

#[tokio::test(start_paused = true)]
async fn a_malformed_fingerprint_writes_nothing() {
    let rig = rig("held-bad-key");
    rig.hub.add_machine(SRV, NOWHERE, 22, "dev").unwrap();
    for bad in ["MD5:abc", "SHA256:a b", ""] {
        let add = rig.hub.add_machine_pinned(WS, WS, 22, "dev", bad);
        assert!(
            matches!(add, Err(HubError::Invalid { .. })),
            "{bad}: {add:?}"
        );
        let update = rig.hub.update_machine_pinned(SRV, WS, 22, "dev", bad);
        assert!(
            matches!(update, Err(HubError::Invalid { .. })),
            "{bad}: {update:?}"
        );
        let replace = rig.hub.replace_machine_pinned(SRV, WS, WS, 22, "dev", bad);
        assert!(
            matches!(replace, Err(HubError::Invalid { .. })),
            "{bad}: {replace:?}"
        );
    }
    let s = rig.hub.snapshot();
    assert_eq!(s.machines.len(), 1);
    assert_eq!(view(&s, SRV).host, NOWHERE);
}

// Scenario "A reinstalled machine".
#[tokio::test(start_paused = true)]
async fn a_different_key_at_the_same_address_writes_nothing() {
    let rig = rig("held-reinstalled");
    rig.add_trusted(WS, WS_KEY);
    let file = std::fs::read(rig.dir.join(LIST_FILE)).unwrap();

    let got = rig
        .hub
        .update_machine_pinned(WS, WS, 22, "ops", "SHA256:reinstalled")
        .unwrap();
    assert_eq!(got, PinOutcome::KeyChanged);
    let s = rig.hub.snapshot();
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    assert_eq!(view(&s, WS).user, "dev");
    assert!(!held(&s, WS));
    assert_eq!(std::fs::read(rig.dir.join(LIST_FILE)).unwrap(), file);
}

#[tokio::test(start_paused = true)]
async fn moving_a_held_machine_keeps_it_held() {
    let rig = rig("held-move");
    rig.hub
        .add_machine_pinned(WS, NOWHERE, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.resume();
    let got = rig
        .hub
        .update_machine_pinned(WS, WS, 8022, "ops", WS_KEY)
        .unwrap();
    assert_eq!(got, PinOutcome::Pinned);
    let s = rig.hub.snapshot();
    let v = view(&s, WS);
    assert_eq!(
        (v.host.as_str(), v.port, v.user.as_str()),
        (WS, 8022, "ops")
    );
    assert_eq!(v.host_key.as_deref(), Some(WS_KEY));
    assert!(v.held);
    tokio::time::sleep(Duration::from_secs(120)).await;
    assert!(rig.dialer.dials(WS).is_empty());
    assert!(rig.dialer.dials(NOWHERE).is_empty());
}

// Scenario "Scanning for a machine that worked before".
#[tokio::test(start_paused = true)]
async fn a_machine_that_connected_before_moves_pinned_and_connects() {
    let mut rig = rig("held-moved-before");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![]).await;
    rig.until_state(WS, connected).await;

    let moved = "workstation-vpn";
    rig.dialer.present(moved, WS_KEY);
    let got = rig
        .hub
        .update_machine_pinned(WS, moved, 22, "dev", WS_KEY)
        .unwrap();
    assert_eq!(got, PinOutcome::Pinned);
    let s = rig.hub.snapshot();
    assert_eq!(view(&s, WS).host, moved);
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    assert!(!held(&s, WS), "a machine that connected before is not held");

    let mut core = rig.core().await;
    assert_eq!(core.host, moved);
    core.connect("0.1.15", vec![]).await;
    rig.until_state(WS, connected).await;
}

// Scenario "A typed address releases the hold".
#[tokio::test(start_paused = true)]
async fn a_typed_new_address_releases_the_hold_and_a_new_user_does_not() {
    let mut rig = rig("held-typed");
    rig.hub
        .add_machine_pinned(WS, NOWHERE, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.resume();

    rig.hub.update_machine(WS, NOWHERE, 22, "ops").unwrap();
    let s = rig.hub.snapshot();
    assert!(held(&s, WS), "same host and port: still held");
    assert_eq!(view(&s, WS).host_key.as_deref(), Some(WS_KEY));
    tokio::time::sleep(Duration::from_secs(60)).await;
    assert!(rig.dialer.dials(NOWHERE).is_empty());

    rig.hub.update_machine(WS, WS, 22, "ops").unwrap();
    let s = rig.hub.snapshot();
    assert!(!held(&s, WS));
    assert_eq!(view(&s, WS).host_key, None, "the pin is cleared");
    rig.until_state(WS, |st| {
        matches!(st, MachineState::HostKeyUnconfirmed { .. })
    })
    .await;
    assert_eq!(
        rig.dialer.dials(WS).len(),
        1,
        "today's flow, with comparison"
    );
}

#[tokio::test(start_paused = true)]
async fn held_is_stored_left_out_of_an_export_and_never_imported() {
    let rig = rig("held-stored");
    rig.hub
        .add_machine_pinned(WS, WS, 22, "dev", WS_KEY)
        .unwrap();
    rig.hub.add_machine(SRV, SRV, 22, "ops").unwrap();
    let file = stored(&rig);
    assert_eq!(file["machines"][0]["held"], true);
    assert!(
        !file["machines"][1]
            .as_object()
            .unwrap()
            .contains_key("held"),
        "a machine not held is stored as before"
    );

    let export = rig.hub.export_machines();
    assert!(!export.contains("held"), "{export}");

    // Even an export edited to say so is not taken at its word.
    let mut edited: Value = serde_json::from_str(&export).unwrap();
    edited["machines"][0]["held"] = json!(true);
    let other = rig_in(scratch("held-stored-import"));
    assert_eq!(other.hub.import_machines(&edited.to_string()).unwrap(), 2);
    let s = other.hub.snapshot();
    assert!(!held(&s, WS) && !held(&s, SRV));
    assert_eq!(view(&s, WS).host_key, None);
}
