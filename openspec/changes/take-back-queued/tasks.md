## 1. Owner

- [x] 1.1 Owner answers the three picks (Claude Code only, all at once, before the draft). (3 December: picks 1 and 3 stand; no menu, a dimmed bubble with a cancel button; only if near-instant; the phone cleans an older prompt Up recalled.)
- [x] 1.2 Desk timing on a throwaway Claude Code 2.1.335 (3 December): one message 0.14 s (5 runs), two 0.20 s (2 runs), older prompt cleared and checked 0.07 s (3 runs), agent faster seen after 0.04 to 0.06 s (2 runs).
- [x] 1.3 Owner approves the revised look and the texts. (3 December: approved as written; the phone check's five measured take-backs stay the gate.)

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-chat`: `popAll` and `remove` records from the probed shapes (fixtures neutral); the step sequence against a fake terminal (each failure stops; Up never pressed without the screen check; an older prompt Up recalled is cleared and checked, never put in the phone's box).
- [x] 2.2 `kudde-mobile`: the take-back call and its outcomes through the hub.
- [x] 2.3 Android: the dimmed queued bubble, the cancel button on the newest only, its TalkBack label for one and for n, the two notes, draft order, Codex without it; screenshots in both themes. (`ChatTakeBackTest`, 22 tests, 3 through the real route; goldens `chat-queued`, `chat-queued-several`, `chat-queued-codex`, `chat-take-back-unclean`, paper and graphite.)
- [x] 2.4 Record the red runs before implementing.
  - `cargo test -p kudde-chat --test take_back` (3 December): 29 of 30 failed, every one on the `todo!()` stubs of `take_back`; the one passing is the parser emptying its queue on one `popAll` per message, which it already did.
  - `cargo test -p kudde-mobile --lib hub::tests::take_back` (3 December): 11 of 11 failed, every one on the `todo!()` of `Chat::take_back_async`.
  - `./gradlew :app:testDebugUnitTest --tests '*ChatTakeBackTest'` (3 December): 17 of 22 failed, 13 on the `TODO()` stubs (label, dimmed set, refusals, the state's outcome) and 4 finding no cancel button on screen or in the route; the 5 passing are the ones that hold today (the note texts, no button for Codex or a message not queued, the bubble taking no tap, a real tap on it calling nothing).
  - `./gradlew :app:verifyRoborazziDebug --tests '*ChatScreenshotTest'` (3 December): 3 of 32 failed, the new scenes without goldens (several queued, Codex queued, the unclean note); `chat-queued` still matched today's bubble until 3.2.

## 3. Implement and verify

- [x] 3.1 Rust sequence and UniFFI. (`kudde_chat::take_back`, `Chat::take_back` returning `ChatTakeBack`; green: 30 take-back tests in kudde-chat, 11 in the hub.)
- [x] 3.2 Android dimmed bubble, cancel button, notes, draft. (A queued Claude Code bubble at 55% opacity, the × in a 40 dp target on the newest; the notes on the refusal line above the box; refusals with a send refusal's text where one exists, none for not-Claude, not-queued and not-on-screen.)
- [x] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: fmt clean; `cargo test --workspace` 824 passed; `-p kudde-mobile --features vt` 357 passed; clippy `-D warnings` with and without `kudde-mobile/vt,spike` clean; Gradle 1556 tests passed, goldens verified, debug APK built.)
- [ ] 3.4 Phone check with a throwaway agent (a long `timeout 60 tail -f /dev/null` keeps a command in front; a long `sleep` is refused on this desk): time five take-backs from the tap to the text in the phone's box; stop and report if clearly over a second.
