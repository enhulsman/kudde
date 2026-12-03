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
- [ ] 3.3 Phone check by ear (Ezra), with a throwaway agent: an English answer, a Dutch answer, a table, and an English answer queued behind a Dutch one.
