package dev.kudde.android.ui.keys

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

// Task 5.0's spike (design D6, "Drag across row headers"): under Robolectric,
// a key dragged by its handle in one LazyColumn passes a header that is not a
// ReorderableItem and lands among the next row's keys. If this fails, the Keys
// screen's single list cannot be built as designed.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ReorderSpikeTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val looper = shadowOf(Looper.getMainLooper())
    private val density = activity.resources.displayMetrics.density

    @After
    fun close() {
        controller.pause().stop().destroy()
        looper.idle()
    }

    @Test
    fun aKeyIsDraggedPastAHeaderThatIsNotReorderable() {
        val items = mutableStateListOf("header:1", "a1", "a2", "header:2", "b1", "b2")
        val moves = mutableListOf<Pair<Any, Any>>()
        activity.setContent {
            val list = rememberLazyListState()
            val reorder = rememberReorderableLazyListState(list) { from, to ->
                moves += from.key to to.key
                items.add(to.index, items.removeAt(from.index))
            }
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                items(items.size, key = { items[it] }) { i ->
                    val id = items[i]
                    if (id.startsWith("header:")) {
                        BasicText(id, Modifier.fillMaxWidth().height(ROW.dp))
                    } else {
                        ReorderableItem(reorder, key = id) {
                            Row(Modifier.fillMaxWidth().height(ROW.dp)) {
                                Box(Modifier.size(ROW.dp).semantics { contentDescription = "handle $id" }.draggableHandle())
                                BasicText(id)
                            }
                        }
                    }
                }
            }
        }
        looper.idle()

        val handle = nodeSaying("handle a2")!!.boundsInWindow.center
        drag(handle.x, handle.y, distanceDp = 2.2f * ROW)

        assertTrue("the library offered no step past the header: $moves", moves.any { it == ("a2" to "b1") })
        assertEquals(listOf("header:1", "a1", "header:2", "b1", "a2", "b2"), items.toList())
    }

    /** A finger on the handle, moved down in small steps with frames between, then lifted. */
    private fun drag(x: Float, y: Float, distanceDp: Float) {
        val began = SystemClock.uptimeMillis()
        fun send(action: Int, dy: Float) {
            val event = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, x, y + dy * density, 0)
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
            looper.idleFor(Duration.ofMillis(16))
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        var moved = 0f
        while (moved < distanceDp) {
            moved += 4f
            send(MotionEvent.ACTION_MOVE, moved)
        }
        looper.idleFor(Duration.ofMillis(500))
        send(MotionEvent.ACTION_UP, moved)
        looper.idleFor(Duration.ofSeconds(1))
    }

    private companion object {
        const val ROW = 56
    }
}
