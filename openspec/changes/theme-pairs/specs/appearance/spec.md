# appearance Specification (delta)

## ADDED Requirements

### Requirement: A theme for each mode
The app SHALL keep one chosen theme for dark mode and one for light mode,
and SHALL show the dark one while the app is dark and the light one while
it is light. The themes on offer SHALL be graphite, ink, moss and
atom-one-dark for dark mode, and paper for light mode; in a second step,
Ghostty Default, Catppuccin Mocha, Tokyo Night, Dracula, Gruvbox Dark, Nord,
Rosé Pine, Kanagawa Wave and Solarized Dark join the dark list, and
Catppuccin Latte, GitHub Light Default, Rosé Pine Dawn, Solarized Light,
Tokyo Night Day and Atom One Light the light list, each only once it meets
"A palette ships with a checked licence" and "Each theme's look is signed
off" and is not refused by the rule. Within a list the desk's themes come
first in the order above, then the second step's. A theme belongs to
light mode when the luminance of its palette background
(0.2126 R + 0.7152 G + 0.0722 B, each from 0 to 1) is above 0.5, and to dark
mode otherwise, as the herdr desk app decides it. A fresh install SHALL use
graphite and paper. The choices SHALL be kept on the phone only, SHALL
survive a restart, and SHALL NOT be part of the machine list export. Custom
theme files are not supported.

#### Scenario: Choosing moss for dark mode
- **GIVEN** the app is dark and shows graphite
- **WHEN** the person picks moss in the dark list
- **THEN** every screen shows moss at once, and the app shows moss whenever it is dark, also after a restart

#### Scenario: A fresh install
- **WHEN** the app starts for the first time
- **THEN** it shows graphite in dark mode and paper in light mode

#### Scenario: Picking for the mode that is not showing
- **GIVEN** the app is light and shows paper
- **WHEN** the person picks ink in the dark list
- **THEN** nothing on screen changes colour, the dark list marks ink, and the app shows ink the next time it is dark

#### Scenario: A stored name the app does not know
- **GIVEN** the stored dark theme is a name this version does not have
- **WHEN** the app starts in dark mode
- **THEN** it shows graphite and does not crash

#### Scenario: A theme removed from the list
- **GIVEN** the stored dark theme is Nord and this version does not offer Nord
- **WHEN** the app starts in dark mode
- **THEN** it shows graphite, the Theme screen marks graphite, and the stored name is replaced only when the person picks a theme

#### Scenario: A stored theme of the other mode
- **GIVEN** the stored light theme is "moss"
- **WHEN** the app starts in light mode
- **THEN** it shows paper

### Requirement: Appearance follows the phone or stays dark or light
The app SHALL persist a three-state appearance choice on the phone:
follow the phone (the default), always dark, and always light. Missing, unknown
or wrongly typed stored values SHALL read as follow the phone. Selected rows
and the Machines detail SHALL read this stored choice, never infer it from
effective configuration or the system night-mode setting. The choice SHALL
survive process death and updates and SHALL NOT be exported. It SHALL set
the effective choice through Android's
per-app night mode, so that the status bar icons and the splash screen
follow it; the keyboard and the photo picker follow the phone. While an appearance other than
follow the phone is set, a change of the phone's own mode SHALL NOT change
the app.

#### Scenario: Always dark at noon
- **GIVEN** the phone is in light mode and the dark theme is moss
- **WHEN** the person picks always dark
- **THEN** the app shows moss, and the status bar shows light icons

#### Scenario: The phone switches while the app stays dark
- **GIVEN** the appearance is always dark
- **WHEN** the phone switches from dark to light mode
- **THEN** the app still shows its dark theme

#### Scenario: Back to following the phone
- **GIVEN** the appearance is always light and the phone is in dark mode
- **WHEN** the person picks follow the phone
- **THEN** the app shows its dark theme

