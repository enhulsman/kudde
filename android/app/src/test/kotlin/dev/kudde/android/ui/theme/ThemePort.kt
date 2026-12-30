package dev.kudde.android.ui.theme

import kotlin.math.pow
import kotlin.math.roundToInt
import org.json.JSONObject

// Test-only port of the herdr desk app's resolve() (herdr-app src/settings.rs at
// 07ba77e, unchanged at b67715e), design D2: 64-bit floats, halves rounded up.
// The app carries no copy of this rule; it is here to prove that every colour
// recorded in design-tokens.json comes from its palette.

/** A desk-shaped palette: what a preset, a desk theme file or a Ghostty file gives. */
data class ThemePalette(
    val bg: Int,
    val fg: Int,
    val selection: Int,
    val ansi: List<Int>,
    val cursor: Int? = null,
    /** The selection text a Ghostty file names (`selection-foreground`); null when it names none. */
    val selectionFg: Int? = null,
    /** working, blocked (needs you), done; null takes ANSI 3, 1 and 4. */
    val status: List<Int>? = null,
    /** Derived values replaced by token name, as a desk theme file's `colors`. */
    val overrides: Map<String, String> = emptyMap(),
) {
    init {
        require(ansi.size == 16) { "a palette has 16 ANSI colours, not ${ansi.size}" }
    }
}

