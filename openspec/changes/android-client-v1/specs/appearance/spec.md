# appearance Specification (delta)

## ADDED Requirements

### Requirement: Desk colours, in the chosen pair
The app SHALL use the theme chosen for the mode it is in, from the pair and the
Appearance setting specified in the change `theme-pairs` (capability
`appearance`), with colours and derived chrome and status colours taken from
herdr-app (`settings.rs` presets, derivation `resolve()`).

#### Scenario: Same colours as the Mac
- **WHEN** the phone and the Mac both use graphite
- **THEN** the terminal background, foreground and 16 ANSI colours are identical

#### Scenario: Evening switch
- **WHEN** Appearance is Follow the phone and the phone switches to dark mode
- **THEN** the app switches to its dark theme without restarting the open terminal; under Always dark or Always light nothing changes

### Requirement: The themes (v1.1)
The app SHALL offer the owner-approved themes specified in the change
`theme-pairs`: the desk's graphite, ink, moss, paper and atom-one-dark, and the
terminal palettes of its second step. win98 is left out there (Ezra,
2026-11-20). Custom theme files are not supported.

#### Scenario: Choosing moss for dark mode
- **WHEN** Ezra picks moss for dark mode
- **THEN** the app uses moss whenever the phone is in dark mode

### Requirement: Wide screens show list and terminal together (v1.1)
At a window width of 600 dp or more the app SHALL show the agent list as a rail
beside the open terminal, keeping the terminal and its scroll position when the
width changes.

#### Scenario: Rotating the phone
- **WHEN** Ezra rotates to landscape with a terminal open
- **THEN** the rail appears beside the same terminal at the same position

### Requirement: Screens stay as signed off
After Ezra signs off each screen's rendered look once, the app SHALL record
Roborazzi goldens for it, and CI SHALL fail on differences beyond the set tolerance.

#### Scenario: Unintended change
- **WHEN** a code change alters the agent list's rendering
- **THEN** the screenshot test fails until the golden is re-approved
