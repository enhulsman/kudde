package dev.kudde.android.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

// Mirrors colors.themes and colors.semantic in design-tokens.json (the herdr-app
// presets run through resolve()). ThemeTokensTest compares every value with the
// file; change the tokens first, then this.

/**
 * Every theme the app carries, in the order the Theme screen lists them: the
 * herdr desk app's themes first, in the desk's order, then the second step's
 * terminal palettes in the owner's order (design D9). [tokenKey] is the name in
 * design-tokens.json and the stored name; [label] is the name people read. A
 * theme carried here is offered only once signed off ([OfferedThemes]).
 */
enum class ThemeName(val tokenKey: String, val label: String = tokenKey) {
    Graphite("graphite"),
    Ink("ink"),
    Moss("moss"),
    AtomOneDark("atom-one-dark"),
    Paper("paper"),

    // Second step: colours in GeneratedThemes.kt (scripts/gen-theme-colors.py).
    GhosttyDefault("ghostty-default", "Ghostty Default"),
    CatppuccinMocha("catppuccin-mocha", "Catppuccin Mocha"),
    TokyoNight("tokyo-night", "Tokyo Night"),
    Dracula("dracula", "Dracula"),
    GruvboxDark("gruvbox-dark", "Gruvbox Dark"),
    Nord("nord", "Nord"),
    RosePine("rose-pine", "Rosé Pine"),
    KanagawaWave("kanagawa-wave", "Kanagawa Wave"),
    SolarizedDark("solarized-dark", "Solarized Dark"),
    CatppuccinLatte("catppuccin-latte", "Catppuccin Latte"),
    GithubLightDefault("github-light-default", "GitHub Light Default"),
    RosePineDawn("rose-pine-dawn", "Rosé Pine Dawn"),
    TokyoNightDay("tokyo-night-day", "Tokyo Night Day"),
    AtomOneLight("atom-one-light", "Atom One Light"),
}

/**
 * Mac: the herdr-app values, kept on purpose (Ezra, 2026-11-01) although dim
 * text and paper's status headers are under 4.5:1. Aa: the replacements in
 * accessibility.followUp, all passing 4.5:1. The person picks one with the
 * "Text contrast" setting ([ContrastSetting]); [Contrast.Default] is what a
 * fresh install gets.
 */
enum class Contrast {
    Mac,
    Aa,
    ;

    companion object {
        val Default = Mac
    }
}

@Immutable
data class KuddeColors(
    val name: ThemeName,
    val isDark: Boolean,
    val bg: Color,
    val chrome: Color,
    val canvas: Color,
    val popover: Color,
    val raised: Color,
    val hover: Color,
    val selected: Color,
    val border: Color,
    val input: Color,
    val fg: Color,
    val termFg: Color,
    val muted: Color,
    /** For rings and counts; text uses [dimText]. */
    val dim: Color,
    /** Dim text (subtitles, times); differs from [dim] only under [Contrast.Aa]. */
    val dimText: Color,
    val idle: Color,
    val ring: Color,
    val accent: Color,
    val solid: Color,
    val solidFg: Color,
    /** The connected colour at 18%: the ring round first setup's success disc. */
    val successHalo: Color,
    val selection: Color,
    val selectionFg: Color,
    /** The 16 ANSI colours, 0-7 normal then 8-15 bright. */
    val ansi: List<Color>,
    // Agent states, same meaning as the Mac sidebar.
    val working: Color,
    /** Needs you (blocked or error): the only red in the app. */
    val blocked: Color,
    val done: Color,
    /** Machine status dot only. */
    val connected: Color,
)

/** `0xRRGGBB` opaque, or `0xRRGGBBAA` as written in the tokens (alpha last). */
private fun rgb(value: Long): Color = Color(0xFF000000 or value)

private fun rgba(value: Long): Color =
    Color(((value and 0xFF) shl 24) or (value ushr 8))

private val GraphiteMac = KuddeColors(
    name = ThemeName.Graphite,
    isDark = true,
    bg = rgb(0x17191d),
    chrome = rgb(0x101114),
    canvas = rgb(0x131518),
    popover = rgb(0x25272b),
    raised = rgb(0x2c2e31),
    hover = rgba(0xffffff0e),
    selected = rgba(0xffffff17),
    border = rgba(0xffffff18),
    input = rgba(0xffffff24),
    fg = rgb(0xeeeeef),
    termFg = rgb(0xd2d4d9),
    muted = rgb(0x98999b),
    dim = rgb(0x696a6d),
    dimText = rgb(0x696a6d),
    idle = rgb(0x696a6d),
    ring = rgb(0xaeaeb0),
    accent = rgb(0x96b2d7),
    solid = rgb(0xeeeeef),
    solidFg = rgb(0x111215),
    successHalo = rgba(0xa6bd912e),
    selection = rgb(0x394454),
    selectionFg = rgb(0xd2d4d9),
    ansi = listOf(
        0x45484f, 0xdc8c95, 0xa6bd91, 0xd8be87, 0x96b2d7, 0xb5a2ce, 0x8cbdc3, 0xd2d4d9,
        0x818793, 0xf0a5ad, 0xbad5a2, 0xead2a1, 0xb0cbef, 0xcbb7e6, 0xa4d5db, 0xf0f0f2,
    ).map { rgb(it.toLong()) },
    working = rgb(0xe5c07b),
    blocked = rgb(0xf0705f),
    done = rgb(0x76a8ff),
    connected = rgb(0xa6bd91),
)

