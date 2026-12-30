package dev.kudde.android.ui.chat

import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.agent.AgentRouteScenario
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatImage
import uniffi.kudde_mobile.ChatRow

// "Each message takes its own row": the real chat poll (ChatPolling) follows the pending
// bubbles once per read. Two bubbles with the same text, or two photos without text, carry
// the same anchor, so a second pass over the same rows within one read would let the second
// bubble take the row the first one just took and drop it too (review 2026-12-07, B1: the
// step 18 merge ran the poll body twice).
//
// A later read of the same row pins the same: the first bubble's row is remembered on the
// second bubble (Pending.after), so it keeps waiting for a row of its own.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatPollPendingRouteTest {
    private fun user(key: String, text: String, images: Int = 0) =
        ChatRow(key, "user", text, "", List(images) { ChatImage("$key/$it", "image/png") }, emptyList())

    /** The bubbles each poll finds when it starts, once the row is in the log (index 1: after one read, 2: after two). */
    private fun bubblesAtEachRead(text: String, images: Int, row: ChatRow): List<List<Long>> = AgentRouteScenario().use {
        it.show(chat = true)
        val now = android.os.SystemClock.uptimeMillis()
        it.state.pending = listOf(
            pendingFor(1, text, images, emptyList(), "idle", now).typed(now),
            pendingFor(2, text, images, emptyList(), "idle", now).typed(now),
        )
        val chat = it.rig.ports.chat(it.rig.key)
        // One entry per poll that started with the row already in the log: the first has not
        // followed it yet, the second sees what one read of it left behind.
        val starts = CopyOnWriteArrayList<List<Long>>()
        chat.onPoll = { poll ->
            if (poll.rows.contains(row)) starts += it.state.pending.map { p -> p.id }
        }
        chat.answer(row)
        it.rig.await("three polls started with the row in the log") { starts.size >= 3 }
        starts.toList()
    }

    private fun assertSecondStaysAfterEveryRead(starts: List<List<Long>>) {
        assertEquals("after one read", listOf(2L), starts[1])
        assertEquals("after two reads", listOf(2L), starts[2])
    }

    @Test
    fun twoIdenticalTextsKeepTheSecondBubbleWhenTheFirstRowArrives() =
        assertSecondStaysAfterEveryRead(bubblesAtEachRead("yes", 0, user("10:0", "yes")))

    @Test
    fun twoPhotoOnlyMessagesKeepTheSecondBubbleWhenTheFirstRowArrives() =
        assertSecondStaysAfterEveryRead(bubblesAtEachRead("", 1, user("10:0", "", images = 1)))
}
