## 1. Owner and probes

- [x] 1.1 Owner answers the three picks and approves the texts. (3 December: all three as proposed, the six texts approved as written.)
- [x] 1.2 Probe with a throwaway Codex (desk launch rules): does `/resume <id>` switch inline? Record the result; without it Codex gets no switch. (Codex 0.173.0, 3 December 16:40-16:42.) Yes, it switches inline: in a second session, `/resume <first id>` showed the first conversation in place. While the first session was still open in its own process, the second showed "This conversation is open in another app. Close it there and press R to continue here." (r retry, f fork); after the first process quit, R switched. The next turn went to the first session's rollout; the second session's rollout was not written again. The switching process then held both rollout files open, so the open file alone does not say which session is current: the newest-written of its held rollouts does. `codex doctor` before and after: state databases healthy; the shared state DB unchanged.
- [x] 1.3 Probe with a throwaway Claude Code: `/resume <id>` switches and the session file follows; the chat lookup picks it up. (3 December, Claude Code 2.1.335: sent idle in a second session of the same folder, `/resume <id>` switched inline in the same process; the screen showed the first session's conversation and `~/.claude/sessions/<pid>.json` named the resumed session at once, which is what the chat's lookup reads.)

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
