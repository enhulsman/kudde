package dev.kudde.android.ui.chat

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.android.controller.ActivityController

// The working line's words come from the theme the phone's "Working line"
// setting names (verb-themes change; chat-view "A working line shows for the
// whole turn", "The working line's words are a phone setting").
@RunWith(KuddeTestRunner::class)
class VerbThemesTest {
    private val hosts = mutableListOf<ActivityController<ComponentActivity>>()

    @After
    fun closeHosts() {
        for (c in hosts) c.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun herdIsTodaysListUnchangedAndTheDefault() {
        assertEquals(VerbTheme.Herd, VerbTheme.Default)
        // Today's list, written out (check 225 M2): a changed word fails here.
        val today = listOf(
            "Herding", "Rounding up", "Ruminating", "Grazing", "Mustering", "Wrangling", "Shepherding",
            "Corralling", "Trotting along", "Chewing the cud", "Counting sheep", "Mending fences",
            "Crossing the pasture", "Whistling for the dog",
        )
        assertEquals(today, verbWords(VerbTheme.Herd))
        assertEquals(today, WORKING_VERBS)
        // The one-argument form is still the herd.
        for (k in 0..20) assertEquals(workingVerb(k * VERB_MS), workingVerb(k * VERB_MS, VerbTheme.Herd))
    }

    @Test
    fun everyThemeHoldsTheProposalsWordsInOrder() {
        assertEquals(
            listOf(
                "Simmering", "Stirring", "Kneading", "Whisking", "Seasoning", "Chopping", "Tasting",
                "Proofing the dough", "Reducing the sauce", "Rolling out", "Folding in", "Letting it rest",
                "Plating up", "Washing up",
            ),
            verbWords(VerbTheme.Kitchen),
        )
        assertEquals(
            listOf(
                "Measuring twice", "Sawing", "Planing", "Sanding", "Chiselling", "Clamping", "Gluing",
                "Drilling", "Fitting", "Tightening", "Oiling", "Filing", "Sharpening the tools", "Sweeping up",
            ),
            verbWords(VerbTheme.Workshop),
        )
        assertEquals(listOf("Working"), verbWords(VerbTheme.Plain))
    }

    @Test
    fun retroUsesAllApprovedPhrasesInOrder() {
        val retro = VerbTheme.fromStored("retro")
        val approved = listOf(
            "Collecting rings",
            "Going fast",
            "Spin dashing",
            "Defeating Dr. Eggman",
            "Entering the Green Hill Zone",
            "Bouncing off springs",
            "Running through Chemical Plant Zone",
            "Turning Super Sonic",
            "Chasing Chaos Emeralds",
            "Rolling into a ball",
            "Breaking item boxes",
            "Outrunning the screen",
            "Wall jumping",
            "Ground pounding",
            "Throwing fireballs",
            "Riding Yoshi",
            "Sliding down flagpoles",
            "Hitting the ? block",
            "Eating power pellets",
            "Chasing ghosts",
            "Clearing the maze",
            "Dodging Blinky",
            "Munching dots",
            "Catching 'em all",
            "Entering tall grass",
            "Evolving",
            "Visiting the Poke Center",
            "Checking the Pokedex",
            "Using a Master Ball",
            "Learning a new move",
            "Training at the gym",
            "Opening a chest",
            "Playing the ocarina",
            "Rolling into Hyrule Field",
            "Smashing pots",
            "Finding a hidden room",
            "Equipping the Master Sword",
            "Cooking dubious food",
            "Gliding from a tower",
            "Solving a shrine",
            "Clearing lines",
            "Waiting for an I-piece",
            "Building a T-spin",
            "Stacking tetrominoes",
            "Going for a Tetris",
        )
        assertEquals("Retro", verbThemeName(retro))
        assertEquals(approved, verbWords(retro))
        for ((index, phrase) in approved.withIndex()) {
            assertEquals(phrase, workingVerb(index * VERB_MS, retro))
            assertEquals(phrase, workingVerb((index + 1) * VERB_MS - 1, retro))
        }
        assertEquals(approved.first(), workingVerb(approved.size * VERB_MS, retro))
    }

    // Real text widths: the legacy graphics mode measures no text overflow.
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyThemeEllipsizesOnOneLineInNarrowSpace() {
        var theme by mutableStateOf(VerbTheme.Herd)
        host {
            KuddeTheme {
                Box(Modifier.width(HERD_WIDTH + 45.dp)) {
                    key(theme) { WorkingLine(now = { 0L }, animate = false, theme = theme) }
                }
            }
        }
        for (choice in VerbTheme.entries) {
            theme = choice
            shadowOf(Looper.getMainLooper()).idle()
            val layouts = mutableListOf<TextLayoutResult>()
            val line = semanticsNodes().single { it.texts().singleOrNull()?.endsWith("…") == true }
            assertTrue(line.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            assertEquals(choice.name, 1, layouts.single().lineCount)
            assertTrue(choice.name, layouts.single().isLineEllipsized(0))
        }
    }

    @Test
    fun kitchenStepsEveryFourSeconds() {
        // Scenario "Another theme": 9 s of work reads Simmering, Stirring, Kneading.
        assertEquals("Simmering", workingVerb(0, VerbTheme.Kitchen))
        assertEquals("Simmering", workingVerb(VERB_MS - 1, VerbTheme.Kitchen))
        assertEquals("Stirring", workingVerb(VERB_MS, VerbTheme.Kitchen))
        assertEquals("Kneading", workingVerb(2 * VERB_MS, VerbTheme.Kitchen))
        assertEquals("Kneading", workingVerb(9_000, VerbTheme.Kitchen))
        // And round again after the last word.
        assertEquals("Simmering", workingVerb(14 * VERB_MS, VerbTheme.Kitchen))
    }

    @Test
    fun plainReadsWorkingForTheWholeTurn() {
        for (ms in listOf(0L, 3_999L, 4_000L, 60_000L, 3_600_000L)) assertEquals("Working", workingVerb(ms, VerbTheme.Plain))
    }

    @Test
    fun everyWordPassesTheQualityRules() {
        for (theme in VerbTheme.entries.filter { it.stored != "own" }) {
            val words = verbWords(theme)
            assertTrue(theme.name, words.isNotEmpty())
            assertEquals("$theme repeats a word", words.size, words.toSet().size)
            for (w in words) {
                assertTrue("'$w' is blank or padded", w.isNotBlank() && w == w.trim())
                assertTrue("'$w' ends in punctuation (the line adds the ellipsis)", w.last().isLetter())
                if (theme.stored != "retro") {
                    assertTrue("'$w' is not sentence case", w.first().isUpperCase() && w.drop(1).none { it.isUpperCase() })
                }
                assertTrue("'$w' is two lines", '\n' !in w)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyWordFitsOneLineAtTheLargestFont() {
        // The narrowest phone in the renders' range (360 dp) less the chat's 16 dp sides, the herd and its 10 dp gap,
        // at Android's largest font scale (2.0).
        val room = 360.dp - 32.dp - HERD_WIDTH - 10.dp
        val tooLong = mutableListOf<String>()
        host {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                val measurer = rememberTextMeasurer()
                val max = with(LocalDensity.current) { room.roundToPx() }
                for (theme in VerbTheme.entries.filter { it.stored != "own" }) for (w in verbWords(theme)) {
                    val layout = measurer.measure("$w…", KuddeType.secondary, constraints = Constraints(maxWidth = max))
                    if (layout.lineCount > 1) {
                        if (theme.stored == "retro") println("Retro needs ellipsis at the largest font: $w")
                        else tooLong += "$theme: $w"
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), tooLong)
    }

    @Test
    fun theRowLineAndTheSamples() {
        assertEquals("Herd: Herding, Rounding up…", verbThemeDetail(VerbTheme.Herd))
        assertEquals("Kitchen: Simmering, Stirring…", verbThemeDetail(VerbTheme.Kitchen))
        assertEquals("Workshop: Measuring twice, Sawing…", verbThemeDetail(VerbTheme.Workshop))
        assertEquals("Plain: Working…", verbThemeDetail(VerbTheme.Plain))
        assertEquals("Herding, Rounding up, Ruminating", verbThemeSample(VerbTheme.Herd))
        assertEquals("Simmering, Stirring, Kneading", verbThemeSample(VerbTheme.Kitchen))
        assertEquals("Measuring twice, Sawing, Planing", verbThemeSample(VerbTheme.Workshop))
        assertEquals("Working", verbThemeSample(VerbTheme.Plain))
    }

    @Test
    fun theLineShowsTheChosenThemesWord() {
        host { KuddeTheme { WorkingLine(now = { 0L }, animate = false, theme = VerbTheme.Kitchen) } }
        assertTrue(semanticsNodes().any { it.texts() == listOf("Simmering…") })
    }

    @Test
    fun aThemeChangeWaitsForTheNextLine() {
        var theme by mutableStateOf(VerbTheme.Kitchen)
        var showing by mutableStateOf(true)
        host { KuddeTheme { if (showing) WorkingLine(now = { 0L }, animate = false, theme = theme) } }
        theme = VerbTheme.Workshop
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("a line already showing keeps its words", semanticsNodes().any { it.texts() == listOf("Simmering…") })
        showing = false
        shadowOf(Looper.getMainLooper()).idle()
        showing = true
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the next line takes the new theme", semanticsNodes().any { it.texts() == listOf("Measuring twice…") })
    }

    private fun host(content: @androidx.compose.runtime.Composable () -> Unit) {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent { Box(Modifier.width(412.dp)) { content() } }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
