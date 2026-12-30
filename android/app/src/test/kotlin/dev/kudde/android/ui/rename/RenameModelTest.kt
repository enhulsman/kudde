package dev.kudde.android.ui.rename

import dev.kudde.android.R
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.agents.agentsUi
import dev.kudde.android.ui.chat.NOT_CONNECTED
import dev.kudde.android.ui.rename.RenameFixtures.hub
import dev.kudde.android.ui.rename.RenameFixtures.offline
import dev.kudde.android.ui.spaces.SpacesItem
import dev.kudde.android.ui.spaces.spacesTexts
import dev.kudde.android.ui.spaces.spacesUi
import dev.kudde.android.ui.spaces.tabOverviewUi
import dev.kudde.android.ui.terminal.terminalUi
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.RenameOutcome
import uniffi.kudde_mobile.RenameTarget

// spaces spec, "Panes, tabs and spaces can be renamed from the phone" (design
// D4), apart from drawing it: what is offered where, the dialog's Rename
// enabled only for a changed name (an empty one allowed), the outcomes mapped
// to the approved texts, and those texts word for word (proposal.md).
@RunWith(KuddeTestRunner::class)
class RenameModelTest {
    private val res = RuntimeEnvironment.getApplication().resources

    private fun spaces(s: HubSnapshot) = spacesUi(s, agentsUi(s, 0L, res, { "" }), spacesTexts(res))

    // ---- what is offered (D4) ----

    @Test
    fun aTerminalInAPaneOffersItsPane() {
        assertEquals(RenameAsk("workstation", RenameTarget.Pane("p-1"), RenameKind.Pane, "server"), paneRename(hub, RenameFixtures.pricing))
        assertEquals("a pane with no name of its own", RenameAsk("workstation", RenameTarget.Pane("p-2"), RenameKind.Pane, ""),
            paneRename(hub, RenameFixtures.ogTags))
        assertEquals(paneRename(hub, RenameFixtures.pricing), terminalUi(hub, RenameFixtures.pricing, res).rename)
    }

    @Test
    fun notInAPaneNoRename() {
        // Scenario "Not in a pane".
        assertNull(paneRename(hub, RenameFixtures.changelog))
        assertNull(terminalUi(hub, RenameFixtures.changelog, res).rename)
        assertNull("a pane the hub cannot find by id", paneRename(hub, RenameFixtures.zsh))
    }

    @Test
    fun tabsAndSpacesOfferRenameWhereTheHubCanFindThem() {
        val items = spaces(hub).items
        val tabs = items.filterIsInstance<SpacesItem.TabLine>().associate { it.tab.name to it.rename }
        assertEquals(RenameAsk("workstation", RenameTarget.Tab("tb-main"), RenameKind.Tab, "main"), tabs["main"])
        assertEquals(RenameAsk("workstation", RenameTarget.Tab("tb-2"), RenameKind.Tab, ""), tabs["2"])
        assertNull("an id the reading made up", tabs.getValue("two"))
        val heads = items.filterIsInstance<SpacesItem.SpaceHeader>().associate { it.name to it.rename }
        assertEquals(RenameAsk("workstation", RenameTarget.Space("sp-web"), RenameKind.Space, "website"), heads["website"])
        assertEquals(RenameAsk("workstation", RenameTarget.Space("sp-api"), RenameKind.Space, ""), heads["api"])
    }

    @Test
    fun theTabOverviewOffersTheSameTabs() {
        val ui = tabOverviewUi(hub, agentsUi(hub, 0L, res, { "" }), "workstation", "sp-web", "tb-main", spacesTexts(res))!!
        assertEquals(listOf("main" to true, "2" to true, "two" to false), ui.tabs.map { it.name to (it.rename != null) })
        assertEquals(RenameTarget.Tab("tb-2"), ui.tabs[1].rename?.target)
    }

    @Test
    fun nothingIsOfferedWhileTheMachineIsNotConnected() {
        assertNull(paneRename(offline, RenameFixtures.pricing))
        val items = spaces(offline).items
        assertTrue(items.filterIsInstance<SpacesItem.TabLine>().all { it.rename == null })
        assertTrue(items.filterIsInstance<SpacesItem.SpaceHeader>().all { it.rename == null })
        val ui = tabOverviewUi(offline, agentsUi(offline, 0L, res, { "" }), "workstation", "sp-web", null, spacesTexts(res))!!
        assertTrue(ui.tabs.all { it.rename == null })
    }

    // ---- the dialog ----

    private val tab2 = RenameAsk("workstation", RenameTarget.Tab("tb-2"), RenameKind.Tab, "")
    private val main = RenameAsk("workstation", RenameTarget.Tab("tb-main"), RenameKind.Tab, "main")

    @Test
    fun cleaningAName() {
        assertEquals("api tests", cleanName("  api \t\n tests "))
        assertEquals("ab", cleanName("a\u0007b"))
        assertEquals("", cleanName(" \t "))
    }

    @Test
    fun renameIsDisabledWhileTheNameIsUnchanged() {
        val state = RenameDialogState()
        state.open(main)
        assertEquals("the current name filled in", "main", state.text.text)
        assertFalse(state.canRename)
        state.text = TextFieldValue("  main ")
        assertFalse("the cleaned text equals the current name", state.canRename)
        state.text = TextFieldValue("tests")
        assertTrue(state.canRename)
        state.text = TextFieldValue("")
        assertTrue("an empty name is allowed", state.canRename)
        state.open(tab2)
        assertFalse("already empty: unchanged", state.canRename)
    }

