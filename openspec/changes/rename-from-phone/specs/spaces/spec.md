## MODIFIED Requirements

### Requirement: The desk's layout is read in its order
The app SHALL read each connected machine's `herdr-app` document and SHALL
keep its order: spaces as the document lists them, each space's tabs as
listed, and each tab's panes depth first, a container's children in the
order listed (left to right in a row, top to bottom in a column). A stack
SHALL be read as a column. A pane's place in its tab SHALL be worked out
from the splits: children of a row share its width and children of a column
its height in proportion to their weights. A child's weight SHALL be its
`size.weight` when that is a number that is finite and greater than zero,
limited to the range 0.01 to 1000, and SHALL be 1 otherwise (no size, a
pixel size, zero, a negative number, a number that is not finite, or a
value that is not a number). Every pane's rectangle SHALL be finite, SHALL
lie inside the tab's area and SHALL have no negative side.

Reading SHALL be lenient. A node of an unknown type SHALL be walked for
children; an unknown node without children and a mod pane SHALL be
placeholders. A tab whose root is not a node, that is nested deeper than 64
levels, or that holds more than 64 panes SHALL be left out and counted as
unreadable; the other tabs SHALL still show. Terminal addresses SHALL be
normalised, so `t7` and `<machine>/t7` name the same terminal. A terminal
that sits in two panes SHALL count once, at its first pane. A pane whose
terminal is not live or is a sub-agent SHALL be vacant. A space without an
id SHALL be left out; tab and space ids SHALL be made unique within their
machine (an empty or repeated id gets its position added), so two tabs
never count as one. A tab without a
name SHALL be called by its position in the space ("2"); a space without a
name SHALL be called after its folder. The app SHALL NOT write the
`herdr-app` document except to rename (requirement "Panes, tabs and
spaces can be renamed from the phone"). A pane's `title`, when a string,
SHALL be read as the pane's name.

#### Scenario: Three panes in two columns
- **GIVEN** a tab whose root is a row of the terminal `t1` and a column of `t2` over `t3`
- **WHEN** the layout is read
- **THEN** the tab's order is `t1`, `t2`, `t3`; `t1` takes the left half at full height, `t2` the top right quarter and `t3` the bottom right quarter

#### Scenario: Weights
- **GIVEN** a row of two panes with weights 2 and 1
- **WHEN** the layout is read
- **THEN** the first pane takes two thirds of the width and the second one third

#### Scenario: Weights that cannot be used
- **GIVEN** a row of three panes whose weights are 0, -3 and the text "wide"
- **WHEN** the layout is read
- **THEN** each pane takes one third of the width

#### Scenario: All weights zero
- **GIVEN** a column of two panes, both with weight 0
- **WHEN** the layout is read
- **THEN** each pane takes half of the height, and no rectangle has a side that is not a number

#### Scenario: A huge weight
- **GIVEN** a row of two panes with weights 1e300 and 1
- **WHEN** the layout is read
- **THEN** the first weight counts as 1000, the first pane takes 1000/1001 of the width, and both rectangles lie inside the tab's area

#### Scenario: A qualified address
- **GIVEN** a pane that names its terminal `workstation/t7`
- **WHEN** the layout is read on the machine workstation
- **THEN** the pane is the terminal `t7`

#### Scenario: A mod pane and an unknown node
- **GIVEN** a tab that holds a terminal, a mod pane and a node of an unknown type without children
- **WHEN** the layout is read
- **THEN** the tab has one terminal and two placeholders, each in its place among the splits

#### Scenario: An unknown container
- **GIVEN** a node of an unknown type with two terminal panes as children
- **WHEN** the layout is read
- **THEN** both terminals are in the tab, in the order listed, sharing the node's area as a row would

#### Scenario: A malformed tab
- **GIVEN** a space with three tabs, the second with a root that is not a node
- **WHEN** the layout is read
- **THEN** the first and third tabs show, called by their names or else "1" and "3", and the space counts one unreadable tab

#### Scenario: The same terminal twice
- **GIVEN** a document that places `t4` in a pane of tab 1 and again in a pane of tab 2
- **WHEN** the layout is read
- **THEN** `t4` is a stop in tab 1 only, and its pane in tab 2 is vacant

#### Scenario: A sub-agent in a pane
- **GIVEN** a pane that names the live terminal `t9`, whose record has `parent` = `t3`, never reported status and has no status now
- **WHEN** the layout is read
- **THEN** the pane is vacant, and `t9` is not listed under "Not in a space" either

#### Scenario: A terminal that has ended
- **GIVEN** a pane that names a terminal that is no longer live
- **WHEN** the layout is read
- **THEN** the pane is vacant

#### Scenario: Two tabs with the same id
- **GIVEN** a space whose two tabs both carry the id `tb1`
- **WHEN** the layout is read
- **THEN** both tabs show, each with its own panes, under different ids

#### Scenario: No names
- **GIVEN** a space with an empty name and the folder `~/src/website`, whose second tab has no name
- **WHEN** the layout is read
- **THEN** the space is called "website" and the tab "2"

#### Scenario: Nothing is written
- **WHEN** the app reads, follows and shows a machine's layout for a whole session
- **THEN** it made no `doc.set` call

#### Scenario: A named pane
- **GIVEN** a tab whose root is a row of a block for `t1` with the title "server" and a block for `t2` without one
- **WHEN** the layout is read
- **THEN** the first pane is named "server" and the second has no name

## ADDED Requirements

### Requirement: Panes, tabs and spaces can be renamed from the phone
The terminal screen's and the chat's title-bar menu SHALL offer "Rename"
(spoken "Rename pane") for a terminal that sits in a pane of a connected
machine's layout. A long press on a tab line in the Spaces view or on a tab
in the tab overview SHALL offer "Rename" (spoken "Rename tab"), and a long
press on a space header SHALL offer "Rename" (spoken "Rename space"). Each
SHALL open a dialog titled "Rename pane", "Rename tab" or "Rename space",
with the current name filled in, the note "Empty: the pane has no name of
its own.", "Empty: the tab is called by its number." or "Empty: the space
is called after its folder.", Cancel and Rename; Rename SHALL be disabled
while the cleaned text equals the current name. Renaming SHALL read the
machine's `herdr-app` document, change only the target's `name` (space,
tab) or `title` (pane; an empty name removes it), found by id, and write it
with the version read, keeping every other field and node as read. On a
`conflict` it SHALL read again and apply the same change, at most three
times, then show "Could not rename: the desk kept changing. Try again.".
When the target is gone, nothing SHALL be written. Rename SHALL NOT be
offered while the machine is not connected or its document did not read
cleanly.

#### Scenario: Renaming a tab
- **GIVEN** the space website has the tabs "main" and "2"
- **WHEN** the person long-presses "2", chooses Rename, types "tests" and taps Rename
- **THEN** one write changes that tab's name to "tests", the rest of the document is unchanged, and the Spaces view and the desk show "tests"

#### Scenario: The desk wrote in between
- **GIVEN** the desk app splits a pane after the phone read the document
- **WHEN** the phone's write is refused with conflict
- **THEN** the phone reads again, renames the tab in the new document, and the split stays

#### Scenario: An empty tab name
- **WHEN** the person clears the field of tab "tests" and taps Rename
- **THEN** the tab's name is written empty and it is called by its number again

#### Scenario: Renaming a pane
- **WHEN** the person chooses Rename in the title-bar menu of an agent's terminal and types "server"
- **THEN** that pane's block gets the title "server", and the phone names the terminal "server"

#### Scenario: Not in a pane
- **WHEN** the terminal sits in no pane
- **THEN** the title-bar menu has no Rename

#### Scenario: The desk kept changing
- **WHEN** three writes in a row are refused with conflict
- **THEN** "Could not rename: the desk kept changing. Try again." shows
