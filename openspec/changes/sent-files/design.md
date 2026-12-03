# Design: files the agent sends

## What the log holds (probed 2 December)

155 SendUserFile calls in 35 Claude Code session logs on the desk
(versions 2.1.238 to 2.1.331), 295 files. The call and its result are two
records:

- The assistant record's `tool_use`, name `SendUserFile`, input
  `{files: [path...], caption, status: "normal"|"proactive", display:
  "render"|"attach"}`. `display` is missing in 32 calls (older versions).
  1 to 8 files per call.
- The user record's `tool_result` for the same id. Its `content` is
  Claude Code's text ("2 files delivered to user. ..."); its sibling
  `toolUseResult` is structured: `{caption, display, attachments: [{path,
  size, isImage, media_type, pathValidated, file_uuid}]}`. A file Claude
  Code refused carries `upload_error` and `upload_error_code`
  (`file_too_large`, 3 cases, all over its 30 MiB limit) and no
  `file_uuid`. `media_type` was missing once (an APK).

The log holds no file bytes; the file lives on the machine at `path` and
may since be deleted (115 of 295 are) or overwritten. Types seen:
image/png 219, video/mp4 31, image/jpeg 19, text/markdown 13,
application/zip 9, image/gif 2, application/pdf 1. Delivered sizes: median
0.3 MB; 14 over 8 MB (8 videos, 4 PNGs, 2 zips); largest 30.1 MB.

## Decisions

1. **Parse from the result, not the call.** The item appears when the
   result record is read, built from `toolUseResult.attachments`, which has
   size and type; the call alone has paths only. A call without a result
   yet shows nothing (it is quick, and a pending call reaches the log late
   anyway). When `toolUseResult` is absent or malformed, fall back to the
   call's paths with unknown size and type, typed by file extension.
2. **Key a cached file by session and `file_uuid`**, or by path when the
   uuid is missing. A fetch first prints the file's current size; when it
   differs from the logged size the row reads "Changed since it was sent"
   and nothing is fetched. Same size, different bytes cannot be told apart
   without a hash in the log: a known limit, recorded.
3. **Ranged fetch.** `machine.exec` keeps 8 MB of output. A new script
   prints the size, then bytes `[offset, offset+len)` with `tail -c +N |
   head -c L` (POSIX); the bridge asks for 7 MB pieces in order and writes
   them to the cache file, which is renamed into place only when complete.
   A file over 30 MiB at fetch time is refused (Claude Code's own limit).
4. **Rows.** The item draws as the agent's message: caption as text (the
   same Markdown as an answer), then the files. `display: "attach"` draws
   every file as a row, images included; `render` or missing draws images
   as thumbnails and videos as tiles. Images reuse the existing thumbnail,
   cache and viewer (the viewer's swipe covers the item's images).
5. **Video.** Platform `VideoView` with `MediaController` in a full-screen
   route, from the cached file (pick 1). No inline playback in the list.
6. **Markdown.** A `.md`/`text/markdown` file draws as a file row; a tap
   opens a full-screen route titled with the file name that renders the
   cached file with the chat's `ChatMarkdown`, decoded as UTF-8 with
   replacement. A Markdown file over 1 MB opens with another app instead
   (the renderer lays out the whole text at once).
7. **What a tap does follows the type, not `display`.** `display:
   "attach"` only changes how a file is drawn (a row); a tap on an image,
   video or Markdown row still opens it in the app.
8. **Open with.** A `FileProvider` over the cache folder and
   `ACTION_VIEW` with the media type and read permission; with no handler,
   a notice with the approved text and a Save action. HTML is a file row
   like any other: no web view in this change. The cache folder is the
   app's cache dir under `sent-files/`, so Android may clear it (pick 2).
9. **Save.** `ActivityResultContracts.CreateDocument(<media type>)` with
   the file's name suggested, as `MachinesRoute` does for the export; the
   bridge fetches the file into the cache first (same size check), then
   the app copies the cached file to the chosen URI off the main thread.
   No storage permission (minSdk 31, and the system dialog grants the
   write). A missing media type falls back to
   `application/octet-stream`. Chosen over a straight write into
   Downloads through `MediaStore`: no folder name to pick, no name
   clashes, and the person sees where it goes; the cost is one more step.

## Build notes (Rust half, 3 December)

- The call adds the item as its own row at once (splitting a run of tool
  rows around it) and the item stays hidden until its result is read, so
  item positions never shift.
- A result with `is_error` marks every file not delivered. A record with
  more than one `tool_result`, an empty `attachments` list or an entry
  without a path falls back to the call's paths. An unknown `display`
  value draws as "render".
- The size is read with `stat -c` (GNU), as the image fetch does: a macOS
  machine is not served, a known limit shared with images.
- A file that disappears between pieces, or sends fewer bytes than its
  size, reads as changed. A cached copy is used only when its size equals
  the logged one. One piece has 30 s on the machine and 120 s to arrive.
- The bridge: `Chat.sent_file(dir, file, progress)` returns Ready (the
  cached path), NotDelivered, Gone, Changed, TooLarge, Stopped (the
  progress callback said stop; the partial file is removed) or Failed
  (may be retried). The cache is `<dir>/<session>/<file id or path
  hash>/<name>`, with `dir` the app's `cacheDir/sent-files`.

## Build notes (Android half, 3 December)

- A file over 30 MiB at fetch time reads "Changed since it was sent" when
  the log has its size, else "Not delivered". A failed or stopped fetch
  shows nothing; tapping again retries. Leaving the chat stops a fetch;
  thumbnail fetches are not stoppable.
- Save fetches first, then opens the save dialog, so a gone file never
  leaves an empty document. Saving a gone or changed file shows the row's
  text on the row and as a notice (seen over the viewer, player or
  Markdown view). A gone or changed image or video draws as a file row.
- Sizes in decimal units, one decimal under 10. The Markdown limit is
  1,000,000 bytes. Notices last 4 s, 8 s with a Save action.
- `FileProvider` comes from androidx.core, already present through
  activity-compose.
- For the phone check (3.5): the player's controls, aspect and Back; Open
  with on a PDF through the read grant; the save dialog's suggested name
  and type; progress on a 20 MB video; the notice against the player's
  controls; TalkBack on tiles, rows and each Save; the cache cleared by
  Android. Two looks to settle there: a row already known gone or changed
  still shows Save (it can only repeat the row's text), and the player
  has Save on the left and close on the right where the Markdown view has
  Back on the left and Save on the right.

## Risks

- A path reused by a later call (an agent regenerating `clip.mp4`) shows
  the newer file under the older caption when sizes match. Low likelihood,
  recorded as a known limit.
- A 30 MB fetch over a slow link takes long; the tile shows progress by
  pieces and can be left; the partial file is discarded.
