# Design: a key bar you can edit

Background, with paths and lines for every statement about today's code:
`research/key-bar-editor-2026-11.md`.

## D1. Rows the person owns, not pages

The bar stays what was signed off on 2026-11-03: rows of keys, all visible,
one tap each. What changes is who decides its content. A row has nine
places; the bar has one to three rows.

Pages were weighed and left out. They save 48 dp, but a key on page two is
two gestures away and nothing on screen says it exists except three dots.
The first keys row hid keys on a swipe-up shelf and the shelf was not found
at the phone check. A swipe-only way also needs a tap alternative (WCAG
2.5.1). One row gives the same 48 dp back with every key still in sight.

Nine places is today's row, so no key gets smaller than it is now. A row
with fewer keys has wider ones.

## D2. One model, three users

A pure Kotlin model, `KeyBar`, holds the rows as lists of key ids and the
text keys. The terminal draws from it, the Keys screen edits it, the storage
writes it. Every rule of the spec (places, moves, add, remove, repair) is a
function on the model with unit tests, so the screens stay thin.

Key ids are stable strings, independent of Kotlin names:
`esc`, `ctrl`, `alt`, `tab`, `shift_tab`, `enter`, `keyboard`, `compose`,
`up`, `down`, `left`, `right`, `arrows`, `dash`, `slash`, `tilde`,
`backslash`, `pipe`, `home`, `end`, `pgup`, `pgdn`, `del`, `f1` to `f12`,
`ctrl:<letter>`, `text:<number>`.

The standard bar in ids:
`esc ctrl alt tab keyboard dash slash up tilde` over
`ctrl:c shift_tab backslash enter compose pipe left down right`.
Today's `^C` key becomes `ctrl:c`; it looks and acts the same.

`KEY_LINES` goes; the tests that walk it (`KeyNamesTest`, `ReadOnceTest`)
walk every key on offer instead.

## D3. What the Rust side learns

- `keys_row::Key` gains `Home`, `End`, `PageUp`, `PageDown`, `Delete` and
  `F(u8)`; the encoder maps them to the engine's key codes, which the pinned
  headers already have. They take and release held modifiers like the
  arrows.
- `RowKeyTap` (UniFFI) gains the same, plus `CtrlChar { text }` for
  ctrl + letter. `CtrlC` stays as it is so nothing that exists changes
  meaning; the Kotlin side may send `CtrlChar("c")` for the `ctrl:c` key.
  Only a to z is accepted; anything else is a no-op, as `Symbol` treats an
  empty text today.
- A new call, `TerminalView::type_plain(text, enter)`: validates 1–200
  Unicode code points with no C0/C1 controls or U+2028/U+2029, releases held
  modifiers unused, and queues one bounded command, not one `Cmd::Key` per
  character. Capture machine, terminal, connection epoch and attach
  generation at the tap boundary; the receiver rechecks them before each
  write and expires unsent work one second after activation. Do not wait for
  attach readiness; bytes already in transport cannot be recalled. Encode
  without modifiers using that attachment's keyboard mode,
  then optional Enter. Serialize activations with no interleaving. Never
  retry after error or uncertain delivery. Cancel undelivered text and
  Enter on disconnect, reattach, terminal switch or view closure; a tap
  while offline is discarded. Invalidate the generation before reuse of
  the channel, including same-connection reattaches. `type_text` is not
  reused: it sends per-character commands and consumes held modifiers.
  The existing watching-to-typing takeover must complete before accepting
  a text-key activation; do not silently transfer a captured activation
  across that reattach. This is at most one delivery attempt, not atomic
  remote execution; a delivered prefix cannot be undone.

Text keys are typed as keys, not pasted. A pasted `/` command once opened a
different dialog than the typed one (`research/chat-view-spike-2026-11.md`),
and "press Enter after" on a paste would need the bracketed-paste question
the compose sheet already has to answer. One line of text avoids it.

## D4. A text key is two places wide

A label like `clear` or `commit` does not fit a 41 dp key at twice the font
size, and the accessibility spec promises whole labels. Two places is about
86 dp on the reference phone and 74 dp on a 360 dp one; six characters fit
there at the smallest label size. The wider key is also the easier target,
which suits the one kind of key that can send a whole command.

## D5. The arrows key steps by distance, then repeats while held still

