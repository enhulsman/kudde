package dev.kudde.android.ui.machines

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.kudde.android.key.PHONE_KEY_INVALIDATED
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.MachineState
import uniffi.kudde_mobile.MachineView
import uniffi.kudde_mobile.ReachKind

@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h800dp-xhdpi")
class MachinesReachTextTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java)

    @After fun close() { controller.pause().stop().destroy() }

    @Test
    fun theInvalidatedKeyReasonFitsOnANarrowCardAtDoubleFontSize() {
        RuntimeEnvironment.setFontScale(2f)
        val activity = controller.setup().get()
        val detail = "signing failed: $PHONE_KEY_INVALIDATED"
        val snapshot = HubSnapshot(listOf(machine(detail)), emptyList(), emptyList(), null)
        val ui = machinesUi(snapshot, null, 0, activity.resources)
        activity.setContent {
            KuddeTheme(dark = true) { MachinesScreen(ui, MachinesActions.Preview.copy(onBack = {})) }
        }
        BoundedFrames.settle(minFrames = 3)

        val reason = PHONE_KEY_INVALIDATED
        val node = unmergedSemanticsNodes().single { it.texts() == listOf(reason) }
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val layout = results.single()
        assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
        assertFalse("The reason must not be clipped", layout.didOverflowHeight)
        assertEquals("The whole reason must fit", reason.length, layout.getLineEnd(layout.lineCount - 1))
    }

    @Test
    fun theInvalidatedKeyShowsOnlyTheApprovedSentence() {
        val activity = controller.setup().get()
        val reach = reachText(machine("signing failed: $PHONE_KEY_INVALIDATED"), activity.resources)
        assertEquals(ReachText(PHONE_KEY_INVALIDATED, null, showFullReason = true), reach)
    }

    @Test
    fun anotherSigningErrorKeepsItsExistingConnectionMessage() {
        val activity = controller.setup().get()
        val reach = reachText(machine("signing failed: keystore busy"), activity.resources)
        assertEquals(ReachText("Could not connect to server.example.org: signing failed: keystore busy", null), reach)
    }

    private fun machine(detail: String) = MachineView(
        "server", "server.example.org", 22u, "me", null,
        MachineState.Unreachable(ReachKind.OTHER, detail), null, null,
    )
}
