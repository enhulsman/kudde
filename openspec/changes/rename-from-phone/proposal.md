# Rename an agent from the phone (#44)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **Scope: agent titles now, pane, tab and space names later.** My pick:
   this change renames an agent's title only, and the issue is split. The
   reason: an agent's title can be changed today by the agent itself, but
   pane, tab and space names belong to the Herdr app on the desk, and
   neither herdr-core nor the app offers the phone a way to change them
   (probed 2 December, below). The other ways: write the Herdr app's own
   layout document from the phone (it works through herdr-core, but it ties
   Kudde to the app's private format, and whether an open app picks up the
   change is unproven), or wait for a rename call in the app or the core and
   do both together.
2. **How a rename is done.** My pick: Kudde sends the agent's own rename
   command, `/rename <new title>`, into its session, as if typed. Claude Code
   and Codex both have it ("rename the current thread" in Codex). The new
   title then shows wherever the agent's title shows, on the desk too, and
   in the agent's own resume list. The other way: a name kept by Kudde only
   (a label on the terminal), which the desk would not show.
3. **Where it sits.** My pick: "Rename" in the terminal screen's title-bar
   menu (the one that holds "Changes"), opening a small dialog with the
   current title filled in. Not offered for a terminal the desk gave a
   fixed name (`hc run --name`), since that name wins over the title in the
   list and the rename would seem to do nothing.

**What changes for you:** in an agent's terminal or chat, the title-bar menu
gains "Rename". Type a new title, tap Rename, and the agent's title changes
on the phone and on the desk within a moment, the same as typing
`/rename` yourself. Pane, tab and space names stay as the desk sets them.

## Why

The phone shows agents by their session title, and a title Claude Code
picks ("Pricing page copy") is often not the one you would choose. Renaming
needs the desk today, or typing the command by hand in the chat.

## What was probed (2 December, read-only and a throwaway terminal)

- herdr-core 0.1.23's API (`hc schema`) has no rename: a terminal's `name`
  is set when it starts (1 to 32 of a-z 0-9 - _ .), and `terminal.label`
  stores free-form labels that nothing interprets. Setting `name=` and
  `title=` labels on a throwaway terminal changed neither its name nor its
  title.
- The Herdr app keeps space and tab names in its layout document on the
  core; panes have no name until one is given. Its own CLI has
  `space.rename`, `tab.rename` and `pane.rename`, run on the desk.
- Claude Code's `/rename` sets the session title the phone already shows
  (seen when staging agents for screenshots). Codex's current build lists
  `/rename`; whether its title reaches the terminal title the core reports
  is still to be checked (task 1.2).

## What changes

- A "Rename" item in the terminal screen's title-bar menu, for an agent
  (Claude Code or Codex) whose terminal has no fixed name.
- A dialog with one text field holding the current title, Cancel and
  Rename. Rename sends `/rename <title>` the way the chat sends a message,
  with the same refusals (blocked, not connected).
- The new title is cleaned as titles are for display (control characters
  out, whitespace runs collapsed, at most 80 characters) before sending.

## Texts

New texts, for approval (`TEXT PENDING` until approved).

| Where | Text |
|---|---|
| Title-bar menu | Rename |
| Dialog title | Rename agent |
| Dialog note | The new title shows here and on the desk. |
| Button | Rename (with the existing Cancel) |

A refused send reuses the chat's existing refusal texts.

## Not in this change

- Pane, tab and space names (pick 1).
- Renaming a plain terminal (a shell): it has no title of its own to set.
- Changing a fixed name given at the desk.

## Impact

- Android: the title-bar menu, a dialog, the send path the chat already
  uses. No Rust or UniFFI change.
- Collisions: #27 and #46 share the terminal screen's title bar; the
  `desktop-chat` change does not touch it.
