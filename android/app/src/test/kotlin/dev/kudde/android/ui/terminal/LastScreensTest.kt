package dev.kudde.android.ui.terminal

import dev.kudde.android.ui.agents.AgentKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastScreensTest {
    private val first = AgentKey("workstation", "t1")
    private val second = AgentKey("workstation", "t2")
    private val third = AgentKey("server", "t1")

    @Test fun exceedingTheBudgetEvictsOldestWritesEvenIfReadRecently() {
        val screens = LastScreens(maxBytes = 5)
        val frame = byteArrayOf(1, 2)
        screens.save(first, frame)
        screens.save(second, frame)
        assertArrayEquals(frame, screens[first])
        screens.save(third, frame)
        assertNull(screens[first])
        assertArrayEquals(frame, screens[second])
        assertArrayEquals(frame, screens[third])
    }

    @Test fun replacingAnEntryUpdatesItsByteCountAndWriteOrder() {
        val screens = LastScreens(maxBytes = 6)
        screens.save(first, ByteArray(3))
        screens.save(second, ByteArray(2))
        val replacement = byteArrayOf(8)
        screens.save(first, replacement)
        val newFrame = ByteArray(3)
        screens.save(third, newFrame)
        assertArrayEquals(replacement, screens[first])
        assertArrayEquals(ByteArray(2), screens[second])
        assertArrayEquals(newFrame, screens[third])

        screens.save(third, ByteArray(5))
        assertNull(screens[second])
        assertArrayEquals(replacement, screens[first])
        assertArrayEquals(ByteArray(5), screens[third])
    }

    @Test fun anOversizedFrameNeitherReplacesNorEvicts() {
        val screens = LastScreens(maxBytes = 3)
        val frame = byteArrayOf(1, 2, 3)
        screens.save(first, frame)
        screens.save(first, ByteArray(4))
        screens.save(second, ByteArray(4))
        assertArrayEquals(frame, screens[first])
        assertNull(screens[second])
        screens.save(second, byteArrayOf(1))
        assertNull(screens[first])
        assertArrayEquals(byteArrayOf(1), screens[second])
    }
}
