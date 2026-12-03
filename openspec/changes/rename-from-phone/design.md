## Context

The desk app keeps each core's spaces, tabs and panes in the core's
`herdr-app` document (`doc.get`, `doc.set`). `doc.set` writes only when the
given version still matches (else `conflict`) and emits a doc event; the
open desk app follows it (probe 3 December: a tab name showed in the open
Windows app 0.52 s after the write; its next own write kept the names). A
space and a tab have a `name` ("" = folder or number); a pane is a `block`
node in the tab's tree, named by an optional `title` (written by the app's
`pane.rename`).

## Decisions

### D1. Change one field, keep everything else

The write is the document as read, as a JSON value, with one field set:
`spaces[i].name`, `spaces[i].tabs[j].name`, or the `title` of the block
whose `id` is the pane's. Found by id, never by position. An empty name
removes a pane's `title` and sets "" for a tab or space. Unknown fields and
node types pass through untouched (probe: the document read back equals
what was sent). If the target is not found, nothing is written.

### D2. Conflict

On `conflict`: read again, find the target by id again, apply the same
change, write with the new version. At most three tries, then the
"desk kept changing" text. No retry on other errors.

### D3. A pane's name on the phone

The terminal in a named pane is named by its `name`, else the pane's
`title`, else (with agent status) its `title`, else program, else address.
The pane title is cleaned like any name. A terminal in two panes takes its
first pane's title (the layout reading already counts it once).

### D4. Offered only where it can work

Rename shows only when the machine is connected and its document read
cleanly (known node types for the target); a terminal in no pane gets no
pane rename.

## Risks

- The document format is the desk app's own; a later app may move fields.
  Tests pin today's shape; the read is lenient and an unknown shape hides
  Rename rather than guessing.
- The app's own write racing the phone's: covered by the version check;
  the phone check forces a near race (proposal).
- The `where` label the desk app sets on terminals ("website / 2") may
  follow a rename only when the app rewrites it; the phone check looks at
  the line under a terminal's name after a tab rename.
