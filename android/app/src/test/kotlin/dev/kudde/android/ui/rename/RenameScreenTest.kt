package dev.kudde.android.ui.rename

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.click
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.longClick
import dev.kudde.android.testing.longClickable
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.setText
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.AgentsActions
import dev.kudde.android.ui.agents.agentsUi
import dev.kudde.android.ui.chat.ChatImageSource
import dev.kudde.android.ui.chat.ChatScreen
import dev.kudde.android.ui.chat.ChatState
import dev.kudde.android.ui.rename.RenameFixtures.hub
import dev.kudde.android.ui.rename.RenameFixtures.offline
import dev.kudde.android.ui.spaces.SpacesScreen
import dev.kudde.android.ui.spaces.TabOverviewScreen
import dev.kudde.android.ui.spaces.spacesTexts
import dev.kudde.android.ui.spaces.spacesUi
import dev.kudde.android.ui.spaces.tabOverviewUi
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.SessionFixture
import dev.kudde.android.ui.terminal.TerminalInputHandle
import dev.kudde.android.ui.terminal.TerminalScreen
import dev.kudde.android.ui.terminal.TerminalScreenState
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.terminal.TitleBarMenuState
import dev.kudde.android.ui.terminal.terminalActions
import dev.kudde.android.ui.terminal.terminalUi
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.DeskCellView
import uniffi.kudde_mobile.DeskPaneView
import uniffi.kudde_mobile.DeskTabView
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.RenameOutcome
import uniffi.kudde_mobile.RenameTarget
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

