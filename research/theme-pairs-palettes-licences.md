# Theme pairs: palette sources and licences (task 6.1)

Checked 2026-11-20. At the time of the check no theme file was copied into
this repository; the files were read through the GitHub API only, to check
licences and the Solarized values. Task 6.4 copied the kept files afterwards
into `design/themes/` (see "Rule results" below and `THIRD_PARTY_NOTICES.md`).

## Fixed commit

`mbadolato/iTerm2-Color-Schemes` at `452b0ba35405b07833008c2d01441f6cb41136d1`
(HEAD of the default branch, committed 2026-11-20T17:05:36Z). Every theme URL
below is `https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/<file>`
(spaces as `%20`); all twelve non-Solarized, non-default files plus the three
named ones exist at that commit.

## The collection's licence

`LICENSE` at that commit: MIT, "Copyright (c) 2011 to Present Mark Badolato"
(GitHub's detector reports NOASSERTION only because of an added paragraph).
That paragraph matters: "This license covers the iTerm-Color-Schemes
repository collection of themes. The copyright/license for each individual
theme belongs to the author of that theme." So the collection's MIT does not
by itself license a theme. The per-theme licence is recorded in the
collection's `licenses.yml` at the same commit (column "collection records"
below), and cross-checked against the upstream repository's own licence.

## Palettes

