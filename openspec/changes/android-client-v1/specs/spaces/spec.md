# spaces Specification (delta)

All requirements here belong to version 1.1 (M4).

## ADDED Requirements

The Spaces view, reading the desk's layout and the tab overview are specified
in the change `spaces-navigation`, capability `spaces`.

### Requirement: Peek at sub-agents without a pane
A terminal with child terminals that have no pane SHALL list them; tapping one
SHALL open it in a bottom sheet (half height, draggable to full) with the same
watch-only view.

#### Scenario: Sub-agent peek
- **WHEN** an agent has spawned a sub-agent without a pane
- **THEN** Ezra can open it in a sheet and close the sheet back to the parent

#### Scenario: Sub-agents in the agent sheet
- **WHEN** Ezra long-presses an agent with children that have no desk pane
- **THEN** the agent sheet shows those children under "Sub-agents"
- **AND** the section is absent when there are no eligible children

#### Scenario: Sub-agent rows show activity
- **WHEN** the agent sheet lists a sub-agent
- **THEN** its row reads "<name> · working" or "<name> · idle", using the agent list's state words
- **AND** TalkBack reads the name and state as one row

#### Scenario: Watching a sub-agent
- **WHEN** Ezra taps a sub-agent row
- **THEN** the peek opens at half height and can be dragged to full height
- **AND** it attaches as an observer and offers no takeover, typing or keys row

#### Scenario: A peeked sub-agent ends
- **WHEN** the sub-agent ends while Ezra is peeking at it
- **THEN** the sheet stays open and shows "Ended." at the bottom of the view
