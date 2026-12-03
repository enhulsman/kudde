# Files the agent sends, in the chat (#45)

## Summary for the owner

**Answered 3 December ("Yes go with those changes"):**

1. **How a video plays.** Android's own video view, full screen, with its
   play, pause and seek bar. No new dependency; it plays the MP4 files
   agents send (all 30 videos found in the desk's logs are MP4).
2. **What the phone keeps.** A file is fetched from the machine when you
   open it (an image's thumbnail when its row comes into view, as today),
   and the copy stays in the app's cache, which Android may clear when
   space runs low. When the file is gone from the machine and not in the
   cache, the row says so. Of the 295 files sent from this desk so far,
   115 (39%) are already gone, mostly from temporary folders.
3. **Showing and saving.** Photos, videos and Markdown files show in the
   app; Markdown with the chat's own Markdown look. Every sent file can be
   saved to the phone. Other files (PDF, zip, HTML and the rest) open in
   another app, with Save beside them; when no app opens one, Save is
   still offered. HTML is not shown in the app in this change.
4. **Large files.** Fetched in pieces, so every file the agent could send
   arrives (Claude Code refuses files over 30 MiB itself). One fetch
   carries at most 8 MB today; 8 of the 30 videos were larger, the largest
   30 MB.

**Mine, for your read with the texts:** Save opens Android's save dialog
(the one the Machines screen's export already uses), with the file's name
filled in; you pick the folder, Downloads or any other. The other way is
one tap straight into a Kudde folder in Downloads: quicker, but it needs a
folder name, and a second save of the same name becomes "clip (1).mp4"
there. Neither needs a storage permission on this app's Android versions.

**What changes for you:** when an agent sends you a file, the chat shows it
where it was sent, as the agent's message: the agent's caption, then the
files. Images show as thumbnails you can open and zoom, as screenshots do
now. A video shows as a tile with its name, size and a play mark; a tap
plays it full screen. A Markdown file shows as a row; a tap opens it in the
app, drawn as the chat draws an answer. Any other file shows as a row with
its name and size; a tap opens it in another app. The image viewer, the
player and the Markdown view have Save at the top; a file row has Save
beside it. Today the same moment shows as a tool row reading
"SendUserFile".

Claude Code only: Codex has no way to send a file. The desktop chat is not
part of this change.

## Why

Agents send screenshots, clips and documents with SendUserFile, and the
person sees them on claude.ai. In Kudde the chat shows a bare tool row, so
the clip or screenshot the agent meant to show never reaches the phone.

## What changes

- The chat parser reads a SendUserFile call and its result as one item:
  the caption, whether the agent asked for the files inline or as
  attachments, and for each file its path, size, type and whether it was
  delivered.
- The phone fetches a sent file from the machine by path, in pieces when it
  is larger than one fetch carries, and checks the size against the one in
  the log.
- The chat draws the item: the caption, image thumbnails, video tiles and
  file rows. A full-screen player for videos, a full-screen view for
  Markdown, Android's "Open with" for other files, and Save for every
  delivered file through Android's save dialog.

## Texts

Approved 3 December, as written:

| Where | Text |
|---|---|
| File row, file gone from the machine | No longer on the machine |
| File row, file changed since it was sent | Changed since it was sent |
| File row, Claude Code could not deliver it (over 30 MiB) | Not delivered |
| Tapping a file no app on the phone opens | No app on this phone opens this file |
| Player, a video Android cannot play | This video cannot play here |
| Video tile and file row | `<file name>` and `<size>` (for example "clip.mp4, 4.8 MB"); no new words |
| TalkBack, a tile or file row | `<file name>`, `<size>`, sent by the agent |

New, for approval before the build uses them (each sits in one marked
place in the code, `TEXT PENDING` until approved):

| Where | Text |
|---|---|
| Action at the top of the image viewer, the player and the Markdown view; button beside a file row | Save |
| Notice after the save dialog wrote the file | Saved to the phone |
| Notice when the write failed | Could not save the file |
| Tapping a file no app on the phone opens: the notice keeps its approved text and gains an action | No app on this phone opens this file, with the action "Save" |
| Markdown view's title | `<file name>`; no new words |
| TalkBack, the Save button beside a file row | Save `<file name>` |
| TalkBack, Save at the top of the viewer, player or Markdown view | Save `<file name>` |

Saving a file that is gone or changed on the machine shows the row's
approved text instead ("No longer on the machine", "Changed since it was
sent"). A file Claude Code did not deliver has no Save. Cancelling the
save dialog shows nothing.

## Impact

- `crates/kudde-chat`: a sent-files item from SendUserFile calls and their
  results.
- `crates/kudde-mobile`: the item through the bridge, and a ranged file
  fetch over `machine.exec`.
- Android chat: rows, the full-screen player, the Markdown view, Save
  through the system save dialog, a file provider so another app can open
  a cached file.
- Collisions: `desktop-chat` moves the chat core to shared Rust; this adds
  an item type it would carry. #43 shares the image fetch, #53 and #51 the
  tool-call parsing.
