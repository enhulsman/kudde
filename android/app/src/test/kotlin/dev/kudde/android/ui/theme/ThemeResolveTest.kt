package dev.kudde.android.ui.theme

import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.theme.ThemePort.hex
import dev.kudde.android.ui.theme.ThemePort.isLight
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The port of the desk's derivation ([ThemePort], D2) against design-tokens.json:
 * every recorded theme colour must come out of its recorded palette.
 */
@RunWith(KuddeTestRunner::class)
class ThemeResolveTest {
    private val colors by lazy {
        JSONObject(File(requireNotNull(System.getProperty("kudde.designTokens"))).readText()).getJSONObject("colors")
    }

    private val root by lazy { File(requireNotNull(System.getProperty("kudde.designTokens"))).parentFile }

    private val deskThemes = listOf("graphite", "ink", "moss", "atom-one-dark", "paper")

    /** The second step's palettes in the owner's order (D9), Solarized Light out by decision 8. */
    private val secondStep = listOf(
        "Ghostty Default", "Catppuccin Mocha", "Tokyo Night", "Dracula", "Gruvbox Dark", "Nord", "Rosé Pine",
        "Kanagawa Wave", "Solarized Dark", "Catppuccin Latte", "GitHub Light Default", "Rosé Pine Dawn",
        "Tokyo Night Day", "Atom One Light",
    )

    @Test
    fun graphiteReproducesEveryRecordedColour() = assertRecorded("graphite")

    @Test
    fun paperReproducesEveryRecordedColour() = assertRecorded("paper")

    @Test
    fun inkMossAndAtomOneDarkReproduceEveryRecordedColour() {
        for (name in listOf("ink", "moss", "atom-one-dark")) assertRecorded(name)
    }

    // Task 6.4: every second-step theme read from its file in design/themes.
    @Test
    fun everySecondStepThemeReproducesEveryRecordedColour() {
        for (label in secondStep) assertRecorded(ThemePort.tokenName(label))
    }

    @Test
    fun everyRecordedThemeComesFromItsPaletteByTheRule() {
        for (name in colors.getJSONObject("themes").keys()) assertRecorded(name)
    }

    @Test
    fun theSecondStepIsRecordedAfterTheDesksInTheOwnersOrderWithItsLabels() {
        val recorded = colors.getJSONObject("themes").keys().asSequence().toList()
        assertEquals(deskThemes + secondStep.map { ThemePort.tokenName(it) }, recorded)
        val palettes = colors.getJSONObject("palettes")
        for (label in secondStep) {
            val name = ThemePort.tokenName(label)
            assertEquals(label, palettes.getJSONObject(name).getString("label"))
            assertEquals("design/themes/$name", palettes.getJSONObject(name).getString("file"))
        }
        assertFalse("Solarized Light is out (decision 8)", palettes.has("solarized-light"))
        assertFalse("Atom One Dark is the desk's atom-one-dark", recorded.contains("atom-one-dark-2"))
    }

    // design/themes holds exactly the recorded palettes' files.
    @Test
    fun theThemeFilesAreExactlyTheRecordedOnes() {
        val files = File(root, "design/themes").list()!!.toSet()
        assertEquals(secondStep.map { ThemePort.tokenName(it) }.toSet(), files)
        for (name in files) GhosttyThemeFile.parse(File(root, "design/themes/$name"))
    }

    // Scenario "Every theme on offer passes" for step 3, and "A duplicate of a
    // desk theme": no recorded theme is refused or repeats one before it.
    @Test
    fun noRecordedThemeIsRefusedOrADuplicate() {
        val seen = linkedMapOf<String, ThemePalette>()
        val palettes = colors.getJSONObject("palettes")
        for (name in colors.getJSONObject("themes").keys()) {
            val p = palette(name)
            assertEquals(name, emptyList<ThemePort.Failure>(), ThemePort.rule(p).refused)
            val label = palettes.getJSONObject(name).optString("label", name)
            assertFalse("$name repeats a theme", ThemePort.isDuplicate(label, p, seen))
            seen[name] = p
        }
    }

    // "A palette ships with a checked licence": the four source fields.
    @Test
    fun everySecondStepPaletteNamesItsFourSourceFields() {
        assertEquals(emptyList<String>(), missingSource(colors))
    }