One behaviour, no setting (the owner's answer to decision 7):

- **Step.** Each 24 dp of travel since the press or the last arrow sends
  one arrow, in the direction of the larger of the horizontal and vertical
  travel (horizontal when equal). A stepped drag can change direction
  without lifting. A press that travels less than 24 dp sends nothing.
- **Repeat.** Once the drag has sent at least one arrow, a finger that
  stays still for 400 ms starts a repeat of the last arrow's direction,
  one arrow every 100 ms. "Still" means within the platform's touch slop
  (`ViewConfiguration.getScaledTouchSlop`, about 8 dp) of the point where
  the finger stopped.
- **Stop.** The repeat stops when the finger lifts, when it moves beyond
  the touch slop, or when the touch is cancelled (the app leaves the
  screen, the terminal closes or loses its attachment). After a move the
  drag steps again with travel counted from where the repeat stopped, and
  holding still again for 400 ms starts a new repeat in the direction of
  the last arrow.
- A press that never sent an arrow never repeats, so a resting finger next
  to Enter does nothing until it has moved 24 dp. A held ctrl or alt
  applies to the first arrow of the drag only, never to repeats.
- At most one repeated arrow waits to be sent at a time, so arrows do not
  pile up behind a slow link and keep arriving after the lift; when the
  previous one has not been handed to the terminal's channel yet, that
  tick is skipped.
- Feedback: each stepped arrow gives the system's key click or tick
  through the view, following the person's touch-feedback setting; the
  start of a repeat gives one long-press tick and repeated arrows none, so
  a repeat does not buzz.

Why mixed: the common use is an agent's menu, where "two down" must be two
and not "about two", so distance decides first; a long list or an editor
needs more travel than a key's width, which the hold gives without
lifting. Because repeat only follows an arrow the drag already sent, the
overshoot risk the original pick avoided is limited to someone holding
still on purpose.

24 dp, 400 ms and 100 ms are first values. The phone check tunes the step
between 16 and 40 dp (40 dp is what the title bar's swipe uses), the delay
between 250 and 700 ms and the interval between 60 and 150 ms; they stay
constants, not settings.

It is drag-only, so two other ways exist: the four separate arrow keys, and
four screen reader actions on the key itself (WCAG 2.5.7). The actions send
one arrow each and never repeat.

## D6. The Keys screen is a list with drag handles

The owner chose a list with drag handles from a reorder library over the
enlarged picture with buttons (decision 5). The screen, top to bottom:

1. **A preview of the bar**: the keys row component as the terminal draws
   it, at the terminal's size, on chrome. It is not touchable and is
   hidden from screen readers, since the list below says the same in
   words. It shows rows and relative widths, which a list alone does not,
   and follows every change at once, also during a drag.
2. **The bar as a list**, in one `LazyColumn`. Each row of the bar has a
   header ("Row 1", with "7 of 9 places") followed by one list row per
   key, in order. A key row is: a drag handle (48 x 48 dp) at the start,
   the key's label in the terminal type, its words ("Page up"; for a text
   key its text and whether it presses Enter), and a menu button
   (48 x 48 dp) at the end. While the bar has fewer than three rows, an
   empty header for the next row ends the list, with the line "Drag a key
   here to start a new row."
3. **Add a key**: the lists of keys not in the bar, the ctrl + letter and
   text key entries, and Reset, as before.

**Dragging.** A touch on a handle starts the drag at once (no long
press); the rest of a row scrolls the list as usual. The library moves the
key one list position per step and scrolls near the edges. Every step goes
through the model, which accepts it or not: within a row, any position;
across a header, only into a row with room for the key (a text key needs
two places); not above the first header; below the empty header, a new
row. A refused step leaves the key at the last position the model
accepted, so it never sits where it cannot stay. Each accepted step gives
a tick; each is kept at once, so a drag interrupted by a call or a screen
lock leaves the bar as it last showed. A row emptied by a drag disappears
when the finger lifts, not mid-drag, so the list does not jump under it.

**The menu**, one per key row, holds the same moves as single taps:
Move up, Move down (within the row), Move to row 2 (one entry for each
other row with room; the key goes to that row's end), Move to a new row
(fewer than three rows, and the key not alone in its row), Remove, and
Edit for a text key. An item that cannot act is left out, not dimmed.
This is the single-pointer way that WCAG 2.5.7 asks for dragging, and the
only visible way to remove a key; without it a sighted person who cannot
drag could not rearrange at all.

**TalkBack.** A key row is one stop: its spoken name, then "Row 1, key 3
of 9". The handle and the menu button are hidden from it; the row offers
the menu's items as custom accessibility actions (the library's README
recommends this). After an action the focus stays on the moved key and
TalkBack reads its new place. Headers are headings. The preview is
skipped.

**The keyboard key** can be dragged anywhere; its menu has no Remove, and
its words line reads "The keyboard key stays. It is the only way to open
the keyboard."

The model functions change from the picture's (left, right, row up, row
down) to `moveTo(key, row, index)`, `moveUp`, `moveDown`,
`moveToRow(key, row)` and `moveToNewRow(key)`. Drag steps, the menu and
the accessibility actions all call them, so none can do anything the
others cannot.

