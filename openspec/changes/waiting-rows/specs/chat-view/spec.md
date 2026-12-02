## ADDED Requirements

### Requirement: The waiting line shows the terminal's bottom rows
While the waiting line for a slash command shows, the chat SHALL show under
it the terminal's bottom rows from the screen it reads for that line: up to
the last 16 rows, with blank rows at the bottom left out, in the terminal's
font as plain text, rows not wrapped. The panel SHALL take at most 45% of
the chat's height and scroll vertically beyond that, starting at its
bottom; a row wider than the panel SHALL scroll sideways with all rows
together. The panel SHALL follow the screen as it changes, SHALL go when the
waiting line ends, and SHALL be hidden while the screen copy is not live,
leaving the waiting line as it is. Taps on the panel SHALL send nothing to
the terminal.

#### Scenario: A model picker
- **WHEN** Ezra sends `/model` to Claude Code from the chat and its picker opens in the terminal
- **THEN** after 3 s the waiting line shows with the picker's rows under it, the chosen line marked as the terminal marks it

#### Scenario: The picker moves at the desk
- **WHEN** the person at the desk moves the picker's choice down one line
- **THEN** the panel shows the mark on the new line

#### Scenario: The dialog closes
- **WHEN** the dialog is answered at the desk and the input box is free again
- **THEN** the waiting line and its rows go

#### Scenario: A wide dialog
- **WHEN** the terminal is 120 columns wide and a dialog row fills it
- **THEN** the row is not wrapped and the panel scrolls sideways to show its end

#### Scenario: The connection drops
- **WHEN** the waiting line shows and the terminal connection is lost
- **THEN** the rows are hidden and the waiting line stays with its button to the terminal

#### Scenario: A tap on the rows
- **WHEN** Ezra taps a row in the panel
- **THEN** nothing is sent to the terminal
