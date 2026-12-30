## ADDED Requirements

### Requirement: A muted agent is left out of the counts
The status notification's counts SHALL leave out an agent whose terminal's
`kudde.mute` label matches its current agent process.

#### Scenario: A muted agent at work
- **WHEN** two agents work and one of them is muted
- **THEN** the notification counts one working
