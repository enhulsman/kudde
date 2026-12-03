## MODIFIED Requirements

### Requirement: A working line shows for the whole turn
The chat SHALL show a working line at the bottom while the agent's status
is working or a plain message is on its way: three sheep hopping a fence
and a word from the theme the phone's "Working line" setting names, which
changes every 4 s in the theme's order (Herd, the default: "Herding",
"Rounding up" and the rest of today's list), followed by an ellipsis. A
theme change SHALL apply from the next working line, not to one already
showing. It SHALL NOT show for a `/` or `!` command on its
way or while the agent is blocked. A running Claude Code command's tool line
SHALL also have a light sweeping over it while the agent works; both SHALL
show together. A Codex command has no running line (it is written once it
ends), so for Codex only the working line shows. The status stops being
working about when the agent writes its answer, and the answer is read
after it (seen: 1.8 s), so when the status stops being working while the
last row read is the person's message, a tool row or an agent's card (the
answer still to come), the line SHALL stay, and the chat SHALL keep reading
as often as while it works, until a row newer than that one arrives, 3 s
have passed, or the agent works again or is blocked. When the answer was
read first (Codex writes it before the turn ends), the line SHALL go with
the status.

#### Scenario: The answer read after the turn ends
- **WHEN** the status turns idle and the answer's row is read 1.8 s later
- **THEN** the working line shows until the answer's row shows, with no moment showing neither

#### Scenario: The answer read before the turn ends
- **WHEN** Codex's answer shows and its status then turns idle
- **THEN** the working line goes with the status

#### Scenario: A turn that writes nothing more
- **WHEN** the status turns idle and no new row arrives
- **THEN** the working line goes 3 s later

#### Scenario: Thinking, then running a command
- **WHEN** Claude Code thinks and then runs a command
- **THEN** the working line shows throughout, and the command's line shimmers above it while it runs

#### Scenario: Blocked
- **WHEN** the agent is blocked on a prompt
- **THEN** no working line shows

#### Scenario: Another theme
- **WHEN** the phone's "Working line" setting names Kitchen and the agent works for 9 s
- **THEN** the line reads "Simmering…", then "Stirring…" after 4 s, then "Kneading…" after 8 s, beside the same sheep

#### Scenario: Plain
- **WHEN** the setting names Plain
- **THEN** the line reads "Working…" for the whole turn

#### Scenario: Your own words
- **WHEN** the setting names "Your own" and the person's words are "Collecting rings" and "Going fast"
- **THEN** the line reads "Collecting rings…", then "Going fast…" after 4 s; with no words of their own it reads "Working…"

#### Scenario: A phrase too long for the width
- **WHEN** a phrase does not fit beside the sheep on one line (for example a Retro phrase at the largest font)
- **THEN** the line stays one line and ends in an ellipsis

## ADDED Requirements

### Requirement: The working line's words are a phone setting
The Machines screen's "This phone" card SHALL have a row "Working line"
whose second line names the chosen theme and its first two words, and
which opens a dialog titled "Working line" with the note "The words beside
the sheep while an agent works.", one choice per theme in this order (Herd,
Kitchen, Workshop, Retro, Plain, Your own) with its first three words
beneath, and "Done". Tapping a choice SHALL save it at once. While "Your
own" is chosen, the dialog SHALL show a text box labelled "Your words, one
per line" with "Up to 100 lines. An empty list shows Working." beneath;
each change SHALL be saved at once as the person's words: one phrase per
line, spaces at the ends dropped, blank lines dropped, the first 100 kept
in order, pasted text included. With no words, "Your own" SHALL use
"Working". The setting SHALL be kept on the phone, apply
to every chat on it, and read as Herd when it is missing or holds a value
the app does not know.

#### Scenario: The default
- **WHEN** the setting was never changed
- **THEN** the row reads "Herd: Herding, Rounding up…" and the working line uses the Herd words

#### Scenario: Picking a theme
- **WHEN** the person opens the row and taps Workshop
- **THEN** the setting is saved, the row reads "Workshop: Measuring twice, Sawing…", and the next working line uses the Workshop words

#### Scenario: Pasting your own words
- **WHEN** the person picks "Your own" and pastes 101 phrases with blank lines and spaces around them
- **THEN** the first 100 phrases are saved in order without the blank lines and spaces, the row reads "Your own: <first>, <second>…", and they stay after the app restarts

#### Scenario: Emptying your own words
- **WHEN** the person clears the text box
- **THEN** the row reads "Your own: Working…" and the working line reads "Working…"

#### Scenario: A value the app does not know
- **WHEN** the stored value is not a known theme
- **THEN** the setting reads as Herd and nothing fails
