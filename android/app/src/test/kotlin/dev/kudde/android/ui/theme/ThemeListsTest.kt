package dev.kudde.android.ui.theme

import dev.kudde.android.testing.KuddeTestRunner
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Task 6.8: the Theme screen's lists hold exactly the themes the owner signed
// off (colors.signedOff in design-tokens.json, task 6.7), in the fixed order
// (design D3): the desk's first, then the second step's as the owner listed them.
@RunWith(KuddeTestRunner::class)
class ThemeListsTest {
    private val tokens: JSONObject by lazy {
        val path = System.getProperty("kudde.designTokens")
        assertNotNull("the build passes kudde.designTokens", path)
        JSONObject(File(path!!).readText())
    }

    private val signedOff: Set<String> by lazy {
        tokens.getJSONObject("colors").getJSONObject("signedOff").keys().asSequence().toSet()
    }

    @Test
    fun theOfferedThemesAreExactlyTheSignedOffOnes() {
        assertEquals(signedOff, OfferedThemes.map { it.tokenKey }.toSet())
        assertEquals(signedOff, SignedOffThemeKeys)
        // In the fixed order, whatever order the record lists them in.
        assertEquals(ThemeName.entries.filter { it.tokenKey in signedOff }, OfferedThemes)
    }

    // Scenario "The lists after the second step".
    @Test
    fun theListsAfterTheSecondStep() {
        val lists = themeLists(OfferedThemes)
        assertEquals(
            listOf(
                "graphite", "ink", "moss", "atom-one-dark", "Ghostty Default", "Catppuccin Mocha", "Tokyo Night",
                "Dracula", "Gruvbox Dark", "Nord", "Rosé Pine", "Kanagawa Wave", "Solarized Dark",
            ),
            lists.dark.map { it.label },
        )
        assertEquals(
            listOf("paper", "Catppuccin Latte", "GitHub Light Default", "Rosé Pine Dawn", "Tokyo Night Day", "Atom One Light"),
            lists.light.map { it.label },
        )
        // Solarized Light is refused by the rule and Atom One Dark is the desk's atom-one-dark.
        assertFalse(OfferedThemes.any { it.label == "Solarized Light" || it.label == "Atom One Dark" })
    }

    // Scenario "A palette not signed off".
    @Test
    fun aThemeNotSignedOffIsNotOffered() {
        val offered = offeredThemes(signedOff - "gruvbox-dark")
        assertFalse(ThemeName.GruvboxDark in offered)
        assertEquals(OfferedThemes - ThemeName.GruvboxDark, offered)
        assertFalse(ThemeName.GruvboxDark in themeLists(offered).dark)
        // A record naming a theme this version does not have offers nothing extra.
        assertEquals(OfferedThemes, offeredThemes(signedOff + "solarized-light"))
    }

    // The line under the lists: the first step's while only the desk's themes are on offer.
    @Test
    fun theLineUnderTheListsFollowsTheSecondStep() {
        assertFalse(isSecondStep(DeskThemes))
        assertTrue(isSecondStep(OfferedThemes))
    }
}
