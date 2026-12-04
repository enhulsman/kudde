## 1. Owner and probes

- [x] 1.1 Owner answers the three picks and approves the texts. (3 December: all three as proposed, the six texts approved as written.)
- [x] 1.2 Probe with a throwaway Codex (desk launch rules): does `/resume <id>` switch inline? Record the result; without it Codex gets no switch. (Codex 0.173.0, 3 December 16:40-16:42.) Yes, it switches inline: in a second session, `/resume <first id>` showed the first conversation in place. While the first session was still open in its own process, the second showed "This conversation is open in another app. Close it there and press R to continue here." (r retry, f fork); after the first process quit, R switched. The next turn went to the first session's rollout; the second session's rollout was not written again. The switching process then held both rollout files open, so the open file alone does not say which session is current: the newest-written of its held rollouts does. `codex doctor` before and after: state databases healthy; the shared state DB unchanged.
- [x] 1.3 Probe with a throwaway Claude Code: `/resume <id>` switches and the session file follows; the chat lookup picks it up. (3 December, Claude Code 2.1.335: sent idle in a second session of the same folder, `/resume <id>` switched inline in the same process; the screen showed the first session's conversation and `~/.claude/sessions/<pid>.json` named the resumed session at once, which is what the chat's lookup reads.)

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-chat`: listing script against scratch folders (titles, first message, untitled, 500 files, hostile names and huge lines, Codex folder filter); parser. (`tests/sessions.rs`, 19 tests; 4 more for Codex titles, see 2.4.)
- [x] 2.2 `kudde-mobile`: the list call through the hub; the send uses the guarded path. (`hub/tests/sessions.rs`, 13 tests.)
- [x] 2.3 Android: menu item enabled and dimmed; sheet rows, empty and error; draft kept; screenshots in both themes. (`ChatSessionsTest`, 14 tests; `ChatSessionRouteTest`, 3 through the real route; `ChatScreenshotTest` scenes `sessions`, `sessions-empty`, `sessions-failed`, `menu-switch`, `menu-switch-working`, paper and graphite.)
- [x] 2.4 Record the red runs before implementing.
  - `cargo test -p kudde-chat --test sessions` (3 December): 19 of 19 failed, every one on the `todo!()` stubs of `sessions::parse`, `is_session_id` and `resume`.
  - `cargo test -p kudde-mobile --lib hub::tests::sessions` (3 December): 13 of 13 failed, every one on the `todo!()` of `Chat::sessions_async` and `Chat::switch_async`.
  - Codex titles (design D3), 4 tests added once the listing ran: an index entry wins, no entry falls back to a first message 230 KiB in, past the 512 KiB bound stays untitled, a malformed index line is skipped. Against the 64 KiB read (3 December): 3 of 4 failed (no title, no first message); the bound test passed, as nothing was read that far yet.
  - `./gradlew :app:testDebugUnitTest --tests '*ChatSessionsTest' --tests '*ChatSessionRouteTest' --tests '*ChatScreenshotTest' -Proborazzi.test.verify=true` against the `TODO()` stubs (3 December): `ChatSessionsTest` 14 of 14 failed (12 on `TODO()`, the rest on the missing menu item and sheet), `ChatSessionRouteTest` 3 of 3 failed (no "Switch session" in the menu), `ChatScreenshotTest` the 5 new scenes failed on `TODO()`, its other 29 passed.

## 3. Implement and verify

- [x] 3.1 Rust listing call and UniFFI. (3 December: `cargo test -p kudde-chat --test sessions` 23 of 23, `cargo test -p kudde-mobile --lib hub::tests::sessions` 13 of 13. Two fixes on the way: the Codex sessions root is cut at the last `/sessions/` of the path, not the first, so a home under another `sessions` folder is not scanned whole; and the hub tests' fake core now knows the listing script as a chat read, where it had answered it as the start sheet's. One test was wrong and is fixed: the cut-escape case wrote two literal "é" (199 bytes, no cut) where it meant two JSON `\u00e9` escapes cut at 200 bytes.)
- [x] 3.2 Android menu, sheet and send. (3 December: `ChatSessionsTest` 14 of 14, `ChatSessionRouteTest` 3 of 3, the 5 scenes recorded and verified in both themes. The menu panel now refuses a tap on a dimmed item itself, not only the menu around it. Two tests were wrong and are fixed: they opened the title bar's menu in a bare activity, whose popup never lets the looper go idle (the Changes-only menu as well), so the run hung; they now show the menu's panel with the item the chat builds, as the screenshot test does, with every assertion kept.)
- [x] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: kudde-chat all suites; kudde-mobile 266 lib tests, 329 with `vt`; clippy `-D warnings` with and without `vt`; fmt; Android 1553 unit tests with Roborazzi verify, no existing golden changed; debug APK built.)
- [ ] 3.4 Phone check with a throwaway agent.

## Fix round (Codex 263)

- Red before implementation, 4 December: the first `kudde-chat --test sessions` run had 9 failures and 23 passes (findings 3, 4, 5, 8, 9, 10). The focused mobile hub run had 8 failures and 13 passes (approved failure text and findings 1, 2, 6, 8).
- The script red run with read-count instrumentation had 10 failures and 24 passes. The disappearance fixture initially passed because the tool shim could delete the candidate after the script opened it. The fixture now deletes before releasing the enumerated records.
- Gradle stopped before tests with the shared cache read-only. With a writable cache, Gradle still stopped before tests because it could not determine a usable wildcard IP.
- The corrected disappearance fixture failed on its own (0 passed, 1 failed).
- Direct Robolectric/JUnit under the lock reproduced 4 failures and 17 passes (findings 6, 7, 10). The unsigned limit in the new date fixture uses Kotlin’s `ULong.MAX_VALUE`.
- The successful switch fixtures now open the sheet and use its token. The changed-session assertion now expects the owner's "Not a session" refusal. The done-agent test still requires an unguarded send and now serves the second status read.
- Green: 36 listing tests, 22 session-switch hub tests, and 55 focused direct Android tests including the chat screenshots. The instrumented Codex fixture stopped at exactly 10 MiB. Both failed-sheet goldens matched and no golden changed.
- Full Rust: `kudde-chat` 272 passed. `kudde-mobile` 278 passed without VT and 341 with VT, with 27 socket-related failures and one ignored test in each run. Both Clippy runs with warnings denied and the format check passed.
- A long paste had a separate red run (0 passed, 1 failed): the first-message byte cutoff left the transport tag with no closing tag.
- Full direct Robolectric/JUnit rerun: 1,557 passed and all 308 Roborazzi comparisons matched. The first run failed the Changes row swipe test once. The baseline group and the isolated patched suite passed. The requested Gradle run remains blocked at startup by sandbox socket restrictions. The phone check remains open.
