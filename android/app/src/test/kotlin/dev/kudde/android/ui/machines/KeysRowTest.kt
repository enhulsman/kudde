package dev.kudde.android.ui.machines

import androidx.compose.ui.semantics.SemanticsActions
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.flows.Screen
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.keys.KeysRoute
import dev.kudde.android.ui.keys.keysRowDetail
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.themeRowDetail
import dev.kudde.android.ui.themepicker.ScreenProbe
import dev.kudde.android.ui.themepicker.clickable
import dev.kudde.android.ui.themepicker.texts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.HubSnapshot

// The Keys row on Machines, "This phone" (key-bar spec, "A Keys screen
// arranges the bar", scenario "The row on Machines"; design D8): a plain row
// with a chevron after Theme that counts the bar's rows and keys, opens the
// Keys screen, and back returns to Machines.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class KeysRowTest {
    private val res = RuntimeEnvironment.getApplication().resources
    private val empty = HubSnapshot(emptyList(), emptyList(), emptyList(), null)
    private var probe: ScreenProbe? = null

    @After
    fun close() {
        probe?.close()
    }

    @Test
    fun theDetailCountsRowsAndKeys() {
        assertEquals("2 rows, 18 keys", keysRowDetail(res, KeyBar.standard))
        val one = KeyBar.repair(listOf(KeyBar.standard.rows[0]), emptyList())
        assertEquals("1 row, 9 keys", keysRowDetail(res, one))
        val three = KeyBar.repair(KeyBar.standard.rows + listOf(listOf("home", "end")), emptyList())
        assertEquals("3 rows, 20 keys", keysRowDetail(res, three))
        // The owner-approved singular (2026-12-02): one key is "1 key", and "1 row" stays.
        val lone = KeyBar.repair(listOf(listOf(KeyBar.KEYBOARD)), emptyList())
        assertEquals("1 row, 1 key", keysRowDetail(res, lone))
        val two = KeyBar.repair(listOf(listOf(KeyBar.KEYBOARD, "esc")), emptyList())
        assertEquals("1 row, 2 keys", keysRowDetail(res, two))
        val twoRows = KeyBar.repair(listOf(listOf(KeyBar.KEYBOARD), listOf("esc")), emptyList())
        assertEquals("2 rows, 2 keys", keysRowDetail(res, twoRows))
    }

    @Test
    fun theRowReadsTwoRows18KeysAfterThemeAndOpensTheScreen() {
        var opened = 0
        val ui = machinesUi(
            empty, null, 0, res,
            themeDetail = themeRowDetail(res, ThemeName.Graphite, ThemeName.Paper, Appearance.System),
            keysDetail = keysRowDetail(res, KeyBar.standard),
        )
        val screen = ScreenProbe {
            KuddeTheme(dark = true) { MachinesScreen(ui, MachinesActions.Preview.copy(onBack = {}, onKeys = { opened++ })) }
        }.also { probe = it }
        val row = screen.merged().single { it.clickable && "Keys" in it.texts }
        assertEquals(listOf("Keys", "2 rows, 18 keys"), row.texts)
        assertTrue(row.boundsInRoot.height >= 48 * res.displayMetrics.density)
        row.config[SemanticsActions.OnClick].action!!.invoke()
        assertEquals(1, opened)
        val labels = screen.merged().filter { it.clickable }.mapNotNull { it.texts.firstOrNull() }
        assertEquals(labels.indexOf("Theme") + 1, labels.indexOf("Keys"))
    }

    @Test
    fun theMachinesRouteOpensTheKeysScreenAndBackReturnsToMachines() {
        val app = RuntimeEnvironment.getApplication() as KuddeApp
        val flows = MachineFlows(app.hubHost)
        flows.openMachines()
        val screen = ScreenProbe {
            KuddeTheme(dark = true) {
                when (flows.screen) {
                    Screen.Machines -> MachinesRoute(app, flows, onBack = { flows.back() })
                    Screen.Keys -> KeysRoute(app.keyBar, app.chatKeys, onBack = { flows.back() })
                    else -> error("Unexpected screen: ${flows.screen}")
                }
            }
        }.also { probe = it }

        fun keysRow() = screen.merged().single { it.clickable && it.texts.firstOrNull() == "Keys" }
        assertEquals(listOf("Keys", keysRowDetail(res, app.keyBar.bar.value)), keysRow().texts)
        assertTrue(keysRow().config[SemanticsActions.OnClick].action!!.invoke())
        screen.settle()
        assertEquals(Screen.Keys, flows.screen)
        assertTrue(screen.merged().any { it.texts == listOf("Row 1", "9 of 9 places") })

        val back = checkNotNull(nodeSaying("Back"))
        assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
        screen.settle()
        screen.node("Machines")
        assertTrue(keysRow().clickable)
    }
}
