package dev.kudde.android.ui.agent

import android.content.Context
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.ui.chat.VERB_MS
import dev.kudde.android.ui.chat.VerbTheme
import dev.kudde.android.ui.chat.VerbThemeSetting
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
    @Test fun theChatsWorkingLineUsesTheChosenTheme() = workingLineWith("workshop", "Measuring twice…")

    @Test fun theChatsWorkingLineUsesTheStoredOwnWords() =
        workingLineWith("own", "Collecting rings…", "Collecting rings\nGoing fast")

    @Test fun aStoredEmptyOwnListUsesWorking() = workingLineWith("own", "Working…")

    // Check 237 L4: the second phrase follows four seconds later.
    @Test fun theStoredOwnWordsRotate() =
        workingLineWith("own", "Collecting rings…", "Collecting rings\nGoing fast", then = "Going fast…")

    private fun workingLineWith(theme: String, expected: String, ownWords: String? = null, then: String? = null) = AgentRouteScenario().use {
        val app = it.rig.app
        val prefs = app.getSharedPreferences(VerbThemeSetting.FILE, Context.MODE_PRIVATE)
        prefs.edit().putString("working_line_words", ownWords).commit()
        val previous = app.verbTheme
        val field = app.javaClass.getDeclaredField("verbTheme").apply { isAccessible = true }
        field.set(app, VerbThemeSetting.open(app))
        app.verbTheme.set(VerbTheme.fromStored(theme))
        try {
            val chat = it.rig.ports.chat(it.rig.key)
            val asked = ChatRow("row-1", "user", "Tidy the notes.", "", emptyList(), emptyList())
            chat.current = chat.current.copy(status = "working", canSend = true, rows = listOf(asked))
            it.show(chat = true)
            it.rig.await("the working line shows $expected") { it.draw(); nodeSaying(expected) != null }
            assertNull(nodeSaying("Herding…"))
            if (then != null) {
                it.rig.advance(VERB_MS)
                it.rig.await("the working line moves on to $then") { it.draw(); nodeSaying(then) != null }
            }
        } finally {
            field.set(app, previous)
            prefs.edit().remove("working_line_words").remove(VerbThemeSetting.KEY).commit()
        }
    }
}
