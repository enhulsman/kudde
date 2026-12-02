## 1. Owner and probes

- [ ] 1.1 Owner answers the three picks and approves the texts.
- [ ] 1.2 Probe with a throwaway Codex (desk launch rules): does `/resume <id>` switch inline? Record the result; without it Codex gets no switch.
- [ ] 1.3 Probe with a throwaway Claude Code: `/resume <id>` switches and the session file follows; the chat lookup picks it up.

## 2. Tests first, from the scenarios

- [ ] 2.1 `kudde-chat`: listing script against scratch folders (titles, first message, untitled, 500 files, hostile names and huge lines, Codex folder filter); parser.
- [ ] 2.2 `kudde-mobile`: the list call through the hub; the send uses the guarded path.
- [ ] 2.3 Android: menu item enabled and dimmed; sheet rows, empty and error; draft kept; screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Rust listing call and UniFFI.
- [ ] 3.2 Android menu, sheet and send.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with a throwaway agent.