#### Scenario: Kept across a restart
- **GIVEN** the appearance is always light
- **WHEN** the app is closed and opened again while the phone is dark
- **THEN** it opens in its light theme

### Requirement: The terminal draws in the theme
The terminal SHALL draw with the showing theme's terminal background and
terminal foreground as its default colours and the theme's 16 ANSI colours
as palette entries 0 to 15, set as the engine's default colours. Palette
entries 16 to 255 SHALL stay the engine's own. The cursor SHALL stay the
default foreground colour. A colour a program sets itself (a palette entry,
the default foreground or the default background) and any 24-bit colour it
writes SHALL show as the program set it, until the program resets it.
Applying a theme, or changing it while a terminal is open, SHALL send
nothing to the machine: no input, no size, and the `display` fields stay
null. A change SHALL show on the open terminal within one second, at the
same scroll position, without a viewer leaving or joining.

#### Scenario: A terminal in paper
- **GIVEN** the app shows paper
- **WHEN** a terminal opens and a program prints plain text, then text in ANSI red
- **THEN** the terminal's background is `#ffffff`, the plain text is `#25272c` and the red text is `#c62a2a`

#### Scenario: The same colours as the desk
- **GIVEN** the phone and the desk both show graphite
- **WHEN** a program prints text in ANSI blue
- **THEN** the phone's terminal background is `#17191d`, its plain text `#d2d4d9` and the blue text `#96b2d7`, as on the desk

#### Scenario: Evening switch with a terminal open
- **GIVEN** a terminal is open in paper, scrolled up by 40 rows, and the appearance follows the phone
- **WHEN** the phone switches to dark mode
- **THEN** the terminal shows the dark theme's colours on every row within one second, still scrolled up by 40 rows, and no message was sent to the machine for it

#### Scenario: The desk changes the terminal's size
- **GIVEN** a terminal is open in moss
- **WHEN** the desk resizes it and the phone attaches again
- **THEN** the terminal still draws in moss, from its first screen

#### Scenario: A program with its own background
- **GIVEN** a program has set the default background to `#002b36`
- **WHEN** the theme changes
- **THEN** the terminal keeps `#002b36` as its background, and shows the theme's background once the program resets the colour

#### Scenario: 24-bit and 256-colour text
- **WHEN** a program prints text in the 24-bit colour `#ff8800` and text in palette entry 208
- **THEN** both draw the same in every theme

#### Scenario: The last screen kept from another theme
- **GIVEN** a terminal's kept last screen was drawn in graphite
- **WHEN** the terminal is opened while the app shows paper
- **THEN** the kept screen is not shown; the terminal area is paper's terminal background until the first live screen arrives

#### Scenario: Colours chosen for the desk
- **GIVEN** the desk is dark, the phone shows paper, and a program wrote text in a light 24-bit colour
- **WHEN** the person reads that terminal on the phone
- **THEN** the text shows in the colour the program wrote; the phone does not change it and does not report its own colours to the program

### Requirement: Theme colours are the desk's, derived and recorded
Each desk theme's colours SHALL be the herdr desk app's palette for that name
(background, foreground, selection, optional cursor, 16 ANSI colours and
optional overrides), and each second-step theme's its Ghostty theme file,
run through the rule of "A terminal palette becomes a theme by one fixed
rule", whose first step is the desk's derivation: panel colours mixed
from the background, text greys mixed toward the text colour, and the
working, needs-you and done colours from the preset or else from ANSI
yellow, red and blue. The palette, the derived colours, the source and its
commit SHALL be recorded in `design-tokens.json`. A test SHALL hold a port
of the derivation and SHALL fail unless it reproduces the recorded graphite
and paper colours exactly and the recorded colours of every other theme.
No theme colour SHALL be typed in by hand.

#### Scenario: The port reproduces the signed-off themes
- **WHEN** the derivation test runs on the graphite and paper palettes
- **THEN** every derived colour equals the value `design-tokens.json` already records for that theme

