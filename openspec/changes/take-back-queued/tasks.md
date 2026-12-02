## 1. Owner

- [ ] 1.1 Owner answers the three picks (Claude Code only, all at once, before the draft) and approves the texts.

## 2. Tests first, from the scenarios

- [ ] 2.1 `kudde-chat`: `popAll` and `absorbed_mid_turn` records from the 2.1.334 shapes (fixtures from tonight's probe, wording neutral); the step sequence against a fake terminal (each failure stops; Up never pressed without the screen check).
- [ ] 2.2 `kudde-mobile`: the take-back call and its outcomes through the hub.
- [ ] 2.3 Android: menu and TalkBack action, n > 1 label, the two notes, draft order, Codex without it; screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Rust sequence and UniFFI.
- [ ] 3.2 Android bubble menu, notes, draft.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check with a throwaway agent (a long `ping` keeps a command in front; a long `sleep` is refused by Claude Code).
