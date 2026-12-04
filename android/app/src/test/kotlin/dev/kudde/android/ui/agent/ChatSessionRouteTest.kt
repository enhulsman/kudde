package dev.kudde.android.ui.agent

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.AgentsHome
import dev.kudde.android.ui.agents.AgentsRoute
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.terminal.TerminalMetrics
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatSent
import uniffi.kudde_mobile.ChatSession
import uniffi.kudde_mobile.ChatSessions

/** "Switch session" through the real chat route (session-switch 2.3): the list, the pick, the draft kept. */
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatSessionRouteTest {
    private lateinit var rig: AgentRouteRig
    private var controller: ActivityController<AgentRouteTestActivity>? = null
    private var routeCallbacks: Application.ActivityLifecycleCallbacks? = null
    private val state get() = rig.app.chatStates.open(rig.key)
    private val chat get() = rig.ports.chat(rig.key)

    private val other = "bbbbbbbb-3333-4333-8333-333333333333"

    @Before
    fun prepare() {
        rig = AgentRouteRig()
        rig.install()
        routeCallbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is AgentRouteTestActivity) composeRoutes(activity)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }.also(rig.app::registerActivityLifecycleCallbacks)
    }

    @After
    fun close() {
        try {
            controller?.pause()?.stop()?.destroy()
        } finally {
            routeCallbacks?.let(rig.app::unregisterActivityLifecycleCallbacks)
            routeCallbacks = null
            rig.close()
        }
    }

    private fun composeRoutes(host: ComponentActivity) {
        host.setContent {
            val home = rememberSaveable(saver = AgentsHome.saver(rig.app.hubHost, isForeground = { true })) { rig.home }
            val snapshot by rig.app.hubHost.snapshot.collectAsState()
            LaunchedEffect(snapshot) { home.onSnapshot(snapshot) }
            SideEffect { rig.home = home }
            val flows = remember { MachineFlows(rig.app.hubHost) }
            KuddeTheme(dark = true) { AgentsRoute(rig.app, flows, home, ports = rig.ports) }
        }
    }

    private fun showChat() {
        rig.app.chatView.choose(true)
        rig.home.open(rig.key)
        controller = Robolectric.buildActivity(AgentRouteTestActivity::class.java)
        controller!!.setup()
        rig.await("the real terminal attaches") { rig.ports.opens.size == 1 }
        rig.advance(TerminalMetrics.SETTLE_MS * 2)
        rig.await("the chat has polled") { state.poll != null }
    }

    private fun tap(label: String) {
        val node = nodeSaying(label) ?: semanticsNodes().firstOrNull { label in it.texts() } ?: error("No node saying $label")
        assertTrue("$label is clickable", node.click())
        rig.frames()
    }

    private fun edit(text: String) {
        val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
        assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
        rig.frames()
    }

    private fun fieldText(): String = semanticsNodes()
        .single { it.config.getOrNull(SemanticsActions.SetText) != null }
        .config[SemanticsProperties.EditableText].text

    @Test
    fun aPickedSessionIsResumedAndTheDraftStays() {
        chat.listing = ChatSessions.Listed(listOf(ChatSession(other, "upload retry", "Fix the upload retry", 1_800_000_000u)))
        showChat()
        edit("Half a thought")
        tap("More options")
        tap("Switch session")
        rig.await("the list arrives") { semanticsNodes().any { "upload retry" in it.texts() } }
        assertEquals(1, chat.listed.get())
        tap("upload retry")
        rig.await("the switch is sent") { chat.switched.toList() == listOf(other) }
        rig.frames()
        assertEquals("Half a thought", fieldText())
        assertEquals("Half a thought", state.draft)
    }

    @Test
    fun thePickCarriesTheOpeningItsListCameFrom() {
        // The hub refuses a pick whose opening is not the list's own.
        chat.listing = ChatSessions.Listed(
            listOf(ChatSession(other, "upload retry", "", 1_800_000_000u)),
            opening = 7uL,
        )
        showChat()
        tap("More options")
        tap("Switch session")
        rig.await("the list arrives") { semanticsNodes().any { "upload retry" in it.texts() } }
        tap("upload retry")
        rig.await("the switch is sent") { chat.switched.toList() == listOf(other) }
        assertEquals(listOf(7uL), chat.switchedOpenings.toList())
    }

    @Test
    fun aRefusedSwitchSaysWhyAndTheDraftStays() {
        chat.listing = ChatSessions.Listed(listOf(ChatSession(other, "upload retry", "", 1_800_000_000u)))
        chat.switchAnswer = ChatSent.Refused(ChatRefusal.Changed)
        showChat()
        edit("Half a thought")
        tap("More options")
        tap("Switch session")
        rig.await("the list arrives") { semanticsNodes().any { "upload retry" in it.texts() } }
        tap("upload retry")
        rig.await("the refusal shows") { nodeSaying("This is a different session now") != null }
        assertEquals("Half a thought", fieldText())
    }

    @Test
    fun leavingClosesTheSheetWhileTheListIsOutstanding() {
        val release = CountDownLatch(1)
        chat.beforeListReturns = { release.await() }
        showChat()
        try {
            tap("More options")
            tap("Switch session")
            rig.await("the listing started") { chat.listed.get() == 1 }
            rig.home.close()
            rig.advanceBoth(500)
            assertFalse(state.sessions.open)
            assertTrue("leaving withdraws the listing on the hub", chat.cancelledSwitches.get() >= 1)
        } finally {
            release.countDown()
        }
        rig.advanceBoth(300)
        assertNull(state.sessions.listed)
    }

    @Test
    fun aLateSwitchRefusalDoesNotChangeTheChatAfterLeaving() {
        val release = CountDownLatch(1)
        chat.listing = ChatSessions.Listed(listOf(ChatSession(other, "upload retry", "", 1_800_000_000u)))
        chat.switchAnswer = ChatSent.Refused(ChatRefusal.Changed)
        chat.beforeSwitchReturns = { release.await() }
        showChat()
        try {
            tap("More options")
            tap("Switch session")
            rig.await("the list arrives") { semanticsNodes().any { "upload retry" in it.texts() } }
            tap("upload retry")
            rig.await("the switch started") { chat.switched.toList() == listOf(other) }
            assertEquals(0, chat.cancelledSwitches.get())
            rig.home.close()
            rig.advanceBoth(500)
            assertTrue("leaving withdraws the switch on the hub", chat.cancelledSwitches.get() >= 1)
        } finally {
            release.countDown()
        }
        rig.advanceBoth(300)
        assertNull(state.refusal)
    }

    @Test
    fun whileTheAgentWorksTheItemOpensNothing() {
        chat.current = chat.current.copy(status = "working")
        showChat()
        tap("More options")
        val item = semanticsNodes().first { "Switch session" in it.texts() }
        assertNotNull(item.config.getOrNull(SemanticsProperties.Disabled))
        item.click()
        rig.frames()
        rig.advanceBoth(300)
        assertEquals(0, chat.listed.get())
    }
}
