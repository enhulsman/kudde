# Design: themes as a light and dark pair

Background, with paths and lines for every statement about today's code:
`research/theme-pairs-2026-11.md`.

## D1. The theme goes into the engine, not onto the picture

Today the engine is created without colours and every frame carries the
engine's own defaults, which the renderer paints. Two ways to theme it:

- **Chosen: set the engine's default colours.** The pinned engine has
  `ghostty_terminal_set` with options for the default foreground (11),
  background (12) and the 256-entry palette (14). The app reads the engine's
  default palette, replaces entries 0 to 15 with the theme's and sets it
  back, then sets foreground and background. The engine keeps a program's
  own colour changes on top of the defaults, so "a program with its own
  background" needs no code of ours. After a set, the next frame is a full
  one (the existing `force_full` flag).
- Rejected: recolour in Kotlin while drawing. A frame carries resolved
  colours, so the renderer cannot tell "palette red" from a 24-bit red that
  happens to match.

The cursor option (13) is not used: every theme on offer names no cursor or
names its foreground, and the renderer already draws the cursor in the
default foreground.

The theme travels as one UniFFI record, `TerminalTheme { fg, bg, ansi }`
(`ansi` has 16 entries; any other length is refused), given to
`open_terminal` and to a new `TerminalView::set_theme`. Inside, it is one
more command on the terminal's channel and touches only the local engine.
Nothing about it goes over the link; a test holds that.

## D2. Where the colours live

`design-tokens.json` stays the law. It gains:

- `colors.palettes.<name>`: the desk's palette for each theme (background,
  foreground, selection, optional cursor, 16 ANSI colours, optional state
  colours, optional overrides), with `source` (repository, file, commit).
  The palettes come from the herdr desk app's public sources,
  `src/settings.rs` (presets) and `defaults/themes/*.json`. This proposal
  read commit `07ba77e`; the builder records the commit it copies from.
- `colors.themes.<name>` for ink, moss and atom-one-dark, in the same shape
  graphite and paper have, and their entries under `colors.semantic`.
- `accessibility.checked.<name>`: the measured ratios.

`Colors.kt` stays what it is, constants that mirror the tokens, compared by
`ThemeTokensTest`. New is a port of the desk's `resolve()` in the test
sources. It turns a palette into a theme and must equal the recorded
values. The port is test code, so the app carries no second copy of the
rule at run time, and a later theme is: one palette, run the port, record
its output, a swatch, a sign-off.

**Arithmetic.** The desk mixes two colours per channel as
`x * (1 - t) + y * t` and rounds. Some channels land exactly on a half, so
the width of the float decides the result. A check made for this proposal:
with 64-bit floats and halves rounded up, the port reproduces every panel
colour recorded for graphite and paper; a 32-bit emulation was one step off
in graphite's ring and paper's muted. The recorded, signed-off values win:
the port uses 64-bit floats, and the first test proves it on the two
signed-off themes before anything new is derived.

**The rule being ported** (dark themes; light ones use the desk's light
branch, which paper already exercises): chrome = background mixed 32% to
black, canvas 16% to black, popover 6% to white, raised 9% to white; text
`#eeeeef`; muted, dim, ring and idle = background mixed 60%, 38%, 70% and
38% toward the text colour; solid = text; solid text = background mixed 28%
to black; accent = ANSI blue; hover, selected, border and input are the
fixed white overlays graphite has; working, needs-you and done = the
palette's state colours, else ANSI 3, 1 and 4; connected = ANSI green, as
today. Overrides in a theme file replace derived values by name.

## D3. Light or dark is the theme's own property

`isDark` comes from the palette background's luminance, the desk's rule, and
is recorded as `mode` in the tokens. The lists on the Theme screen are built
from it, so a later theme lands in the right list without a code change.
Order within a list is fixed: the desk's themes first in the desk's order
(graphite, ink, moss, atom-one-dark; paper), then the second step's in the
order the owner listed them (D9).

Why not any theme in either half: `MainActivity` draws the system bars with
`SystemBarStyle.auto`, which follows the mode, and the keyboard and system
dialogs do the same. Keeping themes in their half keeps all of them in
step. A person who wants a dark theme at noon uses Appearance.

## D4. Appearance through the system

