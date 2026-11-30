package dev.kudde.android.ui.machines

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.flows.Screen
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.themeRowDetail
import dev.kudde.android.ui.themepicker.ScreenProbe
import dev.kudde.android.ui.themepicker.ThemeRoute
import dev.kudde.android.ui.themepicker.clickable
import dev.kudde.android.ui.themepicker.layout
import dev.kudde.android.ui.themepicker.texts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.HubSnapshot

// The Theme row on Machines, "This phone" (appearance spec, "A Theme screen";
// renders 24 to 27): after Phone key, it names the chosen themes and opens the
// Theme screen; at twice the font size the two longest names wrap, never cut.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ThemeRowTest {
    private val res = RuntimeEnvironment.getApplication().resources
    private val empty = HubSnapshot(emptyList(), emptyList(), emptyList(), null)
    private var probe: ScreenProbe? = null

    @After
    fun close() {
        probe?.close()
    }

    private fun open(detail: String, fontScale: Float = 1f, onTheme: () -> Unit = {}): ScreenProbe {
        val ui = machinesUi(empty, null, 0, res, themeDetail = detail)
        return ScreenProbe {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KuddeTheme(dark = true) { MachinesScreen(ui, MachinesActions.Preview.copy(onBack = {}, onTheme = onTheme)) }
            }
        }.also { probe = it }
    }

    // Scenario "The row on Machines".
    @Test
    fun theRowNamesTheChosenThemesAndOpensTheThemeScreen() {
        var opened = 0
        val detail = themeRowDetail(res, ThemeName.Moss, ThemeName.Paper, Appearance.System)
        val screen = open(detail) { opened++ }
        val row = screen.merged().single { it.clickable && "Theme" in it.texts }
        assertEquals(listOf("Theme", "moss in dark mode, paper in light mode"), row.texts)
        assertTrue(row.boundsInRoot.height >= 48 * res.displayMetrics.density)
        row.config[SemanticsActions.OnClick].action!!.invoke()
        assertEquals(1, opened)
        // Placed after Phone key, before the switches.
        val labels = screen.merged().filter { it.clickable }.mapNotNull { it.texts.firstOrNull() }
        assertEquals(labels.indexOf("Phone key") + 1, labels.indexOf("Theme"))
    }

    @Test
    fun theMachinesRouteOpensThePickerAndBackReturnsToMachines() {
        val app = RuntimeEnvironment.getApplication() as KuddeApp
        val flows = MachineFlows(app.hubHost)
        flows.openMachines()
        val screen = ScreenProbe {
            KuddeTheme(dark = true) {
                when (flows.screen) {
                    Screen.Machines -> MachinesRoute(app, flows, onBack = { flows.back() })
                    Screen.Theme -> ThemeRoute(app.theme, onBack = { flows.back() })
                    else -> error("Unexpected screen: ${flows.screen}")
                }
            }
        }.also { probe = it }

        fun themeRow() = screen.merged().single { it.clickable && it.texts.firstOrNull() == "Theme" }
        assertTrue(themeRow().config[SemanticsActions.OnClick].action!!.invoke())
        screen.settle()
        screen.node("Appearance")
        screen.node("Always light")

        val back = checkNotNull(nodeSaying("Back"))
        assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
        screen.settle()
        screen.node("Machines")
        assertTrue(themeRow().clickable)
    }

    // Scenario "Long names in the row".
    @Test
    fun longNamesWrapAndAreNotCutAtTwiceTheFontSize() {
        val detail = themeRowDetail(res, ThemeName.GhosttyDefault, ThemeName.GithubLightDefault, Appearance.System)
        assertEquals("Ghostty Default in dark mode, GitHub Light Default in light mode", detail)
        val screen = open(detail, fontScale = 2f)
        val text = screen.unmerged().single { it.texts == listOf(detail) }
        val layout = text.layout()
        assertEquals(detail, layout.layoutInput.text.text)
        assertTrue("it should wrap, has ${layout.lineCount} line(s)", layout.lineCount >= 2)
        assertFalse("the detail is cut", layout.hasVisualOverflow)
        assertTrue("the detail runs off the screen", text.boundsInRoot.right <= screen.windowWidth)
    }
}
