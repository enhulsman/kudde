package dev.kudde.android.ui.agents

import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agent.AgentRouteRig
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.terminal.TerminalInputView
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import dev.kudde.android.testing.KuddeTestRunner
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.SubAgent
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class SubAgentPeekTest {
    private val rig = AgentRouteRig()
    private var controller: ActivityController<ComponentActivity>? = null
    private val activity get() = controller!!.get()
    private var wasSpaces = false

    @Before
    fun install() {
        rig.install()
        wasSpaces = rig.app.homeView.spaces
        rig.app.homeView.choose(false)
    }

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        rig.frames()
        rig.app.homeView.choose(wasSpaces)
        rig.close()
    }

    @Test
    fun longPressShowsEachChildAndItsStateAsOneClickableItem() {
        showParent()
        assertNotNull(nodeSaying("Sub-agents"))
        for (label in listOf("write tests · working", "review docs · idle")) {
            val spoken = semanticsNodes().filter { label in it.texts() }
            assertEquals(label, 1, spoken.size)
            assertEquals(listOf(label), spoken.single().texts())
            assertTrue(spoken.single().clickable())
        }
        assertNull(nodeSaying("write tests"))
        assertNull(nodeSaying("review docs"))
        assertTrue(rig.ports.opens.isEmpty())
    }

    @Test
    fun noChildrenHidesTheSection() {
        showParent(emptyList())
        assertNotNull(nodeSaying("Close"))
        assertNull(nodeSaying("Sub-agents"))
    }

    @Test
    fun aChildOpensHalfHeightAndTappingOrDraggingTheTerminalCannotTakeOver() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        assertEquals(AgentKey("workstation", "t2"), opened.key)
        assertFalse(opened.lead)
        val terminal = nodeSaying("Terminal")!!
        val root = activity.findViewById<View>(android.R.id.content)
        assertTrue(terminal.boundsInWindow.top > root.height * 0.45f)
        assertTrue(terminal.boundsInWindow.top < root.height * 0.66f)
        val point = terminal.boundsInWindow.center
        touch(point.x, point.y, point.y)
        touch(point.x, point.y, point.y - 90f)
        assertFalse(hasInput(root))
        assertNull(nodeSaying("Show keyboard"))
        val chip = semanticsNodes().single { it.texts().any { text -> text.startsWith("Watching at desk size") } }
        assertFalse(chip.clickable())
        assertFalse(chip.texts().single().contains("tap to type"))
        assertTrue(opened.view.calls.none { it == "lead" || it.startsWith("scroll ") || it.startsWith("size ") })
        activity.onBackPressedDispatcher.onBackPressed()
        rig.frames()
        assertNotNull(nodeSaying("Sub-agents"))
        assertNull(nodeSaying("Terminal"))
        assertTrue("observer detached", "detach" in opened.view.calls)
    }

    @Test
    fun draggingTheSheetUpExpandsTheTerminal() {
        showParent()
        openPeek()
        val bounds = nodeSaying("Terminal")!!.boundsInWindow
        val handle = semanticsNodes().single { it.config.getOrNull(SemanticsActions.Expand) != null }.boundsInWindow
        touch(handle.center.x, handle.center.y, handle.center.y - bounds.top * 0.8f)
        val expanded = nodeSaying("Terminal")!!.boundsInWindow
        assertTrue("full-height terminal begins near the top ($bounds -> $expanded)", expanded.top < bounds.top / 2)
        assertEquals("expansion preserves the observer", 1, rig.ports.opens.size)
    }

    @Test
    fun anEndedChildKeepsItsLastViewAndTheEndedMessage() {
        showParent()
        openPeek()
        val opened = rig.ports.opens.single()
        opened.listener.onState(TermState(TermPhase.Ended("The terminal closed"), 0u, 0u))
        opened.listener.onState(TermState(TermPhase.Failed("Gone"), 0u, 0u))
        rig.publish(subAgentSnapshot(subAgents.drop(1)))
        rig.frames()
        draw()
        val ended = nodeSaying("Ended.")!!.boundsInWindow
        val terminal = nodeSaying("Terminal")!!.boundsInWindow
        assertTrue("Ended at the bottom of the terminal ($ended versus $terminal)", ended.center.y > terminal.center.y)
        assertEquals(1, rig.ports.opens.size)
    }

    private fun showParent(children: List<SubAgent> = subAgents) {
        rig.publish(subAgentSnapshot(children))
        ShadowChoreographer.setPaused(false)
        try {
            controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        } finally {
            PopupSafeClock.paused()
        }
        val flows = MachineFlows(rig.app.hubHost)
        activity.setContent {
            KuddeTheme(dark = true) { AgentsRoute(rig.app, flows, rig.home, rig.ports) }
        }
        rig.frames()
        val row = semanticsNodes().single { "website update" in it.texts() }
        assertTrue(row.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() == true)
        rig.frames()
    }

    private fun openPeek() {
        assertTrue(nodeSaying("write tests · working")!!.click())
        rig.frames()
        draw()
        assertNotNull(nodeSaying("Terminal"))
    }

    private fun draw() {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    private fun touch(x: Float, from: Float, to: Float) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float, ms: Long) {
            MotionEvent.obtain(down, down + ms, action, x, y, 0).also {
                activity.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, from, 0)
        if (from != to) {
            for (i in 1..8) {
                send(MotionEvent.ACTION_MOVE, from + (to - from) * i / 8, i * 24L)
                rig.frames(1)
            }
        }
        send(MotionEvent.ACTION_UP, to, 220)
        rig.frames()
    }

    private fun hasInput(view: View): Boolean = when (view) {
        is TerminalInputView -> true
        is ViewGroup -> (0 until view.childCount).any { hasInput(view.getChildAt(it)) }
        else -> false
    }
}

internal val subAgents = listOf(
    SubAgent("t2", "t1", "write tests", true),
    SubAgent("t3", "t1", "review docs", false),
)

internal fun subAgentSnapshot(children: List<SubAgent> = subAgents) = snapshot(
    listOf(connected("workstation")),
    listOf(row("t1", AgentAttention.WORKING, name = "website update").copy(subAgents = children)),
)