Android 12 and later (minimum API 31) exposes a setter for per-app night
mode, but no public getter for the saved override. `getNightMode` reports
the system setting; effective configuration reports only the resulting mode.
Neither restores the person's three-state choice. The app stores that choice
(D5), and the night-mode adapter consumes it at startup and on change.
Always dark maps to `MODE_NIGHT_YES`, always light to `MODE_NIGHT_NO`, and
follow the phone to `MODE_NIGHT_AUTO`. Follow the phone must track the
device's effective mode, including manual and scheduled changes. Syncing a
YES/NO override to the device's mode cannot do that: the platform applies the
per-app override to the app's process configuration as well
(`PackageConfigurationUpdaterImpl.commit` calls `applyAppSpecificConfig` on the
app's processes), so once an override is set the app no longer sees the
device's mode change, and `getNightMode` reports the system setting, not the
effective mode under a sunset schedule. `setApplicationNightMode` maps every
value other than YES and NO, AUTO included, to `UI_MODE_NIGHT_UNDEFINED`, which
sets no per-app override (`UiModeManagerService`, read in the Android 15
sources; confidence moderate), so with AUTO the app takes the device's own mode
as before this change. The adapter applies the stored choice at startup and on
each change, behind an interface; the mapping is tested with a fake, and the
phone check (task 5.2) confirms it on API 31+, including a manual and a
scheduled device switch while following the phone. Use public APIs only, no
hidden constants. The platform keeps the last applied value for splash; do not
claim a getter.

Handle uiMode in place so Compose and the classic input view update without
closing the terminal. On each effective mode change refresh both status-
and navigation-bar icon appearance explicitly, either by reapplying
`enableEdgeToEdge` with updated configuration or by the window insets
controller. `SystemBarStyle.auto` does not observe configuration by itself.
Keep the same terminal session and scroll position in both transition
directions; no attach, detach, resize or input for a mode change.

## D5. Settings and what is stored

Three more keys in the existing preferences file (`settings`, where
`text_contrast` lives): `theme_dark` and `theme_light`, holding the theme's
token name. A missing or unknown name, or a theme of the other mode, reads
as the default for that half. `appearance` stores `system`, `dark` or `light`;
missing, unknown or wrongly typed values read as `system`. Persist before
applying the platform mapping; UI selection and Machines detail read this
preference. Settings remain local and outside machine exports.

Update from today: there are no saved theme names or appearance to migrate.
Missing keys give graphite/paper/system, preserving `text_contrast` and the
key bar. Later updates retain valid values and default invalid fields only.

`KuddeTheme` takes the theme setting next to the contrast setting.
`ThemeName` gains the three themes; `kuddeColors` returns the muted colour
as `dimText` for them under Higher text contrast. In the second step
`ThemeName` gains the signed-off terminal palettes. Their Kotlin colour
values are not typed: a script in `scripts/` writes them from
`design-tokens.json` into one generated, checked-in Kotlin file, and
`ThemeTokensTest` fails when that file and the tokens differ.

## D6. The kept last screen

A terminal's last screen is kept as a frame and shown while the live one
loads. A frame holds resolved colours, so one kept in graphite would flash
dark in paper. A kept frame's header carries its default foreground and
background; when they differ from the showing theme's, the frame is not
shown. No change to what is stored.

## D7. A limit that stays

The phone sends its display fields empty, so programs learn the desk's
colours, not the phone's (terminal-input spec, "Desk colours kept"). A
program that picks 24-bit colours for a dark desk can read poorly on a
light phone. Reporting the phone's colours would change what the desk
shows, so this change leaves it. The desk's `minimum_contrast` (adjust
program colours until they reach a ratio) is the known answer and can be
its own change. The phone check records how it looks in practice.

## D8. New visual elements, for sign-off

Nothing here is final until the owner has seen a render.

- **The Theme row** on Machines: a plain row with a chevron, like "Phone
  key", placed after it.
