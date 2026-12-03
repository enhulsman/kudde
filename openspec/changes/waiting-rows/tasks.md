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
- [ ] 3.3 Phone check with a throwaway Claude Code session: `/model` from the chat.
