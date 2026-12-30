## ADDED Requirements

### Requirement: An agent's session can be switched from the chat
The chat's title-bar menu SHALL offer "Switch session" for a Claude Code
agent, and for a Codex agent once its `/resume` is confirmed to take a
session id. The item SHALL be enabled only while the agent is not working
and no message is queued, and SHALL read "When the agent is not working"
under it otherwise. It SHALL open "Sessions in this folder": the agent's
sessions whose folder is the current session's folder, newest first, at most
20, without the current one, each shown by its title, else its first
message on one line, else "Untitled session", with when it was last
written. Picking one SHALL send `/resume <session id>` through the chat's
guarded send. The message box's text SHALL be kept.

#### Scenario: Switching while the agent waits
- **WHEN** the agent is not working and Ezra picks an earlier session
- **THEN** the agent receives `/resume <that id>` and the chat shows that conversation once the agent has switched

#### Scenario: Agent working
- **WHEN** the agent is working
- **THEN** "Switch session" is dimmed with "When the agent is not working"

#### Scenario: Turn started between list and pick
- **WHEN** the agent starts working after the list opened and Ezra picks a session
- **THEN** the send is refused as any guarded send is, and nothing is typed

#### Scenario: No other sessions
- **WHEN** the folder holds only the current session
- **THEN** the sheet reads "No other sessions in this folder"

#### Scenario: Draft kept
- **WHEN** the box holds text and Ezra switches session
- **THEN** the text is still in the box afterwards

#### Scenario: Many sessions
- **WHEN** the folder holds 500 session files
- **THEN** the newest 20 matching sessions are listed
- **AND** files outside those rows are read only for bounded folder checks