- **The Theme screen**: the sub-screen top bar and the card with rows that
  Machines already uses. Three cards under caption headers, in one
  scrolling column. Rows are 56 dp (the swatch is 32 dp high plus padding).
  After the second step the dark card holds up to 13 rows and the light
  card up to 7, so the screen is about two phone heights; checked for this
  answer:
  - *Order stays fixed* (Appearance, dark, light) rather than putting the
    showing mode's list first: a screen that reorders when the phone
    changes mode would move rows under the thumb and change the screen
    reader's order. The cost is one scroll to reach the light list in light
    mode. Herdr's own app has the same two lists in one column.
  - *No collapsing and no sub-headers* inside a list; the line under the
    lists says where the themes come from. A sub-header per origin would
    add texts and split a list the person reads as one.
  - The Machines row's detail can hold two long names ("Ghostty Default in
    dark mode, GitHub Light Default in light mode"); it wraps to a second
    line and is never cut. The swatch and name row hold at twice the font
    size, the name wrapping under itself.
  - Two themes can have near-identical backgrounds (several dark palettes
    sit around `#1e1e2e` to `#282c34`); their swatches still differ in "Aa"
    and dots, and the name is what tells them apart.
  The render (task 4.2) shows the full height of the screen in both modes.
- **The chosen mark**: a check at the row's end, in the text colour.
- **The swatch**, the one new shape: a rounded rectangle about 56 x 32 dp,
  radius 8, thin border in the border colour, filled with that theme's
  terminal background. Inside, "Aa" in the terminal type and that theme's
  terminal foreground, then three 9 dp dots in that theme's working,
  needs-you and done colours. These are kudde's own state marks, which is
  what a theme changes across the app. It is drawn in the swatch's theme,
  not the showing one.

## D9. A terminal palette becomes a theme by one fixed rule

Decision 5 adds fifteen terminal palettes that Herdr's own Android app
offers and the desk lacks. From the sixteen in that app's list, Atom One
Dark is left out: the desk already has atom-one-dark, and the desk's file
is the one the desk's people see. What remains:

| Dark (9) | Light (6) |
|---|---|
| Ghostty Default, Catppuccin Mocha, Tokyo Night, Dracula (own repo), Gruvbox Dark, Nord, Rosé Pine, Kanagawa Wave, Solarized Dark (own values) | Catppuccin Latte, GitHub Light Default, Rosé Pine Dawn, Solarized Light, Tokyo Night Day, Atom One Light |

**Source format.** Each palette is read from its Ghostty theme file, the
format Ghostty's built-in themes use (the iTerm2-Color-Schemes collection,
`ghostty/` folder). It fits what this change already parses: a Ghostty
file is `key = value` lines, and its keys map one to one onto the desk's
palette shape. `background` is the background, `foreground` the terminal
text, `selection-background` the selection, `cursor-color` the optional
cursor, `palette = N=#rrggbb` for N 0 to 15 the 16 ANSI colours.
`selection-foreground` is the selection text when the file names it;
`cursor-text` is read and not used (D1 leaves the cursor alone). A Ghostty file has no
state colours and no overrides, so those take the desk's fallbacks. A
file that lacks `background`, `foreground`, `selection-background` or any
of palette entries 0 to 15, or that has a key outside the seven above, or
a colour that is not `#rrggbb`, is refused, not repaired. The files are
kept verbatim in `design/themes/<token name>` and the parser lives in the
test sources next to the port, so the app parses nothing at run time.
Ghostty Default is the file `Ghostty Default Style Dark`; Tokyo Night and
Tokyo Night Day are `TokyoNight` and `TokyoNight Day`. Two palettes do not
come from the collection (owner, 2026-11-20): Dracula is the official file
`dracula` of https://github.com/dracula/ghostty at commit `b0e64590`
(MIT), and Solarized Dark is written by hand in this format from
Solarized's own published values (altercation/solarized at commit
`62f656a0`, MIT), with ANSI 8 as published (`#002b36`). Every other
palette comes from the collection at commit `452b0ba`. The iTerm2 Solarized
files are not used (the collection records GPL-2.0-or-later for them). Token names are the
display name lowercased with hyphens (`tokyo-night-day`); the display name
is recorded as `label`.

**The rule.** Every theme's app colours come from its palette in three
steps, the same for all twenty, and nothing else sets a theme colour.

