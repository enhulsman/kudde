# Rename panes, tabs and spaces from the phone (#44)

## Summary for the owner

**Answered 3 December:** panes and tabs come first, spaces with them;
"Rename" in Kudde means this rename, as on the desk. The way (route a,
probed 3 December): Kudde changes only the name in the desk layout
document the core keeps, writing only when the document is still the
version it read, and reading it again and retrying when the desk wrote
in between. The agent-title rename (`/rename`) is parked behind this,
with its approved texts kept below.

**Mine, for your read:**

1. **Where Rename sits.** A pane: "Rename" in the terminal screen's and
   the chat's title-bar menu (the one that holds "Changes"), for a terminal
   that sits in a pane. A tab: a long press on its tab line in the Spaces
   view, or on its tab in the tab overview, offers "Rename". A space: a long
   press on its header in the Spaces view offers "Rename". Each opens a
   small dialog with the current name filled in.
2. **Where a pane's name shows on the phone.** The desk shows a pane's
   name on the pane; Kudde shows no pane names today. My pick: a pane's
   name becomes the name the phone shows for the terminal in it (rows,
   title bar, alerts), after a name given with `hc run --name` and before
   the agent's own title. The other way: rename panes on the phone only
   for the desk's sake, with nothing changing on the phone.
3. **An empty name.** Allowed, as on the desk: a tab goes back to its
   number, a space to its folder, a pane to no name of its own.

**What changes for you:** long-press a tab or a space in the Spaces view,
or open the title-bar menu on a terminal, choose Rename, type the name,
tap Rename. The desk window shows the new name within a second, and so
does the phone.

**What the probe showed and what it did not.** A tab name written this way
showed in the open Windows app 0.52 s later; the app's own next change (a
split) kept both names; a write from an outdated copy was refused with
"conflict"; every other part of the document stayed as it was. Not shown:
the app's window was not looked at (the probe space stayed in the
background), and the app and the phone were not made to write in the same
instant. The build covers both: a test against a fake core that answers
"conflict" first (Kudde reads again and retries, at most three times), and
the phone check renames a tab and a pane while you look at the desk window
(or a screenshot of it), then renames the same tab on the phone and at the
desk within a second and checks that both ends show the later name and
nothing else changed.

## Texts, word for word

New, approved 2026-12-03 16:34 (were `TEXT PENDING`):

| Where | Text |
|---|---|
| Title-bar menu (terminal and chat), for a terminal in a pane | Rename |
| Long-press menu on a tab line or an overview tab | Rename |
| Long-press menu on a space header | Rename |
| Dialog titles | Rename pane / Rename tab / Rename space |
| Dialog note, pane | Empty: the pane has no name of its own. |
| Dialog note, tab | Empty: the tab is called by its number. |
| Dialog note, space | Empty: the space is called after its folder. |
| Dialog buttons | Rename, and the existing Cancel |
| After three conflicts in a row | Could not rename: the desk kept changing. Try again. |
| The document has a shape Kudde does not know | Rename is not offered (no text) |

A refused write while the machine is not connected reuses the existing
not-connected text. TalkBack reads the long-press menu items as "Rename
tab" and "Rename space", and the title-bar item as "Rename pane".

## Why

Pane and tab names are how the desk is organised, and today they can only
be changed at the desk.

## What changes

- The spaces spec's "SHALL NOT write the `herdr-app` document" becomes a
  narrow allowance: Kudde writes the document only to change a space's or
  a tab's `name` or a pane's `title`, only with the version it read, and
  keeps every other byte of what it read.
- A rename reads the document, changes the one field, writes with the
  version; on "conflict" it reads again and applies the same change to the
  new document (if the space, tab or pane is gone, it stops).
- The dialog, the menu items, and the pane name in the agent-names order.

## Parked: the agent's own title

Renaming an agent's title by sending `/rename` (approved 3 December:
"Rename", "Rename agent", "The new title shows here and on the desk.",
button "Rename"; Claude Code probe passed) is parked behind this change.
If it comes back it gets another word than "Rename".

## Not in this change

- Creating, closing or moving spaces, tabs or panes.
- Machines whose desk app keeps its layout elsewhere (Kudde reads only the
  core's document today).

## Impact

- `herdr-proto`: write a name into the document (pure, tested), the
  pane `title` read.
- `kudde-mobile`: the read-change-write call with retries, through UniFFI.
- Android: the menus, the dialog, the pane name in rows and title bar.
- Collisions: #27 and #46 share the title bar; `spaces-navigation` code
  owns the Spaces view.
