# Third-party notices

Material in this repository that comes from other projects, with its licence
and where it came from. Code dependencies are listed in `Cargo.lock` and
`android/gradle/libs.versions.toml` and checked by `cargo deny` and Gradle
dependency verification.

## Fonts bundled in the app

Both families are licensed under the SIL Open Font License 1.1. The licence
texts ship inside the APK, in `android/app/src/main/assets/licenses/`. The
`.ttf` files in `android/app/src/main/res/font/` are copied unmodified from the
release archives (renamed only, as Android resource names must be lowercase).

### Geist

- Version: 1.8.1
- Source: https://github.com/vercel/geist-font/releases/download/v1.8.1/geist-font-v1.8.1.zip
- Archive SHA-256: `70f42c1452fb6df12ea183e20a65999157354f91d11dac18b4c713e383808ec2`
  (matches the digest GitHub lists for the release asset)
- Licence: `android/app/src/main/assets/licenses/Geist-OFL.txt` (the archive's `OFL.txt`)

| File | From the archive | SHA-256 |
|---|---|---|
| `geist_regular.ttf` | `geist-font/Geist/ttf/Geist-Regular.ttf` | `4467c854246d29cf2fe8a18694f4dcd8996439e535d53b260b3bfb34c110175f` |
| `geist_medium.ttf` | `geist-font/Geist/ttf/Geist-Medium.ttf` | `cf90d22c5f12977b06173440f6f564b7e1245aeb48bc4d5fbd82e6cde16abff5` |
| `geist_semibold.ttf` | `geist-font/Geist/ttf/Geist-SemiBold.ttf` | `9192802fb4e3cb725833b4a74b35ec6a03c62c44cf55b64864abd8de64bf720e` |

### JetBrains Mono

- Version: 2.304
- Source: https://github.com/JetBrains/JetBrainsMono/releases/download/v2.304/JetBrainsMono-2.304.zip
- Archive SHA-256: `6f6376c6ed2960ea8a963cd7387ec9d76e3f629125bc33d1fdcd7eb7012f7bbf`
- Licence: `android/app/src/main/assets/licenses/JetBrainsMono-OFL.txt` (the archive's `OFL.txt`)

| File | From the archive | SHA-256 |
|---|---|---|
| `jetbrains_mono_regular.ttf` | `fonts/ttf/JetBrainsMono-Regular.ttf` | `a0bf60ef0f83c5ed4d7a75d45838548b1f6873372dfac88f71804491898d138f` |
| `jetbrains_mono_medium.ttf` | `fonts/ttf/JetBrainsMono-Medium.ttf` | `31c92d01a8a08528b718a43addf0ad3df0af2ca4b7b3290a452f70f358e14d3d` |
| `jetbrains_mono_bold.ttf` | `fonts/ttf/JetBrainsMono-Bold.ttf` | `5590990c82e097397517f275f430af4546e1c45cff408bde4255dad142479dcb` |

## Terminal colour palettes

The second step of the theme change takes fourteen terminal colour palettes as
Ghostty theme files, kept in `design/themes/` and copied unmodified, except
Solarized Dark, which is written by hand in that format from Solarized's
published values. The app does not read these files: their colours, and the app
colours derived from them, are recorded in `design-tokens.json`
(`colors.palettes`, `colors.themes`). Twelve files come from the
iTerm2-Color-Schemes collection (https://github.com/mbadolato/iTerm2-Color-Schemes,
MIT, Copyright (c) 2011 to Present Mark Badolato) at commit
`452b0ba35405b07833008c2d01441f6cb41136d1`; the collection's licence leaves each
theme's copyright with its author, so each palette below names its own project
and licence, and the collection's own MIT text ships as
`iTerm2-Color-Schemes-MIT.txt` with the twelve files taken from it. The licence texts and notices ship inside the APK, in
`android/app/src/main/assets/licenses/`.

| Palette | File | Source (fixed commit) | Licence of the file | Upstream project | Licence texts | SHA-256 |
|---|---|---|---|---|---|---|
| Ghostty Default | `design/themes/ghostty-default` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Ghostty%20Default%20Style%20Dark | MIT | https://github.com/ghostty-org/ghostty (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Ghostty-MIT.txt` | `6af5446d2ef6538ec892939707fce19ba2c5188056801e7d5ab56d1f9dc8203a` |
| Catppuccin Mocha | `design/themes/catppuccin-mocha` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Catppuccin%20Mocha | MIT | https://github.com/catppuccin/catppuccin (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Catppuccin-MIT.txt` | `9a84ba97147259c7870415c021774c28db9af639c97f9d9045862b81734792ca` |
| Tokyo Night | `design/themes/tokyo-night` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/TokyoNight | Apache-2.0 | https://github.com/folke/tokyonight.nvim (Apache-2.0) | `iTerm2-Color-Schemes-MIT.txt`, `TokyoNight-Apache-2.0.txt`, `TokyoNight-NOTICE.txt` | `40836def07238c031f7661ece8c4c2b6fa925e7f8ac2c79f720844aac27340d8` |
| Dracula | `design/themes/dracula` | https://github.com/dracula/ghostty/blob/b0e64590232331d9837c82cc1c5138e11ea39f76/dracula | MIT | https://github.com/dracula/ghostty (MIT) | `Dracula-MIT.txt` | `edc3e75c13daaeb3fa3ec837800a5172564cc091a125ac7a3d7c2941424a1be5` |
| Gruvbox Dark | `design/themes/gruvbox-dark` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Gruvbox%20Dark | MIT | https://github.com/morhetz/gruvbox (MIT (declared in the README and package.json; no LICENSE file)) | `iTerm2-Color-Schemes-MIT.txt`, `Gruvbox-NOTICE.txt` | `2f9ea0d3bc429e78f6cdb19cb1104f522bf187664f14922f3001ed7c0af54595` |
| Nord | `design/themes/nord` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Nord | MIT | https://github.com/nordtheme/nord (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Nord-MIT.txt` | `2e6664c01db6a651eb0d19123cff6f744997e3e3b7b0c2b6b8f7177138be50a4` |
| Rosé Pine | `design/themes/rose-pine` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Rose%20Pine | MIT | https://github.com/rose-pine/rose-pine-theme (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `RosePine-MIT.txt` | `23075d6407b3e9f0dd2a7f9d67555deedc2e31805ddde34a03d6a66725f86197` |
| Kanagawa Wave | `design/themes/kanagawa-wave` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Kanagawa%20Wave | MIT | https://github.com/rebelot/kanagawa.nvim (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Kanagawa-MIT.txt` | `eca86ffb7a43cce33c74fdbeab8514d57f2cd1dbaef87ff727a72f8883e88305` |
| Solarized Dark | `design/themes/solarized-dark` | https://github.com/altercation/solarized/blob/62f656a02f93c5190a8753159e34b385588d5ff3/README.md | MIT | https://github.com/altercation/solarized (MIT) | `Solarized-MIT.txt` | `24d559b81c43bbfa5da82efb249798380b3977646457ce1f36f623bbc1d371f2` |
| Catppuccin Latte | `design/themes/catppuccin-latte` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Catppuccin%20Latte | MIT | https://github.com/catppuccin/catppuccin (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Catppuccin-MIT.txt` | `de3e61fce3876b3513ef996743427d7ff16e7b7a217456d1568b0b0b1bcd1bdd` |
| GitHub Light Default | `design/themes/github-light-default` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/GitHub%20Light%20Default | MIT | https://github.com/primer/github-vscode-theme (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `GitHubPrimer-MIT.txt` | `5c361e5a6a8e3fcbef1575946ae7ed1a1b5a8e7454b82578438cb8d2c5267287` |
| Rosé Pine Dawn | `design/themes/rose-pine-dawn` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Rose%20Pine%20Dawn | MIT | https://github.com/rose-pine/rose-pine-theme (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `RosePine-MIT.txt` | `4b9d68bc9f5ed906c0aa723b380317841bd1953d22146423689174cfe7f032bf` |
| Tokyo Night Day | `design/themes/tokyo-night-day` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/TokyoNight%20Day | Apache-2.0 | https://github.com/folke/tokyonight.nvim (Apache-2.0) | `iTerm2-Color-Schemes-MIT.txt`, `TokyoNight-Apache-2.0.txt`, `TokyoNight-NOTICE.txt` | `a465cdf1ebf134ad7ecb48a5ef2e49c45c0d5494409ddd14154827b59a9d77f3` |
| Atom One Light | `design/themes/atom-one-light` | https://github.com/mbadolato/iTerm2-Color-Schemes/blob/452b0ba35405b07833008c2d01441f6cb41136d1/ghostty/Atom%20One%20Light | MIT | https://github.com/atom/atom (MIT) | `iTerm2-Color-Schemes-MIT.txt`, `Atom-MIT.txt` | `63f401d91d46db27ac840c61d488b4c3a332bc5225ecf77b1e11ac19d503698a` |

- Tokyo Night and Tokyo Night Day are Apache-2.0: the licence text is
  `TokyoNight-Apache-2.0.txt` (tokyonight.nvim's `LICENSE` at commit
  `cdc07ac78467a233fd62c493de29a17e0cf2b2b6`) with the notice
  `TokyoNight-NOTICE.txt`.
- Gruvbox has no LICENSE file; `Gruvbox-NOTICE.txt` quotes the README's MIT
  declaration (commit `ef8864bb42bf244f0295d1c5a403b27e3d139695`).
- The MIT texts are each project's own `LICENSE` with its copyright line:
  Ghostty (ghostty-org/ghostty at `d69f9ed83ca7275fa5afbba0fa968d0d9ada9f5a`),
  Catppuccin (catppuccin/catppuccin at `d09787dd98ca6fba08af5ef2ae94a7e09f17daca`),
  GitHub Primer (primer/github-vscode-theme at `cd78e5e4e7bcf132a6f428ae0f32264bb1b729cf`),
  Nord (nordtheme/nord at `1cef71605416a222e57225b544540ce0fcec18d4`),
  Rosé Pine (rose-pine/rose-pine-theme at `781bb844aae0bcec2763b23a4c7d3cc6aede780c`),
  Kanagawa (rebelot/kanagawa.nvim at `bb85e4bfc8d89b0e62c8fa53ccdd13d12e2f77b3`),
  Atom (atom/atom `LICENSE.md` at `1c3bd35ce238dc0491def9e1780d04748d8e18af`),
  Dracula (dracula/ghostty at `b0e64590232331d9837c82cc1c5138e11ea39f76`) and
  Solarized (altercation/solarized at `62f656a02f93c5190a8753159e34b385588d5ff3`).

## Reorderable

The Keys screen's list with drag handles uses Reorderable, compiled into the
app from its published Android artifact.

- Version: 3.1.0 (`sh.calvin.reorderable:reorderable`, pinned in
  `android/gradle/libs.versions.toml`, checked by Gradle dependency verification)
- Source: https://github.com/Calvin-LL/Reorderable (tag `v3.1.0`, commit
  `66de5751227c440bcdbd63acc94999231ed67487`)
- Licence: Apache-2.0, `android/app/src/main/assets/licenses/Reorderable-Apache-2.0.txt`
  (the repository's `LICENSE` at that tag; the project has no `NOTICE` file)

## herdr

- Protocol code adapted from herdr (Apache-2.0): `crates/herdr-proto/`, licence in
  `crates/herdr-proto/LICENSE-herdr-Apache-2.0`.
- herdr-app icons (Apache-2.0), used in the design renders: `design/renders/icons/`.
  `square-pen`, the chevrons and `settings` among them, and the keys row's
  `keyboard`, are Lucide icons (ISC License,
  Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part
  of Feather (MIT); all other copyright (c) for Lucide are held by Lucide
  Contributors 2022), drawn in the app from their paths.