| # | Palette (display name) | Ghostty file | Collection records (`licenses.yml`) | Upstream project | Upstream licence | Verdict |
|---|---|---|---|---|---|---|
| 1 | Ghostty Default (dark) | `Ghostty Default Style Dark` | MIT | https://github.com/ghostty-org/ghostty | MIT | kept |
| 2 | Catppuccin Mocha | `Catppuccin Mocha` | MIT | https://github.com/catppuccin/catppuccin (palette: https://github.com/catppuccin/palette) | MIT | kept |
| 3 | Tokyo Night | `TokyoNight` | Apache-2.0 | https://github.com/folke/tokyonight.nvim | Apache-2.0 | kept; Apache-2.0: the licence text and a notice must ship with the colours (owner, 2026-11-20) |
| 4 | Dracula | not from the collection (it records `unknown`); upstream file `dracula` | MIT, as recorded by the Dracula Ghostty repository's own `LICENSE` ("Copyright (c) 2023 Dracula Theme") | https://github.com/dracula/ghostty at `b0e64590232331d9837c82cc1c5138e11ea39f76` (2025-02-28), file https://github.com/dracula/ghostty/blob/b0e64590232331d9837c82cc1c5138e11ea39f76/dracula | MIT | kept (owner, 2026-11-20): taken from the official Dracula Ghostty repo, not from the collection |
| 5 | Gruvbox Dark | `Gruvbox Dark` | MIT | https://github.com/morhetz/gruvbox | MIT/X11 (README "License" section and `package.json`; the repository has no LICENSE file, so GitHub's licence endpoint returns 404) | kept (owner, 2026-11-20); the repository declares MIT in the README and `package.json` but has no LICENSE file, so there is no licence text to ship; the notice quotes the README declaration; confidence moderate |
| 6 | Nord | `Nord` | MIT | https://github.com/nordtheme/nord (collection cites https://github.com/nordtheme/iterm2) | MIT | kept |
| 7 | Rose Pine | `Rose Pine` | MIT (endorsed by upstream's own Ghostty port) | https://github.com/rose-pine/rose-pine-theme (ports: https://github.com/rose-pine/ghostty) | MIT | kept |
| 8 | Kanagawa Wave | `Kanagawa Wave` | MIT | https://github.com/rebelot/kanagawa.nvim | MIT | kept |
| 9 | Solarized Dark | not from the collection (it records GPL-2.0-or-later); file written by hand from Solarized's published values in Ghostty theme-file format | MIT, `LICENSE` "Copyright (c) 2011 Ethan Schoonover" at https://github.com/altercation/solarized/blob/62f656a02f93c5190a8753159e34b385588d5ff3/LICENSE | https://github.com/altercation/solarized at `62f656a02f93c5190a8753159e34b385588d5ff3` (2018-04-02) | MIT | kept (owner, 2026-11-20): hand-written from the values in the Solarized check below; ANSI 8 uses the published mapping (base03 `#002b36`), not iTerm2's `#335e69` |
| 10 | Catppuccin Latte | `Catppuccin Latte` | MIT | https://github.com/catppuccin/catppuccin (palette: https://github.com/catppuccin/palette) | MIT | kept |
| 11 | GitHub Light Default | `GitHub Light Default` | MIT | https://github.com/primer/github-vscode-theme | MIT | kept |
| 12 | Rose Pine Dawn | `Rose Pine Dawn` | MIT (endorsed by upstream's own Ghostty port) | https://github.com/rose-pine/rose-pine-theme | MIT | kept |
| 13 | Solarized Light | GPL-2.0-or-later (same iTerm2 source) | https://github.com/altercation/solarized | MIT | out (owner, decision 8: terminal text `#657b83` on `#fdf6e3` is 4.13:1, under 4.5:1) |
| 14 | Tokyo Night Day | `TokyoNight Day` | Apache-2.0 | https://github.com/folke/tokyonight.nvim | Apache-2.0 | kept; Apache-2.0: same licence text and notice as Tokyo Night (owner, 2026-11-20) |
| 15 | Atom One Light | `Atom One Light` | MIT (source: `atom/atom` `packages/one-light-ui`) | https://github.com/atom/atom | MIT (`LICENSE.md`) | kept |

Fourteen palettes are kept, each with the four fields filled (source URL at
a fixed commit, licence of that file, upstream project URL, upstream
licence); Solarized Light is out. Twelve come from the collection at
`452b0ba` (rows 1-3, 5-8, 10-12, 14, 15); Dracula and Solarized Dark come
from their own MIT projects (rows 4 and 9).

## Rule results (task 6.4, 2026-11-20)

Run by the port in `ThemeResolveTest` on the files as copied into
`design/themes/` (the collection at `452b0ba`, Dracula at `b0e64590`, Solarized
Dark written by hand).

**Refused by the rule (step 3):** none of the fourteen kept palettes. Solarized
Light was not copied (decision 8); its failing pair is terminal text `#657b83`
on its background `#fdf6e3`, 4.13:1 against 4.5:1. No palette is a duplicate of
a theme before it (by name or by background, terminal text and 16 ANSI colours).

**Raised by the contrast step (step 2)**, the palette's own value first; the
desk's atom-one-dark included, as the rule is the same for every theme.
Catppuccin Mocha, Tokyo Night, GitHub Light Default and the desk's graphite,
ink, moss and paper need no step.

| Theme | Raised |
|---|---|
| atom-one-dark | needs-you `#e06c75` to `#e28087` |
| Ghostty Default | muted `#9fa0a4` to `#a3a4a8`; needs-you `#cc6566` to `#d89596` |
| Dracula | needs-you `#ff5555` to `#fb7b7c` |
| Gruvbox Dark | needs-you `#cc241d` to `#dd8986`; accent `#458588` to `#4d8a8d`; done `#458588` to `#4d8a8d` |
| Nord | muted `#a1a4a9` to `#a9abb0`; needs-you `#bf616a` to `#d4a0a6` |
| Rosé Pine | connected `#31748f` to `#3a7a94` |
| Kanagawa Wave | needs-you `#c34043` to `#d27d7f` |
| Solarized Dark | needs-you `#dc322f` to `#e48785` |
| Catppuccin Latte | working `#df8e1d` to `#b8771d`; connected `#40a02b` to `#3e992a` |
| Rosé Pine Dawn | needs-you `#b4637a` to `#9d586c`; accent `#56949f` to `#538e99`; working `#ea9d34` to `#b67d2f`; done `#56949f` to `#538e99` |
| Tokyo Night Day | needs-you `#f52a65` to `#b42650` |
| Atom One Light | needs-you `#de3e35` to `#cb3b33`; working `#d2b67c` to `#92805b` |

## Owner's answers (2026-11-20)

- Dracula and Solarized Dark stay, sourced from their own MIT projects:
  Dracula from the official `dracula/ghostty` repository at
  `b0e64590232331d9837c82cc1c5138e11ea39f76`; Solarized Dark from
  Solarized's published values (altercation/solarized, MIT, commit
  `62f656a02f93c5190a8753159e34b385588d5ff3`), written into the Ghostty
  theme-file format.
- Solarized Light stays out, for contrast (decision 8).
- Gruvbox Dark stays, noting that its repository declares MIT in the README
  and `package.json` but has no LICENSE file.
- Tokyo Night and Tokyo Night Day are Apache-2.0: the licence text and a
  notice ship with the app.

## Solarized check (rows 9 and 13)

Solarized's published values (Ethan Schoonover, altercation/solarized):
base03 `#002b36`, base02 `#073642`, base01 `#586e75`, base00 `#657b83`,
base0 `#839496`, base1 `#93a1a1`, base2 `#eee8d5`, base3 `#fdf6e3`, yellow
`#b58900`, orange `#cb4b16`, red `#dc322f`, magenta `#d33682`, violet
`#6c71c4`, blue `#268bd2`, cyan `#2aa198`, green `#859900`.

- iTerm2 Solarized Dark: background `#002b36` (base03), foreground `#839496`
  (base0), ANSI 0-6 and 9-15 are the published accents and bases in the
  standard terminal mapping. One deviation: ANSI 8 is `#335e69`, where the
  published mapping has base03 `#002b36`. The selection (`#073642`) is
  base02, conventional but not in the spec.
- iTerm2 Solarized Light: background `#fdf6e3` (base3), foreground `#657b83`
  (base00), ANSI 8 is `#002b36` as published. One deviation: ANSI 7 is
  `#bbb5a2`, where the published mapping has base2 `#eee8d5`. Selection
  `#eee8d5` is base2.

Verdict: the colours the app uses (background, foreground, accent ANSI 4,
state ANSI 1/2/3, selection) match the published values exactly; only ANSI 8
(dark) and ANSI 7 (light) differ. No other Solarized file in the collection
is better: `Solarized Dark Patched`, `Solarized Dark Higher Contrast` and
`Solarized Darcula` are all `unknown` and modified; there is no plain
Solarized Light besides the iTerm2 one.

## Notes for the owner (resolved by the answers above)

- The two Solarized files carry GPL-2.0-or-later because the collection
  copied them from iTerm2's presets. The kudde repository's licence is not
  checked here; copying a GPL file verbatim into `design/themes/` would
  carry that licence with it. Solarized itself is MIT, so a hand-written
  file from the published values above is the clean route. Confidence: high
  on the facts, moderate on the legal reading (colour values are arguably
  not copyrightable, but that is not a call this note makes).
- Dracula: the upstream project is MIT and the palette is the official one,
  but the collection's own record is `unknown`; the same hand-written route
  from upstream's published palette is open.
- Apache-2.0 (Tokyo Night, Tokyo Night Day) is permissive, not copyleft; it
  needs the licence text kept and a changes notice if the files are altered
  (design D9 keeps them verbatim).
