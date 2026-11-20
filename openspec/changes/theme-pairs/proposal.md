# Proposal: themes as a light and dark pair

## Plain summary

**Decisions for the owner** (my pick first in each; answered ones say so):

1. **What a theme colours** (answered by Ezra, 2026-11-20: as picked).
   *The whole app*: bars, lists, chat, Changes and
   the terminal, as on the desk and in the signed-off renders. The other
   option is the terminal alone with a plain app around it, as Herdr's own
   Android app does; there a loud terminal theme clashes with the lists.
2. **Which theme goes in which half** (answered by Ezra, 2026-11-20: as
   picked). *Dark themes in the dark half, light
   themes in the light half*, decided by the theme's own background, which
   is the desk's rule. The status bar, the keyboard and system dialogs
   follow the mode, so a dark theme in light mode would sit under a light
   keyboard. The other option is any theme in either half.
3. **Staying dark or light** (answered by Ezra, 2026-11-20: as picked).
   *Add an Appearance choice*: Follow the phone,
   Always dark, Always light. The desk has it and Android recommends it.
   The other option is to follow the phone only, as today.
4. **win98** (answered by Ezra, 2026-11-20: out of this change; maybe
   later, as a theme that restyles the whole app the way it and the
   desk gallery's other themes restyle the desk app; not a priority on
   the phone now). *Leave it out.* The 2026-10-31 decision lists it among "the
   Mac's six", but the desk offers it only together with its own win98
   layout: its file sets a black terminal and black text, which reads only
   inside that layout's grey panels. In kudde the chat would be black on
   black. The other option is to adapt it, which means inventing colours.
5. **More themes than the desk's** (answered by Ezra, 2026-11-20: the
   other way. Take the fifteen terminal palettes that Herdr's Android app
   offers and the desk lacks, as a second step after the desk's five; the
   app colours come from one fixed rule; each licence is checked; one
   sign-off sheet. Now in design D9 and D10, the appearance spec and task
   group 6.) The original
   pick: *Not in this change.* With win98 out,
   the desk gives four dark themes (graphite, ink, moss, atom-one-dark) and
   one light (paper), so the light half has one choice for now. What this
   change builds takes any palette in the desk's theme-file shape, so a
   second batch is data plus your sign-off on each swatch. The other option
   is to name extra themes now; each one still needs its licence checked
   and your eyes.
6. **Higher text contrast on the new themes** (answered by Ezra,
   2026-11-20: as picked). *Dim text takes the theme's
   own muted colour*, which every theme already has, so no colour is
   invented. Graphite and paper keep the replacements you approved. The
   other option is to let the switch do nothing on the new themes.
7. **Where it lives** (answered by Ezra, 2026-11-20: as picked). *A "Theme" row under "This phone" that opens its own
   screen.* The other option is three more rows on the Machines screen.
8. **A palette colour under the contrast line** (answered by Ezra, 2026-11-20: as picked; new with
   decision 5). The fixed rule (design D9) checks every derived colour.
   By a preview on the fetched files, 12 of the 15 palettes have a
   colour under its line, mostly "Needs you" red on a card (Gruvbox Dark
   2.24:1 against 4.5:1). *My pick: raise that colour by the rule's own
   step*, mixing it toward the theme's text colour 5% at a time until it
   passes; graphite and paper need no step and stay exactly as signed
   off, and the sheet shows every raised colour next to the palette's
   own. The other option is to leave out every palette with a colour
   under the line, which by the preview keeps 3 of the 15 (Catppuccin
   Mocha, Tokyo Night, GitHub Light Default). Either way Solarized Light
   stays out: its own terminal text measures 4.13:1 on its background, and
   the rule never changes terminal colours.

**Every text on screen** is listed in `design.md` ("Texts") word for word.
Each one needs the owner's approval before it is built in.

**What changes for you:**

- A new Theme screen. You pick one theme for dark mode and one for light
  mode, each from a list with a small swatch, and the app switches between
  the two with the phone. You can also keep the app always dark or always
  light.
- Your appearance choice is remembered after reopening. An update starts
  with today's graphite/paper pair following the phone and keeps your other settings.