#### Scenario: ink is derived
- **WHEN** the derivation runs on the ink palette (background `#111720`)
- **THEN** it gives chrome `#0c1016`, canvas `#0e131b` and popover `#1f252d`, and `design-tokens.json` records the same

#### Scenario: A theme file without state colours
- **WHEN** the derivation runs on atom-one-dark, whose file names no state colours
- **THEN** its first step gives working its ANSI yellow `#e5c07b`, needs-you its ANSI red `#e06c75` and done its ANSI blue `#61afef`, and each recorded state colour is that value or that value raised by the contrast step

#### Scenario: A value edited by hand
- **WHEN** a recorded colour of moss is changed in `design-tokens.json` without changing its palette
- **THEN** the derivation test fails and names the colour

### Requirement: A Theme screen
The Machines screen's "This phone" card SHALL have a Theme row that says
which themes are chosen and opens the Theme screen. The Theme screen SHALL
show the three appearances, then the dark themes, then the light themes.
Each theme row SHALL show a swatch of that theme, its name, and a mark on
the chosen one. A tap SHALL apply and keep the choice at once; there is no
save step. Every row SHALL be at least 48 dp high with the whole row as its
target. The chosen row SHALL be exposed to a screen reader as selected, and
the swatch SHALL NOT be read. The screen SHALL hold at twice the font size
without clipping a name.

#### Scenario: The row on Machines
- **GIVEN** the dark theme is moss, the light theme is paper and the appearance follows the phone
- **WHEN** the person opens Machines
- **THEN** the Theme row reads "moss in dark mode, paper in light mode"

#### Scenario: The row with a fixed appearance
- **GIVEN** the dark theme is ink and the appearance is always dark
- **WHEN** the person opens Machines
- **THEN** the Theme row reads "Always dark: ink"

#### Scenario: Picking re-themes the screen itself
- **GIVEN** the app is dark and the Theme screen is open
- **WHEN** the person taps atom-one-dark
- **THEN** the Theme screen itself shows atom-one-dark's colours and marks that row

#### Scenario: With a screen reader
- **WHEN** a screen reader lands on the chosen dark theme
- **THEN** it reads the theme's name and that it is selected, once, and reads nothing for the swatch

#### Scenario: Before the second step
- **GIVEN** only the desk's themes are on offer
- **WHEN** the person opens the Theme screen
- **THEN** the light list shows paper alone, marked

#### Scenario: The lists after the second step
- **GIVEN** every second-step theme that the contrast rule keeps is on offer (Solarized Light is refused)
- **WHEN** the person opens the Theme screen
- **THEN** the dark list reads graphite, ink, moss, atom-one-dark, Ghostty Default, Catppuccin Mocha, Tokyo Night, Dracula, Gruvbox Dark, Nord, Rosé Pine, Kanagawa Wave, Solarized Dark, and the light list reads paper, Catppuccin Latte, GitHub Light Default, Rosé Pine Dawn, Tokyo Night Day, Atom One Light

#### Scenario: Reaching the light list
- **GIVEN** the app is light, the light theme is Atom One Light, and the screen is 412 by 915 dp
- **WHEN** the person opens the Theme screen and scrolls down
- **THEN** the screen opens at its top in the same order as in dark mode, the light list follows the dark list, and Atom One Light is marked there; a screen reader reaches it by swiping through the rows in the same order

#### Scenario: Long names in the row
- **GIVEN** the dark theme is Ghostty Default, the light theme is GitHub Light Default, the appearance follows the phone, and the font size is twice the default
- **WHEN** the person opens Machines
- **THEN** the Theme row reads "Ghostty Default in dark mode, GitHub Light Default in light mode" whole, wrapped over more lines, with nothing cut off

