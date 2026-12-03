package dev.kudde.android.ui.machines

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.chat.VerbTheme
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.HubSnapshot

// Check 237 M1: a pasted phrase thousands of characters long shows in the
// Machines row and the dialog's sample as two lines at most, the rest cut
// with an ellipsis; the saved phrase stays whole.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class WorkingLineBoundsTest {
    private val res = RuntimeEnvironment.getApplication().resources
    private val empty = HubSnapshot(emptyList(), emptyList(), emptyList(), null)
    private val hosts = mutableListOf<ActivityController<ComponentActivity>>()
    private val long = "Counting every sheep in the valley " .repeat(150).trim()

    @After
    fun closeHosts() {
        for (c in hosts) c.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aLongFirstPhraseShowsAsTwoLinesAtMostInTheRowAndTheDialog() {
        val ui = machinesUi(empty, null, 0, res, verbTheme = VerbTheme.Own, ownWords = listOf(long, "Going fast"))
        assertTrue("the row's text keeps the phrase", ui.workingLineDetail.startsWith("Your own: $long"))
        for (open in listOf(false, true)) {
            val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            hosts += c
            c.get().setContent { KuddeTheme { MachinesScreen(ui.copy(workingLineOpen = open), MachinesActions.Preview) } }
            shadowOf(Looper.getMainLooper()).idle()
            val shown = unmergedSemanticsNodes().filter { n -> n.texts().singleOrNull()?.contains(long.take(60)) == true }
            assertEquals("open=$open", if (open) 2 else 1, shown.size)
            for (n in shown) {
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                val layout = layouts.single()
                assertTrue("open=$open: ${layout.lineCount} lines", layout.lineCount <= 2)
                assertTrue("open=$open: cut with an ellipsis", layout.isLineEllipsized(layout.lineCount - 1))
            }
            c.pause().stop().destroy()
            hosts -= c
        }
    }
}
