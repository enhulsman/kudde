package dev.kudde.android.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// read-aloud task 2.1; design D2; chat-view spec, "Answers can be read aloud":
// formatting marks dropped, a code block as "Code, <n> lines", a link by its
// text, a table as "Table, <n> rows" and then one sentence per row, each
// non-empty cell after its column name; long answers split under the limit.
class SpeechTextTest {
    private fun code(lines: Int) = "```\n" + (1..lines).joinToString("\n") { "line $it();" } + "\n```"

    @Test
    fun marksAreDropped() {
        assertEquals(
            listOf("The retry ran once because counter started late."),
            speechParts("The retry ran **once** because `counter` started *late*."),
        )
    }

    @Test
    fun aHeadingIsASentence() {
        assertEquals(listOf("Results.", "All tests pass."), speechParts("## Results\n\nAll tests pass."))
    }

    @Test
    fun listItemsAreSentencesWithoutTheirMarkers() {
        assertEquals(
            listOf("fixed the loop in upload.rs.", "Added a test.", "First step.", "Second step!"),
            speechParts("- fixed the loop in `upload.rs`\n* Added a test.\n\n1. First step\n2) Second step!"),
        )
    }

    @Test
    fun eachLineOfAParagraphIsASentence() {
        assertEquals(
            listOf("Done: the fix and its test. Next: push when you say so."),
            speechParts("**Done:** the fix and its test\n**Next:** push when you say so"),
        )
    }

    @Test
    fun aCodeBlockIsReadAsItsLineCount() {
        assertEquals(listOf("Code, 12 lines."), speechParts(code(12)))
        assertEquals(listOf("Code, 1 line."), speechParts(code(1)))
        assertEquals("Code, 3 lines.", codePhrase(3))
        assertEquals("Code, 1 line.", codePhrase(1))
    }

    /** Scenario "A new answer with code": the sentence, "Code, 12 lines" and "the docs", nothing else. */
    @Test
    fun aNewAnswerWithCode() {
        val answer = "I changed the retry.\n\n${code(12)}\n\nSee [the docs](https://example.org/retry)"
        assertEquals("I changed the retry. Code, 12 lines. See the docs.", speechText(answer))
        assertFalse(speechText(answer).contains("example.org"))
        assertFalse(speechText(answer).contains("line 1"))
    }

    @Test
    fun aLinkIsReadByItsText() {
        assertEquals(listOf("Read the docs first."), speechParts("Read [the docs](https://example.org/a_b) first."))
    }

    /** Scenario "A new answer with a table". */
    @Test
    fun aTableIsReadRowByRowSkippingEmptyCells() {
        val table = "| Name | Status |\n|---|---|\n| website | running |\n| api | |"
        assertEquals(listOf("Table, 2 rows.", "Name: website, Status: running.", "Name: api."), speechParts(table))
    }

    @Test
    fun aTableOfOneRow() {
        assertEquals(listOf("Table, 1 row.", "Name: docs, Status: stopped."), speechParts("| Name | Status |\n|---|---|\n| docs | stopped |"))
        assertEquals("Table, 1 row.", tablePhrase(1))
        assertEquals("Table, 4 rows.", tablePhrase(4))
    }

    @Test
    fun aCellUnderAnEmptyHeaderIsReadWithoutAName() {
        assertEquals(listOf("Table, 1 row.", "website, Status: running."), speechParts("| | Status |\n|---|---|\n| website | running |"))
    }

    @Test
    fun markdownInACellIsStripped() {
        assertEquals(
            listOf("Table, 1 row.", "Name: api, Note: see the docs."),
            speechParts("| **Name** | Note |\n|---|---|\n| `api` | see [the docs](https://example.org) |"),
        )
    }

    @Test
    fun aTableAmongParagraphs() {
        assertEquals(
            "Two services: Table, 2 rows. Name: website, Status: running. Name: api, Status: stopped. Both checked.",
            speechText("Two services:\n\n| Name | Status |\n|---|---|\n| website | running |\n| api | stopped |\n\nBoth checked."),
        )
    }

    @Test
    fun aQuoteIsReadAsItsText() {
        assertEquals(listOf("The limit is three."), speechParts("> The limit is **three**."))
    }

    @Test
    fun anEmptyAnswerSaysNothing() {
        assertEquals(emptyList<String>(), speechParts(""))
        assertEquals(emptyList<String>(), speechChunks("  \n\n", 4000))
    }

