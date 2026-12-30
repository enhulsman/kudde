## ADDED Requirements

### Requirement: Queued messages can be taken back from a Claude Code agent
A queued Claude Code message SHALL show dimmed until the agent takes it,
and the newest queued message SHALL carry a cancel button on its right,
read by TalkBack as "Take back", or "Take back all <n>" when n messages
are queued. Tapping it SHALL take every queued message back, and the
button SHALL show the working spinner until the outcome is known. Taking back
SHALL press Up only while the same agent process and session hold the
message as queued and the screen's input box reads "Press up to edit
queued messages"; SHALL accept queued text only from a `popAll` record;
SHALL clear whatever Up brought into the agent's input box, line by line,
and confirm on the screen that it is empty; and SHALL then put the
returned messages, one per line, before the phone's draft. When the agent
took the message in first, the bubble SHALL follow it as usual, anything
Up recalled SHALL be cleared from the desk box and checked, nothing SHALL
go into the phone's box, and the note "The agent already took it in"
SHALL show. When the box does not read empty after clearing, the note
"Could not take it back cleanly. Check the agent's box at the desk."
SHALL show and no further keys SHALL be pressed. Tapping the bubble itself
SHALL NOT take it back. Codex agents SHALL NOT offer it. When a queued
message is pulled back at the desk instead, its bubble SHALL leave the
phone, and the phone SHALL NOT press Enter for it.

#### Scenario: One queued message
- **WHEN** one message is queued and Ezra takes it back
- **THEN** the agent's queue is empty, its box at the desk is empty, and the text is in the phone's box

#### Scenario: Three queued
- **WHEN** three messages are queued and Ezra taps the cancel button on the newest
- **THEN** all three come back in order, one per line, the desk box is empty, and TalkBack had read the button as "Take back all 3"

#### Scenario: The agent was faster
- **WHEN** the agent takes the message in before Up arrives and Up recalls an older prompt into the desk box
- **THEN** the phone clears that prompt and confirms the desk box is empty, the bubble turns into the conversation, and "The agent already took it in" shows

#### Scenario: Someone typed at the desk
- **WHEN** the desk box holds other text after clearing
- **THEN** "Could not take it back cleanly. Check the agent's box at the desk." shows and nothing more is pressed

#### Scenario: Draft kept
- **WHEN** the phone's box holds "also check the tests" and a message is taken back
- **THEN** the box reads the message, a line break, then "also check the tests"

#### Scenario: Codex
- **WHEN** the agent is Codex
- **THEN** a queued bubble is not dimmed and has no cancel button

#### Scenario: A stray tap
- **WHEN** Ezra taps a dimmed queued bubble itself
- **THEN** nothing is taken back

#### Scenario: Pulled back at the desk
- **WHEN** a message sent from the phone is queued and someone presses Up at the desk
- **THEN** its bubble leaves the phone's chat, the text stays in the desk box, and the phone presses no key

#### Scenario: The tap shows
- **WHEN** Ezra taps the cancel button
- **THEN** the × turns into the working spinner until the message is back or a note shows
