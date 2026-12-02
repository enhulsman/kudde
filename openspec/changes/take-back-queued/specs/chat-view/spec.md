## ADDED Requirements

### Requirement: Queued messages can be taken back from a Claude Code agent
Tapping a "Queued" bubble of a Claude Code agent SHALL offer "Take back",
or "Take back all <n>" when n messages are queued. Taking back SHALL press
Up only while the same agent process and session hold the message as
queued and the screen's input box reads "Press up to edit queued
messages"; SHALL accept the result only from a `popAll` record; SHALL clear
the agent's input box and confirm on the screen that it is empty; and SHALL
then put the returned messages, one per line, before the phone's draft.
When the agent takes the message in first, the bubble SHALL follow it as
usual and the note "The agent already took it in" SHALL show, with no
further keys. When the box does not read empty afterwards, the note "Could
not take it back cleanly. Check the agent's box at the desk." SHALL show
and no further keys SHALL be pressed. Codex agents SHALL NOT offer it.

#### Scenario: One queued message
- **WHEN** one message is queued and Ezra takes it back
- **THEN** the agent's queue is empty, its box at the desk is empty, and the text is in the phone's box

#### Scenario: Three queued
- **WHEN** three messages are queued and Ezra chooses "Take back all 3"
- **THEN** all three come back in order, one per line, and the desk box is empty

#### Scenario: The agent was faster
- **WHEN** the agent takes the message in before Up arrives
- **THEN** the bubble turns into the conversation and "The agent already took it in" shows

#### Scenario: Someone typed at the desk
- **WHEN** the desk box holds other text after clearing
- **THEN** "Could not take it back cleanly. Check the agent's box at the desk." shows and nothing more is pressed

#### Scenario: Draft kept
- **WHEN** the phone's box holds "also check the tests" and a message is taken back
- **THEN** the box reads the message, a line break, then "also check the tests"

#### Scenario: Codex
- **WHEN** the agent is Codex
- **THEN** a queued bubble offers no "Take back"
