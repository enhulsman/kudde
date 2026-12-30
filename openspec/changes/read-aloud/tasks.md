## 1. Owner and probes

- [x] 1.1 Owner answers the three picks (mode in the menu, code summarised, keyboard dictation) and approves the texts (2026-12-03 16:13; tables are read out instead of summarised).
- [x] 1.1a Owner answers the revision: table reading, voice language, the text "Table, <n> rows". (2026-12-03 16:40, "Approve #29 as revised".)
- [x] 1.2 Probe on the test phone: with a chat open and the screen locked, do new answers still reach the chat? Record; it decides whether the mode speaks with the screen off. (3 December 17:26-17:28, the #45 debug build, a throwaway Claude Code agent.) No: about 6 s after the screen locked, the phone's connection to the desk closed (no established connection until the unlock); an answer written 16 s after the lock was not read while locked and showed at once after the unlock. So the mode speaks only while the screen is on, as the proposal says; speaking with the screen off would need the chat to stay connected while locked, a separate change.

## 2. Tests first, from the scenarios

- [x] 2.1 Speech text from Markdown: marks, headings, lists, code blocks (1 and n lines), tables (1 and n rows, empty cell, empty header, Markdown in a cell, a long table split between rows), links, emphasis, long answers split under the limit. (`SpeechTextTest`, 20 tests.)
- [x] 2.1a Voice pick: Dutch at and above the threshold, Dutch below it, English, no Dutch voice installed, no English voice (no-engine note), a queued English answer behind a Dutch one keeps its voice. (`ReadAloudTest` with a fake speaker and detection, 30 tests with the mode's rules of 2.2; `TtsSpeakerTest`, 12 tests on Robolectric's TextToSpeech and audio focus: readiness, the language set before each utterance, transient ducking focus for an assistant, a call as a loss.)
- [x] 2.2 Chat with a fake speaker: last answer on turn-on, each new answer once, tools and own messages never, Stop and box tap flush, leaving turns it off, TalkBack not handed answers while on, no-engine note. (`ChatReadAloudTest`, 10 tests through the real route.)
- [x] 2.3 Screenshots of the menu item and the bar in both themes. (Goldens `chat-read-aloud-menu`, `chat-read-aloud-menu-on`, `chat-reading-aloud`, `chat-no-voice`, paper and graphite.)
- [x] 2.4 Record the red runs before implementing.
  - `./gradlew :app:testDebugUnitTest --tests '*SpeechTextTest' --tests '*ReadAloudTest' --tests '*TtsSpeakerTest' --tests '*ChatReadAloudTest' --tests '*ChatAnnounceTest'` (3 December): 72 of 77 failed. `SpeechTextTest` 20 of 20, `ReadAloudTest` 30 of 30 and `TtsSpeakerTest` 12 of 12, every one on the `TODO()` stubs (speech text, voice pick, the mode, the Android speaker); `ChatReadAloudTest` 10 of 10 through the real route, finding no "Read answers aloud" in the title-bar menu; the 5 passing are `ChatAnnounceTest`'s, which hold today with the mode off.
  - `./gradlew :app:verifyRoborazziDebug --tests '*ChatScreenshotTest'` (3 December): 4 of 33 failed, the new scenes without goldens (the menu with the item off and on, the bar, the no-voice note).

## 3. Implement and verify

- [x] 3.1 Speaker, speech text, voice pick, menu item, bar, focus. (`SpeechText.kt`, `ReadAloud.kt`, `TtsSpeaker.kt`; the menu item a check box with a check while on; the bar on the line above the message box; the no-voice note on the refusal line.)
- [x] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: 1607 tests passed, goldens verified (existing ones unchanged), debug APK built. No Rust touched.)
- [x] 3.3 Phone check by ear (Ezra), with a throwaway agent: an English answer, a Dutch answer, a table, and an English answer queued behind a Dutch one. (5 December, on the owner's phone: English answer read in English, pass; table read row by row, pass; Dutch answer read with the English voice twice, no Dutch voice could be installed there, accepted as a known limit in design.md on 6 December; a tap in the message box stops speech and does not resume, kept as designed. Not yet run: the English answer queued behind a Dutch one.) (10 December: the English answer queued behind a Dutch one was read after it; pass.)

## Fix round (Codex 255)

- Rust red, findings 2 and 3. In the 16 focused mobile chat tests, 2 failed and 14 passed. The same assistant message already keeps its key when a second text block arrives. The failures were the reused key after a session change and failure to reread a replaced file at the same path.
- Known Markdown limits (finding 4). Tables without leading pipes, underscore emphasis, and link destinations with nested parentheses are outside this round.
- Android red against the original app classes, using cached Kotlin and JUnit/Robolectric under the build lock. 15 of 58 failed: 1 manifest query (1), 1 same-row update (2), 2 transcript baselines (3), 2 Markdown cases (4), 2 voice failures (5), 1 lifecycle case (6), 1 focus refusal (7), 1 delayed start (8), 2 note placement/state cases (9), and 2 splitting cases (10). The separate language-at-submission assertion passed against the original order. Gradle itself could not start because this sandbox denies loopback sockets.
- Green for the fix round. Direct JUnit/Robolectric with fresh app classes and UniFFI bindings passed all 1,623 tests under the build lock. Roborazzi matched all 306 comparisons and the tracked image hashes stayed identical. Moving language selection below speech submission in a temporary copy failed the order assertion.
- Rust verification. `kudde-chat` passed 236 tests. Mobile passed 259 without VT and 322 with VT, including all read-aloud regressions. In each mobile run, 2 SSH unit tests and 25 password setup integration tests failed because the sandbox denies local IP sockets, and 1 existing live-desk test was ignored. Clippy with warnings denied and the formatting check passed.
- The requested Gradle run was blocked before tests by the sandbox's socket restriction. The direct Android run reused cached test resources. The manifest regression checks the declared query. The phone check in 3.3 remains open.
- Rerun outside the sandbox under the build lock (4 December): kudde-mobile 286 passed without VT and 349 with VT, 1 ignored each, no failures; Gradle `:app:testDebugUnitTest -Proborazzi.test.verify=true` 1,623 passed, no golden changed.

## Fix round (Codex 277)

- Red (4 December): 6 of 60 in `ReadAloudTest` and `SpeechTextTest` failed. 4 TalkBack cases (a running engine refuses a live answer; a synthesis error after an earlier answer was said; an answer held during a good start, then refused; answers the person stopped stay unannounced), 1 longer tilde fence with an inner shorter one, 1 hard split through a surrogate pair.
- Green: Gradle `:app:testDebugUnitTest -Proborazzi.test.verify=true` 1,629 passed, no golden changed.
- Not fixed, recorded as known limits in design.md Risks: an engine that dies after accepting an utterance (finding 2), a replaced log read at the old offset when `stat` fails or the file is cut and regrown (finding 1), and a log-backed image keyed without the log's generation (finding 5).
