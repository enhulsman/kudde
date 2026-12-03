## 1. Owner and evidence

- [x] 1.1 Desk probe, one question (report 226, Codex 0.172.0): Plan mode only, `blocked`/`question`, the rollout's call and output shapes, the screen, Down/Enter and Tab notes.
- [x] 1.2 Desk probe on a throwaway Codex: two and three questions in one call (how it steps, any review step), the digit keys, a long description in a narrow terminal, the pointer after a note is cleared. Done: report 233 (Codex 0.173.0; the narrow terminal not tried, herdr-core cannot resize; a digit on the last question and Enter after a note on another not tried).
- [x] 1.3 Owner answers the three picks (what the card offers, no Skip, several questions) and approves the texts. Done 3 December via the desk: "yes to all".

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-chat`: parse `request_user_input` calls and outputs from the 0.172 shapes (fixtures from report 226, wording neutral); the open-call rule; the screen reader from `Question k/n` down; the key plan from the pointer's row, a note included.
- [x] 2.2 `kudde-mobile`: the card for a Codex chat and each check before and after the keys against the fake core, in order. Done: 14 fake-core tests in `hub/tests/codex_questions.rs`; 5 rollout-tail tests in `kudde-chat/tests/tail_wire.rs` for the real record layout (the call name and the output call_id sit past byte 200).
- [x] 2.3 Android: the "None of the above" row, its note and Send, no Skip for Codex; screenshots in both themes. Done: 7 tests in `ChatQuestionTest` (the card follows the dialog's step, each answer one step, a one-line note) and 4 scenes in `ChatQuestionScreenshotTest` (`chat-question-codex*`).
- [ ] 2.4 Record the red runs before implementing. 2.1: the 18 new tests failed to compile against the missing `codex_question` module. 2.2: the tail tests ran red first (5 of 10 failed: the question call lost, no call_id header, the later output never closing the call); the hub tests were written before the hub code but never ran red on their own, since they need the test helper `seed_as` and the `codex` field to compile; with the hub code in place 13 of 14 failed on the tail until it passed the call. 2.3: with the new names stubbed to today's behaviour, 5 of the 6 new card tests failed; the sixth pins the Claude card's routes and passes by design. Check 241 fix round: 4 new tail tests red first (output text and other calls' arguments crossing in other layouts, a non-string call_id, an oversized output after other records); 5 new hub tests red first (a failed or short reread, a newer call with the same words, another pid, a reused pid started later); the lagging-note test passed at once (it pins the barrier keys call the earlier note test missed).

## 3. Implement and verify

- [ ] 3.1 Rust parser, screen reader, key plan, hub checks; UniFFI. Parser, screen reader and key plan done (2bbb172); rollout tail and hub checks done (the tail passes the question call whole and every call output as its call_id only); UniFFI regen goes with 3.2.
- [x] 3.2 Android card changes (the bindings come from the Gradle build).
- [x] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. Done after the check-241 fix round: workspace 829, kudde-mobile with vt 366, clippy clean both ways, Android 1542 tests, goldens verified, debug build assembled.
- [ ] 3.4 Phone check with a throwaway Codex in Plan mode.
