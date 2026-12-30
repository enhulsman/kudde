package dev.kudde.android.push

import dev.kudde.android.ui.agents.AgentKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// mute-session spec, "One agent can be muted": "Mute alerts" sets the label
// on the desk and, once it took, removes a shown alert for that terminal
// ("An alert already shown"); "Unmute alerts" removes the label and touches
// no notification; a refusal removes nothing.
class MutingTest {
    private val key = AgentKey("workstation", "t3")
    private val calls = mutableListOf<Pair<AgentKey, Boolean>>()
    private val removed = mutableListOf<AgentKey>()
    private var desk = true
    private val muting = Muting(
        setMuted = { k, mute -> calls += k to mute; desk },
        removeShown = { removed += it },
    )

    @Test
    fun mutingSetsTheLabelThenRemovesTheShownAlert() {
        assertTrue(muting.set(key, mute = true))
        assertEquals(listOf(key to true), calls)
        assertEquals(listOf(key), removed)
    }

    @Test
    fun unmutingRemovesTheLabelAndNoNotification() {
        assertTrue(muting.set(key, mute = false))
        assertEquals(listOf(key to false), calls)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun aRefusedMuteRemovesNothing() {
        desk = false
        assertFalse(muting.set(key, mute = true))
        assertTrue(removed.isEmpty())
    }
}