    // Scenario "A palette without a recorded licence".
    @Test
    fun aPaletteWithoutItsLicenceIsNamed() {
        val edited = JSONObject(colors.toString())
        edited.getJSONObject("palettes").getJSONObject("nord").getJSONObject("source").remove("licence")
        assertEquals(listOf("nord"), missingSource(edited))
        val blank = JSONObject(colors.toString())
        blank.getJSONObject("palettes").getJSONObject("dracula").getJSONObject("source").put("upstreamLicence", " ")
        assertEquals(listOf("dracula"), missingSource(blank))
    }

    /** Second-step palettes (those read from a file) whose source lacks a field. */
    private fun missingSource(colors: JSONObject): List<String> {
        val palettes = colors.getJSONObject("palettes")
        return palettes.keys().asSequence().filter { palettes.get(it) is JSONObject && palettes.getJSONObject(it).has("file") }
            .filter { name ->
                val source = palettes.getJSONObject(name).optJSONObject("source")
                source == null || listOf("url", "commit", "licence", "upstream", "upstreamLicence")
                    .any { source.optString(it, "").isBlank() } ||
                    !source.getString("url").contains(source.getString("commit"))
            }.toList()
    }

    @Test
    fun theDeskThemesAreRecordedInTheDesksOrder() {
        val recorded = colors.getJSONObject("themes").keys().asSequence().toList()
        assertEquals(deskThemes, recorded.filter { it in deskThemes })
        for (name in deskThemes) {
            val source = colors.getJSONObject("palettes").getJSONObject(name).getJSONObject("source")
            assertEquals("$name repository", "https://github.com/herdrdev/herdr-app", source.getString("repository"))
            assertTrue("$name commit", Regex("[0-9a-f]{40}").matches(source.getString("commit")))
            assertTrue("$name file", source.getString("file").isNotBlank())
        }
    }

    // The signed-off themes' palettes in the tokens are the desk presets, held
    // here as independent inputs.
    @Test
    fun theRecordedGraphiteAndPaperPalettesAreTheDesks() {
        assertEquals(graphite, palette("graphite"))
        assertEquals(paper, palette("paper"))
    }

    // Scenario "ink is derived".
    @Test
    fun inkIsDerived() {
        val derived = ThemePort.derive(palette("ink"))
        assertEquals("#111720", derived["bg"])
        assertEquals("#0c1016", derived["chrome"])
        assertEquals("#0e131b", derived["canvas"])
        assertEquals("#1f252d", derived["popover"])
        val ink = colors.getJSONObject("themes").getJSONObject("ink")
        assertEquals("#0c1016", ink.getString("chrome"))
        assertEquals("#0e131b", ink.getString("canvas"))
        assertEquals("#1f252d", ink.getString("popover"))
    }

    // Scenario "A theme file without state colours": the first step takes ANSI
    // yellow, red and blue; the record holds that value or that value raised.
    @Test
    fun atomOneDarkTakesItsStateColoursFromAnsi() {
        val p = palette("atom-one-dark")
        assertEquals(null, p.status)
        val derived = ThemePort.derive(p)
        assertEquals("#e5c07b", derived["working"])
        assertEquals("#e06c75", derived["blocked"])
        assertEquals("#61afef", derived["done"])
        val semantic = colors.getJSONObject("semantic")
        val raisedFrom = colors.getJSONObject("themes").getJSONObject("atom-one-dark").optJSONObject("raisedFrom")
        for ((state, value) in listOf("working" to "#e5c07b", "blocked" to "#e06c75", "done" to "#61afef")) {
            val recorded = semantic.getJSONObject(state).getString("atom-one-dark")
            val from = raisedFrom?.optString(state, "")?.takeIf { it.isNotEmpty() }
            assertEquals("atom-one-dark.$state", value, from ?: recorded)
        }
    }

    // Scenario "A value edited by hand": a recorded moss colour changed without
    // its palette fails and is named.
    @Test
    fun aRecordedColourEditedByHandIsNamed() {
        val edited = JSONObject(colors.toString())
        edited.getJSONObject("themes").getJSONObject("moss").put("muted", "#123456")
        assertEquals(listOf("moss.muted"), mismatches("moss", edited).map { it.substringBefore(':') })
        val editedState = JSONObject(colors.toString())
        editedState.getJSONObject("semantic").getJSONObject("done").put("moss", "#123456")
        assertEquals(listOf("moss.done"), mismatches("moss", editedState).map { it.substringBefore(':') })
    }

    // --- The contrast step and the refusal (D9 steps 2 and 3) ---