**The library: Reorderable by Calvin-LL** (`sh.calvin.reorderable:reorderable`,
3.1.0, <https://github.com/Calvin-LL/Reorderable>). Why:

- Compose-native: `ReorderableItem` in a `LazyColumn`, a
  `Modifier.draggableHandle()` so only the handle starts a drag, item
  animation through Compose's own `animateItem`, auto-scroll at the edges,
  and section headers in the same list.
- Maintained: 3.1.0 was released on 2026-04-20, after 3.0.0 (2025-08)
  and 2.x releases through 2025; not archived, about 1,400 stars.
- Permissive: Apache-2.0, the licence kudde already ships for herdr's
  protocol code.
- Its accessibility guidance (custom actions on the row, the handle hidden
  from TalkBack) is the model above.

Weighed and left: aclassen's ComposeReorderable (Apache-2.0, last release
0.9.6 in 2022, before `animateItem`), unmaintained; Compose's own
`dragAndDropSource` and `dragAndDropTarget`, which move data between
components or apps and have no list reordering or auto-scroll, so the
library's work would be written by hand; and the earlier hand-written drag
on a fixed grid, which the owner's answer replaces.

Before adoption (task 5.0): pin the version in `libs.versions.toml`;
confirm it resolves against the project's Compose BOM without pulling a
second Compose runtime or other new artifacts (it is a Compose
Multiplatform library; its Android artifact must depend on AndroidX
Compose only); add it to `THIRD_PARTY_NOTICES.md` with its licence.
Confidence that 3.1.0 works with the pinned BOM unchanged: moderate.

Text keys are kept apart from the bar. Removing one from the bar does not
delete it, so there is no undo to build and nothing is lost by a slip; only
Delete in its dialog, with a confirm, drops the text.

## D7. Storage

One key, `keys`, in the existing `settings` preferences file, holding JSON:

```json
{"v": 1,
 "rows": [["esc", "ctrl", "..."], ["ctrl:c", "..."]],
 "text": [{"id": 1, "label": "clear", "text": "/clear", "enter": true}]}
```

A missing preference on update from the fixed-bar app gives the standard
bar and no text keys, preserving other preferences. Later updates keep valid
rows and text records. Reading repairs as the spec lists. Another `v` reads
as unreadable. Validate text records before row repair; invalid labels,
lengths, control characters or Enter types drop the record and its row
references. Never strip controls into a different command. The Enter boolean
alone permits a final Enter; CR/LF in text is always invalid. Text
keys sit in the app's private storage as plain text, like the other
settings; the dialog says so, since someone will think of a password. They
are not exported with the machine list and the app has backups off.

## D8. New visual elements, for sign-off

Nothing here is final until the owner has seen a render.

- **The Keys row** on Machines: a plain row with a chevron, after "Theme"
  (or after "Phone key" if `theme-pairs` has not landed).
- **The preview of the bar**: the keys row component itself, on chrome, at
  the terminal's size, at the top of the screen (D6).
- **The bar as a list**: the card and rows Machines uses, one card per bar
  row under a caption header ("Row 1" and "7 of 9 places" at its end).
- **The drag handle**: a six-dot grip in the dim colour, 24 dp, in a
  48 x 48 dp target at the row's start. New; needs drawing.
- **A key being dragged**: lifted on the raised surface with the existing
  card shadow; its place in the list opens under it.
- **The menu button**: a vertical three-dot icon in a 48 x 48 dp target at
  the row's end; its menu is the platform's dropdown menu.
- **The empty new-row target**: a caption header for the next row with
  its line in muted text, inside a dashed 1 dp border in the border
  colour.
- **The lists of keys to add**: the card and rows Machines uses. A row shows
  the key's label in the terminal type and what it is in words ("Page up");
  a text key's row shows its label and its text.