    @Test
    fun aShortAnswerIsOnePiece() {
        assertEquals(listOf("Done. Two files changed."), speechChunks("Done. Two files changed.", 4000))
    }

    @Test
    fun aLongAnswerIsSplitAtParagraphEndsUnderTheLimit() {
        val p = listOf("A".repeat(50) + ".", "B".repeat(50) + ".", "C".repeat(50) + ".")
        val chunks = speechChunks(p.joinToString("\n\n"), max = 110)
        assertEquals(listOf("${p[0]} ${p[1]}", p[2]), chunks)
    }

    @Test
    fun tildeFencesReadAsCode() {
        assertEquals(listOf("Code, 2 lines."), speechParts("~~~sh\nmake\nls\n~~~"))
    }

    @Test
    fun aLongerFenceIsClosedOnlyByAFenceAtLeastAsLong() {
        assertEquals(listOf("Code, 3 lines.", "After."), speechParts("~~~~md\n~~~\ncode\n~~~\n~~~~\nAfter."))
        assertEquals(listOf("Code, 1 line.", "After."), speechParts("````\n```js\n````\nAfter."))
    }

    @Test
    fun aHardSplitNeverCutsACharacterInTwo() {
        val word = "a".repeat(9) + "\uD83D\uDE42" + "b."
        val chunks = speechChunks(word, max = 10)
        assertEquals(word, chunks.joinToString(""))
        chunks.forEach { c ->
            assertTrue("piece over the limit: $c", c.length <= 10)
            assertFalse("a piece ends inside a pair: $c", Character.isHighSurrogate(c.last()))
            assertFalse("a piece starts inside a pair: $c", Character.isLowSurrogate(c.first()))
        }
    }

    @Test
    fun anEscapedPipeStaysInItsCellEvenAtTheEndOfTheRow() {
        val md = "| Name | Status |\n|---|---|\n| a\\|b | ready\\|"
        assertEquals(listOf("Table, 1 row.", "Name: a|b, Status: ready|."), speechParts(md))
    }

    @Test
    fun aLongSentenceSplitsAtTabsAndUnicodeWhitespace() {
        assertEquals(listOf("alpha bravo", "charlie."), speechChunks("alpha\tbravo\u2003charlie.", max = 11))
    }

    @Test
    fun anOversizedTableRowSplitsBetweenCellsFirst() {
        val md = "| Name | Status |\n|---|---|\n| website staging | ready now |"
        assertEquals(listOf("Table, 1 row.", "Name: website staging,", "Status: ready now."), speechChunks(md, max = 26))
    }

    @Test
    fun aLongTableIsSplitBetweenRows() {
        val rows = (1..40).joinToString("\n") { "| service$it | running |" }
        val md = "| Name | Status |\n|---|---|\n$rows"
        val chunks = speechChunks(md, max = 120)
        assertTrue("split into several pieces", chunks.size > 1)
        chunks.forEach { assertTrue("piece over the limit: $it", it.length <= 120) }
        assertEquals(speechText(md), chunks.joinToString(" "))
        // Every row stays whole inside one piece.
        speechParts(md).forEach { part -> assertTrue("row cut: $part", chunks.any { part in it }) }
        assertTrue(chunks.first().startsWith("Table, 40 rows."))
    }

    @Test
    fun aParagraphOverTheLimitIsSplitAtSentenceEnds() {
        val sentences = (1..12).map { "Sentence number $it is here." }
        val chunks = speechChunks(sentences.joinToString(" "), max = 80)
        chunks.forEach { assertTrue("piece over the limit: $it", it.length <= 80) }
        assertEquals(sentences.joinToString(" "), chunks.joinToString(" "))
        chunks.forEach { assertTrue("cut inside a sentence: $it", it.endsWith(".")) }
    }

    @Test
    fun oneSentenceOverTheLimitIsSplitAtSpaces() {
        val long = (1..60).joinToString(" ") { "word$it" } + "."
        val chunks = speechChunks(long, max = 50)
        chunks.forEach { assertTrue("piece over the limit: $it", it.length <= 50) }
        assertEquals(long, chunks.joinToString(" "))
    }

    @Test
    fun noLengthCap() {
        val md = (1..500).joinToString("\n\n") { "Paragraph $it." }
        assertEquals(speechText(md), speechChunks(md, 4000).joinToString(" "))
    }
}
