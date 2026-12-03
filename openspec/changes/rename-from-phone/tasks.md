## 1. Owner and probes

- [x] 1.1 Owner answers the three picks in the proposal (scope split, the agent's own command, where it sits) and approves the texts. (3 December: all three as proposed, the four texts approved as written; a split-off issue for pane, tab and space names is drafted for his OK.)
- [ ] 1.2 Desk probe in throwaway terminals: Claude Code and Codex `/rename` while idle and while working (runs as a command, or reaches the model as text?), and whether each sets the title the core reports.
  - Claude Code 2.1.334 (3 December): idle, `/rename` runs as a command and the core's `title` follows at once. Sent mid-turn, the text stays in the input box until the turn ends, then runs as a command (a `custom-title` record, no model turn); the title follows. No fallback for Claude Code.
  - Codex: to do.

## 2. Tests first, from the scenarios

- [ ] 2.1 Menu: "Rename" for Claude Code and Codex without a name; none for a named terminal, a shell, another program.
- [ ] 2.2 Dialog: the current title filled in; cleaning of pasted text; Rename disabled while empty or unchanged; the exact text sent; refusals reused; TalkBack labels; screenshots in both themes.
- [ ] 2.3 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 The menu item, the dialog, the send.
- [ ] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.3 Phone check on the test phone with a throwaway Claude Code session.
