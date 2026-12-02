## ADDED Requirements

### Requirement: An agent's title can be changed from the phone
The terminal screen's title-bar menu SHALL offer "Rename" for a terminal
that reports agent status as Claude Code or Codex and has no `name`. It
SHALL open a dialog titled "Rename agent" with the note "The new title
shows here and on the desk.", one text field holding the agent's current
title, Cancel and Rename. Rename SHALL clean the text as a title is cleaned
for display (control characters removed, whitespace runs collapsed,
trimmed, at most 80 characters) and send `/rename ` followed by it into the
agent's session the way the chat sends a message, with the same refusals.
Rename SHALL be disabled while the cleaned text is empty or equals the
current title. The menu SHALL NOT offer "Rename" for a terminal with a
`name`, for a terminal without agent status, or for another program.

#### Scenario: Renaming a Claude Code session
- **WHEN** Ezra opens "Rename" on the agent "Pricing page copy", types "Pricing v2" and taps Rename
- **THEN** the phone sends "/rename Pricing v2" to that agent, and once the agent sets its title the Agents list and the terminal screen show "Pricing v2"

#### Scenario: A terminal with a desk-given name
- **WHEN** a Claude Code terminal has the name "release"
- **THEN** the title-bar menu has no "Rename"

#### Scenario: A shell
- **WHEN** the terminal runs a shell without agent status
- **THEN** the title-bar menu has no "Rename"

#### Scenario: Pasted text with a line break
- **WHEN** Ezra pastes "Pricing\nv2" into the field and taps Rename
- **THEN** the phone sends "/rename Pricing v2" on one line

#### Scenario: The agent is blocked on a prompt
- **WHEN** Ezra taps Rename while the agent waits on a permission prompt
- **THEN** nothing is sent and the chat's refusal for a blocked agent shows
