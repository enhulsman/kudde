package dev.kudde.android.ui.agents

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.SessionFixture
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalInputHandle
import dev.kudde.android.ui.terminal.TerminalScreen
import dev.kudde.android.ui.terminal.TerminalScreenState
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.terminal.spokenTitle
import dev.kudde.android.ui.terminal.terminalUi
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

// mute-session spec, "One agent can be muted": a muted agent shows a crossed
// bell after its name in the Agents list and the terminal screen's title, read
// by TalkBack as "muted" after the name; "Mute alerts" is offered only for a
// terminal that reports agent status. Reads the merged semantics tree, which
// is what TalkBack is given: a content description on the bell would replace
// the row's text, so "muted" must be text, in order after the name.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class MutedAgentTest {
    private val res = RuntimeEnvironment.getApplication().resources
    private val ws = listOf(connected("workstation"))

    private val hub = snapshot(
        ws,
        listOf(
            row("t1", AgentAttention.NEEDS_YOU, name = "docs nav", kind = "Permission", label = "Permission: Run npm test?",
                request = "Run npm test?", muted = true),
            row("t2", AgentAttention.WORKING, name = "orchestrator", label = "Working", muted = true),
            row("t3", AgentAttention.WORKING, name = "api tests", label = "Working"),
        ),
        others = listOf(other("t4", name = "zsh")),
    )

    @Test
    fun theRowsCarryTheMark() {
        val ui = agentsUi(hub, NOW, res, { "08:00" })
        assertEquals(listOf(true), ui.needsYou.map { it.muted })
        assertEquals(listOf(true, false), ui.working.map { it.muted })
    }

    @Test
    fun aMutedRowReadsMutedRightAfterItsName() {
        val nodes = mergedNodes { list() }
        val muted = nodes.single { "orchestrator" in it.texts }
        assertEquals("muted", muted.texts[muted.texts.indexOf("orchestrator") + 1])
        assertFalse("a description would replace the row's text", "muted" in muted.descriptions)
        val plain = nodes.single { "api tests" in it.texts }
        assertFalse("muted" in plain.texts)
    }

    @Test
    fun aMutedNeedsYouCardReadsMutedRightAfterItsName() {
        val card = mergedNodes { list() }.single { "docs nav" in it.texts }
        assertEquals("muted", card.texts[card.texts.indexOf("docs nav") + 1])
        assertEquals("Permission: Run npm test?", card.state)
    }

    @Test
    fun theTitleSaysMutedAfterTheName() {
        val ui = terminalUi(hub, AgentKey("workstation", "t2"), res)
        assertTrue(ui.header.muted)
        assertEquals("orchestrator, muted, website · workstation", spokenTitle(ui, res))
        val plain = terminalUi(hub, AgentKey("workstation", "t3"), res)
        assertFalse(plain.header.muted)
        assertEquals("api tests, website · workstation", spokenTitle(plain, res))
    }

    @Test
    fun theTitleBarReadsTheSpokenTitle() {
        val key = AgentKey("workstation", "t2")
        val session = TerminalSession(key) { it.run() }
        session.attach(FakeTerminalView())
        session.listener.onState(TermState(TermPhase.Watching, 96u, 44u))
        session.listener.onFrame(SessionFixture.frame(96, 44, wide = true, bottom = false))
        val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
        val nodes = mergedNodes {
            TerminalScreen(terminalUi(hub, key, res), session, TerminalScreenState(), actions, TerminalInputHandle.None)
        }
        assertNotNull(nodes.singleOrNull { it.descriptions == listOf("orchestrator, muted, website · workstation") })
    }

    @Test
    fun muteIsOfferedForAnAgentOnAConnectedMachineOnly() {
        assertTrue(terminalUi(hub, AgentKey("workstation", "t2"), res).muteOffered)
        assertTrue(terminalUi(hub, AgentKey("workstation", "t3"), res).muteOffered)
        assertFalse("a plain terminal does not alert", terminalUi(hub, AgentKey("workstation", "t4"), res).muteOffered)
        assertFalse("gone", terminalUi(hub, AgentKey("workstation", "t9"), res).muteOffered)
        val dropped = hub.copy(machines = listOf(unreachable("workstation", NOW - 60_000)))
        assertFalse("not connected", terminalUi(dropped, AgentKey("workstation", "t2"), res).muteOffered)
    }

    @Composable
    private fun list() {
        AgentsScreen(
            ui = agentsUi(hub, NOW, res, { "08:00" }), othersExpanded = false, sheet = null,
            clock = mutableLongStateOf(NOW), spin = false, actions = AgentsActions.Preview,
        )
    }

    /** What TalkBack is given for one merged node. */
    private data class Spoken(val descriptions: List<String>, val texts: List<String>, val state: String?)

    private fun mergedNodes(content: @Composable () -> Unit): List<Spoken> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent { KuddeTheme(dark = true) { Box(Modifier.fillMaxSize()) { content() } } }
        shadowOf(Looper.getMainLooper()).idle()
        val composeView = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        val root = composeView.getChildAt(0) as ViewRootForTest
        val all = mutableListOf<Spoken>()
        fun walk(node: SemanticsNode) {
            all += Spoken(
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty(),
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text },
                node.config.getOrNull(SemanticsProperties.StateDescription),
            )
            node.children.forEach(::walk)
        }
        walk(root.semanticsOwner.rootSemanticsNode)
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        return all
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