private val PaperMac = KuddeColors(
    name = ThemeName.Paper,
    isDark = false,
    bg = rgb(0xffffff),
    chrome = rgb(0xf1f1ee),
    canvas = rgb(0xfafaf9),
    popover = rgb(0xffffff),
    raised = rgb(0xf6f6f6),
    hover = rgba(0x0000000c),
    selected = rgba(0x00000012),
    border = rgba(0x00000017),
    input = rgba(0x00000026),
    fg = rgb(0x1b1b1e),
    termFg = rgb(0x25272c),
    muted = rgb(0x69696a),
    dim = rgb(0x969698),
    dimText = rgb(0x969698),
    idle = rgb(0xa8a8aa),
    ring = rgb(0x5f5f62),
    accent = rgb(0x1f62d0),
    solid = rgb(0x1b1b1e),
    solidFg = rgb(0xffffff),
    successHalo = rgba(0x1a7f372e),
    selection = rgb(0xcfdcf5),
    selectionFg = rgb(0x25272c),
    ansi = listOf(
        0x25272c, 0xc62a2a, 0x1a7f37, 0x8f5d00, 0x1f62d0, 0x7a45c8, 0x0f6f74, 0x5f6068,
        0x7b7e87, 0xd1242f, 0x1f883d, 0x9a6700, 0x0969da, 0x8250df, 0x1b7c83, 0x111214,
    ).map { rgb(it.toLong()) },
    working = rgb(0x9a6700),
    blocked = rgb(0xc93c2c),
    done = rgb(0x2f6fe4),
    connected = rgb(0x1a7f37),
)

private val InkMac = KuddeColors(
    name = ThemeName.Ink,
    isDark = true,
    bg = rgb(0x111720),
    chrome = rgb(0x0c1016),
    canvas = rgb(0x0e131b),
    popover = rgb(0x1f252d),
    raised = rgb(0x262c34),
    hover = rgba(0xffffff0e),
    selected = rgba(0xffffff17),
    border = rgba(0xffffff18),
    input = rgba(0xffffff24),
    fg = rgb(0xeeeeef),
    termFg = rgb(0xcdd6e4),
    muted = rgb(0x96989c),
    dim = rgb(0x65696f),
    dimText = rgb(0x65696f),
    idle = rgb(0x65696f),
    ring = rgb(0xacaeb1),
    accent = rgb(0x91b6ee),
    solid = rgb(0xeeeeef),
    solidFg = rgb(0x0c1117),
    selection = rgb(0x344861),
    selectionFg = rgb(0xcdd6e4),
    ansi = listOf(
        0x414b5a, 0xe58c9a, 0x89c5aa, 0xd9be82, 0x91b6ee, 0xb9a0e2, 0x85c4d0, 0xcdd6e4,
        0x7f91a7, 0xf5a5b2, 0xa5dec3, 0xedd39c, 0xaccbfa, 0xd0b7f4, 0xa0dce5, 0xf0f5fc,
    ).map { rgb(it.toLong()) },
    working = rgb(0xe5c07b),
    blocked = rgb(0xf0705f),
    done = rgb(0x76a8ff),
    connected = rgb(0x89c5aa),
    successHalo = rgba(0x89c5aa2e),
)

