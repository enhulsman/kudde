package dev.kudde.android.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// The test parser for Ghostty theme files (design D9, "A terminal palette
// becomes a theme by one fixed rule"): seven keys map onto the desk's palette
// shape; anything missing, unknown or not #rrggbb is refused and named.
class GhosttyThemeFileTest {
    private val ansi = listOf(
        "#21222c", "#ff5555", "#50fa7b", "#f1fa8c", "#bd93f9", "#ff79c6", "#8be9fd", "#f8f8f2",
        "#6272a4", "#ff6e6e", "#69ff94", "#ffffa5", "#d6acff", "#ff92df", "#a4ffff", "#ffffff",
    )

    private fun lines(
        without: Set<String> = emptySet(),
        extra: List<String> = emptyList(),
        replace: Map<String, String> = emptyMap(),
    ): String {
        val all = ansi.mapIndexed { i, c -> "palette $i" to "palette = $i=$c" } + listOf(
            "background" to "background = #282a36",
            "foreground" to "foreground = #f8f8f2",
            "cursor-color" to "cursor-color = #f8f8f2",
            "cursor-text" to "cursor-text = #282a36",
            "selection-foreground" to "selection-foreground = #f8f8f2",
            "selection-background" to "selection-background = #44475a",
        )
        return (all.filter { it.first !in without }.map { replace[it.first] ?: it.second } + extra).joinToString("\n") + "\n"
    }

    private fun refused(text: String): String = try {
        GhosttyThemeFile.parse(text)
        fail("the file was accepted")
        ""
    } catch (e: GhosttyThemeFile.Refused) {
        requireNotNull(e.message)
    }

    // Scenario "A Ghostty file is read".
    @Test
    fun aGhosttyFileIsRead() {
        val p = GhosttyThemeFile.parse(lines())
        assertEquals(0x282a36, p.bg)
        assertEquals(0xf8f8f2, p.fg)
        assertEquals(0x44475a, p.selection)
        assertEquals(0xf8f8f2, p.cursor)
        assertEquals("selection-foreground is the selection text", 0xf8f8f2, p.selectionFg)
        assertEquals(ansi.map { it.substring(1).toInt(16) }, p.ansi)
        assertNull("a Ghostty file has no state colours", p.status)
        assertTrue("and no overrides", p.overrides.isEmpty())
    }

    @Test
    fun cursorColourAndSelectionForegroundAreOptionalAndCursorTextIsReadAndNotUsed() {
        val p = GhosttyThemeFile.parse(lines(without = setOf("cursor-color", "cursor-text", "selection-foreground")))
        assertNull(p.cursor)
        assertNull(p.selectionFg)
        assertEquals(GhosttyThemeFile.parse(lines()).copy(cursor = null, selectionFg = null), p)
        // Their values must still be colours.
        assertTrue(refused(lines(replace = mapOf("cursor-text" to "cursor-text = black"))).contains("cursor-text"))
    }

    @Test
    fun theOrderOfTheLinesDoesNotMatter() {
        val shuffled = lines().lines().filter { it.isNotBlank() }.reversed().joinToString("\n")
        assertEquals(GhosttyThemeFile.parse(lines()), GhosttyThemeFile.parse(shuffled))
    }

    @Test
    fun aMissingRequiredKeyIsRefusedAndNamed() {
        for (key in listOf("background", "foreground", "selection-background")) {
            val message = refused(lines(without = setOf(key)))
            assertTrue(message, message.contains(key))
        }
    }

    // Scenario "A file without palette entry 9", and every other entry.
    @Test
    fun aMissingPaletteEntryIsRefusedAndNamed() {
        assertTrue(refused(lines(without = setOf("palette 9"))).contains("palette 9"))
        for (i in 0 until 16) {
            val message = refused(lines(without = setOf("palette $i")))
            assertTrue(message, message.contains("palette $i"))
        }
    }

    // Scenario "A file with an unknown key".
    @Test
    fun anUnknownKeyIsRefusedAndNamed() {
        val message = refused(lines(extra = listOf("bold-color = #ffffff")))
        assertTrue(message, message.contains("bold-color"))
        assertTrue(refused(lines(extra = listOf("theme = dracula"))).contains("theme"))
    }

    @Test
    fun aColourThatIsNotHexIsRefusedAndNamed() {
        for ((key, line) in listOf(
            "background" to "background = #282a3",
            "foreground" to "foreground = f8f8f2",
            "selection-background" to "selection-background = #44475a80",
            "cursor-color" to "cursor-color = #gggggg",
            "palette 3" to "palette = 3=yellow",
        )) {
            val message = refused(lines(replace = mapOf(key to line)))
            assertTrue(message, message.contains(key))
        }
    }

    @Test
    fun aPaletteEntryOutsideZeroToFifteenOrRepeatedIsRefused() {
        assertTrue(refused(lines(extra = listOf("palette = 16=#000000"))).contains("palette 16"))
        assertTrue(refused(lines(extra = listOf("palette = 2=#000000"))).contains("palette 2"))
        assertTrue(refused(lines(extra = listOf("background = #000000"))).contains("background"))
        assertTrue(refused(lines(extra = listOf("palette = x=#000000"))).contains("palette"))
    }

    @Test
    fun aLineWithoutAnEqualsSignIsRefused() {
        assertTrue(refused(lines(extra = listOf("background #000000"))).contains("background #000000"))
    }
}
