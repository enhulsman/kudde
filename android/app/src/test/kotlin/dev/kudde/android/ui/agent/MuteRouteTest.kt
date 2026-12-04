package dev.kudde.android.ui.agent

import android.app.Notification
import android.app.NotificationManager
import dev.kudde.android.push.Alerts
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.spaces.SpacesFixtures
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.AgentProcess

// mute-session spec, "One agent can be muted" through the real route: the
// title-bar menu offers "Mute alerts", and "Unmute alerts" while muted;
// choosing one sets or removes the label through the hub, off the main
// thread; a mute that took removes the agent's shown alert ("An alert
// already shown"), and only that one. The chat's bar has the same item.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class MuteRouteTest {
    private val mutes = CopyOnWriteArrayList<Pair<AgentKey, Boolean>>()
    private val processes = CopyOnWriteArrayList<AgentProcess>()
    private val threads = CopyOnWriteArrayList<Thread>()

    private fun AgentRouteScenario.recordMutes() {
        val ports = rig.ports
        routePorts = object : AgentPorts by ports {
            override fun setMuted(key: AgentKey, mute: Boolean, pid: Long, start: ULong?): Boolean = ports.io.call {
                processes += AgentProcess(pid, start)
                mutes += key to mute
                threads += Thread.currentThread()
                true
            }
        }
    }

    private fun AgentRouteScenario.notify(address: String) {
        val manager = rig.app.getSystemService(NotificationManager::class.java)
        val note = Notification.Builder(rig.app, "needs-you").setSmallIcon(android.R.drawable.ic_dialog_alert).build()
        manager.notify(Alerts.agentTag(rig.key.machine, address), 1, note)
    }

    private fun AgentRouteScenario.shownTags(): List<String> =
        rig.app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.tag }

    private fun AgentRouteScenario.withProcess(chatProcess: AgentProcess? = null) {
        val chat = rig.ports.chat(rig.key)
        chat.current = chat.current.copy(process = chatProcess)
        val snapshot = SpacesFixtures.overviewRender
        rig.publish(snapshot.copy(agents = snapshot.agents.map { row ->
            if (row.address == rig.key.address) row.copy(foregroundPid = 4242L) else row
        }))
    }

    private fun AgentRouteScenario.mutedT1() {
        val s = rig.snapshot
        rig.publish(s.copy(agents = s.agents.map { if (it.address == rig.key.address) it.copy(muted = true) else it }))
        rig.frames()
        draw()
    }

    @Test
    fun muteAlertsSetsTheLabelOffTheMainThreadAndRemovesTheShownAlert() = AgentRouteScenario().use { host ->
        host.recordMutes()
        host.withProcess(AgentProcess(4300L, 9002uL))
        host.show()
        host.notify("t1")
        host.notify("t2")
        host.tap("More options")
        assertNotNull(nodeSaying("Mute alerts"))
        assertNull(nodeSaying("Unmute alerts"))
        host.tap("Mute alerts")
        host.rig.await("the label is set") { mutes.isNotEmpty() && host.shownTags().size == 1 }
        assertEquals(listOf(host.rig.key to true), mutes.toList())
        assertEquals(listOf(AgentProcess(4242L, null)), processes.toList())
        assertTrue("not on the main thread", threads.none { it == android.os.Looper.getMainLooper().thread })
        assertEquals(listOf(Alerts.agentTag("workstation", "t2")), host.shownTags())
    }

    @Test
    fun aMutedAgentsMenuOffersUnmuteWhichKeepsNotifications() = AgentRouteScenario().use { host ->
        host.recordMutes()
        host.withProcess(AgentProcess(4242L, 9001uL))
        host.show()
        host.mutedT1()
        host.notify("t1")
        host.tap("More options")
        assertNull(nodeSaying("Mute alerts"))
        host.tap("Unmute alerts")
        host.rig.await("the label is removed") { mutes.isNotEmpty() }
        host.rig.frames()
        assertEquals(listOf(host.rig.key to false), mutes.toList())
        assertEquals(listOf(AgentProcess(4242L, 9001uL)), processes.toList())
        assertEquals(listOf(Alerts.agentTag("workstation", "t1")), host.shownTags())
    }

    @Test
    fun aRefusedMuteRemovesNoAlert() = AgentRouteScenario().use { host ->
        val ports = host.rig.ports
        host.routePorts = object : AgentPorts by ports {
            override fun setMuted(key: AgentKey, mute: Boolean, pid: Long, start: ULong?): Boolean = ports.io.call {
                processes += AgentProcess(pid, start)
                mutes += key to mute
                false
            }
        }
        host.withProcess()
        host.show()
        host.notify("t1")
        host.tap("More options")
        host.tap("Mute alerts")
        host.rig.await("the desk answered") { mutes.isNotEmpty() }
        host.rig.frames()
        assertEquals(listOf(Alerts.agentTag("workstation", "t1")), host.shownTags())
    }

    @Test
    fun theChatsBarOffersTheSameItem() = AgentRouteScenario().use { host ->
        host.recordMutes()
        host.withProcess(AgentProcess(4242L, 9001uL))
        host.show(chat = true)
        host.tap("More options")
        host.tap("Mute alerts")
        host.rig.await("the label is set") { mutes.isNotEmpty() }
        assertEquals(listOf(host.rig.key to true), mutes.toList())
        assertEquals(listOf(AgentProcess(4242L, 9001uL)), processes.toList())
    }
}