1. *The desk's derivation*, as ported in task 2.1 (D2), unchanged. With
   `bg` the palette background and `light` from D3:
   - text = `#1b1b1e` (light) or `#eeeeef` (dark); terminal text = the
     palette foreground;
   - bars and surfaces: chrome = bg mixed 60% toward `#e8e8e2` (light) or
     32% toward black (dark); canvas = 20% toward `#e8e8e2` or 16% toward
     black; popover = bg (light) or 6% toward white; raised = 3.5% toward
     black (light) or 9% toward white;
   - lists and chat use these surfaces and greys: muted = bg mixed toward
     text 66% (light) or 60% (dark); dim 46% or 38%; idle 38%; ring 70%;
     solid = text; solid text = white (light) or bg 28% toward black (dark);
     hover, selected, border and input are the fixed overlays of
     graphite (dark) or paper (light);
   - accent = ANSI 4; working, needs-you and done = the palette's state
     colours, else ANSI 3, 1 and 4; connected = ANSI 2; the Changes view's
     added and removed rows = ANSI 2 and 1 at 16%, as today.
   Mixing is per channel, `x * (1 - t) + y * t` in 64-bit floats, halves
   rounded up.
2. *The contrast step* (proposal decision 8, answered by Ezra on 2026-11-20 as picked:
   raise in 5% steps). Contrast is WCAG 2.2's ratio on relative luminance (sRGB
   linearised), not the weighted sum of D3. Each colour below is checked
   against the surfaces named; when it is under its line on any of them, it
   is mixed toward the theme's text colour at t = 0.05, 0.10, … and the
   first t that meets the line on all of them is kept:

   | Colour | Against | Line |
   |---|---|---|
   | muted | chrome, popover | 4.5:1 (text) |
   | needs-you | popover | 4.5:1 (the pill's words) |
   | accent, working, done, connected | chrome, popover | 3:1 (marks, WCAG 1.4.11) |

   The step always ends: at t = 1 the colour is the text colour, which
   step 3 has already required to pass. It changes nothing in graphite
   and paper (checked for this change: their smallest margins are paper's
   muted on chrome, 4.85:1 against 4.5:1, and paper's done on chrome,
   4.11:1 against 3:1), so their signed-off values stay exact. A raised
   colour is recorded with the palette's own value beside it.
3. *Refusal.* Some colours are never changed, because they are the
   palette's own reading colours. If any of these is under 4.5:1, the
   palette is not offered and is listed for the owner: text on chrome,
   canvas, popover and raised; terminal text on terminal background.
   Dim text and the state colours as small section headers stay recorded,
   not checked, as graphite's and paper's known exceptions already are.

**Selection text.** Every theme records a selection text colour
(`selectionFg`) beside its selection. It is the file's `selection-foreground`
when the file names one. Otherwise it is the terminal text, unless that
measures under 4.5:1 on the selection; then it is the theme's background (an
inversion, so no new colour), but only where the background reads better on
the selection than the terminal text does. The check runs on every palette,
the desk's included. As terminal colours, the result is recorded under
`accessibility.checked` and not raised. Recorded 2026-11-20: Ghostty Default,
Catppuccin Mocha, Nord, Kanagawa Wave, Catppuccin Latte and GitHub Light
Default take their file's selection text (Ghostty Default's would otherwise be
white on white); no palette without one needs the inversion; Solarized Dark
keeps its terminal text (4.11:1), as its background is darker still on the
selection; Catppuccin Latte (2.34:1) and Tokyo Night Day (2.49:1) are under
the line with their own files' values.

**Higher text contrast** (decision 6) on every theme other than graphite
and paper draws dim text in the muted colour after step 2. That is the
"higher-contrast muted colour"; it is never picked by hand.

**Duplicates.** A palette is not added when its name or its background,
terminal text and 16 ANSI colours equal a theme already on offer. Atom One
Dark is the only one by name; the builder's test checks the rest.

**Preview, not a record.** Run for this change on the Ghostty files at
iTerm2-Color-Schemes commit `452b0ba`: step 2 raises at least one colour in
12 of the 15 (needs-you in 10, the largest Gruvbox Dark's `#cc241d` to
`#dd8986`); Catppuccin Mocha, Tokyo Night and GitHub Light Default need
none. Dracula and Solarized Dark were run on the collection's files and carry the
same colours as their upstream sources apart from Solarized Dark's ANSI 8.
Step 3 refuses Solarized Light (terminal text `#657b83` on
`#fdf6e3`, 4.13:1). These figures are for the owner's decision; the
builder records the real ones after the licence check, from the commit it
copies.

## D10. Sources, licences and the sheet

