package dev.kudde.android.ui.theme

import dev.kudde.android.testing.KuddeTestRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

// The Theme row's second line on Machines, in the approved texts (design
// "Texts"): one per appearance, read from the stored choice.
@RunWith(KuddeTestRunner::class)
class ThemeRowDetailTest {
    private val res = RuntimeEnvironment.getApplication().resources

    @Test
    fun followingThePhoneNamesBoth() {
        assertEquals(
            "graphite in dark mode, paper in light mode",
            themeRowDetail(res, ThemeName.Graphite, ThemeName.Paper, Appearance.System),
        )
        // Scenario "The row on Machines".
        assertEquals(
            "moss in dark mode, paper in light mode",
            themeRowDetail(res, ThemeName.Moss, ThemeName.Paper, Appearance.System),
        )
    }

    // Scenario "The row with a fixed appearance".
    @Test
    fun alwaysDarkNamesTheDarkTheme() {
        assertEquals("Always dark: ink", themeRowDetail(res, ThemeName.Ink, ThemeName.Paper, Appearance.Dark))
    }

    @Test
    fun alwaysLightNamesTheLightTheme() {
        assertEquals("Always light: paper", themeRowDetail(res, ThemeName.AtomOneDark, ThemeName.Paper, Appearance.Light))
    }
}