### Requirement: Higher text contrast works on every theme
With "Higher text contrast" on, graphite and paper SHALL use their recorded
replacement colours as before. Every other theme SHALL draw dim text in the
theme's muted colour as the fixed rule gives it (after its contrast step)
and leave its other colours as they are. For each such theme a test SHALL
check that this colour reaches 4.5:1 on that theme's chrome and popover
colours. No colour for it SHALL be picked by hand.

#### Scenario: Higher contrast in moss
- **GIVEN** the app shows moss
- **WHEN** the person turns Higher text contrast on
- **THEN** subtitles and times draw in moss's muted colour, and rings and counts keep its dim colour

#### Scenario: Higher contrast where muted was raised
- **GIVEN** a theme whose muted colour the contrast step raised, and the app shows it
- **WHEN** the person turns Higher text contrast on
- **THEN** subtitles and times draw in the raised muted colour, which measures at least 4.5:1 on chrome and on popover

#### Scenario: Higher contrast in graphite is unchanged
- **GIVEN** the app shows graphite with Higher text contrast on
- **WHEN** a subtitle is drawn
- **THEN** it uses `#8d8e90`, as before this change

### Requirement: Each theme's look is signed off
For every theme on offer there SHALL be a swatch golden showing its colours,
state colours, ANSI row and type, and the Theme screen SHALL have goldens in
graphite and paper. A new theme SHALL NOT be offered in a release before
the owner has signed off its swatch. For the second step there SHALL be one
sign-off sheet, `design/renders/themes.html`, that shows every theme on
offer and every candidate palette: its swatch, bars, a list card with
state marks and the Needs you pill, a chat exchange, a terminal block with
all 16 ANSI colours, an added and a removed Changes row, and its contrast
figures, with each colour the contrast step raised shown beside the
palette's own. The sheet SHALL be generated from `design-tokens.json`; no
colour SHALL be typed into it. A second-step theme SHALL NOT be offered in
a release before the owner has signed it off on the sheet.

#### Scenario: A new theme's swatch
- **WHEN** ink is added
- **THEN** a swatch golden for ink exists, and a change to any of ink's colours fails the screenshot test until the golden is approved again

#### Scenario: The sheet follows the tokens
- **GIVEN** the sheet was generated and signed off
- **WHEN** a recorded colour of Dracula changes in `design-tokens.json`
- **THEN** a check fails until the sheet is generated again, and Dracula is not offered until it is signed off again

#### Scenario: A palette not signed off
- **GIVEN** the owner signed off every second-step theme on the sheet except Gruvbox Dark
- **WHEN** a release is built
- **THEN** its dark list does not show Gruvbox Dark and every other signed-off theme shows

### Requirement: A terminal palette becomes a theme by one fixed rule
A second-step theme SHALL be read from its Ghostty theme file, kept verbatim
in the repository: `background`, `foreground`, `selection-background`,
optional `cursor-color`, and `palette` entries 0 to 15 map onto the desk's
palette shape; `selection-foreground`, when present, is the selection text,
and `cursor-text` is read and not used. Without a `selection-foreground`, the
selection text is the terminal text, or the background where the terminal text
measures under 4.5:1 on the selection and the background reads better there. A file that lacks `background`, `foreground`, `selection-background`
or any palette entry 0 to 15, holds any other key, or holds a colour that is
not `#rrggbb` SHALL be refused, not repaired. Every theme's app colours
(bars, surfaces, lists, chat, accent, muted, dim, the state colours and the
Higher text contrast colour) SHALL come from its palette by one rule in
three steps, the same for every theme: (1) the desk's derivation; (2) the
contrast step: muted against chrome and popover, and needs-you against
popover, at 4.5:1, and accent, working, done and connected against chrome
and popover at 3:1, where a colour under its line on any of them is mixed
toward the theme's text colour at the first of t = 0.05, 0.10, … 1.00 that
meets the line on all of them; (3) refusal: a palette whose text colour
measures under 4.5:1 on chrome, canvas, popover or raised, or whose terminal
text measures under 4.5:1 on its terminal background, SHALL NOT be offered
and SHALL be listed for the owner. Contrast SHALL be WCAG 2.2's ratio of
relative luminance. Terminal colours (background, terminal text, the 16
ANSI colours, selection) SHALL never be changed by the rule. A palette whose
name, or whose background, terminal text and 16 ANSI colours, equal a theme
already on offer SHALL NOT be added; Atom One Dark is therefore left out in
favour of the desk's atom-one-dark. Each raised colour SHALL be recorded
with the palette's own value beside it.

