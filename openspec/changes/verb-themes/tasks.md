## 1. Owner

- [x] 1.1 Owner reads the proposal and the overnight branch: the themes, every word, where the row sits, the dialog (Ezra allowed the local build on 2 December; approved as built, every text word for word, 3 December via the desk).

## 2. Tests first, from the scenarios

- [x] 2.1 Setting: default Herd; each stored name round-trips; an unknown, missing or wrongly typed value reads as Herd; a fresh instance reads what another saved.
- [x] 2.2 Words: each theme's rotation every 4 s in its fixed order; Herd equals today's list; Plain always "Working"; every word of Herd, Kitchen, Workshop and Plain passes the verb-quality test (no trailing punctuation, sentence case, one line at the largest font); Retro's and your own words stay as written, cut with an ellipsis where they do not fit (D4).
- [x] 2.3 Chat: the working line uses the chosen theme; a change while a line shows applies at the next line.
- [x] 2.4 Machines: the row's second line per theme; the dialog's choices, sample lines and Done; picking a choice saves it; TalkBack roles; screenshots of the row and the dialog in both themes.
- [x] 2.5 Record the red runs before implementing (the new tests failed to compile against the missing API).

## 3. Implement and verify

- [x] 3.1 `VerbThemes.kt`, `VerbThemeSetting`, the chat route and the Machines row and dialog.
- [x] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.

## 4. Retro and "Your own" (owner, 3 December)

- [x] 4.1 Tests first: Retro's 45 phrases in order and its rotation; the stored names (retro, own) and the dialog order; "Your own" words from the stored key in the chat, "Working" when empty; the text box: label, note, pasting 101 lines with blanks and spaces, the row after Done, the saved words after reopening, clearing; one line with an ellipsis for every theme; screenshots of the dialog with "Your own" chosen in both themes. Red run: 7 of 28 failed before implementing.
- [x] 4.2 `VerbThemes.kt` (Retro, Own, `ownWords`), `VerbThemeSetting` (`words`, `setWords`), the chat route and screen, the Machines model, route and dialog text box.
- [x] 4.3 The largest-font check and the ellipsis check measure real text (native graphics mode).
- [x] 4.4 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [x] 4.2 Check 237: a long first phrase shows as two lines at most in the row and the dialog's sample; cleaning reads a paste only up to its 100th phrase; the text box keeps its typed text across a switch to another choice and back; the second phrase of your own words in the chat route; paste, fresh setting, rotation.
