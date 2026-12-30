## Context

The working line (`ChatWorking.kt`) shows `WORKING_VERBS[(elapsed / 4 s) %
size]` beside the herd animation (spec chat-view, "A working line shows for
the whole turn"). Settings in "This phone" follow `ContrastSetting.kt`: an
app-private preferences file, a stored name per choice, an unknown value
reading as the default, one instance per process on the app object, and
a `StateFlow` the screens collect.

## Decisions

### D1. A theme is a name and a fixed list

`VerbTheme` is an enum with a stored name (`herd`, `kitchen`, `workshop`,
`plain`) independent of the Kotlin names, and its words in one list per
theme in one file (`VerbThemes.kt`), the texts' one marked place.
`workingVerb(elapsedMs, theme)` keeps today's rotation. Herd's list is
today's `WORKING_VERBS`, unchanged, so the default changes nothing on screen.

### D2. The setting

`VerbThemeSetting` mirrors `ContrastSetting`: key `working_line` in the
same `settings` preferences file, `set(theme)`, and a `StateFlow`. The chat
route reads it once per working line. A change while a line shows takes
effect at the next line, so no word jumps mid-turn.

### D3. The row and the dialog

The row uses `CardRow` with a chevron and the second line from D1's first
two words. The dialog follows the remove dialog's drawing (render 8), with
one radio row per theme, its first three words beneath, and "Done". TalkBack
reads each choice as a radio button with its name and sample.

### D4. Retro and "Your own" (owner, 3 December)

Retro is a built-in list like the others, its words verbatim (proper nouns
and inner punctuation, so the sentence-case check skips it). "Your own" is
the enum entry `own`; its words live under a second key,
`working_line_words`, in the same preferences file, one phrase per line
after `ownWords` (ends trimmed, blank lines dropped, the first 100). The
dialog's text box keeps the typed text as typed while open and saves the
cleaned list on every change. The working line is one line with an
ellipsis for every theme; the largest-font check now measures real text
widths (Robolectric's native graphics mode; the legacy mode measured none).

## Risks

- `feat/theme-pairs` and `feat/key-bar-editor` also add rows or settings
  near "This phone". The merge order decides the row order; this change
  puts its row under "Stay connected".
- Word quality: every word must read with a trailing ellipsis and fit one
  line at the largest font. The existing verb-quality test covers every
  theme.

Known limits (check 239, recorded 3 December): an edit that keeps a very
long paste's length (one character replaced) still compares the whole text
in the text box; and if Android recreates the screen while the dialog is
open (a rotation, say), the dialog stays open but the text box shows the
saved words, so spaces and blank lines typed around them are gone. What is
saved is unaffected either way.
