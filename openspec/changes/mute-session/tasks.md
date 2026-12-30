## 1. Owner

- [x] 1.1 Owner answers the three picks (shared label, ends with the process, menu and crossed bell) and approves the texts. (3 December: all three as proposed; "Mute alerts", "Unmute alerts" and TalkBack "muted" approved as written; the two costs in design D2 stay known limits.)

## 2. Tests first, from the scenarios

- [x] 2.1 kudde-push: no alert and no "cleared" for a matching label; alerts for another process, a malformed label, no label; a new process in the same terminal alerts. (11 tests in `kudde-push` `rules.rs`, unmuting and an unreadable start included.)
- [x] 2.2 herdr-proto / kudde-mobile: set and clear the label; the label in the terminal list; the value format and parsing. (11 in `herdr-proto/tests/mute.rs`, 9 in `kudde-mobile` `hub::tests::muting`.)
- [x] 2.3 Android: the menu item and its two texts; the crossed bell and TalkBack "muted"; counts leave out a muted agent; a shown alert removed on mute; screenshots in both themes. (`MutedAgentTest` 6, `MuteRouteTest` 4, `MutingTest` 3, `TitleBarMenuTest` 3, `StatusTextTest` 2, `AlertsTest` 1; goldens `agents-muted-*` and `terminal-muted-menu-*`, paper and graphite.)
- [x] 2.4 Record the red runs before implementing.
  - `cargo test -p herdr-proto --test mute` (3 December): 10 of 11 failed, 9 on the `todo!()` stubs of `herdr_proto::mute` and 1 on the row's mark (stubbed false); the one passing is the label's name.
  - `cargo test -p kudde-push --lib rules` (3 December): 11 of 11 new failed, every one on the `todo!()` of `Rules::set_proc_start`; the 22 existing pass.
  - `cargo test -p kudde-mobile --lib hub::tests::muting` (3 December): 8 of 9 failed, 6 on the `todo!()` of `HubCore::set_muted` and 2 on the row's mark; the one passing, the mark gone once the agent quits, held with the stub's false (it now checks the mark is there first).
  - `./gradlew :app:testDebugUnitTest` on the six classes (3 December): 18 of 19 new failed (90 run): 4 on the `TODO()` stubs of `Muting.set` and `Alerts.removeShown`, the rest finding no menu item, no mark, no "muted" and the muted agent counted; the one passing is a menu without muting holding Changes only.
  - `./gradlew :app:verifyRoborazziDebug` on the Agents and Terminal screenshot tests (3 December): 4 of 52 failed, the four new scenes without goldens.

## 3. Implement and verify

- [x] 3.1 Desk sender, Rust label calls and the UniFFI field. (`herdr_proto::mute`: `kudde.mute=<pid>:<start>`, or `<pid>` when the lookup gave no start; anything else names no process. `Rules` reads field 22 of `/proc/<pid>/stat` and, for a match, sends no alert, no "cleared" and no open alert to a new phone, recording the state as handled so unmuting brings no old alert back. `Hub::set_muted` runs the chat's lookup script for the start, then `terminal.label`. `AgentRow.muted` matches on the pid alone: the terminal list has no start time. The desk half takes effect only when kudde-push is next released to the desk; until then muting marks the row and leaves out the counts, and alerts still come.)
- [x] 3.2 Android menu, mark, counts, alert removal. ("Mute alerts" / "Unmute alerts" after Changes in the terminal's and the chat's menu, for an agent on a connected machine, with lucide's bell-off and bell; the crossed bell after the name in rows, cards and the title, read "muted" as text right after the name, so it does not replace the row's text; counts leave muted agents out; a mute that took removes the agent's shown alert. A refused mute shows nothing: no text was approved for it.)
- [x] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: fmt clean; `cargo test --workspace` 814 passed; `-p kudde-mobile --features vt` 355 passed, none filtered; clippy `-D warnings` with and without `kudde-mobile/vt,spike` clean; Gradle 1554 tests passed, goldens verified (four new), debug APK built. The first workspace run caught `terminal.label` missing from `herdr_proto::compat::USES`; it is in the minimum core 0.1.15 and now listed.)
- [x] 3.4 Phone check with a throwaway agent: mute, end a turn, no alert; restart the agent, alert. (10 December, on the owner's phone: an alert before muting, none while muted, one again after the agent's restart; pass.)

## Fix round (Codex 259)

- 1. Replacement with a different PID or start: 2 of 2 red. The record suppressed both replacement alerts.
- 2. Stale mute and unmute writes: 4 of 4 red (9 existing tests passed). With the interface carrying PID and start, 5 of 5 red (9 existing passed), including reuse of the same PID with another start. The hub probed the replacement or attempted an unsafe label write.
- 3. Unmute during grace: 2 of 2 red. Corrected the committed blocked-turn expectation to match task 3.1 and added the finish and next-turn case. Findings 1, 3 and the first restart test ran together (53 passed, 5 failed).
- 4. Restart after a handled block or silent clear: 2 of 2 red. The block alerted again and the cleared alert was open again.
- 5. Mute and registration in one DATA frame: 1 of 1 red. Both alerts were replayed. Findings 4 and 5 ran together using a framed in-memory connection (3 failed).
- 2. Phone observation in Rust: 1 of 1 red. The row had no foreground PID and the chat poll dropped the start it read.
- 2. Android route identity: 3 of 4 red in direct Robolectric. Terminal mute, unmute and chat mute all lacked the rendered PID/start; the refusal case passed. Gradle itself was blocked before compilation.
- Green: all six watcher regressions and all six new or corrected hub identity regressions passed. The focused hub suite passed 15 tests.
- Workspace: 799 passed. Mobile with `vt`: 334 passed. Each run hit 27 SSH socket failures in the sandbox and had one ignored test. Clippy passed with and without `vt`, and formatting passed.
- Gradle stopped before compilation. Direct Robolectric passed 1554 tests with fresh bindings, including 302 golden comparisons with zero pixel differences. The phone check in 3.4 remains open.
- Rerun outside the sandbox under the build lock (4 December): `cargo test --workspace` 826 passed, kudde-mobile with VT 361 passed, 1 ignored each, no failures; Gradle `:app:testDebugUnitTest -Proborazzi.test.verify=true` 1,554 passed, no golden changed. The label write after the checks is a known limit in D2 (`terminal.label` takes no condition).

## Recheck (Codex 281)

- Findings 4 and 5 fixed; 6 correctly a known limit. 1, 2 and 3 partly fixed: the rest are races recorded as known limits in D2 (a start not yet read matches any start; a stale tap with the PID alone; a block and its Unmute in one chunk of events).
- The two grace tests now also assert that no fresh delay starts at the Unmute.
