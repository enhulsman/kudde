## 1. Owner

- [x] 1.1 Owner answers the four picks in the proposal (player, what the phone keeps, saving, large files) and approves the texts. (3 December: picks 1, 2 and 4 as proposed; pick 3 replaced by in-app Markdown and Save on every file; the six texts approved.)
- [x] 1.2 Owner approves the new texts (Save, the notices, the no-app action, the Markdown title, TalkBack lines). (3 December: approved as written, with the save dialog and the three behaviours.)

## 2. Tests first, from the scenarios

- [x] 2.1 Parser (`kudde-chat`): fixtures shaped as the probed records (names and paths invented): one item per call at its place; caption; display render, attach and missing; delivered and refused files; a result without `toolUseResult`; a call without a result shows nothing; no tool row.
- [x] 2.2 Fetch (`kudde-mobile`): the ranged script over a temp file (size line, pieces, last short piece, a size change, a missing file, over 30 MiB); the bridge assembles pieces into the cache and renames only when complete; the cache key by session and file id.
- [x] 2.3 Android: the item's rows per kind and display; a tap per type (image, video, Markdown, other) in both displays; the Markdown view; Save from the viewer, player, Markdown view and a row (dialog result written, cancelled, failed, file gone, not delivered = no Save); the texts; TalkBack descriptions; the player route's error text; "Open with" with and without a handler, the no-handler notice's Save (Robolectric); screenshots in both themes.
- [x] 2.4 Record the red runs before implementing.
  - Rust (3 December): `cargo test -p kudde-chat --test sent_files --test sent_fetch` did not compile, 6 errors (no `sent` module, no `Item::SentFiles`, no `is_shown`); `cargo test -p kudde-mobile --lib` did not compile, 48 errors (no `ChatSentFile`, `ChatFileFetch`, `SentFileProgress`, cache and fetch functions). Then green: workspace 821, kudde-mobile --features vt 363, fmt, clippy -D warnings both ways.
  - Android (3 December): `./gradlew :app:testDebugUnitTest --tests "*Sent*"` did not compile, 186 errors, all unresolved references (no `SentFiles`, `SentState`, `Look`, `Tap`, `sizeText`, `ChatState.files`, `SentPlayer`, `SentMarkdownView`, the `sent_*` strings). Then green: the 54 sent-files tests (SentFilesTest 15, ChatSentFilesTest 34, ChatSentScreenshotTest 5), and the whole app suite.

- [x] 2.5 Fix round 245 (review of the build, then the owner's phone check): tests first, red runs.
  - Rust: `cargo test -p kudde-chat --test sent_files` 5 failed of 17 (a result path the call did not name, `pathValidated: false`, a path listed three times for two, an empty path, a relative fallback path: all taken as delivered or as given); `--test sent_fetch` did not compile, 5 errors (no `Reply::Link`, `Reply::Moved`, `Size.version`); `cargo test -p kudde-mobile --lib sent` did not compile (8 errors, `chat_sent_file` without the row), then with the row argument 7 failed of 32 (equal-size replacement and in-place rewrite between pieces Ready, a change during a piece, a link followed, an unsized cached copy over 30 MiB used, growth past 30 MiB TooLarge, one cache key for two rows).
  - Android: `./gradlew :app:testDebugUnitTest --tests "*ChatSentFilesTest*"` 10 failed of 46 (a gone row's Save, twice; the player's and viewer's bars; taps through the player to the chat; the viewer saving the first row's file; two Saves sharing one dialog, twice; the dialog's answer lost on recreation; a thumbnail that cannot be had left as a dead box). The Markdown view's touch test passed before the fix (the chat's Save sits under its scrolling body); kept as a guard.
  - Then green: workspace 839, kudde-mobile --features vt 371, fmt, clippy -D warnings both ways; Gradle 1597 tests, 0 failures, Roborazzi verified, debug build assembled. Goldens recorded on purpose: the player and its error (close now at the start, Save at the end), the image viewer (close at the start), the states scene (no Save on the gone row).
- [x] 2.6 Fix round 247 (review of round 245): tests first, red runs.
  - Rust: `cargo test -p kudde-chat --test sent_files` 4 failed of 21 (a path with `..` delivered, through a result or the call; a relative call path taking an earlier record's folder, or none; a refusal lost when a sibling entry has no path; a second result for a finished call delivering a path the first refused). The round-245 relative-path test dropped its `../` file, which is now not delivered by design.
  - Then green: workspace 843, kudde-mobile --features vt 371, fmt, clippy -D warnings both ways; Gradle 1597 tests (rerun forced), 0 failures, Roborazzi verified, debug build assembled with the new Rust. Kotlin unchanged.

## 3. Implement and verify

- [x] 3.1 Parser item and its bridge record (UniFFI).
- [x] 3.2 Ranged fetch and cache.
- [x] 3.3 Rows, the player route, the Markdown view, Save through the save dialog, the file provider and "Open with".
- [x] 3.4 Disk guard, then the Rust tests (kudde-mobile with and without `--features vt`) and `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`. (3 December: Gradle green, 1585 tests, 0 failures; Rust untouched since 3.2, its runs above stand.)
- [x] 3.5 Phone check on the test phone with a fake agent's log: an image, a 20 MB video, a Markdown file, a PDF, a deleted file; save one of each into Downloads. (10 December, on the owner's phone, files sent by a throwaway agent: each opened and saved, the deleted one says it is gone; pass.)
