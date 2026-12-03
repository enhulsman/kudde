package dev.kudde.android.ui.agent

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.AgentsHome
import dev.kudde.android.ui.agents.AgentsRoute
import dev.kudde.android.ui.chat.ChatWaitRowsTest
import dev.kudde.android.ui.chat.bottomRows
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.terminal.TerminalMetrics
import dev.kudde.android.ui.terminal.cellsOf
import dev.kudde.android.ui.terminal.frameOf
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

// waiting-rows (issue 39), task 2.2 through the real host: the rows under the
// waiting line are the terminal session's own screen, the one the wait
// decision reads; they follow it, hide while it is not live and go with the line.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class WaitingRowsRouteTest {
    private lateinit var rig: AgentRouteRig
    private var controller: ActivityController<AgentRouteTestActivity>? = null
    private val activity get() = controller!!.get()
    private val state get() = rig.app.chatStates.open(rig.key)
    private val opened get() = rig.ports.opens.single()
    private var routeCallbacks: Application.ActivityLifecycleCallbacks? = null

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
            controller?.let { c ->
                val now = SystemClock.uptimeMillis()
                val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                try {
                    try { c.get().window.decorView.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                } finally {
                    c.pause().stop().destroy()
                }
            }
        } finally {
            if (::rig.isInitialized) {
                try {
                    routeCallbacks?.let(rig.app::unregisterActivityLifecycleCallbacks)
                    routeCallbacks = null
                } finally {
                    rig.close()
                }
            }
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
    }

    /** The desk's screen shows [lines] from the top, the rest blank. */
    private fun paint(lines: List<String>, phase: TermPhase = TermPhase.Watching) {
        val o = opened
        o.listener.onState(TermState(phase, DESK_COLS.toUShort(), DESK_ROWS.toUShort()))
        o.listener.onFrame(frameOf(DESK_COLS, DESK_ROWS, lines.withIndex().associate { (i, l) -> i to cellsOf(l) }))
        rig.frames()
    }

    /** The list lays its new items out on a draw, which this surface never does by itself. */
    private fun drawn() {
        val view = activity.window.decorView
        view.draw(Canvas(Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)))
    }

    private fun allTexts(): List<String> {
        drawn()
        return semanticsNodes().flatMap { it.texts() }
    }
    private fun shown(screen: List<String>) = bottomRows(screen).filter { it.isNotBlank() }
    private val waitText = "Waiting for the terminal: /model may have opened a dialog there."

    @Test
    fun theRowsAreTheTerminalsScreenAndFollowIt() {
        showChat()
        paint(ChatWaitRowsTest.claudeIdle)
        val field = semanticsNodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
        assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("/model")))
        rig.frames()
        assertTrue(nodeSaying("Send")!!.click())
        rig.frames()
        paint(ChatWaitRowsTest.claudePicker)
        rig.advance(3_200)
        rig.await("the waiting line shows with the picker's rows") {
            waitText in allTexts() && shown(ChatWaitRowsTest.claudePicker).all { it in allTexts() }
        }
        // The rows drawn are the ones the wait decision read: the session's own screen.
        val screen = ChatWaitRowsTest.claudePicker + List(DESK_ROWS - ChatWaitRowsTest.claudePicker.size) { "" }
        assertEquals(bottomRows(screen), state.pending.single().waitRows)

        // A tap on a row reaches neither the terminal nor the chat's send.
        val calls = opened.view.calls.toList()
        val pending = state.pending
        val row = semanticsNodes().first { " ❯ 2. Steady                  Everyday work ✔" in it.texts() }
        val x = row.positionInRoot.x + row.size.width / 2f
        val y = row.positionInRoot.y + row.size.height / 2f
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(down, down, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            activity.window.decorView.dispatchTouchEvent(e)
            e.recycle()
            rig.frames(2)
        }
        assertEquals("nothing typed into the terminal", calls, opened.view.calls.toList())
        assertEquals("nothing sent from the chat", pending.map { it.id }, state.pending.map { it.id })

        // The person at the desk moves the choice down one line.
        paint(ChatWaitRowsTest.claudeMoved)
        rig.await("the panel follows the screen") { " ❯ 3. Quick                   Short answers" in allTexts() }

        // The connection drops: the rows hide, the line and its button stay.
        opened.listener.onState(TermState(TermPhase.Waiting, DESK_COLS.toUShort(), DESK_ROWS.toUShort()))
        rig.await("the rows hide while the screen is not live") { shown(ChatWaitRowsTest.claudeMoved).none { it in allTexts() } }
        assertTrue(waitText in allTexts())
        assertNotNull(semanticsNodes().firstOrNull { "Show the terminal" in it.texts() || "Show the terminal" in it.descriptions() })

        // Back, and the dialog answered at the desk: the line and its rows go.
        paint(ChatWaitRowsTest.claudeIdle)
        rig.await("the line and its rows go") {
            waitText !in allTexts() && shown(ChatWaitRowsTest.claudeMoved).none { it in allTexts() }
        }
    }

    private companion object {
        /** The desk's terminal: 120 columns, as wide as the picker's rule. */
        const val DESK_COLS = 120
        const val DESK_ROWS = 30
    }
}