- **Licence first.** Before a palette's file is copied in, its licence is
  checked and recorded in `colors.palettes.<name>.source`: the file's URL
  at a fixed commit, the collection's licence, the upstream theme
  project's URL and its licence. GitHub reports the collection's licence
  as unrecognised, though its `LICENSE` starts as MIT, so each upstream
  project is read too. A palette whose licence is missing, unclear or not
  permissive (MIT, BSD, ISC, Apache-2.0, CC0 or similar) is not shipped and
  is listed for the owner. `THIRD_PARTY_NOTICES.md` names every palette
  with its source and licence; a licence that asks for its text in copies
  gets it under `android/app/src/main/assets/licenses/` (MIT notices for
  all; Apache-2.0 text and a notice for Tokyo Night and Tokyo Night Day;
  Gruvbox Dark's notice quotes the repository's README declaration, as it has
  no LICENSE file). Ghostty Default's
  file is in the same collection; the builder also records Ghostty's own
  repository and licence for it.
- **One sign-off sheet**, `design/renders/themes.html`, built from
  `design-tokens.json` by a script, so no colour is typed into it. One
  panel per theme, all twenty, graphite and paper included for reference:
  name, mode, source and licence; the swatch (D8); a slice of Machines
  (bar, a card with a title, muted subtitle and dim time, the four state
  marks and the Needs you pill); a chat exchange; a terminal block with
  terminal text and all 16 ANSI colours on the terminal background; an
  added and a removed Changes row; and the contrast figures, with any
  colour raised by step 2 shown beside the palette's own. The owner signs
  off per theme; an unsigned theme is not offered in a release. Graphite
  and paper are already signed off and stay so.

## Texts

Every text below was approved by Ezra on 2026-11-20 (task 1.2), with "Rosé" written as its project writes it.

| Where | Text |
|---|---|
| Machines, "This phone", row title | Theme |
| Row detail, following the phone | `<dark> in dark mode, <light> in light mode` (for example "graphite in dark mode, paper in light mode") |
| Row detail, always dark | `Always dark: <dark>` |
| Row detail, always light | `Always light: <light>` |
| Screen title | Theme |
| First header | Appearance |
| Its rows | Follow the phone / Always dark / Always light |
| Second header | In dark mode |
| Third header | In light mode |
| Theme names, first step | graphite / ink / moss / atom-one-dark / paper (as the desk writes them) |
| Theme names, second step | Ghostty Default / Catppuccin Mocha / Tokyo Night / Dracula / Gruvbox Dark / Nord / Rosé Pine / Kanagawa Wave / Solarized Dark / Catppuccin Latte / GitHub Light Default / Rosé Pine Dawn / Tokyo Night Day / Atom One Light (as their authors write them; Solarized Light is out by decision 8) |
| Line under the lists, first step | These are the herdr desk app's themes. The terminal, the lists and the chat all take the theme. |
| Line under the lists, second step (replaces the line above) | graphite, ink, moss, atom-one-dark and paper are the herdr desk app's themes; the others are well-known terminal themes. The terminal, the lists and the chat all take the theme. |

A screen reader reads a row's text and the platform's own word for
"selected"; no extra texts.

## Risks

- **A mode change recreates the activity today.** If handling it in place
  turns out harder than expected, the terminal may reattach on a mode
  change. That would fail the "Evening switch" scenario and must come back
  to the owner, not be shipped quietly.
- **Robolectric and the night-mode call.** If its shadow does not support
  the per-app call, the interface in D4 is tested with a fake and the real
  call is covered by the phone check only.
- **atom-one-dark's muted text on a card** measures about 4.8:1, the closest
  to the 4.5 line. The contrast test decides.
- **Raised colours look different from the palette's own.** Gruvbox
  Dark's needs-you red becomes a light coral by step 2. The sheet shows it
  beside the original; the owner may sign off the theme, or not offer it.
- **The licence of the collection.** GitHub does not recognise its
  licence file; if an upstream theme's licence cannot be confirmed, that
  palette waits. A smaller second step is the outcome, not a guessed
  licence.
- **Twenty swatch goldens and the sheet** make the screenshot suite
  larger; the swatch test is one parameterised test, not twenty files of
  code.
- **Goldens.** Every existing golden is graphite or paper and must not
  change. A terminal golden in paper is new, since the fixture frames carry
  their own colours.