#### Scenario: A Ghostty file is read
- **GIVEN** a Ghostty file with `background = #282a36`, `foreground = #f8f8f2`, `selection-background = #44475a`, `cursor-text = #282a36` and palette entries 0 to 15
- **WHEN** the test parser reads it
- **THEN** the palette's background is `#282a36`, its terminal text `#f8f8f2`, its selection `#44475a`, its 16 ANSI colours are entries 0 to 15 in order, and it has no state colours

#### Scenario: A file without palette entry 9
- **WHEN** the test parser reads a Ghostty file that has every key but `palette = 9`
- **THEN** the file is refused and the test names the missing entry

#### Scenario: A file with an unknown key
- **WHEN** the test parser reads a Ghostty file that also holds `bold-color = #ffffff`
- **THEN** the file is refused and the test names the key

#### Scenario: Surfaces from a dark terminal palette
- **WHEN** the rule runs on a palette with background `#282a36`
- **THEN** chrome is `#1b1d25`, canvas `#22232d`, popover `#353742` and muted `#9fa0a5`, the same mixing that gives graphite's

#### Scenario: Accent and states from the ANSI colours
- **WHEN** the rule runs on a Ghostty palette, which names no state colours
- **THEN** before the contrast step accent and done are ANSI 4, working is ANSI 3, needs-you ANSI 1 and connected ANSI 2

#### Scenario: Needs you raised to its line
- **GIVEN** a palette with background `#282a36` and ANSI red `#ff5555`, which measures under 4.5:1 on its popover `#353742`
- **WHEN** the rule runs
- **THEN** needs-you is `#ff5555` mixed toward `#eeeeef` at t = 0.25, giving `#fb7b7c`, the first step that reaches 4.5:1, and the record keeps `#ff5555` beside it

#### Scenario: The contrast step leaves the signed-off themes alone
- **WHEN** the rule runs on the graphite and paper palettes
- **THEN** the contrast step raises no colour and every recorded value is unchanged

#### Scenario: Terminal text too faint
- **GIVEN** a light palette with background `#fdf6e3` and foreground `#657b83` (4.13:1)
- **WHEN** the rule runs
- **THEN** the palette is refused, listed for the owner, not offered, and its terminal colours are not changed

#### Scenario: A duplicate of a desk theme
- **WHEN** the second step is built
- **THEN** Atom One Dark is not added and atom-one-dark is the only theme of that name on offer

### Requirement: Every theme meets the contrast lines
A test SHALL check every theme on offer, graphite and paper included, after
the rule, and SHALL fail naming the theme, the pair and the ratio when any
line is missed: text on chrome, canvas, popover and raised at least 4.5:1;
terminal text on terminal background at least 4.5:1; muted on chrome and
popover at least 4.5:1; needs-you on popover at least 4.5:1; solid text on
solid at least 4.5:1; accent, working, done and connected on chrome and
popover at least 3:1. The measured ratios SHALL be recorded under
`accessibility.checked` for every theme. Dim text and the state colours as
small section headers SHALL be recorded and not checked, as graphite's and
paper's known exceptions are.

#### Scenario: Every theme on offer passes
- **WHEN** the contrast test runs
- **THEN** every theme on offer meets every line above, and `accessibility.checked` holds a figure for each pair of each theme

#### Scenario: A recorded colour edited below its line
- **WHEN** Tokyo Night's recorded muted colour is changed to measure 4.2:1 on its popover
- **THEN** the contrast test fails and names Tokyo Night, muted on popover and 4.2

