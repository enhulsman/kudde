package dev.kudde.android.ui.terminal

import android.content.res.Resources
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.keys.KeyBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(KuddeTestRunner::class)
class KeyNamesTest {
    private val res: Resources = RuntimeEnvironment.getApplication().resources

    @Test
    fun everyOfferedKeyHasAUniqueSpokenName() {
        val names = KeyBar.offered.map { spokenKey(it, null, res) }
        assertTrue(names.all { it.isNotBlank() })
        assertEquals(names.size, names.distinct().size)
    }

    @Test
    fun spokenNamesMatchTheApprovedWording() {
        val expected = mapOf(
            "dash" to "Dash", "slash" to "Slash", "tilde" to "Tilde",
            "backslash" to "Backslash", "pipe" to "Pipe", "home" to "Home", "end" to "End",
            "pgup" to "Page up", "pgdn" to "Page down", "del" to "Delete",
            "arrows" to "Arrows", "ctrl:r" to "Control R",
        ) + (1..12).associate { "f$it" to "F $it" }
        for ((key, name) in expected) assertEquals(name, spokenKey(key, null, res))
        val bar = KeyBar.standard.saveText(null, "clear", "/clear", true)!!
            .saveText(null, "status", "git status", false)!!
        assertEquals("clear. Types /clear, then Enter", spokenKey("text:1", bar.text("text:1"), res))
        assertEquals("status. Types git status", spokenKey("text:2", bar.text("text:2"), res))
    }
}