    private val draculaLike = ThemePalette(
        bg = 0x282a36, fg = 0xf8f8f2, selection = 0x44475a,
        ansi = listOf(
            0x21222c, 0xff5555, 0x50fa7b, 0xf1fa8c, 0xbd93f9, 0xff79c6, 0x8be9fd, 0xf8f8f2,
            0x6272a4, 0xff6e6e, 0x69ff94, 0xffffa5, 0xd6acff, 0xff92df, 0xa4ffff, 0xffffff,
        ),
    )

    // Scenario "The contrast step leaves the signed-off themes alone".
    @Test
    fun theContrastStepRaisesNothingInGraphiteAndPaper() {
        for (p in listOf(graphite, paper)) {
            val result = ThemePort.rule(p)
            assertEquals(emptyMap<String, String>(), result.raisedFrom)
            assertEquals(ThemePort.derive(p), result.colours)
            assertEquals(emptyList<ThemePort.Failure>(), result.refused)
        }
    }

    // Scenario "Surfaces from a dark terminal palette".
    @Test
    fun surfacesFromADarkTerminalPalette() {
        val c = ThemePort.rule(draculaLike).colours
        assertEquals("#1b1d25", c["chrome"])
        assertEquals("#22232d", c["canvas"])
        assertEquals("#353742", c["popover"])
        assertEquals("#9fa0a5", c["muted"])
    }

    // Scenario "Accent and states from the ANSI colours" (before the step).
    @Test
    fun accentAndStatesComeFromTheAnsiColours() {
        val c = ThemePort.derive(draculaLike)
        assertEquals("#bd93f9", c["accent"])
        assertEquals("#bd93f9", c["done"])
        assertEquals("#f1fa8c", c["working"])
        assertEquals("#ff5555", c["blocked"])
        assertEquals("#50fa7b", c["connected"])
    }

    // Scenario "Needs you raised to its line".
    @Test
    fun needsYouIsRaisedToItsLine() {
        assertTrue(ThemePort.contrast(0xff5555, 0x353742) < 4.5)
        val result = ThemePort.rule(draculaLike)
        assertEquals("#fb7b7c", result.colours["blocked"])
        assertEquals(hex(ThemePort.mix(0xff5555, 0xeeeeef, 0.25)), result.colours["blocked"])
        assertEquals("#ff5555", result.raisedFrom["blocked"])
    }

    // t is the first multiple of 0.05 that meets the line on every surface.
    @Test
    fun theStepIsTheFirstMultipleOfFivePercentThatMeetsEverySurface() {
        val c = ThemePort.derive(draculaLike)
        val popover = ThemePort.parse(c.getValue("popover"))
        fun at(k: Int) = ThemePort.mix(0xff5555, 0xeeeeef, k / 20.0)
        for (k in 1..4) assertTrue("t=${k * 5}%", ThemePort.contrast(at(k), popover) < 4.5)
        assertTrue(ThemePort.contrast(at(5), popover) >= 4.5)
        // A colour checked against two surfaces must meet both.
        val dark = ThemePalette(
            bg = 0x101010, fg = 0xcccccc, selection = 0x333333,
            ansi = List(16) { 0x777777 }.toMutableList().also { it[4] = 0x2233cc },
        )
        val result = ThemePort.rule(dark)
        val colours = result.colours
        val accent = ThemePort.parse(colours.getValue("accent"))
        val surfaces = listOf("chrome", "popover").map { ThemePort.parse(colours.getValue(it)) }
        assertTrue(surfaces.all { ThemePort.contrast(accent, it) >= 3.0 })
        val k = (1..20).first { ThemePort.mix(0x2233cc, 0xeeeeef, it / 20.0) == accent }
        val before = ThemePort.mix(0x2233cc, 0xeeeeef, (k - 1) / 20.0)
        assertTrue(k == 1 || surfaces.any { ThemePort.contrast(before, it) < 3.0 })
        assertEquals("#2233cc", result.raisedFrom["accent"])
    }

    // Scenario "Terminal text too faint": refused, listed, terminal colours kept.
    @Test
    fun aPaletteWhoseTerminalTextIsTooFaintIsRefused() {
        val solarizedLight = ThemePalette(
            bg = 0xfdf6e3, fg = 0x657b83, selection = 0xeee8d5,
            ansi = listOf(
                0x073642, 0xdc322f, 0x859900, 0xb58900, 0x268bd2, 0xd33682, 0x2aa198, 0xeee8d5,
                0x002b36, 0xcb4b16, 0x586e75, 0x657b83, 0x839496, 0x6c71c4, 0x93a1a1, 0xfdf6e3,
            ),
        )
        val result = ThemePort.rule(solarizedLight)
        assertEquals(listOf("termFg on bg"), result.refused.map { "${it.colour} on ${it.surface}" })
        assertEquals(4.13, result.refused.single().ratio, 0.005)
        assertEquals("#657b83", result.colours["termFg"])
        assertEquals("#fdf6e3", result.colours["bg"])
    }