    private fun submit(outcome: RenameOutcome, ask: RenameAsk = tab2, typed: String = " tests "): Pair<RenameDialogState, List<Pair<RenameAsk, String>>> {
        val calls = mutableListOf<Pair<RenameAsk, String>>()
        val state = RenameDialogState { a, name -> calls += a to name; outcome }
        state.open(ask)
        state.text = TextFieldValue(typed)
        runBlocking { state.submit() }
        return state to calls
    }

    @Test
    fun aLongPaneNameIsEditedWhole() {
        // Codex 253, finding 4: the field starts from the name as the desk holds
        // it, not the one cut for showing; unchanged is measured against it.
        val long = "Pricing page copy for the spring launch, with the new tiers, the annual discount and the FAQ"
        val ask = RenameAsk("workstation", RenameTarget.Pane("p-1"), RenameKind.Pane, long)
        val state = RenameDialogState()
        state.open(ask)
        assertEquals(long, state.text.text)
        assertFalse(state.canRename)
        val (_, calls) = submit(RenameOutcome.RENAMED, ask = ask, typed = "p" + long.drop(1))
        assertEquals(listOf(ask to "p" + long.drop(1)), calls)
    }

    @Test
    fun renamedSendsTheCleanedNameAndCloses() {
        // Scenario "Renaming a tab": "2" becomes "tests".
        val (state, calls) = submit(RenameOutcome.RENAMED)
        assertEquals(listOf(tab2 to "tests"), calls)
        assertNull(state.ask)
    }

    @Test
    fun anEmptyNameIsSentEmpty() {
        // Scenario "An empty tab name".
        val (state, calls) = submit(RenameOutcome.RENAMED, ask = main, typed = "")
        assertEquals(listOf(main to ""), calls)
        assertNull(state.ask)
    }

    @Test
    fun aTargetThatIsGoneClosesSilently() {
        val (state, _) = submit(RenameOutcome.GONE)
        assertNull(state.ask)
        assertNull(state.problem)
    }

    @Test
    fun theDeskKeptChangingKeepsTheDialogWithItsText() {
        // Scenario "The desk kept changing".
        val (state, _) = submit(RenameOutcome.DESK_KEPT_CHANGING)
        assertEquals(tab2, state.ask)
        assertEquals(RenameProblem.DeskKeptChanging, state.problem)
        assertFalse(state.busy)
        assertTrue("Rename can be tried again", state.canRename)
    }

    @Test
    fun notConnectedKeepsTheDialogWithItsText() {
        val (state, _) = submit(RenameOutcome.NOT_CONNECTED)
        assertEquals(tab2, state.ask)
        assertEquals(RenameProblem.NotConnected, state.problem)
    }

    @Test
    fun anotherFailureKeepsTheDialogAsItWas() {
        val (state, _) = submit(RenameOutcome.FAILED)
        assertEquals(tab2, state.ask)
        assertNull(state.problem)
        assertFalse(state.busy)
        assertEquals(" tests ", state.text.text)
    }

    @Test
    fun anUnchangedNameIsNotSent() {
        val (state, calls) = submit(RenameOutcome.RENAMED, ask = main, typed = "main")
        assertTrue(calls.isEmpty())
        assertEquals(main, state.ask)
    }

    @Test
    fun theLongPressMenuSitsUnderItsRowElseAbove() {
        val d = androidx.compose.ui.unit.Density(2f)
        val window = androidx.compose.ui.unit.IntSize(824, 1830)
        val panel = androidx.compose.ui.unit.IntSize(368, 112)
        val row = androidx.compose.ui.unit.IntRect(32, 568, 792, 664)
        assertEquals("16 dp in, 4 dp under", androidx.compose.ui.unit.IntOffset(64, 672), underRow(row, window, panel, d))
        val last = androidx.compose.ui.unit.IntRect(32, 1720, 792, 1816)
        assertEquals("no room below: 4 dp above", androidx.compose.ui.unit.IntOffset(64, 1600), underRow(last, window, panel, d))
    }

    // ---- the texts, word for word (proposal.md "Texts, word for word") ----

    @Test
    fun theApprovedTexts() {
        assertEquals("Rename", res.getString(R.string.rename))
        assertEquals("Rename pane", res.getString(R.string.rename_pane))
        assertEquals("Rename tab", res.getString(R.string.rename_tab))
        assertEquals("Rename space", res.getString(R.string.rename_space))
        assertEquals("Empty: the pane has no name of its own.", res.getString(R.string.rename_note_pane))
        assertEquals("Empty: the tab is called by its number.", res.getString(R.string.rename_note_tab))
        assertEquals("Empty: the space is called after its folder.", res.getString(R.string.rename_note_space))
        assertEquals("Could not rename: the desk kept changing. Try again.", res.getString(R.string.rename_desk_kept_changing))
        assertEquals("Cancel", res.getString(R.string.cancel))
        assertEquals("the existing not-connected text", "Not connected. Nothing was sent.", NOT_CONNECTED)
    }
}
