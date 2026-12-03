## 1. Owner and probes

- [x] 1.1 Owner answers the three picks in the first proposal and approves its texts. (3 December: the agent-title rename approved, then parked behind the pane and tab rename at 15:58; no split-off issue.)
- [x] 1.2 Desk probe, agent title (Claude Code 2.1.334): `/rename` runs as a command idle and mid-turn; the core's title follows. Codex not probed (parked).
- [x] 1.3 Desk probe, pane and tab names (3 December 16:03-16:04, throwaway space, on the owner's word): an outside `doc.set` showed in the open app after 0.52 s; the app's next write kept the names; a stale write got `conflict`; pane key `title`; the document read back equals what was sent; the space closed and the document back as before.
- [x] 1.4 Owner approves the route-a revision: the three picks and the texts (2026-12-03 16:34, "Approve #44 as revised").

## 2. Tests first, from the scenarios

- [ ] 2.1 `herdr-proto`: set a space, tab and pane name by id in fixture documents (neutral names); empty names; target missing = no write; unknown fields and node types unchanged byte for byte as JSON values; pane `title` read.
- [ ] 2.2 `kudde-mobile`: rename through a fake core: one write with the read version; `conflict` then success; three conflicts then the text; target gone after a conflict; not connected.
- [ ] 2.3 Agent names: the pane title between `name` and the agent's title, for agents and other terminals.
- [ ] 2.4 Android: the menu items and long presses, the dialog per kind with its note, empty allowed, Rename disabled while unchanged, the texts and TalkBack names; screenshots in both themes.
- [ ] 2.5 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 `herdr-proto` and `kudde-mobile`, UniFFI.
- [ ] 3.2 Android menus, dialog, pane names.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with the owner watching the desk window (or a screenshot): rename a tab, a pane and a space on a throwaway space; then the same tab on the phone and at the desk within a second; both ends show the later name, nothing else changed; the line under a terminal's name after a tab rename.