#### Scenario: Dim text stays a recorded exception
- **GIVEN** a theme whose dim text measures 2.9:1 on its popover
- **WHEN** the contrast test runs
- **THEN** it passes and the 2.9 figure is recorded

### Requirement: A palette ships with a checked licence
A second-step palette SHALL NOT be copied into the repository or offered
before its licence has been checked. Its record in `design-tokens.json`
SHALL name the file's URL at a fixed commit, the collection's licence, the
upstream theme project's URL and that project's licence. A palette whose
licence is missing, unclear or not permissive SHALL NOT be shipped and SHALL
be listed for the owner. `THIRD_PARTY_NOTICES.md` SHALL name every shipped
palette with its source and licence.

#### Scenario: A palette without a recorded licence
- **GIVEN** the record for Nord names its file and commit but no licence
- **WHEN** the token test runs
- **THEN** it fails and names Nord

#### Scenario: A licence that cannot be confirmed
- **GIVEN** the licence check cannot confirm the licence of a palette's upstream project
- **WHEN** the second step is built
- **THEN** that palette's file is not copied in, it is not offered, and it is listed for the owner

### Requirement: Updating preserves existing phone settings
The app SHALL preserve the current experience on update: when no theme pair
or appearance choice is stored, use graphite, paper and follow the phone,
without changing Higher text contrast, the key bar or any unrelated setting.
Existing valid pair and appearance values from this feature SHALL survive
later updates; invalid values SHALL use the per-field defaults.

#### Scenario: Updating an existing installation
- **GIVEN** the current app follows the phone and Higher text contrast is on
- **WHEN** the person updates and starts the app in light mode
- **THEN** paper shows, graphite is chosen for dark mode, follow the phone is selected, and Higher text contrast remains on

#### Scenario: Updating with saved choices
- **GIVEN** a supported stored pair of moss and paper with always dark, and a saved key bar
- **WHEN** an update starts while the phone is light
- **THEN** moss shows, always dark remains selected, and the saved key bar is unchanged

### Requirement: In-place mode changes refresh system bars
Whenever the effective app mode changes, the app SHALL refresh both status-
and navigation-bar icon appearance with the new mode, including when uiMode
is handled without activity recreation. Dark app chrome SHALL have light
system-bar icons, and light chrome dark icons. The open terminal SHALL stay
attached, at its existing scroll position, with no detach, attach, input or
resize caused by the appearance change.

#### Scenario: Light to dark in place
- **GIVEN** a live terminal in paper, scrolled up 40 rows, following the phone
- **WHEN** the phone becomes dark and uiMode is handled in place
- **THEN** both system bars use light icons, the terminal uses the dark theme within one second, the same session remains attached and scrolled up 40 rows, and no attach, detach, input or resize is sent

#### Scenario: Dark to light in place
- **GIVEN** a live terminal in graphite, scrolled up 40 rows, with always dark chosen and the phone light
- **WHEN** the person chooses always light without recreating the activity
- **THEN** both system bars use dark icons, the terminal uses paper within one second, and its attachment and scroll position remain unchanged with no attach, detach, input or resize

#### Scenario: Same effective mode, different saved choice
- **GIVEN** the phone is dark
- **WHEN** each of follow the phone and always dark is saved in turn and the process is killed and reopened
- **THEN** the matching saved choice is selected and the Machines detail reflects that choice even though both show the dark theme

#### Scenario: Both light choices survive
- **GIVEN** the phone is light
- **WHEN** each of follow the phone and always light is saved in turn and the process is killed and reopened
- **THEN** the matching saved choice and its Machines detail are restored

#### Scenario: Invalid appearance preference
- **GIVEN** the stored appearance is absent, unknown or a non-string value
- **WHEN** the app starts
- **THEN** follow the phone is selected and the app does not crash
