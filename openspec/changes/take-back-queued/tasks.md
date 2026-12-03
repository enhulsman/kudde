## 1. Owner

- [x] 1.1 Owner answers the three picks (Claude Code only, all at once, before the draft). (3 December: picks 1 and 3 stand; no menu, a dimmed bubble with a cancel button; only if near-instant; the phone cleans an older prompt Up recalled.)
- [x] 1.2 Desk timing on a throwaway Claude Code 2.1.335 (3 December): one message 0.14 s (5 runs), two 0.20 s (2 runs), older prompt cleared and checked 0.07 s (3 runs), agent faster seen after 0.04 to 0.06 s (2 runs).
- [x] 1.3 Owner approves the revised look and the texts. (3 December: approved as written; the phone check's five measured take-backs stay the gate.)

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-chat`: `popAll` and `remove` records from the probed shapes (fixtures neutral); the step sequence against a fake terminal (each failure stops; Up never pressed without the screen check; an older prompt Up recalled is cleared and checked, never put in the phone's box).
- [x] 2.2 `kudde-mobile`: the take-back call and its outcomes through the hub.
- [ ] 2.3 Android: the dimmed queued bubble, the cancel button on the newest only, its TalkBack label for one and for n, the two notes, draft order, Codex without it; screenshots in both themes.
- [x] 2.4 Record the red runs before implementing. (Rust part only; the Android red runs come with 2.3.)
  - `cargo test -p kudde-chat --test take_back` (3 December): 29 of 30 failed, every one on the `todo!()` stubs of `take_back`; the one passing is the parser emptying its queue on one `popAll` per message, which it already did.
  - `cargo test -p kudde-mobile --lib hub::tests::take_back` (3 December): 11 of 11 failed, every one on the `todo!()` of `Chat::take_back_async`.

## 3. Implement and verify

- [x] 3.1 Rust sequence and UniFFI. (`kudde_chat::take_back`, `Chat::take_back` returning `ChatTakeBack`; green: 30 take-back tests in kudde-chat, 11 in the hub.)
- [ ] 3.2 Android dimmed bubble, cancel button, notes, draft.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with a throwaway agent (a long `timeout 60 tail -f /dev/null` keeps a command in front; a long `sleep` is refused on this desk): time five take-backs from the tap to the text in the phone's box; stop and report if clearly over a second.
