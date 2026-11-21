package dev.kudde.android.ui.themepicker

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import java.time.Duration
import org.junit.Assert.assertNotNull
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * A composition on a real activity, read through its semantics tree (what a
 * screen reader is given), as ReadOnceTest does: nodes in traversal order,
 * their texts, state, bounds and actions. [close] ends it, so it does not hold
 * the app "started" for later tests.
 */
class ScreenProbe(content: @Composable () -> Unit) {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val activity: ComponentActivity = controller.get()

    init {
        activity.setContent(content = content)
        idle()
    }

    fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets animations (a semantics scroll animates) run to their end, then lays out what moved. */
    fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        // Robolectric runs no layout pass for a scroll that only moves the content.
        root.measureAndLayoutForTest()
        idle()
    }

    private val root: ViewRootForTest
        get() {
            val composeView = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            return composeView.getChildAt(0) as ViewRootForTest
        }

    val windowHeight: Int get() = activity.window.decorView.height
    val windowWidth: Int get() = activity.window.decorView.width

    /** Every merged node in traversal order (the order a screen reader swipes through). */
    fun merged(): List<SemanticsNode> = walk(root.semanticsOwner.rootSemanticsNode)

    /** Every unmerged node, for the texts' own layouts. */
    fun unmerged(): List<SemanticsNode> = walk(root.semanticsOwner.unmergedRootSemanticsNode)

    private fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)

    /** The merged node that reads exactly [text], once. */
    fun node(text: String): SemanticsNode {
        val found = merged().filter { it.texts == listOf(text) }
        assertNotNull("no single node reads \"$text\" (found ${found.size})", found.singleOrNull())
        return found.single()
    }

    fun click(text: String) {
        node(text).config[SemanticsActions.OnClick].action!!.invoke()
        idle()
    }

    fun close() {
        controller.pause().stop().destroy()
        idle()
    }
}

val SemanticsNode.texts: List<String> get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

val SemanticsNode.selected: Boolean? get() = config.getOrNull(SemanticsProperties.Selected)

val SemanticsNode.clickable: Boolean get() = config.getOrNull(SemanticsActions.OnClick) != null

fun SemanticsNode.layout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
    return results.single()
}
