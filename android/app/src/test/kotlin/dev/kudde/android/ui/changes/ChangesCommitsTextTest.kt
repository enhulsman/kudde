package dev.kudde.android.ui.changes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uniffi.kudde_mobile.ChangesCommit
import uniffi.kudde_mobile.ChangesCommitFiles
import uniffi.kudde_mobile.ChangesCommits
import uniffi.kudde_mobile.ChangesDiff
import uniffi.kudde_mobile.ChangesEntry
import uniffi.kudde_mobile.ChangesList
import uniffi.kudde_mobile.ChangesView

// OpenSpec change branch-commits (#52), task 2.3: the section's states and
// texts, a commit row and its spoken form, the merge note, and where Back
// goes. The texts are the ones the owner approved on 3 December, word for word.
class ChangesCommitsTextTest {
    private fun commit(subject: String, files: Long, merge: Boolean = false, id: Char = 'a') =
        ChangesCommit(id.toString().repeat(40), id.toString().repeat(7), subject, 1_700_000_000L, files.toULong(), merge)

    private val three = listOf(commit("Merge topic", 2, merge = true, id = 'c'), commit("Style the nav", 2, id = 'b'), commit("Add the nav", 1))

    private val clean = ChangesList.Listed(emptyList(), false)

    @Test
    fun theTextsWordForWord() {
        assertEquals("Commits not on origin/main (3)", commitsHeading("origin/main", 3uL))
        assertEquals("Commits not on master (1)", commitsHeading("master", 1uL))
        assertEquals("No commits beyond origin/main", noCommitsBeyond("origin/main"))
        assertEquals("No main branch found. Looked for the remote's default, main and master.", NO_BASE)
        assertEquals("Could not find where this branch left origin/main", noMergeBase("origin/main"))
        assertEquals("Showing the newest 50 commits", COMMITS_CAPPED)
        assertEquals("Merge commit, shown against its first parent", MERGE_NOTE)
    }

    @Test
    fun aCommitRowAndItsSpokenForm() {
        val r = commitRow(commit("Add the nav", 3), "5m ago")
        assertEquals("Add the nav", r.subject)
        assertEquals("aaaaaaa · 5m ago · 3 files", r.meta)
        assertEquals("Commit Add the nav, 5m ago, 3 files", r.description)
        // Drawn on two lines, read as the approved row.
        assertEquals("Add the nav · aaaaaaa · 5m ago · 3 files", "${r.subject} · ${r.meta}")
    }

    @Test
    fun oneFileAndNone() {
        assertEquals("1 file", filesText(1uL))
        assertEquals("0 files", filesText(0uL))
        assertEquals("1,204 files", filesText(1204uL))
        assertEquals("Commit Fix, 2h ago, 1 file", commitRow(commit("Fix", 1), "2h ago").description)
    }

    // Scenario: An agent that commits as it goes.
    @Test
    fun threeCommitsUnderTheirHeading() {
        val s = commitsSection(ChangesCommits.Listed("origin/main", 3uL, three))!!
        assertEquals("Commits not on origin/main (3)", s.heading)
        assertNull(s.note)
        assertEquals(three, s.commits)
        assertEquals(false, s.capped)
    }

    // Scenario: Many commits.
    @Test
    fun manyCommitsShowTheCap() {
        val fifty = List(50) { commit("work $it", 1) }
        val s = commitsSection(ChangesCommits.Listed("origin/main", 300uL, fifty))!!
        assertEquals("Commits not on origin/main (300)", s.heading)
        assertEquals(50, s.commits.size)
        assertEquals(true, s.capped)
        val all = commitsSection(ChangesCommits.Listed("origin/main", 50uL, fifty))!!
        assertEquals(false, all.capped)
    }

    @Test
    fun theSectionsNotes() {
        assertEquals(CommitsSection(null, NO_BASE), commitsSection(ChangesCommits.NoBase))
        // Scenario: Shallow clone.
        assertEquals(
            CommitsSection(null, "Could not find where this branch left origin/main"),
            commitsSection(ChangesCommits.NoMergeBase("origin/main")),
        )
        // HEAD at the base.
        assertEquals(CommitsSection(null, "No commits beyond master"), commitsSection(ChangesCommits.Listed("master", 0uL, emptyList())))
        assertEquals(CommitsSection(null, FAILED, "fatal: bad object"), commitsSection(ChangesCommits.Failed("fatal: bad object")))
        assertNull(commitsSection(null))
    }

    @Test
    fun theDetailUnderNoChangesIsDroppedWhenTheSectionShows() {
        assertEquals("Committed changes do not show here.", noneDetail(ChangesView(clean, null, null)))
        for (c in listOf(
            ChangesCommits.NoBase,
            ChangesCommits.NoMergeBase("origin/main"),
            ChangesCommits.Listed("origin/main", 0uL, emptyList()),
            ChangesCommits.Listed("origin/main", 3uL, three),
            ChangesCommits.Failed(null),
        )) {
            assertNull("$c", noneDetail(ChangesView(clean, null, null, commits = c)))
        }
    }

    // --- Where Back goes, drawn before the hub answers ---

    private val listed = ChangesView(clean, null, null, commits = ChangesCommits.Listed("origin/main", 3uL, three))
    private val files = ChangesCommitFiles.Listed(listOf(ChangesEntry("src/a.ts", "changed", 2uL, 1uL, true)), false)

    @Test
    fun backFromACommitsDiffGoesToItsFilesThenTheListThenCloses() {
        val inCommit = listed.copy(commit = "c".repeat(40), files = files)
        val diff = inCommit.copy(open = "src/a.ts", diff = ChangesDiff.Reading)
        assertEquals(ChangesBack.ToCommit, backFrom(diff))
        assertEquals(ChangesBack.ToList, backFrom(inCommit))
        assertEquals(ChangesBack.Close, backFrom(listed))
        // An uncommitted file's diff still goes back to the list.
        assertEquals(ChangesBack.ToList, backFrom(listed.copy(open = "notes.md", diff = ChangesDiff.Reading)))
    }

    @Test
    fun aTappedCommitShowsReadingAtOnce() {
        val v = openingCommit(listed, "c".repeat(40))
        assertEquals("c".repeat(40), v.commit)
        assertEquals(ChangesCommitFiles.Reading, v.files)
        assertNull(v.open)
        assertNull(v.diff)
        assertEquals(listed.commits, v.commits)
        assertEquals(listed.list, v.list)
    }

    @Test
    fun backToTheFilesKeepsTheCommitAndBackToTheListDropsIt() {
        val diff = listed.copy(commit = "c".repeat(40), files = files, open = "src/a.ts", diff = ChangesDiff.Reading)
        val f = toFiles(diff)
        assertEquals("c".repeat(40), f.commit)
        assertEquals(files, f.files)
        assertNull(f.open)
        assertNull(f.diff)
        val l = toList(f)
        assertNull(l.commit)
        assertNull(l.files)
        assertEquals(listed.commits, l.commits)
    }
}