    @Test
    fun textUnderItsLineOnASurfaceIsRefused() {
        // A mid-grey background: text #eeeeef on its raised surface is under 4.5:1.
        val grey = ThemePalette(bg = 0x6a6a6a, fg = 0xffffff, selection = 0x333333, ansi = List(16) { 0xffffff })
        val refused = ThemePort.rule(grey).refused.map { "${it.colour} on ${it.surface}" }
        assertTrue(refused.toString(), refused.contains("fg on raised"))
        assertTrue(refused.toString(), refused.contains("fg on popover"))
    }

    @Test
    fun terminalColoursNeverChange() {
        for (p in listOf(draculaLike, graphite, paper, palette("atom-one-dark"))) {
            val c = ThemePort.rule(p).colours
            assertEquals(hex(p.bg), c["bg"])
            assertEquals(hex(p.fg), c["termFg"])
            assertEquals(hex(p.selection), c["selection"])
        }
        // The rule hands back no ANSI colours: they are the palette's, as given.
        assertTrue(ThemePort.rule(draculaLike).colours.keys.none { it.startsWith("ansi") })
    }

    // --- Selection text (D9): the file's selection-foreground, else the
    // terminal text, inverted to the background where that text is under
    // 4.5:1 on the selection and the background reads better. ---

    @Test
    fun aFilesSelectionForegroundIsTheSelectionText() {
        val ghostty = palette("ghostty-default")
        assertEquals(0xffffff, ghostty.selection)
        assertEquals(0xffffff, ghostty.fg)
        assertEquals(0x282c34, ghostty.selectionFg)
        assertEquals("#282c34", ThemePort.rule(ghostty).colours["selectionFg"])
    }

    @Test
    fun withoutSelectionForegroundFaintTextIsInvertedToTheBackground() {
        // Ghostty Default's colours without its selection-foreground line: white on white.
        val white = ThemePalette(bg = 0x282c34, fg = 0xffffff, selection = 0xffffff, ansi = List(16) { 0x808080 })
        assertEquals("#282c34", ThemePort.rule(white).colours["selectionFg"])
        // Readable terminal text stays as it is.
        assertEquals("#f8f8f2", ThemePort.rule(draculaLike).colours["selectionFg"])
        for (name in deskThemes) {
            val p = palette(name)
            assertEquals(name, hex(p.fg), ThemePort.rule(p).colours["selectionFg"])
        }
    }

    // Inverting never makes it worse: Solarized Dark's background is darker
    // still on its selection, so its terminal text stays (4.11:1, recorded).
    @Test
    fun theBackgroundIsOnlyTakenWhereItReadsBetter() {
        val solarized = palette("solarized-dark")
        assertEquals(null, solarized.selectionFg)
        assertTrue(ThemePort.contrast(solarized.fg, solarized.selection) < 4.5)
        assertTrue(ThemePort.contrast(solarized.bg, solarized.selection) < ThemePort.contrast(solarized.fg, solarized.selection))
        assertEquals("#839496", ThemePort.rule(solarized).colours["selectionFg"])
    }

    // Scenario "A duplicate of a desk theme": by name or by colours.
    @Test
    fun aDuplicateByNameOrByColoursIsNotAdded() {
        val offered = deskThemes.associateWith { palette(it) }
        val atom = palette("atom-one-dark")
        assertTrue(ThemePort.isDuplicate("Atom One Dark", draculaLike, offered))
        assertTrue(ThemePort.isDuplicate("Atom Copy", atom.copy(selection = 0x123456, cursor = null), offered))
        assertFalse(ThemePort.isDuplicate("Dracula", draculaLike, offered))
        assertFalse(
            ThemePort.isDuplicate("Atom Copy", atom.copy(ansi = atom.ansi.toMutableList().also { it[0] = 0x000000 }), offered),
        )
        assertEquals("tokyo-night-day", ThemePort.tokenName("Tokyo Night Day"))
    }

