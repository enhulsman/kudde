## 1. Owner

- [x] 1.1 Owner answers the three picks (base order, per-commit diffs, newest 50 below the list) and approves the texts. (3 December: all three as proposed; the eight texts approved as written, with "Committed changes do not show here." dropped when the section shows; read-only git calls only, never a fetch.)

## 2. Tests first, from the scenarios

- [ ] 2.1 `kudde-changes`: scratch-git tests for each base case (origin/HEAD, main, master, none), merge base missing (shallow, unrelated), HEAD at base, 300 commits, merge and root commits, hostile subjects (NUL, newlines, 10 KB); args tests pin every new argument list; no call writes or fetches.
- [ ] 2.2 `kudde-mobile` `hub/tests/changes.rs`: the section read on the existing triggers; commit files read once.
- [ ] 2.3 Android: section states and texts, commit rows and spoken form, merge note; screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Rust call shapes, parsers, UniFFI.
- [ ] 3.2 Android section and commit file list.
- [ ] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.4 Phone check on a scratch repository with a throwaway agent.
