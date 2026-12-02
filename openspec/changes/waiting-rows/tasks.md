## 1. Owner

- [ ] 1.1 Owner answers the three picks (look only, 16 rows and sideways scroll, plain text).

## 2. Tests first, from the scenarios

- [ ] 2.1 Rows: the last 16 after dropping bottom blanks; fewer when the screen has fewer; the same rows the wait decision read.
- [ ] 2.2 Panel: shows only with the waiting line; follows a screen change; goes with the line; hidden while not live; a tap sends nothing; one sideways scroll for all rows; 45% height cap starting at the bottom; TalkBack reads the rows; screenshots of a Claude Code picker and a Codex picker in both themes.
- [ ] 2.3 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 The panel under the waiting line, fed from the chat's screen text.
- [ ] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.3 Phone check with a throwaway Claude Code session: `/model` from the chat.
