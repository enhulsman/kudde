package dev.kudde.android.ui.agent

import android.os.SystemClock
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.chat.ENTER_AGAIN_MS
import dev.kudde.android.ui.chat.pendingFor
import dev.kudde.android.ui.terminal.cellsOf
import dev.kudde.android.ui.terminal.frameOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import dev.kudde.android.testing.nodeSaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatAsk
import uniffi.kudde_mobile.ChatOption
import uniffi.kudde_mobile.ChatQuestion
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState

// Review 2026-12-07, m4: the poll body suspends while it presses Enter again (a take-back
// holds the lock, or the call itself goes to the IO thread). Whatever the chat shows must
// not lag the new poll across that wait: the question card, the live rows and the turn end
// follow the poll first, and the press goes last.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatPollOrderRouteTest {
    private val cols = 120
    private val rows = 30

    @Test
    fun theCardAndTheLiveRowsFollowAPollWhoseEnterAgainIsStillRunning() = AgentRouteScenario().use { s ->
        s.show(chat = true)
        val held = CountDownLatch(1)
        val inside = CountDownLatch(1)
        val chat = s.rig.ports.chat(s.rig.key)
        chat.onEnterAgain = {
            inside.countDown()
            held.await(5, TimeUnit.SECONDS)
        }
        // The desk shows the message still sitting in Claude Code's box.
        val screen = listOf("Done.", "─".repeat(40), "❯ hello", "─".repeat(40), "  ? for shortcuts")
        val o = s.rig.ports.opens.last()
        o.listener.onState(TermState(TermPhase.Watching, cols.toUShort(), rows.toUShort()))
        o.listener.onFrame(frameOf(cols, rows, screen.withIndex().associate { (i, l) -> i to cellsOf(l) }))
        s.rig.frames()
        // Typed long enough ago for Enter to go again.
        val now = SystemClock.uptimeMillis()
        val typedAt = now - ENTER_AGAIN_MS - 500
        s.state.pending = listOf(pendingFor(1, "hello", 0, emptyList(), "idle", typedAt).typed(typedAt))
        val ask = ChatAsk(
            text = "Which login?", header = "Login", multi = false, answerable = true,
            options = listOf(ChatOption("Password", "", null), ChatOption("Passkey", "", null)),
        )
        val newRow = ChatRow("20:0", "said", "A new answer", "", emptyList(), emptyList())
        chat.publish(
            chat.current.copy(
                rows = chat.current.rows + newRow,
                question = ChatQuestion("toolu_02", readable = true, questions = listOf(ask, ask), texts = emptyList(), step = 1u, review = false, codex = true),
            ),
        )
        s.rig.await("the poll reached its Enter again") { inside.count == 0L }
        try {
            assertEquals("the card is on the new question's step", 1, s.state.card.at)
            assertNotNull("the new row is live", s.state.live.since("20:0"))
        } finally {
            held.countDown()
        }
    }

    // Review 2026-12-07, N1: the press is decided under the lock, on the screen as it is then.
    // A take-back holding the lock changes the desk box meanwhile; the screen read before the
    // wait would still show the message, and Enter would go to whatever the box now holds.
    @Test
    fun enterAgainIsDecidedOnTheScreenAfterATakeBackHoldingTheLock() = AgentRouteScenario().use { s ->
        s.show(chat = true)
        val chat = s.rig.ports.chat(s.rig.key)
        val enters = AtomicInteger()
        chat.onEnterAgain = { enters.incrementAndGet() }
        val o = s.rig.ports.opens.last()
        var watching = false
        fun screen(box: String, frames: Boolean = true) {
            val lines = listOf("Done.", "─".repeat(40), "❯ $box", "─".repeat(40), "  ? for shortcuts")
            // One state report: a second one would start a new attachment, which no poll may decide on.
            if (!watching) o.listener.onState(TermState(TermPhase.Watching, cols.toUShort(), rows.toUShort()))
            watching = true
            o.listener.onFrame(frameOf(cols, rows, lines.withIndex().associate { (i, l) -> i to cellsOf(l) }))
            if (frames) s.rig.frames()
        }
        // A sits queued in Claude Code; B was typed long ago and missed its Enter. The box is empty for now.
        screen("")
        val now = SystemClock.uptimeMillis()
        val old = now - ENTER_AGAIN_MS - 500
        s.state.pending = listOf(
            pendingFor(1, "A", 0, emptyList(), "idle", now).typed(now),
            pendingFor(2, "B", 0, emptyList(), "idle", old).typed(old),
        )
        chat.publish(chat.current.copy(rows = listOf(ChatRow("1:0", "said", "Working on it", "", emptyList(), emptyList())), queued = listOf("A"), status = "working", generation = 2uL))
        s.rig.await("A shows queued") { s.state.pending.firstOrNull()?.queued == true }
        s.rig.await("the button shows") { s.draw(); nodeSaying("Take back") != null }
        // The next poll stops inside its read, holding the lock; the desk box now holds B.
        val held = CountDownLatch(1)
        val inside = CountDownLatch(1)
        chat.onPoll = {
            chat.onPoll = {}
            inside.countDown()
            held.await(5, TimeUnit.SECONDS)
        }
        screen("B")
        chat.publish(chat.current.copy(generation = 3uL))
        s.rig.await("the poll holds the lock") { inside.count == 0L }
        // Ezra takes A back: it queues for the lock behind that poll. Inside the take-back the box
        // is emptied, and its bookkeeping (not taking back any more) is done, as tookBack does.
        chat.onTakeBack = {
            // The poll's body is on the main thread: let it read the screen and queue for the lock.
            Thread.sleep(400)
            screen("", frames = false)
            s.state.takingBack = false
        }
        s.tap("Take back")
        s.rig.advanceBoth(300)
        held.countDown()
        s.rig.await("the take-back ran") { chat.takeBacks.size == 1 }
        s.rig.advanceBoth(600)
        assertEquals("no Enter into a box that no longer holds B", 0, enters.get())
    }
}