- Three more themes: ink, moss and atom-one-dark, with the desk's colours.
- Then, as a second step, well-known terminal themes: Ghostty Default,
  Catppuccin Mocha, Tokyo Night, Dracula, Gruvbox Dark, Nord, Rose Pine,
  Kanagawa Wave and Solarized Dark for dark mode; Catppuccin Latte, GitHub
  Light Default, Rose Pine Dawn, Solarized Light, Tokyo Night Day and Atom
  One Light for light mode. Their bars, lists and chat colours come from
  their terminal colours by one fixed rule, so they look like the terminal
  they are named after. A theme only appears once its licence is checked,
  it passes the contrast checks and you have signed it off on one sheet
  that shows all of them.
- The Theme screen's lists get longer (up to 13 dark and 7 light); the
  light list is below the dark one, so in light mode you scroll to it.
- The terminal finally takes the theme. Today it is black with the engine's
  own colours in every mode, also under paper's light bars. After this, a
  terminal in paper is white with dark text, and graphite's terminal has
  the same colours as on the desk.
- One limit stays: a program picks its colours for the background the desk
  reports. With a dark desk and a light phone, some coloured text can read
  poorly on the phone.

## Why

Issue #28 asks for the desk's other themes, chosen per light and dark mode.
The open v1 spec promises the pair in one sentence but names no screen, no
texts, no rule for which theme fits which mode, and nothing for the contrast
switch. Reading the code for this proposal also showed that the terminal
never received a theme at all: the engine draws with its own defaults
(`research/theme-pairs-2026-11.md`, with paths and lines). A theme choice
that leaves the terminal black would not be what the issue means.

Herdr's own Android app shows the pair works well on a phone: one choice per
mode and no surprise when the phone switches in the evening.

## What Changes

- The theme reaches the terminal engine as its default colours and its
  first 16 palette entries. Nothing is sent to the machine for it.
- Theme values become data: each theme's desk palette and its derived
  colours are recorded in `design-tokens.json`, and a test holds a port of
  the desk's derivation that must reproduce graphite and paper exactly.
- Three themes are added: ink, moss, atom-one-dark.
- Second step: fifteen well-known terminal palettes, read from their
  Ghostty theme files, become themes through one fixed rule (the desk's
  derivation plus a contrast step, design D9). Each palette's source and
  licence are recorded before it ships; one generated sign-off sheet shows
  every theme.
- Phone-local stored choices: a theme per mode and a three-state Appearance.
  A platform adapter applies the effective mode; status and navigation icons
  are refreshed explicitly when the mode changes in place.
- A Theme screen, opened from a new row under "This phone".
- "Higher text contrast" works on every theme.
- The retained graphite/paper-only requirement is reconciled with the pair
  and Appearance; "All six themes (v1.1)" moves out of `android-client-v1`
  into this change, reworded; task M4.3 there keeps only the wide layout.

Not in this change: the wide layout (the other half of #28, still specified
in `android-client-v1`), win98, terminal themes beyond the fifteen named in
decision 5, custom theme files on the phone, a font choice, and a contrast adjustment for program
colours (the desk's `minimum_contrast`).

## Capabilities

### New Capabilities
- `appearance`: a theme for each mode, the Appearance choice, the terminal
  drawing in the theme, where theme values come from, the Theme screen, and
  the contrast switch on every theme. (The capability's first requirements
  are still in the open `android-client-v1` change; this change adds to
  it.)

### Modified Capabilities
- None in `openspec/specs/`. One requirement of the open `android-client-v1`
  delta is replaced and its retained graphite/paper-only requirement reconciled (task 1.1).

## Impact

- Rust, `kudde-mobile`: bindings for the engine's colour options, a theme on
  `open_terminal`, a `set_theme` call on an open terminal. One new UniFFI
  record.
- Android: `ui/theme` (five themes, then up to twenty, two settings, the theme following
  them), `ui/terminal` (session passes the theme, cache check), a new
  screen and one row in `ui/machines`, `MainActivity`.
- `design-tokens.json`: palettes, three resolved themes, their state
  colours and checked contrast figures; in the second step fifteen more
  palettes with source and licence. The fifteen Ghostty files are kept
  verbatim in `design/themes/`. New renders, goldens and the themes sheet,
  which need sign-off. `THIRD_PARTY_NOTICES.md` names each palette.
- Shares files with #30 (the "This phone" card) and with the wide layout
  (terminal route). No change to herdr-core calls, alerts or the chat's
  logic.
- Estimate: 5 to 7 builder runs for the first step, plus two sign-off stops
  and one phone check; the second step adds 4 to 5 runs, one licence check
  and the sheet's sign-off. Confidence: moderate.
