## MODIFIED Requirements

### Requirement: The chat announces new answers
The chat SHALL announce once, in the order they arrive, each agent answer
row (kind "said") that arrives live while a screen reader is on and the
chat is open. Rows from the first read or a read-back SHALL NOT be announced,
nor the person's own messages, tool rows or notes. While "Read answers
aloud" is on, new answers SHALL be spoken by it and SHALL NOT also be
announced.

#### Scenario: An answer arrives
- **WHEN** TalkBack is on, the chat is open, and the agent writes an answer
- **THEN** TalkBack reads the answer once

#### Scenario: Opening a chat
- **WHEN** TalkBack is on and Ezra opens a chat with earlier answers
- **THEN** nothing is announced until a new answer arrives

#### Scenario: Read answers aloud on
- **WHEN** TalkBack is on, "Read answers aloud" is on, and the agent writes an answer
- **THEN** the answer is spoken once by the read-aloud mode and not announced