private val MossMac = KuddeColors(
    name = ThemeName.Moss,
    isDark = true,
    bg = rgb(0x151c19),
    chrome = rgb(0x0e1311),
    canvas = rgb(0x121815),
    popover = rgb(0x232a27),
    raised = rgb(0x2a302e),
    hover = rgba(0xffffff0e),
    selected = rgba(0xffffff17),
    border = rgba(0xffffff18),
    input = rgba(0xffffff24),
    fg = rgb(0xeeeeef),
    termFg = rgb(0xcdd7ce),
    muted = rgb(0x979a99),
    dim = rgb(0x676c6a),
    dimText = rgb(0x676c6a),
    idle = rgb(0x676c6a),
    ring = rgb(0xadafaf),
    accent = rgb(0x99b9cd),
    solid = rgb(0xeeeeef),
    solidFg = rgb(0x0f1412),
    selection = rgb(0x354a40),
    selectionFg = rgb(0xcdd7ce),
    ansi = listOf(
        0x435248, 0xdf978d, 0xa0c4a2, 0xd4bc8b, 0x99b9cd, 0xbba4c8, 0x8bbdb5, 0xcdd7ce,
        0x82968a, 0xf1afa3, 0xb8dab9, 0xe9d2a5, 0xb1d0e2, 0xd1bddc, 0xa4d6ca, 0xeff5ee,
    ).map { rgb(it.toLong()) },
    working = rgb(0xe5c07b),
    blocked = rgb(0xf0705f),
    done = rgb(0x76a8ff),
    connected = rgb(0xa0c4a2),
    successHalo = rgba(0xa0c4a22e),
)

private val AtomOneDarkMac = KuddeColors(
    name = ThemeName.AtomOneDark,
    isDark = true,
    bg = rgb(0x21252b),
    chrome = rgb(0x16191d),
    canvas = rgb(0x1c1f24),
    popover = rgb(0x2e3238),
    raised = rgb(0x35393e),
    hover = rgba(0xffffff0e),
    selected = rgba(0xffffff17),
    border = rgba(0xffffff18),
    input = rgba(0xffffff24),
    fg = rgb(0xeeeeef),
    termFg = rgb(0xabb2bf),
    muted = rgb(0x9c9ea1),
    dim = rgb(0x6f7175),
    dimText = rgb(0x6f7175),
    idle = rgb(0x6f7175),
    ring = rgb(0xb1b2b4),
    accent = rgb(0x61afef),
    solid = rgb(0xeeeeef),
    solidFg = rgb(0x181b1f),
    selection = rgb(0x323844),
    selectionFg = rgb(0xabb2bf),
    ansi = listOf(
        0x454c59, 0xe06c75, 0x98c379, 0xe5c07b, 0x61afef, 0xc678dd, 0x56b6c2, 0xabb2bf,
        0x767676, 0xe06c75, 0x98c379, 0xe5c07b, 0x61afef, 0xc678dd, 0x56b6c2, 0xabb2bf,
    ).map { rgb(it.toLong()) },
    working = rgb(0xe5c07b),
    // Needs you: ANSI red #e06c75 raised by the contrast step (design D9) to 4.5:1 on popover.
    blocked = rgb(0xe28087),
    done = rgb(0x61afef),
    connected = rgb(0x98c379),
    successHalo = rgba(0x98c3792e),
)

// accessibility.followUp: dim for text only (dim stays for rings and counts);
// paper's status colours shift 1-3% toward the text colour.
private val GraphiteAa = GraphiteMac.copy(dimText = rgb(0x8d8e90))

private val PaperAa = PaperMac.copy(
    dimText = rgb(0x6d6d70),
    working = rgb(0x956401),
    blocked = rgb(0xc73c2c),
    done = rgb(0x2e69d6),
)

fun kuddeColors(theme: ThemeName, contrast: Contrast = Contrast.Default): KuddeColors =
    when (theme) {
        ThemeName.Graphite -> if (contrast == Contrast.Mac) GraphiteMac else GraphiteAa
        ThemeName.Paper -> if (contrast == Contrast.Mac) PaperMac else PaperAa
        ThemeName.Ink -> InkMac.withContrast(contrast)
        ThemeName.Moss -> MossMac.withContrast(contrast)
        ThemeName.AtomOneDark -> AtomOneDarkMac.withContrast(contrast)
        else -> requireNotNull(GeneratedThemeColors[theme]) { "no colours for $theme" }.withContrast(contrast)
    }

/**
 * Higher text contrast on every theme but graphite and paper: dim text takes the
 * theme's own muted colour (already at 4.5:1 on chrome and popover, checked by
 * the theme tests); rings and counts keep dim, nothing else changes.
 */
private fun KuddeColors.withContrast(contrast: Contrast): KuddeColors =
    if (contrast == Contrast.Mac) this else copy(dimText = muted)

/**
 * The dim layer behind a dialog or sheet: `.scrim` in design/renders/screens.html
 * (#00000080), the same in both themes. Not in design-tokens.json, whose colours
 * come from the herdr-app presets; the renders are the contract for it.
 */
val KuddeScrim = Color(0x80000000)

/**
 * The one shadow (shadows.chip in design-tokens.json, `0 6 20 #00000066`): the
 * floating chip over the terminal. Same in both themes.
 */
val KuddeChipShadow = Shadow(radius = 20.dp, color = Color(0x66000000), offset = DpOffset(0.dp, 6.dp))
