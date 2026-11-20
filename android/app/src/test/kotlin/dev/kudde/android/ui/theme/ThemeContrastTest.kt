package dev.kudde.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.kudde.android.testing.KuddeTestRunner
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Higher text contrast works on every theme": graphite and paper keep their
 * recorded replacements; every other theme draws dim text in its own muted
 * colour, which must reach 4.5:1 on chrome and popover. Nothing else changes.
 */
@RunWith(KuddeTestRunner::class)
class ThemeContrastTest {
    private val tokens by lazy { JSONObject(File(requireNotNull(System.getProperty("kudde.designTokens"))).readText()) }

    /** Every theme but graphite and paper, whose replacements are recorded. */
    private val newThemes = ThemeName.entries - listOf(ThemeName.Graphite, ThemeName.Paper)

    private fun rgb(c: Color) = c.toArgb() and 0xffffff

    private fun ratio(a: Color, b: Color) = ThemePort.contrast(rgb(a), rgb(b))

    private fun rounded(r: Double) = BigDecimal(r).setScale(2, RoundingMode.HALF_UP).toDouble()

    @Test
    fun mutedReachesTextContrastOnChromeAndPopover() {
        for (name in newThemes) {
            val c = kuddeColors(name, Contrast.Aa)
            for ((surface, colour) in listOf("chrome" to c.chrome, "popover" to c.popover)) {
                val r = ratio(c.muted, colour)
                assertTrue("${name.tokenKey}: muted on $surface is %.2f:1".format(r), r >= 4.5)
            }
        }
    }

    @Test
    fun higherTextContrastDrawsDimTextInTheMutedColourAndNothingElse() {
        for (name in newThemes) {
            val mac = kuddeColors(name, Contrast.Mac)
            val aa = kuddeColors(name, Contrast.Aa)
            assertEquals("${name.tokenKey} dim text", mac.muted, aa.dimText)
            assertEquals("${name.tokenKey}: only dim text differs", mac.copy(dimText = mac.muted), aa)
            // Rings and counts keep dim.
            assertEquals(mac.dim, aa.dim)
            assertEquals("${name.tokenKey}: Like the Mac draws dim text in dim", mac.dim, mac.dimText)
        }
    }

    // Scenario "Higher contrast in graphite is unchanged", and paper's recorded
    // replacements.
    @Test
    fun graphiteAndPaperKeepTheirRecordedReplacements() {
        assertEquals(Color(0xFF8D8E90), kuddeColors(ThemeName.Graphite, Contrast.Aa).dimText)
        assertEquals(kuddeColors(ThemeName.Graphite).copy(dimText = Color(0xFF8D8E90)), kuddeColors(ThemeName.Graphite, Contrast.Aa))
        val paper = kuddeColors(ThemeName.Paper, Contrast.Aa)
        assertEquals(Color(0xFF6D6D70), paper.dimText)
        assertEquals(Color(0xFF956401), paper.working)
        assertEquals(Color(0xFFC73C2C), paper.blocked)
        assertEquals(Color(0xFF2E69D6), paper.done)
    }

    // --- "Every theme meets the contrast lines" (task 6.5) ---

    /** Each checked pair: colour, surface, line. */
    private val lines = listOf(
        Triple("fg", "chrome", 4.5), Triple("fg", "canvas", 4.5), Triple("fg", "popover", 4.5), Triple("fg", "raised", 4.5),
        Triple("termFg", "bg", 4.5), Triple("muted", "chrome", 4.5), Triple("muted", "popover", 4.5),
        Triple("blocked", "popover", 4.5), Triple("solidFg", "solid", 4.5),
    ) + listOf("accent", "working", "done", "connected").flatMap { c ->
        listOf(Triple(c, "chrome", 3.0), Triple(c, "popover", 3.0))
    }

    /** Recorded, not checked: dim text, the state colours as small section headers, the selection text. */
    private val recordedOnly = listOf(
        "dim" to "chrome", "dim" to "popover", "blocked" to "chrome", "selectionFg" to "selection",
    )

    private fun key(colour: String, surface: String) = colour + "On" + surface.replaceFirstChar { it.uppercase() }

    /** A theme's recorded colours by token name, the state colours from colors.semantic. */
    private fun recorded(colors: JSONObject, name: String): Map<String, Int> {
        val theme = colors.getJSONObject("themes").getJSONObject(name)
        val semantic = colors.getJSONObject("semantic")
        val out = mutableMapOf<String, Int>()
        for (k in theme.keys()) {
            val v = theme.get(k)
            if (v is String && Regex("#[0-9a-f]{6}").matches(v)) out[k] = ThemePort.parse(v)
        }
        for (k in listOf("working", "blocked", "done", "connected")) {
            out[k] = ThemePort.parse(semantic.getJSONObject(k).getString(name))
        }
        return out
    }

