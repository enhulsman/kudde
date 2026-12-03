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

A pane is a node of type `block` whose `content` is an object; only such a
node's id is counted, offered and written, and a node of another type is
walked for its children only.

The write is the document's text as read with that one member changed, every
other byte kept (`herdr_proto::json_text`), so a number no `serde_json::Value`
holds exactly (beyond `u64`, more digits than an `f64`) goes back as the desk
wrote it. Chosen over refusing such documents because the edit is one small
scanner and keeps every rename possible, and over serde_json's
`arbitrary_precision` because features unify across the workspace and would
change number handling in every crate.

Removing a member (an empty pane name) is byte-exact too: the member goes
with one comma next to it and the spacing between the two, and every other
byte, the spacing between untouched members included, stays. A key held
twice is set or removed at every place, so a shadowed copy can never come
back as the name.

Known limit (Codex 271, finding 1): a node of an unknown type that carries
`content.terminal` itself is read as that terminal's place, so a block among
its children is not visited. That block gets no Rename offer, and the outer
node's `title` can name the terminal's agent and its alert.

### D2. Conflict

On `conflict`: read again, find the target by id again, apply the same
change, write with the new version. At most three tries, then the
"desk kept changing" text. No retry on other errors. A read whose version is
missing or not a number writes nothing (Failed).

### D3. A pane's name on the phone

The terminal in a named pane is named by its `name`, else the pane's
`title`, else (with agent status) its `title`, else program, else address.
The pane title is cleaned like any name. A terminal in two panes takes its
first pane's title (the layout reading already counts it once).

### D4. Offered only where it can work

Rename shows only when the machine is connected and its document read
cleanly (known node types for the target); a terminal in no pane gets no
pane rename. The layout held from an earlier read stays for browsing, but
Rename is offered only while it came from a good read on the connection there
is now: a reconnect, or a read refused or failed, withdraws the offer until
the next good read. That covers every read: a rename's own read refused or
without a version, a background read without a numeric version (browsable,
not fresh), and one that reads as unreadable, which also leaves a readable
held desk in place.

Known limit (Codex 271, finding 4): reads are ordered by version across
connections. A core whose version went down after a restart (held 9, now 1)
has its reads ignored: the old desk stays shown and Rename hidden until a
read reaches the held version. A reconnect does not clear the held version;
it only withdraws the offer (a changed address for the machine drops the
held desk).

## Risks

- The document format is the desk app's own; a later app may move fields.
  Tests pin today's shape; the read is lenient and an unknown shape hides
  Rename rather than guessing.
- The app's own write racing the phone's: covered by the version check;
  the phone check forces a near race (proposal).
- The `where` label the desk app sets on terminals ("website / 2") may
  follow a rename only when the app rewrites it; the phone check looks at
  the line under a terminal's name after a tab rename.
