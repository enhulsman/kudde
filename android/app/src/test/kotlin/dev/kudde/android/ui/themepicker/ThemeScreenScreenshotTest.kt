package dev.kudde.android.ui.themepicker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.machines.MachinesActions
import dev.kudde.android.ui.machines.MachinesScreen
import dev.kudde.android.ui.machines.machinesUi
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.OfferedThemes
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.themeLists
import dev.kudde.android.ui.theme.themeRowDetail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.HubSnapshot

// The Theme screen against renders 28 and 29 (design/checkpoints/28-theme-dark.png,
// 29-theme-light.png) at its full scroll height with the second step's lists,
// and at twice the font size; the Theme row on Machines against renders 24 to
// 27. Reference phone 412 dp wide at density 2; the system bars are not drawn.
// Goldens: src/test/snapshots/theme-screen-*.png and machines-theme-row-*.png.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ThemeScreenScreenshotTest {
    private val res = RuntimeEnvironment.getApplication().resources

    /** Renders 28 and 29: follow the phone, graphite and paper chosen. */
    private val chosen = ThemeScreenUi(
        appearance = Appearance.System,
        dark = ThemeName.Graphite,
        light = ThemeName.Paper,
        lists = themeLists(OfferedThemes),
    )

    @Test fun longGraphite() = screen("theme-screen-graphite", dark = true, full = true)

    @Test fun longPaper() = screen("theme-screen-paper", dark = false, full = true)

    /** No render: the top of the screen at twice the font size; names wrap, the swatches keep their size. */
    @Test fun largeGraphite() = screen("theme-screen-large-graphite", dark = true, fontScale = 2f)

    @Test fun largePaper() = screen("theme-screen-large-paper", dark = false, fontScale = 2f)

    @Test fun rowGraphite() = row("machines-theme-row-graphite", dark = true, ThemeName.Graphite, ThemeName.Paper)

    @Test fun rowPaper() = row("machines-theme-row-paper", dark = false, ThemeName.Graphite, ThemeName.Paper)

    @Test fun rowLargeGraphite() =
        row("machines-theme-row-large-graphite", dark = true, ThemeName.GhosttyDefault, ThemeName.GithubLightDefault, 2f)

    @Test fun rowLargePaper() =
        row("machines-theme-row-large-paper", dark = false, ThemeName.GhosttyDefault, ThemeName.GithubLightDefault, 2f)

    private fun screen(name: String, dark: Boolean, full: Boolean = false, fontScale: Float = 1f) {
        if (full) RuntimeEnvironment.setQualifiers("w412dp-h$FULL_HEIGHT_DP" + "dp-xhdpi")
        capture(name, dark, fontScale) { ThemeScreen(chosen, onAppearance = {}, onPick = {}, onBack = {}) }
    }

    /** Renders 24 to 27: the machines of render 7 left out, the "This phone" card is what changed. */
    private fun row(name: String, dark: Boolean, darkTheme: ThemeName, lightTheme: ThemeName, fontScale: Float = 1f) {
        val detail = themeRowDetail(res, darkTheme, lightTheme, Appearance.System)
        val ui = machinesUi(HubSnapshot(emptyList(), emptyList(), emptyList(), null), null, 0, res, themeDetail = detail)
        capture(name, dark, fontScale) { MachinesScreen(ui, MachinesActions.Preview.copy(onBack = {})) }
    }

    private fun capture(name: String, dark: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        captureRoboImage("src/test/snapshots/$name.png") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KuddeTheme(dark = dark) { content() }
            }
        }
    }

    private companion object {
        /** The whole screen with every second-step theme listed, as renders 28 and 29 show it. */
        const val FULL_HEIGHT_DP = 1560
    }
}
