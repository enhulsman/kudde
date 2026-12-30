## 1. Owner

- [x] 1.1 Owner answers the three picks (base order, per-commit diffs, newest 50 below the list) and approves the texts. (3 December: all three as proposed; the eight texts approved as written, with "Committed changes do not show here." dropped when the section shows; read-only git calls only, never a fetch.)

## 2. Tests first, from the scenarios

- [x] 2.1 `kudde-changes`: scratch-git tests for each base case (origin/HEAD, main, master, none), merge base missing (shallow, unrelated), HEAD at base, 300 commits, merge and root commits, hostile subjects (NUL, newlines, 10 KB); args tests pin every new argument list; no call writes or fetches.
- [x] 2.2 `kudde-mobile` `hub/tests/changes.rs`: the section read on the existing triggers; commit files read once.
- [x] 2.3 Android: section states and texts, commit rows and spoken form, merge note; screenshots in both themes.
- [x] 2.4 Record the red runs before implementing.
  - `cargo test -p kudde-changes --no-fail-fast` (3 December): `args` 8 of 21 failed, every one on the `todo!()` stubs of `Oid`, `RefName` and the new shapes (the 13 passing are the existing shapes); `commits` 23 of 23 failed, every one on the `todo!()` of `CommitsReader::start` or `parse_log`, after their scratch repositories (clones, a shallow clone, 300 commits, merges, a root, hostile subjects) were built; `hostile` 2 of 6 failed (the hostile repository and the partial clone never fetched from), both on the stubs; `caps` and `git` unchanged and green.
  - `cargo test -p kudde-mobile --lib hub::tests::changes` (3 December): 14 of 18 failed: 5 on the stubs of `kudde-changes`, 9 waiting for the section's calls the read does not make yet; the 4 passing are the unit tests of folder, replies and events, and "no git on the desk" (no section, no call), which already held.
  - `./gradlew :app:testDebugUnitTest --tests 'dev.kudde.android.ui.changes.*' --tests 'dev.kudde.android.ui.agent.AgentRoute*'` (3 December, the `ui/changes` main code at `TODO()` stubs): `ChangesCommitsTextTest` 10 of 10 failed (9 on the stubs, 1 on Back from a commit's diff going to the list); `ChangesCommitsScreenTest` 7 of 8 failed (the section, its notes, the cap, a commit's files and diff, and the route's walk are not drawn; the one passing is "without the section the detail stays", which already held); `ChangesTextTest`, `ChangesLoopTest`, `ChangesScreenshotTest` (no goldens recorded yet) and the eight `AgentRoute*` classes green (its fakes only gained `openCommit`).

## 3. Implement and verify

- [x] 3.1 Rust call shapes, parsers, UniFFI.
  - Green (3 December): `kudde-changes` args 21, caps 12, commits 23, git 18, hostile 6; `kudde-mobile` `hub::tests::changes` 18 of 18 with and without `--features vt`; clippy `-D warnings` and fmt clean. Two tests had setup faults, fixed in the test: the main-before-master test cloned into the folder its first repository already used, and the huge-commit test named its long file `gen/big.log`, which sorts after the 1,000 capped files (now `big.log`).
- [x] 3.2 Android section and commit file list.
  - Green (3 December): the `ui/changes` tests and the eight `AgentRoute*` classes. The route walk (`aCommitOpensAndBackWalksOut`) first ran on a bare activity, where a list read after the first layout is never measured (the window is never drawn); it now runs on the AgentRoute rig, which draws the window, with the same steps and assertions. The plain commit's screenshot fixture now lists its own two files, matching its "2 files".
- [x] 3.3 Disk guard, cargo (kudde-mobile with and without `--features vt`), clippy, fmt, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
  - 3 December: `:app:verifyRoborazziDebug :app:assembleDebug` green, 1,558 unit tests, no failures; 18 new goldens for the section and a commit's files, the existing ones unchanged.
- [x] 3.4 Phone check on a scratch repository with a throwaway agent. (10 December, on the owner's phone: the two commits not on the base, their files and diffs; pass.)

## Fix round (Codex 261)

- Red, `kudde-changes --test commits`: 7 failed, 23 passed. Finding 2: replacement, graft and order file (3). Finding 3: UTF-8 ref (1). Finding 4: encoding and oversized subject (2). Finding 5: moving HEAD (1).
- Red, `kudde-mobile --lib hub::tests::changes`: 3 failed, 18 passed. Finding 1: the first partial-clone safety probe was missing (1). Finding 7: queued work reached Git after leave (1). Finding 8: the worktree reply replaced the committed diff (1).
- Red, direct Robolectric/JUnit `ChangesCommitsScreenTest`: 3 failed, 8 passed. Finding 6: duplicate keys in both lists (2). Finding 9: open merge title and note lost on refresh (1). The prescribed Gradle invocation stopped before tests at the wrapper lock, then at wildcard IP discovery with a writable Gradle home.
- Green, `kudde-changes`: 88 passed across args (21), caps (12), commits (31), git (18) and hostile (6). The fake Git versions cover the release and backport boundaries. The Git 2.25 path produced the same merge and root rows, and the real partial-clone test passed.
- Green for the 21 Changes hub tests in both mobile builds. The full unit runs had 260 and 323 passes respectively, two failures each in the SSH socket tests, and one ignored each. A follow-up integration run passed the three restricted-key tests and two password-setup tests. The other 25 password-setup tests could not open sockets in the sandbox.
- Clippy with and without `vt` and `cargo fmt --check` passed.
- Green, direct Robolectric/JUnit with rebuilt bindings and Roborazzi verification: 1,561 passed, including all 11 Changes commit screen tests. All 316 screenshot comparisons matched and no golden file changed. The required Gradle run remained blocked at wildcard IP discovery.

## Fix round (Codex 283)

- Red, `kudde-changes --test args`: 1 failed, 21 passed. A remote default whose name is not UTF-8 (1).
- Red, `kudde-changes --test commits`: 2 failed, 31 passed. The same against real Git (1); a remote with only a `partialCloneFilter` passed the probe (1).
- Red, `kudde-mobile --lib hub::tests::changes`: 4 failed, 20 passed. A new connection kept the old Git version (1); no probe before each history call, the commit's files and diff included (2, one the earlier old-Git test now expecting the probe before each call); a queued commit tap after the section went away opened a reading pane (1).
- Added, green from the start: every history call carries the history guards, and the uncommitted list's calls do not (the args helper checked them only where present). The hub test helper now accepts the version read only just before the section's first call.
- Green, under the build lock: `cargo test --workspace` 840 passed, `kudde-mobile --features vt` 358 passed, 1 ignored each; clippy with and without `vt` and `cargo fmt` clean; Gradle `testDebugUnitTest` with Roborazzi verify 1,561 passed, no golden changed.
- Known limits in design.md D5: the interval between the probe and its call, row keys by position, the slow 8 MiB recovery.

## Follow-up (Claude review 287c, sign-off with low findings)

- Red, `kudde-mobile --lib hub::tests::changes`: 3 failed, 23 passed. A tap on a commit after the section failed opened a pane whose Retry never works (1, and the earlier "no longer listed" check, which expected that failed pane, now expects the tap to change nothing); leaving during the probe before a commit's files still ran the call (1).
- Fixed: a tap opens only a commit that is listed or already read; the commit's files and diff check leaving again after the probe.
- D5's known limits reworded: the 8 MiB wait per Git version, the version read once per connection, and which limits apply on every desk.

## Fix round (Codex 287, the last)

- Red, `kudde-changes --test commits`: 2 failed, 33 passed. With an inherited `GIT_CONFIG` (an empty file, or one without the repository's records) the probe of a partial clone found nothing and passed it as full (1); a probe reply holding only the format record, or a false promisor beside it, did not pass (1).
- Fix 1: the probe also asks for `core.repositoryformatversion`, which every repository's own config holds, and passes only with that record present and every other record a false `promisor`. A probe that found nothing now refuses. The hub test rig answers the probe of a full clone with that record, as Git does.
- Red, `kudde-mobile --lib hub::tests::changes`: 1 failed. A `machine.exec` reply outside the core's `ExecResult` schema (Codex's `{"code":1,"stdout":"!"}`, a missing field, bad base64, a flag or code of the wrong type) decoded as empty output with both flags false, so a probe could pass on it.
- Fix 2: the reply decoder requires `stdout`, `stderr`, `truncated` and `timed_out` present and typed, and `code` a 32-bit integer or null, as the core's schema says; anything else is an error, which fails the read and the probe. Every changes call uses this decoder.
- Red, `kudde-mobile --lib hub::tests::changes`: 2 failed. A commit's files reply that landed after a refresh took the section away was kept, and the tap queued from the old list opened the commit with no section (1); a read commit a refresh no longer listed, once left with Back, opened again from a tap queued from the old list (1).
- Fix 3: a tap opens a commit only when the current section lists it; a late files reply is kept only for a commit still listed or still open. An open commit a refresh no longer lists stays open, as before.
- D5's recovery figures say "or more": they count the subject reads alone (Codex 287).
- Green, 5 December, under the build lock: `cargo fmt --all --check`; Clippy, warnings denied, workspace and `kudde-mobile --features vt`, all targets, zero warnings; `cargo test --locked --workspace` 847 passed, `kudde-mobile --features vt` 363 passed, 1 ignored each (5 tests added this round). No Android code or text changed, so no Gradle run.
