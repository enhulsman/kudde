## 1. Owner and evidence

- [x] 1.1 Desk probe, one question (report 226, Codex 0.172.0): Plan mode only, `blocked`/`question`, the rollout's call and output shapes, the screen, Down/Enter and Tab notes.
- [x] 1.2 Desk probe on a throwaway Codex: two and three questions in one call (how it steps, any review step), the digit keys, a long description in a narrow terminal, the pointer after a note is cleared. Done: report 233 (Codex 0.173.0; the narrow terminal not tried, herdr-core cannot resize; a digit on the last question and Enter after a note on another not tried).
- [x] 1.3 Owner answers the three picks (what the card offers, no Skip, several questions) and approves the texts. Done 3 December via the desk: "yes to all".

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-chat`: parse `request_user_input` calls and outputs from the 0.172 shapes (fixtures from report 226, wording neutral); the open-call rule; the screen reader from `Question k/n` down; the key plan from the pointer's row, a note included.
- [ ] 2.2 `kudde-mobile`: the card for a Codex chat and each check before and after the keys against the fake core, in order.
- [ ] 2.3 Android: the "None of the above" row, its note and Send, no Skip for Codex; screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing. 2.1: the 18 new tests failed to compile against the missing `codex_question` module.

## 3. Implement and verify

- [ ] 3.1 Rust parser, screen reader, key plan, hub checks; UniFFI. Parser, screen reader and key plan done (2bbb172); the rollout tail must pass the call and its output header first (design D1 build note).
- [ ] 3.2 Android card changes.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with a throwaway Codex in Plan mode.