    private fun label(colors: JSONObject, name: String) =
        colors.getJSONObject("palettes").optJSONObject(name)?.optString("label", "")?.takeIf { it.isNotEmpty() } ?: name

    /** "<label>: <colour> on <surface> is 4.21:1, under 4.5:1" for every line a recorded theme misses. */
    private fun misses(colors: JSONObject): List<String> = colors.getJSONObject("themes").keys().asSequence().flatMap { name ->
        val c = recorded(colors, name)
        lines.mapNotNull { (colour, surface, line) ->
            val r = ThemePort.contrast(c.getValue(colour), c.getValue(surface))
            if (r < line) "${label(colors, name)}: $colour on $surface is %.2f:1, under $line:1".format(r) else null
        }
    }.toList()

    // Scenario "Every theme on offer passes".
    @Test
    fun everyRecordedThemeMeetsEveryLine() {
        val colors = tokens.getJSONObject("colors")
        assertEquals(emptyList<String>(), misses(colors))
        assertEquals(ThemeName.entries.map { it.tokenKey }, colors.getJSONObject("themes").keys().asSequence().toList())
    }

    // Scenario "A recorded colour edited below its line".
    @Test
    fun aColourEditedBelowItsLineNamesTheThemeThePairAndTheRatio() {
        val colors = JSONObject(tokens.getJSONObject("colors").toString())
        val night = colors.getJSONObject("themes").getJSONObject("tokyo-night")
        val muted = ThemePort.parse(night.getString("muted"))
        val popover = ThemePort.parse(night.getString("popover"))
        val faint = (0..100).map { ThemePort.mix(muted, popover, it / 100.0) }
            .first { ThemePort.contrast(it, popover) < 4.25 }
        assertEquals("4.2", "%.1f".format(ThemePort.contrast(faint, popover)))
        night.put("muted", ThemePort.hex(faint))
        val found = misses(colors)
        assertTrue(found.toString(), found.any { it.startsWith("Tokyo Night: muted on popover is 4.2") })
    }

    // Scenario "Dim text stays a recorded exception".
    @Test
    fun dimTextIsRecordedNotChecked() {
        val colors = JSONObject(tokens.getJSONObject("colors").toString())
        val moss = colors.getJSONObject("themes").getJSONObject("moss")
        val popover = ThemePort.parse(moss.getString("popover"))
        val faint = (0..100).map { ThemePort.mix(0xeeeeef, popover, it / 100.0) }.first { ThemePort.contrast(it, popover) < 2.95 }
        moss.put("dim", ThemePort.hex(faint))
        assertEquals(emptyList<String>(), misses(colors))
        val checked = tokens.getJSONObject("accessibility").getJSONObject("checked")
        assertTrue(checked.getJSONObject("graphite").getDouble("dimOnPopover") < 4.5)
    }

    // The figures in accessibility.checked are the recorded colours' ratios,
    // for every pair of every theme.
    @Test
    fun everyPairOfEveryThemeIsRecorded() {
        val colors = tokens.getJSONObject("colors")
        val checked = tokens.getJSONObject("accessibility").getJSONObject("checked")
        assertEquals(colors.getJSONObject("themes").keys().asSequence().toSet(), checked.keys().asSequence().toSet())
        for (name in colors.getJSONObject("themes").keys()) {
            val c = recorded(colors, name)
            val figures = checked.getJSONObject(name)
            val pairs = lines.map { it.first to it.second } + recordedOnly
            assertEquals(name, pairs.map { key(it.first, it.second) }.toSet(), figures.keys().asSequence().toSet())
            for ((colour, surface) in pairs) {
                val expected = rounded(ThemePort.contrast(c.getValue(colour), c.getValue(surface)))
                assertEquals("$name.${key(colour, surface)}", expected, figures.getDouble(key(colour, surface)), 0.0)
            }
        }
    }

    @Test
    fun theMutedRatiosAreRecorded() {
        val checked = tokens.getJSONObject("accessibility").getJSONObject("checked")
        for (name in newThemes) {
            val c = kuddeColors(name)
            val recorded = checked.getJSONObject(name.tokenKey)
            assertEquals("${name.tokenKey}.mutedOnChrome", rounded(ratio(c.muted, c.chrome)), recorded.getDouble("mutedOnChrome"), 0.0)
            assertEquals("${name.tokenKey}.mutedOnPopover", rounded(ratio(c.muted, c.popover)), recorded.getDouble("mutedOnPopover"), 0.0)
        }
    }
}
