package dev.kudde.android.ui.agent

import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.chat.VerbTheme
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatRow

// Check 225 M2: the production chat route reads the phone's working-line
// setting (verb-themes, "every chat"); a route that drops it falls back to
// Herd and fails here.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class AgentRouteVerbThemeTest {
    @Test fun theChatsWorkingLineUsesTheChosenTheme() = AgentRouteScenario().use {
        it.rig.app.verbTheme.set(VerbTheme.Workshop)
        try {
            val chat = it.rig.ports.chat(it.rig.key)
            val asked = ChatRow("row-1", "user", "Tidy the notes.", "", emptyList(), emptyList())
            chat.current = chat.current.copy(status = "working", canSend = true, rows = listOf(asked))
            it.show(chat = true)
            it.rig.await("the working line shows Workshop's first word") { it.draw(); nodeSaying("Measuring twice…") != null }
            assertNull("not Herd's", nodeSaying("Herding…"))
        } finally {
            it.rig.app.verbTheme.set(VerbTheme.Herd)
        }
    }
}
