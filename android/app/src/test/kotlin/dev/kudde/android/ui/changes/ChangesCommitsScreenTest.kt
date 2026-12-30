package dev.kudde.android.ui.changes

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agent.AgentPorts
import dev.kudde.android.ui.agent.AgentRouteScenario
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChangesCommit
import uniffi.kudde_mobile.ChangesCommitFiles
import uniffi.kudde_mobile.ChangesCommits
import uniffi.kudde_mobile.ChangesDiff
import uniffi.kudde_mobile.ChangesEntry
import uniffi.kudde_mobile.ChangesInterface
import uniffi.kudde_mobile.ChangesLine
import uniffi.kudde_mobile.ChangesList
import uniffi.kudde_mobile.ChangesView
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

// OpenSpec change branch-commits (#52), task 2.3: the section and a commit's
// files as TalkBack is given them (the merged semantics tree), and taps and
// Back through the real route.
@RunWith(KuddeTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChangesCommitsScreenTest {
    private var controller: ActivityController<ComponentActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun show(content: @Composable () -> Unit): ComponentActivity {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent { KuddeTheme(dark = false) { Box(Modifier.fillMaxSize()) { content() } } }
        idle()
        return c.get()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun commit(subject: String, files: Long, merge: Boolean = false, id: Char = 'a', minutesAgo: Long = 5) =
        ChangesCommit(id.toString().repeat(40), id.toString().repeat(7), subject, (NOW - minutesAgo * 60_000) / 1000, files.toULong(), merge)

    private val three = listOf(
        commit("Merge topic", 2, merge = true, id = 'c', minutesAgo = 3),
        commit("Style the nav", 2, id = 'b', minutesAgo = 20),
        commit("Add the nav", 1, minutesAgo = 180),
    )
    private val clean = ChangesList.Listed(emptyList(), false)
    private val section = ChangesCommits.Listed("origin/main", 3uL, three)

    private fun screen(view: ChangesView, onOpen: (String) -> Unit = {}, onOpenCommit: (String) -> Unit = {}, from: Int = 0) = show {
        ChangesScreen(
            "docs nav", "website", view, whole = false, onBack = {}, onOpen = onOpen, onRetry = {}, onWhole = {},
            listScroll = LazyListState(firstVisibleItemIndex = from), onOpenCommit = onOpenCommit, nowMs = NOW,
        )
    }

    private fun shows(text: String) = semanticsNodes().any { text in it.texts() || text in it.descriptions() }

    // Scenario: An agent that commits as it goes.
    @Test
    fun theSectionUnderNoChanges() {
        val opened = mutableListOf<String>()
        screen(ChangesView(clean, null, null, commits = section), onOpenCommit = { opened += it })
        assertTrue(shows("No changes since the last commit"))
        assertTrue("the detail is dropped when the section shows", !shows("Committed changes do not show here."))
        assertTrue(shows("Commits not on origin/main (3)"))
        val row = nodeSaying("Commit Add the nav, 3h ago, 1 file")
        assertNotNull(row)
        assertNotNull(nodeSaying("Commit Merge topic, 3m ago, 2 files"))
        assertNotNull(nodeSaying("Commit Style the nav, 20m ago, 2 files"))
        // Read once: the row is its description, not its texts again.
        assertEquals(emptyList<String>(), row!!.texts())
        assertTrue(row.click())
        assertEquals(listOf("a".repeat(40)), opened)
    }

    @Test
    fun withoutTheSectionTheDetailStays() {
        screen(ChangesView(clean, null, null))
        assertTrue(shows("No changes since the last commit"))
        assertTrue(shows("Committed changes do not show here."))
    }

    @Test
    fun theSectionBelowTheUncommittedFiles() {
        val list = ChangesList.Listed(listOf(ChangesEntry("src/app.ts", "changed", 2uL, 1uL, true)), false)
        screen(ChangesView(list, null, null, commits = section))
        val file = semanticsNodes().first { d -> d.descriptions().any { it.startsWith("src/app.ts") } }
        val heading = semanticsNodes().first { "Commits not on origin/main (3)" in it.texts() }
        assertTrue(file.boundsInWindow.bottom <= heading.boundsInWindow.top)
        assertTrue(!shows("No changes since the last commit"))
    }

    @Test
    fun theSectionsNotes() {
        for ((c, text) in listOf(
            ChangesCommits.NoBase to "No main branch found. Looked for the remote's default, main and master.",
            ChangesCommits.NoMergeBase("origin/main") to "Could not find where this branch left origin/main",
            ChangesCommits.Listed("master", 0uL, emptyList()) to "No commits beyond master",
        )) {
            screen(ChangesView(clean, null, null, commits = c))
            assertTrue(text, shows(text))
            assertTrue(!shows("Committed changes do not show here."))
            close()
        }
    }

    // Scenario: Many commits.
    @Test
    fun theCapFollowsTheNewestFifty() {
        val fifty = List(50) { ChangesCommit("%040x".format(it + 1), "%07x".format(it + 1), "work $it", (NOW - it * 60_000L) / 1000, 1uL, false) }
        screen(ChangesView(clean, null, null, commits = ChangesCommits.Listed("origin/main", 300uL, fifty)), from = 50)
        assertTrue(shows("Showing the newest 50 commits"))
    }

    @Test
    fun aMergeCommitsFilesCarryTheNote() {
        val entries = listOf(ChangesEntry("src/a.ts", "changed", 2uL, 1uL, true), ChangesEntry("src/b.ts", "added", 4uL, 0uL, true))
        val opened = mutableListOf<String>()
        screen(
            ChangesView(clean, null, null, commits = section, commit = "c".repeat(40), files = ChangesCommitFiles.Listed(entries, false)),
            onOpen = { opened += it },
        )
        assertTrue(shows("Merge topic"))
        assertTrue(shows("Merge commit, shown against its first parent"))
        assertTrue("the list is not under it", !shows("Commits not on origin/main (3)"))
        val row = nodeSaying("src/b.ts, added, 4 lines added")
        assertNotNull(row)
        assertTrue(row!!.click())
        assertEquals(listOf("src/b.ts"), opened)
        close()
        screen(ChangesView(clean, null, null, commits = section, commit = "b".repeat(40), files = ChangesCommitFiles.Listed(entries, false)))
        assertTrue(shows("Style the nav"))
        assertTrue("no note for a plain commit", !shows("Merge commit, shown against its first parent"))
    }

    @Test
    fun fileKeysStayUniqueUnderTheCommitsSection() {
        val entries = listOf(
            ChangesEntry("�", "new", null, null, false),
            ChangesEntry("�", "new", null, null, false),
            ChangesEntry("�", "changed", 1uL, 1uL, true),
            ChangesEntry("capped", "new", null, null, true),
        )
        screen(ChangesView(ChangesList.Listed(entries, true), null, null, commits = section))
        assertTrue(shows("Commits not on origin/main (3)"))
        assertTrue(shows("Showing the first 1,000 changed files"))
    }

    @Test
    fun fileKeysStayUniqueInAnOpenCommit() {
        val entries = listOf(
            ChangesEntry("�", "added", null, null, false),
            ChangesEntry("�", "added", null, null, false),
        )
        screen(ChangesView(clean, null, null, commits = section, commit = three.first().id,
            files = ChangesCommitFiles.Listed(entries, false)))
        assertEquals(2, semanticsNodes().count { node -> node.descriptions().any { it.startsWith("�,") } })
    }

    @Test
    fun anOpenMergeKeepsItsNoteAfterItLeavesTheRefreshedSection() {
        val merge = three.first()
        val open = openingCommit(ChangesView(clean, null, null, commits = section), merge.id)
        screen(open.copy(
            commits = ChangesCommits.Listed("origin/main", 2uL, three.drop(1)),
            files = ChangesCommitFiles.Listed(emptyList(), false),
        ))
        assertTrue(shows("Merge topic"))
        assertTrue(shows("Merge commit, shown against its first parent"))
    }

    // Scenario: A commit's diff.
    @Test
    fun aFileInACommitShowsItsDiff() {
        val entries = listOf(ChangesEntry("src/a.ts", "changed", 2uL, 1uL, true))
        val diff = ChangesDiff.Lines(
            listOf("diff --git a/src/a.ts b/src/a.ts", "index 1..2 100644", "--- a/src/a.ts", "+++ b/src/a.ts", "@@ -1 +1,2 @@", "-old", "+new", "+more").map { ChangesLine(it, false) },
            4u, false,
        )
        screen(ChangesView(clean, "src/a.ts", diff, commits = section, commit = "b".repeat(40), files = ChangesCommitFiles.Listed(entries, false)))
        assertTrue(shows("a.ts"))
        assertTrue(shows("src · changed · +2 −1"))
        assertTrue(semanticsNodes().any { n -> n.texts().any { "more" in it } })
    }

    // --- Through the real route, on the AgentRoute rig ---

    // The route rig's harness (NATIVE graphics, a drawn window): a list read
    // after the first layout is only measured when the window is drawn.
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aCommitOpensAndBackWalksOut() = AgentRouteScenario().use { s ->
        val calls = CopyOnWriteArrayList<String>()
        val view = AtomicReference(ChangesView(clean, null, null, commits = section))
        val files = ChangesCommitFiles.Listed(listOf(ChangesEntry("src/a.ts", "changed", 2uL, 1uL, true)), false)
        val ports = s.rig.ports
        s.routePorts = object : AgentPorts by ports {
            override fun openChanges(key: AgentKey): ChangesInterface {
                ports.changes += key
                val signal = ports.io.signal()
                return object : ChangesInterface {
                    override fun read() = ports.io.call { calls += "read"; view.get() }
                    override fun open(path: String?) = ports.io.call {
                        calls += "open $path"
                        view.updateAndGet { v -> v.copy(open = path, diff = if (path == null) null else ChangesDiff.NoLongerChanged) }
                    }
                    override fun openCommit(id: String?) = ports.io.call {
                        calls += "openCommit $id"
                        view.updateAndGet { v -> v.copy(commit = id, files = if (id == null) null else files, open = null, diff = null) }
                    }
                    override fun waitChange(timeoutMs: UInt) = ports.io.waitForEvent(signal)
                    override fun resume() = Unit
                    override fun leave() = ports.io.call { calls += "leave"; signal.release() }
                }
            }
        }
        fun awaitDrawn(what: String, ok: () -> Boolean) = s.rig.await(what, realWaitMs = 3_000) { s.draw(); ok() }
        s.show()
        s.changes()
        awaitDrawn("the section") { nodeSaying("Commit Style the nav, 20m ago, 2 files") != null }
        assertTrue(nodeSaying("Commit Style the nav, 20m ago, 2 files")!!.click())
        awaitDrawn("the commit's files") { nodeSaying("src/a.ts, changed, 2 lines added, 1 line removed") != null }
        assertTrue("b".repeat(40).let { id -> "openCommit $id" in calls })
        assertTrue(nodeSaying("src/a.ts, changed, 2 lines added, 1 line removed")!!.click())
        awaitDrawn("the file opens") { "open src/a.ts" in calls }
        s.activity.onBackPressedDispatcher.onBackPressed()
        awaitDrawn("back to the commit's files") { "open null" in calls }
        assertNull(view.get().open)
        assertEquals("b".repeat(40), view.get().commit)
        s.activity.onBackPressedDispatcher.onBackPressed()
        awaitDrawn("back to the list") { "openCommit null" in calls }
        awaitDrawn("the list shows") { shows("Commits not on origin/main (3)") }
        assertTrue("Changes stays open", "leave" !in calls && nodeSaying("Changes") != null)
    }

    private companion object {
        // The fixtures' times are relative to this; the route reads the real clock.
        val NOW = System.currentTimeMillis()
    }
}
