package dev.kudde.android.ui.machines

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.descriptions
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.testing.click
import dev.kudde.android.testing.role
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.chat.VerbTheme
import dev.kudde.android.ui.chat.VerbThemeSetting
import dev.kudde.android.ui.chat.VERB_MS
import dev.kudde.android.ui.chat.workingVerb
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import uniffi.kudde_mobile.HubSnapshot

// The "Working line" row under "This phone" and its dialog (verb-themes change,
// chat-view "The working line's words are a phone setting").
@RunWith(KuddeTestRunner::class)
class WorkingLineRowTest {
    private val app = RuntimeEnvironment.getApplication()
    private val res = app.resources
    private val empty = HubSnapshot(emptyList(), emptyList(), emptyList(), null)
    private val hosts = mutableListOf<ActivityController<ComponentActivity>>()

    @After
    fun closeHosts() {
        for (c in hosts) c.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theRowNamesTheThemeAndTwoWords() {
        // Scenario "The default".
        assertEquals("Herd: Herding, Rounding up…", machinesUi(empty, null, 0, res).workingLineDetail)
        assertEquals(VerbTheme.Herd, machinesUi(empty, null, 0, res).workingLine)
        val workshop = machinesUi(empty, null, 0, res, verbTheme = VerbTheme.Workshop)
        assertEquals("Workshop: Measuring twice, Sawing…", workshop.workingLineDetail)
        assertEquals(VerbTheme.Workshop, workshop.workingLine)
        assertFalse(workshop.workingLineOpen)
    }

    @Test
    fun theActionsOpenSaveAndClose() {
        val setting = VerbThemeSetting.open(app)
        var open = false
        val actions = withWorkingLine(MachinesActions.Preview, setting) { open = it }
        actions.onWorkingLine()
        assertTrue(open)
        actions.onPickWorkingLine(VerbTheme.Workshop)
        // Saved at once, the dialog still open.
        assertEquals(VerbTheme.Workshop, VerbThemeSetting.open(app).theme.value)
        assertTrue(open)
        actions.onCloseWorkingLine()
        assertFalse(open)
    }

    @Test
    fun theRowIsAButtonUnderThisPhone() {
        var opened = 0
        show(machinesUi(empty, null, 0, res), MachinesActions.Preview.copy(onWorkingLine = { opened++ }))
        val row = semanticsNodes().firstOrNull { it.texts().containsAll(listOf("Working line", "Herd: Herding, Rounding up…")) }
        assertNotNull("the row and its second line read as one", row)
        assertEquals(Role.Button, row!!.role())
        assertTrue(row.click())
        assertEquals(1, opened)
    }

    @Test
    fun theDialogOffersEveryThemeWithItsSample() {
        show(machinesUi(empty, null, 0, res, verbTheme = VerbTheme.Kitchen).copy(workingLineOpen = true))
        val nodes = semanticsNodes()
        assertTrue(nodes.any { it.config.getOrNull(SemanticsProperties.PaneTitle) == "Working line" })
        // The card reads its title and note together, as every dialog here does.
        assertTrue(nodes.any { "The words beside the sheep while an agent works." in it.texts() })
        val samples = mapOf(
            "Herd" to "Herding, Rounding up, Ruminating",
            "Kitchen" to "Simmering, Stirring, Kneading",
            "Workshop" to "Measuring twice, Sawing, Planing",
            "Retro" to "Collecting rings, Going fast, Spin dashing",
            "Plain" to "Working",
            "Your own" to "Working",
        )
        assertEquals(samples.keys.toList(), nodes.filter { it.role() == Role.RadioButton }.map { it.texts().first() })
        assertTrue(nodes.none { it.config.getOrNull(SemanticsActions.SetText) != null })
        for ((name, sample) in samples) {
            val choice = nodes.firstOrNull { it.texts() == listOf(name, sample) }
            assertNotNull("$name with its sample, read as one radio button", choice)
            assertEquals(Role.RadioButton, choice!!.role())
            assertEquals(name == "Kitchen", choice.config.getOrNull(SemanticsProperties.Selected))
        }
        val done = nodes.firstOrNull { it.texts() == listOf("Done") }
        assertNotNull(done)
        assertEquals(Role.Button, done!!.role())
    }

    @Test
    fun tappingAChoiceSavesItAndTheRowFollows() {
        // Scenario "Picking a theme", through the same seam the route uses.
        val setting = VerbThemeSetting.open(app)
        var open by mutableStateOf(true)
        val actions = withWorkingLine(MachinesActions.Preview, setting) { open = it }
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent {
            val theme by setting.theme.collectAsState()
            KuddeTheme { MachinesScreen(machinesUi(empty, null, 0, res, verbTheme = theme).copy(workingLineOpen = open), actions) }
        }
        idle()
        assertTrue(semanticsNodes().first { it.texts() == listOf("Workshop", "Measuring twice, Sawing, Planing") }.click())
        idle()
        assertEquals(VerbTheme.Workshop, setting.theme.value)
        assertEquals(true, semanticsNodes().first { it.texts().firstOrNull() == "Workshop" }.config.getOrNull(SemanticsProperties.Selected))
        assertTrue(semanticsNodes().first { it.texts() == listOf("Done") }.click())
        idle()
        assertFalse(open)
        assertTrue(semanticsNodes().any { it.texts().contains("Workshop: Measuring twice, Sawing…") })
        assertTrue(semanticsNodes().none { "The words beside the sheep while an agent works." in it.texts() })
    }

    @Test
    fun editingYourOwnWordsUpdatesTheRowAndSavesTheFirstHundredNonBlankLines() {
        val kudde = app as KuddeApp
        val flows = MachineFlows(kudde.hubHost)
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent { KuddeTheme { MachinesRoute(kudde, flows, onBack = null) } }
        idle()

        clickText("Working line")
        clickText("Your own")
        val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
        assertTrue("Your words, one per line" in field.descriptions())
        assertTrue(semanticsNodes().any { "Up to 100 lines. An empty list shows Working." in it.texts() })
        val prefs = kudde.getSharedPreferences(VerbThemeSetting.FILE, android.content.Context.MODE_PRIVATE)
        assertEquals("own", prefs.getString("working_line", null))

        val expected = listOf("Collecting rings", "Going fast") + (3..100).map { "phrase $it!" }
        val pasted = (expected + "discard me").joinToString("\r\n \r\n") { "  $it  " }
        replaceWords(pasted)
        assertEquals(expected.joinToString("\n"), prefs.getString("working_line_words", null))
        // Check 237 L4: what the paste saved, a fresh setting reads and rotates.
        val fresh = VerbThemeSetting.open(kudde)
        assertEquals(expected, fresh.words.value)
        assertEquals("Collecting rings", workingVerb(0, fresh.theme.value, fresh.words.value))
        assertEquals("Going fast", workingVerb(VERB_MS, fresh.theme.value, fresh.words.value))
        assertEquals("phrase 100!", workingVerb(99 * VERB_MS, fresh.theme.value, fresh.words.value))
        clickText("Done")
        assertTrue(semanticsNodes().any { "Your own: Collecting rings, Going fast…" in it.texts() })

        clickText("Working line")
        assertEquals(expected.joinToString("\n"), semanticsNodes().single {
            it.config.getOrNull(SemanticsActions.SetText) != null
        }.config.getOrNull(SemanticsProperties.EditableText)?.text)
        replaceWords("  \n\t")
        assertTrue(prefs.getString("working_line_words", "").isNullOrEmpty())
        clickText("Done")
        assertTrue(semanticsNodes().any { "Your own: Working…" in it.texts() })
    }

    @Test
    fun theTypedTextStaysAsTypedWhileTheDialogIsOpen() {
        // Check 237 L3, design D4: switching to another choice and back
        // before Done keeps the text box as typed.
        val kudde = app as KuddeApp
        val flows = MachineFlows(kudde.hubHost)
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent { KuddeTheme { MachinesRoute(kudde, flows, onBack = null) } }
        idle()
        clickText("Working line")
        clickText("Your own")
        val typed = "  First  \n\nSecond"
        replaceWords(typed)
        clickText("Plain")
        assertTrue(semanticsNodes().none { it.config.getOrNull(SemanticsActions.SetText) != null })
        clickText("Your own")
        assertEquals(typed, semanticsNodes().single {
            it.config.getOrNull(SemanticsActions.SetText) != null
        }.config.getOrNull(SemanticsProperties.EditableText)?.text)
        assertEquals(listOf("First", "Second"), VerbThemeSetting.open(kudde).words.value)
        clickText("Done")
        kudde.getSharedPreferences(VerbThemeSetting.FILE, android.content.Context.MODE_PRIVATE).edit()
            .remove(VerbThemeSetting.KEY).remove(VerbThemeSetting.WORDS_KEY).commit()
    }

    private fun clickText(text: String) {
        assertTrue(semanticsNodes().first { it.texts().firstOrNull() == text }.click())
        idle()
    }

    private fun replaceWords(text: String) {
        val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
        assertTrue(field.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(text)) == true)
        idle()
    }

    @Test
    fun systemBackClosesTheDialogAndStaysOnMachines() {
        // Check 225 M3: Back closes the dialog in place, as the Remove dialog
        // does; the app's own Back (leaving Machines) is not reached.
        var open by mutableStateOf(true)
        var appBack = 0
        val actions = MachinesActions.Preview.copy(onCloseWorkingLine = { open = false })
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent {
            BackHandler { appBack++ }
            KuddeTheme { MachinesScreen(machinesUi(empty, null, 0, res).copy(workingLineOpen = open), actions) }
        }
        idle()
        c.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse("Back closes the dialog", open)
        assertEquals("the app's Back is not reached", 0, appBack)
        assertTrue(semanticsNodes().none { "The words beside the sheep while an agent works." in it.texts() })
        // With the dialog closed, Back is the app's again.
        c.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertEquals(1, appBack)
    }

    private fun show(ui: MachinesUi, actions: MachinesActions = MachinesActions.Preview) {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        hosts += c
        c.get().setContent { KuddeTheme { MachinesScreen(ui, actions) } }
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