object ThemePort {
    fun isLight(bg: Int): Boolean {
        fun channel(shift: Int) = ((bg ushr shift) and 255).toDouble() / 255.0
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0) > 0.5
    }

    fun hex(rgb: Int) = "#%06x".format(rgb)

    fun parse(value: String): Int {
        require(Regex("#[0-9a-fA-F]{6}").matches(value)) { "not #rrggbb: $value" }
        return value.substring(1).toInt(16)
    }

    fun mix(a: Int, b: Int, t: Double): Int = listOf(16, 8, 0).fold(0) { result, shift ->
        val x = ((a ushr shift) and 255).toDouble()
        val y = ((b ushr shift) and 255).toDouble()
        result or ((x * (1.0 - t) + y * t).roundToInt() shl shift)
    }

    /**
     * Step 1, the desk's derivation. Desk resolve() names are mapped to their
     * token names (foreground -> fg, terminal_foreground -> termFg,
     * solid_foreground -> solidFg, blocked stays blocked); the tokens do not
     * record the desk's surface/cursor/unknown aliases. The state colours and
     * connected are returned beside the theme colours, as the tokens keep them
     * under colors.semantic.
     */
    fun derive(p: ThemePalette): Map<String, String> {
        val bg = p.bg
        val light = isLight(bg)
        val fg = if (light) 0x1b1b1e else 0xeeeeef
        val states = p.status ?: listOf(p.ansi[3], p.ansi[1], p.ansi[4])
        return mapOf(
            "bg" to hex(bg),
            "termFg" to hex(p.fg),
            "fg" to hex(fg),
            "chrome" to hex(if (light) mix(bg, 0xe8e8e2, 0.6) else mix(bg, 0, 0.32)),
            "canvas" to hex(if (light) mix(bg, 0xe8e8e2, 0.2) else mix(bg, 0, 0.16)),
            "popover" to hex(if (light) bg else mix(bg, 0xffffff, 0.06)),
            "raised" to hex(if (light) mix(bg, 0, 0.035) else mix(bg, 0xffffff, 0.09)),
            "hover" to if (light) "#0000000c" else "#ffffff0e",
            "selected" to if (light) "#00000012" else "#ffffff17",
            "border" to if (light) "#00000017" else "#ffffff18",
            "input" to if (light) "#00000026" else "#ffffff24",
            "muted" to hex(mix(bg, fg, if (light) 0.66 else 0.6)),
            "dim" to hex(mix(bg, fg, if (light) 0.46 else 0.38)),
            "idle" to hex(mix(bg, fg, 0.38)),
            "ring" to hex(mix(bg, fg, 0.7)),
            "accent" to hex(p.ansi[4]),
            "solid" to hex(fg),
            "solidFg" to hex(if (light) 0xffffff else mix(bg, 0, 0.28)),
            "selection" to hex(p.selection),
            "selectionFg" to hex(selectionText(p)),
            "working" to hex(states[0]),
            "blocked" to hex(states[1]),
            "done" to hex(states[2]),
            "connected" to hex(p.ansi[2]),
        ) + p.overrides
    }

    /**
     * The selection text (D9): the file's own, else the terminal text; where
     * that is under 4.5:1 on the selection, the background (an inversion, no new
     * colour), but only when the background reads better there.
     */
    fun selectionText(p: ThemePalette): Int {
        p.selectionFg?.let { return it }
        val text = contrast(p.fg, p.selection)
        return if (text < 4.5 && contrast(p.bg, p.selection) > text) p.bg else p.fg
    }

    /** Colours kept under colors.semantic, not in colors.themes. */
    val SEMANTIC = setOf("working", "blocked", "done", "connected")

    /** A palette recorded under colors.palettes in the desk's own shape. */
    fun fromTokens(json: JSONObject): ThemePalette {
        val ansi = json.getJSONArray("ansi")
        val status = json.optJSONObject("status")
        val overrides = json.optJSONObject("overrides")
        return ThemePalette(
            bg = parse(json.getString("background")),
            fg = parse(json.getString("foreground")),
            selection = parse(json.getString("selection")),
            ansi = (0 until ansi.length()).map { parse(ansi.getString(it)) },
            cursor = json.optString("cursor", "").takeIf { it.isNotEmpty() }?.let(::parse),
            status = status?.let { s -> listOf("working", "blocked", "done").map { parse(s.getString(it)) } },
            overrides = overrides?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap(),
        )
    }

    /** A colour under its line: [colour] on [surface] measures [ratio]. */
    data class Failure(val colour: String, val surface: String, val ratio: Double)

    /**
     * The fixed rule's output: [colours] as [derive] names them after the
     * contrast step, [raisedFrom] each raised colour's step-1 value, [refused]
     * every reading colour under 4.5:1 (an empty list means the palette is kept).
     */
    data class RuleResult(
        val colours: Map<String, String>,
        val raisedFrom: Map<String, String>,
        val refused: List<Failure>,
    )

    /** D9 step 2: each colour, the surfaces it is read on, and its line. */
    val CONTRAST_STEP: List<Triple<String, List<String>, Double>> = listOf(
        Triple("muted", listOf("chrome", "popover"), 4.5),
        Triple("blocked", listOf("popover"), 4.5),
        Triple("accent", listOf("chrome", "popover"), 3.0),
        Triple("working", listOf("chrome", "popover"), 3.0),
        Triple("done", listOf("chrome", "popover"), 3.0),
        Triple("connected", listOf("chrome", "popover"), 3.0),
    )

    /** D9 step 3: the reading colours the rule never changes, at 4.5:1. */
    val REFUSAL: List<Pair<String, String>> = listOf(
        "fg" to "chrome", "fg" to "canvas", "fg" to "popover", "fg" to "raised", "termFg" to "bg",
    )

    /**
     * The fixed rule (D9), the same for every theme: (1) [derive]; (2) a colour
     * under its line on any of its surfaces is mixed toward the text colour at
     * t = 0.05, 0.10, ... and the first t that meets the line on all of them is
     * kept; (3) a reading colour under 4.5:1 refuses the palette. Terminal
     * colours (background, terminal text, selection, ANSI) are never changed.
     */
    fun rule(p: ThemePalette): RuleResult {
        val colours = derive(p).toMutableMap()
        val raisedFrom = linkedMapOf<String, String>()
        val text = parse(colours.getValue("fg"))
        for ((key, surfaces, line) in CONTRAST_STEP) {
            val original = parse(colours.getValue(key))
            val on = surfaces.map { parse(colours.getValue(it)) }
            fun meets(c: Int) = on.all { contrast(c, it) >= line }
            if (meets(original)) continue
            // Ends at t = 1 at the latest: the text colour, which step 3 requires to pass.
            val k = (1..20).firstOrNull { meets(mix(original, text, it / 20.0)) } ?: 20
            colours[key] = hex(mix(original, text, k / 20.0))
            raisedFrom[key] = hex(original)
        }
        val refused = REFUSAL.mapNotNull { (colour, surface) ->
            val r = contrast(parse(colours.getValue(colour)), parse(colours.getValue(surface)))
            if (r < 4.5) Failure(colour, surface, r) else null
        }
        return RuleResult(colours, raisedFrom, refused)
    }

    /** A display name as a token name: lowercase, hyphens for spaces, accents dropped ("Rosé Pine" -> "rose-pine"). */
    fun tokenName(label: String): String =
        java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .trim()
            .replace(Regex("\\s+"), "-")

    /** D9 "Duplicates": the same token name, or the same background, terminal text and 16 ANSI colours. */
    fun isDuplicate(label: String, p: ThemePalette, offered: Map<String, ThemePalette>): Boolean =
        tokenName(label) in offered.keys ||
            offered.values.any { it.bg == p.bg && it.fg == p.fg && it.ansi == p.ansi }

    // WCAG 2.2 relative luminance and contrast ratio (sRGB linearised).
    fun luminance(rgb: Int): Double {
        fun lin(shift: Int): Double {
            val v = ((rgb ushr shift) and 255) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(16) + 0.7152 * lin(8) + 0.0722 * lin(0)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
