## 1. Owner

- [x] 1.1 Owner reads the proposal and the overnight branch: the themes, every word, where the row sits, the dialog (Ezra allowed the local build on 2 December; approved as built, every text word for word, 3 December via the desk).

## 2. Tests first, from the scenarios

- [x] 2.1 Setting: default Herd; each stored name round-trips; an unknown, missing or wrongly typed value reads as Herd; a fresh instance reads what another saved.
- [x] 2.2 Words: each theme's rotation every 4 s in its fixed order; Herd equals today's list; Plain always "Working"; every word passes the verb-quality test (no trailing punctuation, sentence case, one line at the largest font).
- [x] 2.3 Chat: the working line uses the chosen theme; a change while a line shows applies at the next line.
- [x] 2.4 Machines: the row's second line per theme; the dialog's choices, sample lines and Done; picking a choice saves it; TalkBack roles; screenshots of the row and the dialog in both themes.
- [x] 2.5 Record the red runs before implementing (the new tests failed to compile against the missing API).

## 3. Implement and verify

- [x] 3.1 `VerbThemes.kt`, `VerbThemeSetting`, the chat route and the Machines row and dialog.
- [x] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
