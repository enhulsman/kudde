## 1. Owner

- [x] 1.1 Owner answers the three picks (look only, 16 rows and sideways scroll, plain text). (3 December: all three as proposed; the build report shows the Codex and Claude Code picker screenshots so a choice marked only by highlight can be judged.)

## 2. Tests first, from the scenarios

- [x] 2.1 Rows: the last 16 after dropping bottom blanks; fewer when the screen has fewer; the same rows the wait decision read. (`ChatWaitRowsTest`, 4 tests.)
- [x] 2.2 Panel: shows only with the waiting line; follows a screen change; goes with the line; hidden while not live; a tap sends nothing; one sideways scroll for all rows; 45% height cap starting at the bottom; TalkBack reads the rows; screenshots of a Claude Code picker and a Codex picker in both themes. (`ChatWaitRowsTest`, 9 tests; `WaitingRowsRouteTest`, 1 test through the real host; goldens `chat-waiting-rows-claude`, `chat-waiting-rows-codex`, paper and graphite; `chat-waiting` re-recorded, its one dialog row now under the line.)
- [x] 2.3 Record the red runs before implementing.
  - `./gradlew :app:testDebugUnitTest --tests "*ChatWaitRowsTest*" --tests "*WaitingRowsRouteTest*"` (3 December): 14 of 14 failed. 10 on the `TODO()` stubs (`bottomRows`, `liveScreen`, `Pending.waitRows`); 3 panel tests (a tap sends nothing, the sideways scroll, the 45% cap) on finding no panel, as the stub `WaitRows` draws nothing; the real-route test on the rows never showing under the line.

## 3. Implement and verify

- [x] 3.1 The panel under the waiting line, fed from the chat's screen text.
- [x] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: 1547 tests passed, goldens verified, debug APK built. No Rust change.)
- [x] 3.3 Phone check with a throwaway Claude Code session: `/model` from the chat. (10 December, on the owner's phone: the terminal's menu rows show live; pass.)

## Fix round (Codex 257)

- Red before fixes: the locked Android route and screen tests ran directly via Kotlin/JUnit and Robolectric (20 tests, 7 failed). Gradle startup was blocked by the read-only wrapper lock, then by wildcard IP discovery with a writable Gradle home.
  - 1: 2 failed. The route showed the old picker at Watching before the first frame; the corrected screen test also caught the old picker reappearing.
  - 2: 2 failed. The route kept the earlier conversation's command; the separate `/clear` test kept its wait open instead of keeping only its bubble. The locked Rust bridge test also failed (1 of 1): the empty conversation lacked its ID.
  - 3: 1 failed. The empty status removed the waiting line.
  - 4: 1 failed. The right border was one cell to the left of the matching border.
  - 5: Design limitation only. Poll timing is unchanged.
  - 6: 1 failed. Changing a row above the displayed 16 replaced the pending state.
- Rust: the conversation-ID regression passed with and without VT. The full suites had 252 passes without VT and 315 with VT, with the same two local socket test failures and one ignored test in each. Clippy with warnings denied and the format check passed.
- The requested Gradle run with golden verification was blocked at startup by wildcard IP discovery.
- Green via the locked Kotlin/JUnit and Robolectric run: 1,553 tests passed, including all 20 waiting-row tests. Roborazzi comparisons passed, including the six waiting-line and waiting-row images. No goldens were re-recorded.
- Rerun outside the sandbox under the build lock (4 December): kudde-mobile 284 passed without VT and 347 with VT, 1 ignored each, no failures; Gradle `:app:testDebugUnitTest -Proborazzi.test.verify=true` 1,553 passed, no golden changed.

## Fix round (Codex 279)

- Red (4 December): 1 of 7 in `WaitingRowsRouteTest`, a same-phase reattach (Watching again after a resize at the desk) left the held picker on screen.
- Fix: every state the core reports starts a new screen identity; the core sends a full frame after each live one.
- Green: Gradle `:app:testDebugUnitTest -Proborazzi.test.verify=true` 1,554 passed, no golden changed.
- Not fixed, recorded in design.md Known limits: the conversation switch before the lookup catches up, an empty status from a failed read, a wide glyph in the second-to-last column, and a Queued label lost during a reattach.