- **The dialogs**: the existing modal dialog with the add-machine screen's
  text fields and the existing toggle.
- **The arrows key**: a key with a four-way arrow icon in the line style of
  the keyboard and compose icons. The icon is new and needs drawing.
- **A text key in the bar**: a key like the others, two places wide.

## Texts

Every text below needs the owner's approval before it is built in.

| Where | Text |
|---|---|
| Machines, "This phone", row title | Keys |
| Row detail | `%d rows, %d keys` ("2 rows, 18 keys"; one row: "1 row, 9 keys"; one key: "1 row, 1 key", approved 2026-12-02) |
| Screen title | Keys |
| Row header (new, awaiting approval) | `Row %d`, with `%d of 9 places` at its end |
| Empty new-row target (new, awaiting approval) | Drag a key here to start a new row. |
| Menu items (new, awaiting approval) | Move up / Move down / `Move to row %d` / Move to a new row / Remove / Edit |
| Menu button, spoken by Switch Access and as its tooltip (new, awaiting approval) | `Move or remove %s` |
| Words line of the keyboard key | The keyboard key stays. It is the only way to open the keyboard. |
| No room for a key | The bar is full. Remove a key first. |
| Header of the lists | Add a key |
| List captions | Keys / Function keys / Your text keys |
| Entry that makes a ctrl key | Ctrl + letter |
| Entry that makes a text key | New text key |
| That entry at the limit | 24 text keys is the most |
| Words beside listed keys | Escape / Control / Alt / Tab / Shift Tab / Enter / Keyboard / Compose / Up / Down / Left / Right / Arrows, one key you drag / Dash / Slash / Tilde / Backslash / Pipe / Home / End / Page up / Page down / Delete |
| Ctrl + letter dialog | title "Ctrl + letter", field "Letter", buttons "Cancel" and "Add" |
| Ctrl + letter dialog, letter already in the bar (new, awaiting approval) | Already in the bar |
| Text key dialog | title "Text key", fields "Label" and "Text to type", switch "Press Enter after", buttons "Cancel" and "Save"; when editing also "Delete" |
| Note in the text key dialog | Kept on this phone as plain text. Not for passwords. |
| Dialog errors | Give the key a label / Up to 6 characters / Give the key some text / One line only |
| Delete confirm | title `Delete the key "%s"?`, body "Its text is not kept.", buttons "Cancel" and "Delete" |
| Reset entry | Reset to the standard keys |
| Reset confirm | title "Reset the keys?", body "The bar goes back to the standard two rows. Your text keys are kept.", buttons "Cancel" and "Reset" |
| Spoken: new keys | Home / End / Page up / Page down / Delete / `F %d` / `Control %s` / Arrows |
| Spoken: a text key | `%1$s. Types %2$s` and `%1$s. Types %2$s, then Enter` |
| Spoken: actions on the arrows key | Up / Down / Left / Right |
| Spoken: a key row on the Keys screen (new, awaiting approval) | `%1$s. Row %2$d, key %3$d of %4$d` |
| Spoken: actions on a key row (new, awaiting approval; replaces the picture's actions) | Move up / Move down / `Move to row %d` / Move to a new row / Remove / Edit |
| Spoken after a move (new, awaiting approval) | `Row %1$d, key %2$d of %3$d` |

## Risks

- **A text key with Enter is one slip from sending.** Accepted: the person
  made the key, and the wider key helps. Moving it away from the arrows is
  theirs to do.
- **A new dependency.** Reorderable is maintained by one person. If it
  stops being maintained, the screen keeps working on the pinned version;
  the menu covers every move, so dropping the drag would lose no function.
- **Drag across row headers.** The library moves items by list index and
  headers are items. If the pinned version cannot let a key pass a fixed
  header, task 5.3's first test shows it, and the fallback is one
  reorderable list per bar row with the menu's Move to row for crossing;
  that is reported, not shipped quietly.
- **A hold that repeats** can still run past a menu option for someone who
  rests their finger on purpose. The phone check tunes the delay; the four
  arrow keys stay on offer.
- **The preview takes height** (two or three 48 dp strips) above the
  list. At twice the font size on a 360 dp phone the list still starts on
  the first screen; the render checks it.
- **Existing goldens** of the terminal must pass unchanged; the standard bar
  from the model has to draw byte for byte like `KEY_LINES` did.
- **Sharing the encoder change with `compose-shortcuts`**: none; that change
  uses the text keys' data only.