    @Test
    fun lightMeansWeightedBackgroundLuminanceStrictlyAboveOneHalf() {
        assertFalse(isLight(0x000000))
        assertTrue(isLight(0xffffff))
        assertFalse(isLight(0x7f7f7f))
        assertTrue(isLight(0x808080))
        assertFalse(isLight(0x2f8fd3)) // Weighted luminance is exactly 0.5.
        assertFalse(isLight(0xff0000))
        assertTrue(isLight(0x00ff00))
        assertFalse(isLight(graphite.bg))
        assertTrue(isLight(paper.bg))
        for (name in listOf("ink", "moss", "atom-one-dark")) assertFalse(name, isLight(palette(name).bg))
    }

    private fun palette(name: String): ThemePalette = palette(name, colors)

    /** A desk palette from the tokens, a second-step one from its Ghostty file. */
    private fun palette(name: String, colors: JSONObject): ThemePalette {
        val json = colors.getJSONObject("palettes").getJSONObject(name)
        return if (json.has("file")) GhosttyThemeFile.parse(File(root, json.getString("file"))) else ThemePort.fromTokens(json)
    }

    private fun assertRecorded(name: String) {
        val found = mismatches(name, colors)
        assertTrue(found.joinToString("\n"), found.isEmpty())
    }

    /** "<theme>.<key>: recorded X, derived Y" for every recorded colour that differs. */
    private fun mismatches(name: String, colors: JSONObject): List<String> {
        val p = palette(name, colors)
        val result = ThemePort.rule(p)
        val derived = result.colours
        val recorded = colors.getJSONObject("themes").getJSONObject(name)
        val out = mutableListOf<String>()
        fun check(key: String, value: String?, expected: String) {
            if (value != expected) out += "$name.$key: recorded $value, derived $expected"
        }
        val themeKeys = derived.keys - ThemePort.SEMANTIC
        val extra = recorded.keys().asSequence().toSet() - themeKeys - setOf("mode", "ansi", "raisedFrom", "successHalo")
        if (extra.isNotEmpty()) out += "$name: recorded keys the port does not derive: $extra"
        check("mode", recorded.optString("mode"), if (isLight(p.bg)) "light" else "dark")
        for (key in themeKeys) check(key, recorded.optString(key, null), derived.getValue(key))
        check("successHalo", recorded.optString("successHalo", null), derived.getValue("connected") + "2e")
        val ansi = recorded.getJSONArray("ansi")
        if (ansi.length() != 16) out += "$name.ansi: ${ansi.length()} entries"
        p.ansi.forEachIndexed { i, value -> check("ansi[$i]", ansi.optString(i), hex(value)) }
        val semantic = colors.getJSONObject("semantic")
        for (key in ThemePort.SEMANTIC) check(key, semantic.getJSONObject(key).optString(name, null), derived.getValue(key))
        check("idle", semantic.getJSONObject("idle").optString(name, null), derived.getValue("idle"))
        // Each raised colour keeps the palette's own value beside it, and only those.
        val raised = recorded.optJSONObject("raisedFrom")
        val recordedRaised = raised?.keys()?.asSequence()?.associateWith { raised.getString(it) } ?: emptyMap()
        if (recordedRaised != result.raisedFrom) out += "$name.raisedFrom: recorded $recordedRaised, derived ${result.raisedFrom}"
        return out
    }

    // Independent palette inputs, copied from the two approved desk presets.
    private val graphite = ThemePalette(
        bg = 0x17191d, fg = 0xd2d4d9, selection = 0x394454,
        ansi = listOf(
            0x45484f, 0xdc8c95, 0xa6bd91, 0xd8be87, 0x96b2d7, 0xb5a2ce, 0x8cbdc3, 0xd2d4d9,
            0x818793, 0xf0a5ad, 0xbad5a2, 0xead2a1, 0xb0cbef, 0xcbb7e6, 0xa4d5db, 0xf0f0f2,
        ),
        status = listOf(0xe5c07b, 0xf0705f, 0x76a8ff),
    )
    private val paper = ThemePalette(
        bg = 0xffffff, fg = 0x25272c, selection = 0xcfdcf5, cursor = 0x25272c,
        ansi = listOf(
            0x25272c, 0xc62a2a, 0x1a7f37, 0x8f5d00, 0x1f62d0, 0x7a45c8, 0x0f6f74, 0x5f6068,
            0x7b7e87, 0xd1242f, 0x1f883d, 0x9a6700, 0x0969da, 0x8250df, 0x1b7c83, 0x111214,
        ),
        status = listOf(0x9a6700, 0xc93c2c, 0x2f6fe4),
    )
}
