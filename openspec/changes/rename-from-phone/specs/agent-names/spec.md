## MODIFIED Requirements

### Requirement: An agent is named after its session
An agent SHALL be named by the terminal's `name`, else the name of the pane
it sits in (its first pane), else its `title`, else the
program's display name, else its address, in the Agents list, on the terminal
screen and in alerts. The `title` SHALL be used only while the terminal
reports agent status. A terminal without agent status ("Other terminals") SHALL
be named by its `name`, else its pane's name, else its program, else its
address, never its `title`.
A `name`, pane name or `title` SHALL be cleaned before use: control characters removed,
whitespace runs collapsed, trimmed, and cut to 80 characters with "…"; one that
is empty after cleaning SHALL count as absent.

#### Scenario: A titled session
- **WHEN** a Claude Code terminal on WSL has no `name` and the title "Pricing page copy"
- **THEN** its row is named "Pricing page copy"

#### Scenario: A name given at the desk wins
- **WHEN** a terminal has the name "release" and the title "Pricing page copy"
- **THEN** its row is named "release"

#### Scenario: No title
- **WHEN** a Codex terminal has neither a name nor a title
- **THEN** its row is named "Codex"

#### Scenario: The agent quit
- **WHEN** Claude Code quits back to its shell and the terminal keeps the title "Pricing page copy"
- **THEN** the terminal moves to "Other terminals" named by its shell, not by the title

#### Scenario: A title that is only whitespace
- **WHEN** an agent's title is "  \t "
- **THEN** its row is named by its program

#### Scenario: A long title
- **WHEN** an agent's title is 120 characters long
- **THEN** its name is the first 79 characters followed by "…"

#### Scenario: A named pane
- **WHEN** a Claude Code terminal has no `name`, sits in a pane named "server", and has the title "Pricing page copy"
- **THEN** its row is named "server"
