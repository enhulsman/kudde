package dev.kudde.android.ui.agent

import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.chat.ChatState
import dev.kudde.android.ui.chat.ChatSwitch
import dev.kudde.android.ui.chat.ChatVisit
import dev.kudde.android.ui.terminal.FakeCipher
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.GridSize
import dev.kudde.android.ui.terminal.LastScreens
import dev.kudde.android.ui.terminal.TerminalCache
import dev.kudde.android.ui.terminal.cellsOf
import dev.kudde.android.ui.terminal.frameOf
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.kudde_mobile.TerminalListener

class AgentHostLastScreenTest {
    @get:Rule val folder = TemporaryFolder()

    private val key = AgentKey("workstation", "t1")
    private val diskFrame = frame("disk")
    private val cipher = FakeCipher()
    private val diskTasks = QueuedExecutor()
    private val mainTasks = QueuedExecutor()

    private class QueuedExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.addLast(command) }
        fun drain() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private val ports = object : AgentPorts {
        override fun now() = 0L
        override fun openChat(key: AgentKey) = null
        override fun openChanges(key: AgentKey) = null
        override fun openTerminal(key: AgentKey, cols: UShort, rows: UShort, lead: Boolean, listener: TerminalListener, theme: uniffi.kudde_mobile.TerminalTheme?) =
            FakeTerminalView()
    }

    private fun frame(text: String) = frameOf(6, 2, mapOf(0 to cellsOf(text)))
    private fun disk() = TerminalCache(folder.root, cipher) { 1_800_000_000_000L }
    private fun keeper(screens: LastScreens) = AgentKeeper(
        key, ports, mainTasks, ChatVisit(key, null, ChatState(), ChatSwitch(false, null)),
        lastScreens = screens,
    )

    private fun open(keeper: AgentKeeper, disk: TerminalCache): () -> Unit =
        loadLastScreen(keeper.generation(0), diskTasks, mainTasks) { disk.load(key) }

    @Test fun revisitingALiveTerminalShowsMemoryWithoutEnqueuingADiskRead() {
        val screens = LastScreens()
        val previous = keeper(screens)
        previous.onTerminalGrid(GridSize(6, 2), 0)
        previous.session.listener.onFrame(frame("last"))
        mainTasks.drain()
        previous.release()

        val disk = disk()
        disk.store(key, diskFrame)
        val current = keeper(screens)
        open(current, disk)
        assertTrue("the memory hit must not schedule disk I/O", diskTasks.tasks.isEmpty())
        assertEquals("last", current.session.grid.text())
        assertFalse(current.session.painted)

        current.session.listener.onFrame(frame("live"))
        mainTasks.drain()
        assertEquals("live", current.session.grid.text())
        assertTrue(current.session.painted)
    }

    @Test fun aFreshCacheOwnerUsesTheSealedDiskFixtureWhenItCanBeOpened() {
        val firstProcess = LastScreens()
        val firstDisk = disk()
        firstDisk.store(key, diskFrame)
        firstProcess.save(key, frame("memory"))
        val first = keeper(firstProcess)
        open(first, firstDisk)
        assertEquals("memory", first.session.grid.text())
        assertTrue(diskTasks.tasks.isEmpty())

        val freshProcess = LastScreens()
        assertNull(freshProcess[key])
        val freshDisk = disk()
        val fresh = keeper(freshProcess)
        open(fresh, freshDisk)
        assertTrue(fresh.session.grid.isEmpty)
        diskTasks.drain()
        assertTrue("the IO executor does not paint the session", fresh.session.grid.isEmpty)
        mainTasks.drain()
        assertEquals("disk", fresh.session.grid.text())
        assertFalse(fresh.session.painted)

        cipher.locked = true
        val locked = keeper(freshProcess)
        open(locked, freshDisk)
        diskTasks.drain()
        mainTasks.drain()
        assertTrue(locked.session.grid.isEmpty)
    }

    @Test fun aDiskMissStillOpensLive() {
        val current = keeper(LastScreens())
        open(current, disk())
        diskTasks.drain()
        mainTasks.drain()
        assertTrue(current.session.grid.isEmpty)
        current.onTerminalGrid(GridSize(6, 2), 0)
        current.session.listener.onFrame(frame("live"))
        mainTasks.drain()
        assertEquals("live", current.session.grid.text())
    }

    @Test fun aLateDiskHitCannotReplaceLivePaint() {
        val disk = disk()
        disk.store(key, diskFrame)
        val current = keeper(LastScreens())
        open(current, disk)
        current.onTerminalGrid(GridSize(6, 2), 0)
        current.session.listener.onFrame(frame("live"))
        diskTasks.drain()
        mainTasks.drain()
        assertEquals("live", current.session.grid.text())
    }

    @Test fun disposingTheHostLoadCancelsAnAlreadyQueuedDiskResult() {
        val disk = disk()
        disk.store(key, diskFrame)
        val current = keeper(LastScreens())
        val cancel = open(current, disk)
        diskTasks.drain()
        assertEquals(1, mainTasks.tasks.size)
        cancel()
        mainTasks.drain()
        assertTrue(current.session.grid.isEmpty)
    }

    @Test fun backgroundReopenConsumesItsOwnSeedBeforeMemoryOrDisk() {
        val screens = LastScreens()
        val current = keeper(screens)
        current.onTerminalGrid(GridSize(6, 2), 0)
        current.session.listener.onFrame(frame("idle"))
        mainTasks.drain()
        val previous = current.generation(0)
        current.reopen.onStop()
        assertTrue(current.reopen.onIdle { current.closeGeneration(previous) })
        screens.save(key, frame("memory"))

        assertTrue(current.reopen.onStart())
        open(current, disk())
        assertEquals("idle", current.session.grid.text())
        assertNull(current.reopen.takeSeed())
        assertEquals(0, diskTasks.tasks.size)
    }
}
