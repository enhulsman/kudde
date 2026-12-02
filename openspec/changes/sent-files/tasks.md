## 1. Owner

- [ ] 1.1 Owner answers the four picks in the proposal (player, what the phone keeps, saving, large files) and approves the texts.

## 2. Tests first, from the scenarios

- [ ] 2.1 Parser (`kudde-chat`): fixtures shaped as the probed records (names and paths invented): one item per call at its place; caption; display render, attach and missing; delivered and refused files; a result without `toolUseResult`; a call without a result shows nothing; no tool row.
- [ ] 2.2 Fetch (`kudde-mobile`): the ranged script over a temp file (size line, pieces, last short piece, a size change, a missing file, over 30 MiB); the bridge assembles pieces into the cache and renames only when complete; the cache key by session and file id.
- [ ] 2.3 Android: the item's rows per kind and display; the texts; TalkBack descriptions; the player route's error text; "Open with" with and without a handler (Robolectric); screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Parser item and its bridge record (UniFFI).
- [ ] 3.2 Ranged fetch and cache.
- [ ] 3.3 Rows, the player route, the file provider and "Open with".
- [ ] 3.4 Disk guard, then the Rust tests (kudde-mobile with and without `--features vt`) and `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.5 Phone check on the test phone with a fake agent's log: an image, a 20 MB video, a PDF, a deleted file.
