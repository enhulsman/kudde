## 1. Owner

- [x] 1.1 Owner answers the four picks in the proposal (player, what the phone keeps, saving, large files) and approves the texts. (3 December: picks 1, 2 and 4 as proposed; pick 3 replaced by in-app Markdown and Save on every file; the six texts approved.)
- [x] 1.2 Owner approves the new texts (Save, the notices, the no-app action, the Markdown title, TalkBack lines). (3 December: approved as written, with the save dialog and the three behaviours.)

## 2. Tests first, from the scenarios

- [ ] 2.1 Parser (`kudde-chat`): fixtures shaped as the probed records (names and paths invented): one item per call at its place; caption; display render, attach and missing; delivered and refused files; a result without `toolUseResult`; a call without a result shows nothing; no tool row.
- [ ] 2.2 Fetch (`kudde-mobile`): the ranged script over a temp file (size line, pieces, last short piece, a size change, a missing file, over 30 MiB); the bridge assembles pieces into the cache and renames only when complete; the cache key by session and file id.
- [ ] 2.3 Android: the item's rows per kind and display; a tap per type (image, video, Markdown, other) in both displays; the Markdown view; Save from the viewer, player, Markdown view and a row (dialog result written, cancelled, failed, file gone, not delivered = no Save); the texts; TalkBack descriptions; the player route's error text; "Open with" with and without a handler, the no-handler notice's Save (Robolectric); screenshots in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Parser item and its bridge record (UniFFI).
- [ ] 3.2 Ranged fetch and cache.
- [ ] 3.3 Rows, the player route, the Markdown view, Save through the save dialog, the file provider and "Open with".
- [ ] 3.4 Disk guard, then the Rust tests (kudde-mobile with and without `--features vt`) and `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.5 Phone check on the test phone with a fake agent's log: an image, a 20 MB video, a Markdown file, a PDF, a deleted file; save one of each into Downloads.
