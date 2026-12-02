## ADDED Requirements

### Requirement: A Codex question shows as a card
For a Codex chat, the chat SHALL show the answerable question card only
while all of these hold: the shown thread's rollout holds a
`request_user_input` call with no `function_call_output` for its
`call_id`; the call holds exactly one question in a shape the parser reads;
the terminal's status is `blocked` with the kind `question`; the chat's send
target (agent, process, process start, session) is unchanged; and the
screen shows, from its last `Question k/n` line down, the call's question
text and every option as its numbered row in the call's order, followed by
the "None of the above" row. The card SHALL show the question, its options
numbered from 1 in the call's order with their descriptions, and a "None of
the above" row with a note field ("Add a note (optional)") and a "Send"
button, and SHALL NOT show a Skip button. A call with more than one
question, a shape the parser cannot read, or a screen that does not show
the call SHALL show its question text with "Open the terminal" and no
choices.

#### Scenario: One Codex question
- **WHEN** Codex in Plan mode asks "Which colour?" with options Red and Blue, the status is blocked with the kind `question`, and the screen shows that dialog
- **THEN** a card shows "Which colour?", "1." Red, "2." Blue and "None of the above", and no Skip button

#### Scenario: The question is already answered
- **WHEN** the rollout holds the call's `function_call_output`
- **THEN** no card shows

#### Scenario: Two questions in one call
- **WHEN** the call holds two questions
- **THEN** the card shows their text with "Open the terminal" and no choices

#### Scenario: The screen shows another question
- **WHEN** the rollout's open call asks "Which colour?" and the screen shows "Which size?"
- **THEN** the card shows "Open the terminal" and no choices

### Requirement: Each Codex answer is typed after its checks
A tap on a Codex option, or Send on "None of the above", SHALL press keys
only after, in this order: `terminal.get` shows the same target and
`blocked` with the kind `question`; the rollout's call is still open; the
screen shows the call's question and its options in order with the pointer
on one row. Then one `terminal.keys` call SHALL carry the whole step: Down
presses from the pointer's row read in that check to the chosen row, then
Enter; for "None of the above" with a note, Down presses to that row, Tab,
the note's text, then Enter. If a check fails nothing SHALL be sent and the
card says so with the existing texts ("Already answered at the desk.
Nothing was sent." or "The question changed. Nothing was sent."). After the
keys the answer SHALL count as arrived only when the rollout holds the
call's output; otherwise the card says "Could not confirm the answer
arrived. Check the terminal."

#### Scenario: Choosing the second option
- **WHEN** the pointer is on row 1 and Ezra taps "2." Blue
- **THEN** one keys call sends Down and Enter, and the rollout's output answers "Blue"

#### Scenario: None of the above with a note
- **WHEN** Ezra opens "None of the above", types "medium please" and taps Send
- **THEN** one keys call moves to that row, opens its note with Tab, types the note and presses Enter, and the output holds "None of the above" and "user_note: medium please"

#### Scenario: Answered at the desk first
- **WHEN** the status is no longer blocked when Ezra taps an option
- **THEN** nothing is sent and the card says "Already answered at the desk. Nothing was sent."
