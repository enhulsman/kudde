## ADDED Requirements

### Requirement: Answers can be read aloud
The chat's title-bar menu SHALL offer "Read answers aloud", checked while
on. Turning it on SHALL speak the last answer, then each new answer once as
it arrives, with Android's text-to-speech, until it is turned off or the
chat is left. Only the agent's answers SHALL be spoken: not tool calls,
the person's messages or the agent's thinking. Formatting marks SHALL be
dropped, a code block SHALL be spoken as "Code, <n> lines" and a table as
"Table", and a link by its text. While speaking, a bar above the message
box SHALL read "Reading aloud" with "Stop"; "Stop" and a tap in the message
box SHALL stop speech and keep the mode on. While the mode is on, new
answers SHALL NOT also be handed to TalkBack. With no speech engine the
note "No voice for reading aloud on this phone" SHALL show and the mode
SHALL stay off.

#### Scenario: Turning it on
- **WHEN** Ezra turns on "Read answers aloud" in a chat whose last answer is "Done. Two files changed."
- **THEN** "Done. Two files changed." is spoken

#### Scenario: A new answer with code
- **WHEN** an answer arrives with a sentence, a 12-line code block and a link [the docs](https://example.org)
- **THEN** the sentence, "Code, 12 lines" and "the docs" are spoken, nothing else

#### Scenario: Tools and own messages
- **WHEN** a turn holds a tool call, Ezra's message and an answer
- **THEN** only the answer is spoken

#### Scenario: Dictating a reply
- **WHEN** speech is going and Ezra taps the message box
- **THEN** speech stops at once and the mode stays on

#### Scenario: Leaving the chat
- **WHEN** Ezra leaves the chat
- **THEN** speech stops and the mode is off when the chat is opened again

#### Scenario: TalkBack on
- **WHEN** TalkBack is on and the mode is on and an answer arrives
- **THEN** the answer is spoken once, not also announced by TalkBack
