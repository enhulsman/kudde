# Files the agent sends, in the chat (#45)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **How a video plays.** My pick: Android's own video view, full screen,
   with its play, pause and seek bar. No new dependency; it plays the MP4
   files agents send (all 30 videos found in the desk's logs are MP4). The
   other ways: Media3, Google's player library (a new dependency, smoother
   controls, an estimated 1 to 2 MB more app, not measured), or no player in the app at all: a tap
   hands the video to another app on the phone.
2. **What the phone keeps.** My pick: a file is fetched from the machine
   when you open it (an image's thumbnail when its row comes into view, as
   today), and the copy stays in the app's cache, which Android may clear
   when space runs low. Nothing is saved to the phone's folders. When the
   file is gone from the machine and not in the cache, the row says so.
   The other way: fetch every sent file the moment it arrives, so it
   survives being deleted on the machine. Of the 295 files sent from this
   desk so far, 115 (39%) are already gone, mostly from temporary folders.
3. **Other files, and saving.** My pick: a row with the file's name and
   size; a tap hands the file to Android's "Open with" choice (a PDF
   reader, a text editor). No "Save to Downloads" in the app; the app you
   open it with can save it. The other way: a Save action that writes the
   file to a Kudde folder in Downloads (a storage permission question and a
   folder name to pick).
4. **Large files.** My pick: fetch in pieces, so every file the agent could
   send arrives (Claude Code refuses files over 30 MiB itself). One fetch
   carries at most 8 MB today; 8 of the 30 videos were larger, the largest
   30 MB. The other way: stop at 8 MB and show the row as too large.

**What changes for you:** when an agent sends you a file, the chat shows it
where it was sent, as the agent's message: the agent's caption, then the
files. Images show as thumbnails you can open and zoom, as screenshots do
now. A video shows as a tile with its name, size and a play mark; a tap
plays it full screen. Any other file shows as a row with its name and size;
a tap opens it in another app. Today the same moment shows as a tool row
reading "SendUserFile".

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
  file rows. A full-screen player for videos; Android's "Open with" for
  other files.

## Texts

New texts, for approval. Each sits in one marked place in the code
(`TEXT PENDING` until approved).

| Where | Text |
|---|---|
| File row, file gone from the machine | No longer on the machine |
| File row, file changed since it was sent | Changed since it was sent |
| File row, Claude Code could not deliver it (over 30 MiB) | Not delivered |
| Tapping a file no app on the phone opens | No app on this phone opens this file |
| Player, a video Android cannot play | This video cannot play here |
| Video tile and file row | `<file name>` and `<size>` (for example "clip.mp4, 4.8 MB"); no new words |

A file row's description for TalkBack reads "`<file name>`, `<size>`, sent
by the agent" (new text, also for approval).

## Impact

- `crates/kudde-chat`: a sent-files item from SendUserFile calls and their
  results.
- `crates/kudde-mobile`: the item through the bridge, and a ranged file
  fetch over `machine.exec`.
- Android chat: rows, the full-screen player, a file provider so another
  app can open a cached file.
- Collisions: `desktop-chat` moves the chat core to shared Rust; this adds
  an item type it would carry. #43 shares the image fetch, #53 and #51 the
  tool-call parsing.
