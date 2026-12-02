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
6. **Open with.** A `FileProvider` over the cache folder and
   `ACTION_VIEW` with the media type and read permission; with no handler,
   the toast text. The cache folder is the app's cache dir under
   `sent-files/`, so Android may clear it (pick 2).

## Risks

- A path reused by a later call (an agent regenerating `clip.mp4`) shows
  the newer file under the older caption when sizes match. Low likelihood,
  recorded as a known limit.
- A 30 MB fetch over a slow link takes long; the tile shows progress by
  pieces and can be left; the partial file is discarded.
