package dev.kudde.android.ui.themepicker

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.DeskThemes
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.OfferedThemes
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.awaitThemeSaves
import dev.kudde.android.ui.theme.themeLists
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The Theme screen (appearance spec, "A Theme screen"; design D8, renders 28
// and 29), driven through what a screen reader is given: rows of at least
// 48 dp with the whole row as the target, the chosen row selected and the
// swatch silent, a tap applying at once, the fixed order in both modes, and
// the screen opening at its top. Tasks 4.4 and 6.8.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ThemeScreenTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences(ThemeSetting.FILE, Context.MODE_PRIVATE)
    private val contrast = ContrastSetting.open(app)
    private var probe: ScreenProbe? = null

    /** The colours the app shows, read by a probe beside the screen. */
    private var showing: ThemeName? = null
    private var backs = 0

    @After
    fun close() {
        probe?.close()
    }

    private fun open(setting: ThemeSetting, phoneDark: Boolean, fontScale: Float = 1f): ScreenProbe =
        ScreenProbe {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KuddeTheme(contrast, setting, phoneDark = phoneDark) {
                    showing = KuddeTheme.colors.name
                    ThemeRoute(setting, onBack = { backs++ })
                }
            }
        }.also { probe = it }

    private val appearanceRows = listOf("Follow the phone", "Always dark", "Always light")

    private fun rowTexts(screen: ScreenProbe): List<String> =
        screen.merged().filter { it.clickable && it.texts.isNotEmpty() }.map { it.texts.single() }

    @Test
    fun everyRowIsAtLeast48dpAndTheWholeRowIsItsTarget() {
        val screen = open(ThemeSetting(prefs), phoneDark = true)
        val rows = screen.merged().filter { it.clickable && it.texts.isNotEmpty() }
        assertEquals(appearanceRows.size + OfferedThemes.size, rows.size)
        val dp = app.resources.displayMetrics.density
        for (row in rows) {
            // The laid-out size, not the part on screen: the screen scrolls.
            val size = row.size
            assertTrue("${row.texts} is ${size.height / dp} dp high", size.height >= 48 * dp)
            // The card spans the screen less its 16 dp margins: the whole row is the target.
            assertTrue("${row.texts} is ${size.width / dp} dp wide", size.width >= (412 - 2 * 16 - 2) * dp)
        }
    }

    // Scenario "With a screen reader".
    @Test
    fun theChosenRowIsSelectedAndTheSwatchIsSilent() {
        val screen = open(ThemeSetting(prefs), phoneDark = true)
        assertEquals(true, screen.node("graphite").selected)
        assertEquals(true, screen.node("paper").selected)
        assertEquals(true, screen.node("Follow the phone").selected)
        for (other in OfferedThemes - ThemeName.Graphite - ThemeName.Paper) {
            assertEquals(other.label, false, screen.node(other.label).selected)
        }
        assertEquals(false, screen.node("Always dark").selected)
        // The swatch's "Aa" is read nowhere, neither on its own nor inside a row.
        assertFalse(screen.merged().any { node -> node.texts.any { it.contains("Aa") } })
    }

    // Scenarios "Choosing moss for dark mode" and "Picking re-themes the screen itself".
    @Test
    fun aTapAppliesAtOnce() {
        val setting = ThemeSetting(prefs)
        val screen = open(setting, phoneDark = true)
        assertEquals(ThemeName.Graphite, showing)
        screen.click("moss")
        setting.awaitThemeSaves()
        screen.settle()
        assertEquals(ThemeName.Moss, showing)
        assertEquals(ThemeName.Moss, setting.dark.value)
        assertEquals("moss", prefs.getString(ThemeSetting.KEY_DARK, null))
        assertEquals(true, screen.node("moss").selected)
        assertEquals(false, screen.node("graphite").selected)
        screen.click("atom-one-dark")
        setting.awaitThemeSaves()
        screen.settle()
        assertEquals(ThemeName.AtomOneDark, showing)
        assertEquals(true, screen.node("atom-one-dark").selected)
        // An appearance applies at once too.
        screen.click("Always light")
        setting.awaitThemeSaves()
        screen.settle()
        assertEquals(Appearance.Light, setting.appearance.value)
        assertEquals("light", prefs.getString(ThemeSetting.KEY_APPEARANCE, null))
        assertEquals(ThemeName.Paper, showing)
        assertEquals(true, screen.node("Always light").selected)
        assertEquals(false, screen.node("Follow the phone").selected)
        assertEquals(0, backs)
    }

    // Scenario "Picking for the mode that is not showing".
    @Test
    fun pickingForTheOtherModeChangesNoColourOnScreen() {
        val setting = ThemeSetting(prefs)
        val screen = open(setting, phoneDark = false)
        assertEquals(ThemeName.Paper, showing)
        screen.click("ink")
        setting.awaitThemeSaves()
        screen.settle()
        assertEquals(ThemeName.Paper, showing)
        assertEquals(ThemeName.Ink, setting.dark.value)
        assertEquals(true, screen.node("ink").selected)
        assertEquals(true, screen.node("paper").selected)
    }

    @Test
    fun theListsKeepOneFixedOrderInBothModes() {
        val dark = rowTexts(open(ThemeSetting(prefs), phoneDark = true))
        probe!!.close()
        val light = rowTexts(open(ThemeSetting(prefs), phoneDark = false))
        val lists = themeLists(OfferedThemes)
        assertEquals(appearanceRows + lists.dark.map { it.label } + lists.light.map { it.label }, dark)
        assertEquals(dark, light)
        // The headers sit between the cards, in the same order.
        val texts = probe!!.merged().flatMap { it.texts }
        val order = listOf("Theme", "Appearance", "Follow the phone", "In dark mode", "graphite", "In light mode", "paper")
        assertEquals(order, texts.filter { it in order })
    }

    // Scenario "Reaching the light list".
    @Test
    fun reachingTheLightList() {
        val setting = ThemeSetting(prefs)
        setting.pick(ThemeName.AtomOneLight)
        setting.awaitThemeSaves()
        val screen = open(setting, phoneDark = false)
        val dp = app.resources.displayMetrics.density
        // It opens at its top: the title is in the top bar, the light list is below the fold.
        assertTrue(screen.node("Theme").boundsInRoot.top < 60 * dp)
        assertTrue(screen.node("Atom One Light").positionInRoot.y > screen.windowHeight)
        assertEquals(true, screen.node("Atom One Light").selected)
        // A screen reader swiping through the rows reaches it after the whole dark list.
        val rows = rowTexts(screen)
        assertEquals(rows.size - 1, rows.indexOf("Atom One Light"))
        assertTrue(rows.indexOf("Solarized Dark") < rows.indexOf("paper"))
        // Scrolling down brings it on screen.
        val scroller = screen.merged().single { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        scroller.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 100_000f)
        screen.settle()
        // Wholly on screen: its visible bounds are its whole size.
        val node = screen.node("Atom One Light")
        val bounds = node.boundsInRoot
        assertEquals(node.size.height.toFloat(), bounds.height)
        assertTrue("Atom One Light at ${bounds.top / dp} dp", bounds.top >= 0f && bounds.bottom <= screen.windowHeight)
    }

    // Scenario "A theme removed from the list" on the screen: the default is marked.
    @Test
    fun aThemeThisVersionDoesNotOfferReadsAsTheDefault() {
        prefs.edit().putString(ThemeSetting.KEY_DARK, "nord").commit()
        val setting = ThemeSetting(prefs, offered = DeskThemes)
        val screen = open(setting, phoneDark = true)
        assertEquals(ThemeName.Graphite, showing)
        assertEquals(true, screen.node("graphite").selected)
        assertFalse(screen.merged().any { it.texts == listOf("Nord") })
        assertEquals(appearanceRows + listOf("graphite", "ink", "moss", "atom-one-dark", "paper"), rowTexts(screen))
        // The line under the lists is the first step's while only the desk's themes are on offer.
        assertTrue(screen.merged().any { node -> node.texts.any { it.startsWith("These are the herdr desk app's themes.") } })
        assertEquals("nord", prefs.getString(ThemeSetting.KEY_DARK, null))
    }

    @Test
    fun theLineUnderTheListsIsTheSecondStepsOnce() {
        val screen = open(ThemeSetting(prefs), phoneDark = true)
        val line = "graphite, ink, moss, atom-one-dark and paper are the herdr desk app's themes; " +
            "the others are well-known terminal themes. The terminal, the lists and the chat all take the theme."
        assertTrue(screen.merged().any { it.texts == listOf(line) })
    }

    @Test
    fun theBackButtonLeaves() {
        val screen = open(ThemeSetting(prefs), phoneDark = true)
        val back = screen.merged().single { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) == listOf("Back") }
        back.config[SemanticsActions.OnClick].action!!.invoke()
        assertEquals(1, backs)
    }

    // "The screen SHALL hold at twice the font size without clipping a name."
    @Test
    fun noNameIsCutAtTwiceTheFontSize() {
        val screen = open(ThemeSetting(prefs), phoneDark = true, fontScale = 2f)
        val names = OfferedThemes.map { it.label } + appearanceRows
        val nodes = screen.unmerged().filter { it.texts.size == 1 && it.texts.single() in names }
        assertEquals(names.toSet(), nodes.map { it.texts.single() }.toSet())
        for (node in nodes) {
            val layout = node.layout()
            assertFalse("${node.texts} is cut", layout.hasVisualOverflow)
            assertEquals(node.texts.single(), layout.layoutInput.text.text)
            assertTrue("${node.texts} runs off the screen", node.boundsInRoot.right <= screen.windowWidth)
        }
    }
}
