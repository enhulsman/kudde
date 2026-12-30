## ADDED Requirements

### Requirement: One agent can be muted
The terminal screen's title-bar menu SHALL offer "Mute alerts" for a
terminal that reports agent status, and "Unmute alerts" while it is muted.
Muting SHALL set the terminal's `kudde.mute` label to the agent's process
id and start time; unmuting SHALL remove it. The desk's alert sender SHALL
send no alert for a terminal whose label matches its current foreground
agent process, and SHALL alert as usual when the label names another
process or is malformed. On muting, the phone SHALL remove a shown alert for
that terminal. A muted agent SHALL show a crossed bell after its name in
the Agents list and the terminal screen's title, read by TalkBack as
"muted".

#### Scenario: Muting an orchestrator
- **WHEN** Ezra chooses "Mute alerts" for an agent that then finishes its turn
- **THEN** no alert comes for it on any phone, and its row shows the crossed bell

#### Scenario: A new agent in the same terminal
- **WHEN** the muted agent quits and Claude Code is started again in that terminal
- **THEN** the new agent alerts as usual and its row has no crossed bell

#### Scenario: Unmuting
- **WHEN** Ezra chooses "Unmute alerts"
- **THEN** the label is removed and the next turn's end alerts

#### Scenario: An alert already shown
- **WHEN** an alert for the agent is on the phone and Ezra mutes it
- **THEN** the alert is removed

#### Scenario: A label from elsewhere
- **WHEN** a terminal's `kudde.mute` label holds text that names no process
- **THEN** the agent alerts as usual
