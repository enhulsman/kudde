## 1. Owner and probes

- [x] 1.1 Owner answers the three picks in the first proposal and approves its texts. (3 December: the agent-title rename approved, then parked behind the pane and tab rename at 15:58; no split-off issue.)
- [x] 1.2 Desk probe, agent title (Claude Code 2.1.334): `/rename` runs as a command idle and mid-turn; the core's title follows. Codex not probed (parked).
- [x] 1.3 Desk probe, pane and tab names (3 December 16:03-16:04, throwaway space, on the owner's word): an outside `doc.set` showed in the open app after 0.52 s; the app's next write kept the names; a stale write got `conflict`; pane key `title`; the document read back equals what was sent; the space closed and the document back as before.
- [x] 1.4 Owner approves the route-a revision: the three picks and the texts (2026-12-03 16:34, "Approve #44 as revised").

## 2. Tests first, from the scenarios

- [x] 2.1 `herdr-proto`: set a space, tab and pane name by id in fixture documents (neutral names); empty names; target missing = no write; unknown fields and node types unchanged byte for byte as JSON values; pane `title` read. (`tests/rename.rs`, 16 tests: by id in any order, inside an unknown node type, empty and whitespace-only names, missing targets and other shapes, an id held twice or made up by the reading never written, the pane `title` and the names as given read, a terminal in two panes taking its first pane's title.)
- [x] 2.2 `kudde-mobile`: rename through a fake core: one write with the read version; `conflict` then success; three conflicts then the text; target gone after a conflict; not connected. (`hub::tests::rename`, 10 tests; the outcome `DeskKeptChanging` stands for the text, which Android maps. Also: a target missing at the first read, other refusals of the read or the write not retried, the connection lost mid-rename.)
- [x] 2.3 Agent names: the pane title between `name` and the agent's title, for agents and other terminals. (7 tests in `herdr-proto/tests/attention.rs`, the alert's name in `kudde-push` rules, and the hub's rows and Other terminals through the fake core.)
- [ ] 2.4 Android: the menu items and long presses, the dialog per kind with its note, empty allowed, Rename disabled while unchanged, the texts and TalkBack names; screenshots in both themes.
- [ ] 2.5 Record the red runs before implementing. (Rust recorded; Android with 2.4.)
  - `cargo test -p herdr-proto --test rename` (3 December): 16 of 16 failed, 14 on the `todo!()` stubs of `set_name` and `pane_titles`, 2 finding no pane `title`, pane id or name as given in the read.
  - `cargo test -p herdr-proto --test attention` (3 December): 7 of 44 failed, every new one on the `todo!()` of `Tracker::set_pane_titles`; the 37 already there passed.
  - `cargo test -p kudde-push an_alert_names_the_agent_by_its_pane` (3 December): 1 of 1 failed, on the same stub.
  - `cargo test -p kudde-mobile --lib hub::tests::rename` (3 December): 10 of 10 failed, 8 on the `todo!()` of `HubCore::rename`, 2 finding no pane id or name in the desk view and no pane name on the Other terminals row.

## 3. Implement and verify

- [x] 3.1 `herdr-proto` and `kudde-mobile`, UniFFI. (`layout::set_name`, `layout::pane_titles`, `Tracker::set_pane_titles`; `Hub::rename(machine, RenameTarget, name)` returning `RenameOutcome` (`Renamed`, `Gone`, `DeskKeptChanging`, `NotConnected`, `Failed`); `DeskCellView.pane_id` and `.title`, `DeskTabView.own_name`, `DeskSpaceView.own_name`; `kudde-push` names alerts by the pane too. Green, 3 December: fmt clean; `cargo test --workspace` 817 passed; `-p kudde-mobile --features vt` 356 passed; clippy `-D warnings` with and without `kudde-mobile/vt,kudde-mobile/spike` clean.)
- [ ] 3.2 Android menus, dialog, pane names.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with the owner watching the desk window (or a screenshot): rename a tab, a pane and a space on a throwaway space; then the same tab on the phone and at the desk within a second; both ends show the later name, nothing else changed; the line under a terminal's name after a tab rename.