// spaces spec, "Panes, tabs and spaces can be renamed from the phone": "Rename"
// in the terminal's and the chat's title-bar menu for a terminal in a pane
// (spoken "Rename pane"), in a long press's menu on a tab line, an overview tab
// (spoken "Rename tab") and a space header (spoken "Rename space"); each opens
// its dialog with the current name, its note, Cancel and Rename, Rename
// disabled while unchanged; the outcome's text in the dialog. Menus draw in a
// Popup's own window, so the class runs under PopupSafeClock (TitleBarMenuTest).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class RenameScreenTest {
    @Suppress("unused")
    private val clock = PopupSafeClock.paused()
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val res = activity.resources
    private val calls = mutableListOf<Pair<RenameTarget, String>>()
    private var outcome = RenameOutcome.RENAMED
    private val rename = RenameDialogState { ask, name -> calls += ask.target to name; outcome }.apply { focusField = false }
    private var changes = 0

    @After
    fun close() {
        controller.pause().stop().destroy()
        idle()
    }

    private fun idle() = BoundedFrames.settle(minFrames = 3)

    private fun show(content: @Composable () -> Unit) {
        activity.setContent { KuddeTheme(dark = true) { content() } }
        idle()
    }

    private fun showSpaces(s: HubSnapshot = hub) {
        val ui = spacesUi(s, agentsUi(s, 0L, res, { "" }), spacesTexts(res))
        show { SpacesScreen(ui, mutableLongStateOf(0L), spin = false, actions = AgentsActions.Preview, onTab = { _, _, _ -> }, rename = rename) }
    }

    private fun showOverview(s: HubSnapshot = hub) {
        val ui = tabOverviewUi(s, agentsUi(s, 0L, res, { "" }), "workstation", "sp-web", "tb-main", spacesTexts(res))!!
        show { TabOverviewScreen(ui, mutableLongStateOf(0L), spin = false, onBack = {}, onTab = {}, onOpen = {}, rename = rename) }
    }

    private val view = FakeTerminalView()
    private val actions get() = terminalActions(TerminalScreenState(), onBack = {}, onOpen = {}, onSwipe = { false }, onTab = { true }, onPhoneGrid = {})

    private fun showTerminal(key: dev.kudde.android.ui.agents.AgentKey = RenameFixtures.pricing) {
        val session = TerminalSession(key) { it.run() }
        session.attach(view)
        session.listener.onState(TermState(TermPhase.Watching, 96u, 44u))
        session.listener.onFrame(SessionFixture.frame(96, 44, wide = true, bottom = false))
        val ui = terminalUi(hub, key, res)
        show {
            TerminalScreen(ui, session, TerminalScreenState(), actions, TerminalInputHandle.None, composeFocus = false,
                onChat = {}, onChanges = { changes++ }, onMap = {}, menuState = TitleBarMenuState(), rename = rename)
        }
    }

    private fun showChat() {
        val poll = ChatPoll(
            found = ChatFound.FOUND, answered = true, agent = "claude", title = "", version = "", status = "idle",
            health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = emptyList(),
            gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
        )
        val images = object : ChatImageSource {
            override fun cached(key: String): ImageBitmap? = null
            override suspend fun load(key: String): ImageBitmap? = null
        }
        val ui = terminalUi(hub, RenameFixtures.pricing, res)
        show {
            ChatScreen(ui.header, actions, poll, ChatState(), images, { 0L }, onTerminal = {}, onPick = {}, onSend = {}, animate = false,
                onChanges = { changes++ }, map = ui.map, onMap = {}, menuState = TitleBarMenuState(), paneRename = ui.rename, rename = rename)
        }
    }

    // ---- finding things ----

    private fun spoken(prefix: String) = semanticsNodes().first { n -> n.descriptions().any { it.startsWith(prefix) } }
    private fun tabLine(name: String) = spoken("Tab $name,")
    private fun header(name: String) = spoken(name)
    /** A menu item: spoken as [spoken] alone (the field the dialog titles the same way is editable). */
    private fun menuItem(spoken: String) = semanticsNodes().singleOrNull {
        it.descriptions() == listOf(spoken) && it.texts().isEmpty() && it.config.getOrNull(SemanticsProperties.EditableText) == null
    }
    /** The dialog's field, labelled by its title (the chat's message box is a field too). */
    private fun field() = semanticsNodes().singleOrNull {
        it.config.getOrNull(SemanticsProperties.EditableText) != null && it.descriptions().any { d -> d.startsWith("Rename ") }
    }
    private fun button(label: String) = semanticsNodes().last { it.texts() == listOf(label) }
    private fun shown(text: String) = semanticsNodes().any { text in it.texts() }
    private fun SemanticsNode.disabled() = config.getOrNull(SemanticsProperties.Disabled) != null

    private fun more() {
        assertTrue(semanticsNodes().first { "More options" in it.descriptions() }.click())
        BoundedFrames.step(2)
    }

    /** Opens the long press's menu on [node] and chooses its item, spoken [spoken]. */
    private fun renameBy(node: SemanticsNode, spoken: String) {
        assertTrue("a long press", node.longClick())
        BoundedFrames.step(2)
        val item = menuItem(spoken)
        assertNotNull("the menu offers $spoken", item)
        assertTrue(item!!.click())
        idle()
    }

    private fun dialogShows(title: String, current: String, note: String) {
        assertTrue("titled $title", shown(title))
        assertEquals(current, field()!!.config.getOrNull(SemanticsProperties.EditableText)?.text)
        assertTrue(note, shown(note))
        assertTrue(shown("Cancel"))
        assertTrue("Rename disabled while unchanged", button("Rename").disabled())
    }

    private fun typeAndRename(text: String) {
        assertTrue(field()!!.setText(text))
        idle()
        assertFalse(button("Rename").disabled())
        assertTrue(button("Rename").click())
        idle()
    }

    // ---- tabs and spaces ----

    @Test
    fun renamingATabFromItsLine() {
        // Scenario "Renaming a tab": long press "2", Rename, "tests", Rename.
        showSpaces()
        renameBy(tabLine("2"), "Rename tab")
        dialogShows("Rename tab", "", "Empty: the tab is called by its number.")
        typeAndRename("tests")
        assertEquals(listOf(RenameTarget.Tab("tb-2") to "tests"), calls)
        assertNull("the dialog closed", field())
    }

    @Test
    fun anEmptyTabName() {
        // Scenario "An empty tab name": the field cleared, Rename writes it empty.
        showSpaces()
        renameBy(tabLine("main"), "Rename tab")
        dialogShows("Rename tab", "main", "Empty: the tab is called by its number.")
        typeAndRename("")
        assertEquals(listOf(RenameTarget.Tab("tb-main") to ""), calls)
    }

    @Test
    fun renamingASpaceFromItsHeader() {
        showSpaces()
        renameBy(header("website"), "Rename space")
        dialogShows("Rename space", "website", "Empty: the space is called after its folder.")
        typeAndRename("site")
        assertEquals(listOf(RenameTarget.Space("sp-web") to "site"), calls)
    }

    @Test
    fun renamingATabInTheOverview() {
        showOverview()
        renameBy(tabLine("2"), "Rename tab")
        dialogShows("Rename tab", "", "Empty: the tab is called by its number.")
        typeAndRename("docs")
        assertEquals(listOf(RenameTarget.Tab("tb-2") to "docs"), calls)
    }

    @Test
    fun anOpenOverviewMenuStaysWithItsTab() {
        // Codex 253, finding 6: long press "2"; while its menu is open the desk
        // closes "main", before it. Rename still renames "2", not the tab that
        // took its place.
        val three = DeskTabView("tb-3", "three", listOf(DeskCellView(DeskPaneView.Terminal("t6"), 0f, 0f, 1f, 1f, "p-7", null)), "three", true)
        fun withTabs(vararg tabs: DeskTabView): HubSnapshot {
            val m = hub.machines[0]
            val spaces = listOf(RenameFixtures.WEBSITE.copy(tabs = tabs.toList()), RenameFixtures.API)
            return hub.copy(machines = listOf(m.copy(desk = m.desk!!.copy(spaces = spaces))))
        }
        fun ui(s: HubSnapshot) = tabOverviewUi(s, agentsUi(s, 0L, res, { "" }), "workstation", "sp-web", "tb-3", spacesTexts(res))!!
        val shown = mutableStateOf(ui(withTabs(RenameFixtures.MAIN, RenameFixtures.TWO, three)))
        show { TabOverviewScreen(shown.value, mutableLongStateOf(0L), spin = false, onBack = {}, onTab = {}, onOpen = {}, rename = rename) }
        assertTrue("a long press", tabLine("2").longClick())
        BoundedFrames.step(2)
        assertNotNull("the menu is open", menuItem("Rename tab"))
        shown.value = ui(withTabs(RenameFixtures.TWO, three))
        idle()
        val item = menuItem("Rename tab")
        assertNotNull("the menu is still open", item)
        assertTrue(item!!.click())
        idle()
        dialogShows("Rename tab", "", "Empty: the tab is called by its number.")
        typeAndRename("docs")
        assertEquals(listOf(RenameTarget.Tab("tb-2") to "docs"), calls)
    }

    @Test
    fun noLongPressWhereRenameCannotWork() {
        showSpaces()
        assertFalse("a tab whose id the reading made up", tabLine("two").longClickable())
        showSpaces(offline)
        assertFalse("not connected: tab", tabLine("main").longClickable())
        assertFalse("not connected: space", header("website").longClickable())
        showOverview(offline)
        assertFalse("not connected: overview tab", tabLine("main").longClickable())
    }

    @Test
    fun cancelClosesWithoutRenaming() {
        showSpaces()
        renameBy(tabLine("main"), "Rename tab")
        assertTrue(field()!!.setText("tests"))
        assertTrue(button("Cancel").click())
        idle()
        assertNull(field())
        assertTrue(calls.isEmpty())
    }

    // ---- panes ----

    @Test
    fun renamingAPaneFromTheTerminalsMenu() {
        // Scenario "Renaming a pane": Rename in the title-bar menu, "server" becomes "api".
        showTerminal()
        more()
        assertNotNull("Changes stays", semanticsNodes().singleOrNull { it.texts() == listOf("Changes") })
        val item = menuItem("Rename pane")
        assertNotNull("Rename, read as Rename pane", item)
        assertTrue(item!!.click())
        idle()
        dialogShows("Rename pane", "server", "Empty: the pane has no name of its own.")
        typeAndRename("api")
        assertEquals(listOf(RenameTarget.Pane("p-1") to "api"), calls)
        assertEquals(0, changes)
    }

    @Test
    fun notInAPaneTheMenuHasNoRename() {
        // Scenario "Not in a pane".
        showTerminal(RenameFixtures.changelog)
        more()
        assertNotNull(semanticsNodes().singleOrNull { it.texts() == listOf("Changes") })
        assertNull(menuItem("Rename pane"))
        assertTrue(semanticsNodes().none { "Rename" in it.texts() })
    }

    @Test
    fun theChatsMenuRenamesThePaneToo() {
        showChat()
        more()
        assertTrue(menuItem("Rename pane")!!.click())
        idle()
        dialogShows("Rename pane", "server", "Empty: the pane has no name of its own.")
        typeAndRename("")
        assertEquals(listOf(RenameTarget.Pane("p-1") to ""), calls)
    }

    // ---- outcomes ----

    @Test
    fun theDeskKeptChanging() {
        // Scenario "The desk kept changing".
        outcome = RenameOutcome.DESK_KEPT_CHANGING
        showSpaces()
        renameBy(tabLine("2"), "Rename tab")
        typeAndRename("tests")
        assertTrue(shown("Could not rename: the desk kept changing. Try again."))
        assertNotNull("the dialog stays", field())
    }

    @Test
    fun notConnectedShowsTheNotConnectedText() {
        outcome = RenameOutcome.NOT_CONNECTED
        showSpaces()
        renameBy(tabLine("2"), "Rename tab")
        typeAndRename("tests")
        assertTrue(shown("Not connected. Nothing was sent."))
        assertNotNull(field())
    }
}
