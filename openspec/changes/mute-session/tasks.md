## 1. Owner

- [x] 1.1 Owner answers the three picks (shared label, ends with the process, menu and crossed bell) and approves the texts. (3 December: all three as proposed; "Mute alerts", "Unmute alerts" and TalkBack "muted" approved as written; the two costs in design D2 stay known limits.)

## 2. Tests first, from the scenarios

- [ ] 2.1 kudde-push: no alert and no "cleared" for a matching label; alerts for another process, a malformed label, no label; a new process in the same terminal alerts.
- [ ] 2.2 herdr-proto / kudde-mobile: set and clear the label; the label in the terminal list; the value format and parsing.
- [ ] 2.3 Android: the menu item and its two texts; the crossed bell and TalkBack "muted"; counts leave out a muted agent; a shown alert removed on mute; screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Desk sender, Rust label calls and the UniFFI field.
- [ ] 3.2 Android menu, mark, counts, alert removal.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with a throwaway agent: mute, end a turn, no alert; restart the agent, alert.
