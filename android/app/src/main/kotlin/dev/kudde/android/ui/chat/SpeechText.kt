package dev.kudde.android.ui.chat

// An answer's Markdown as the words read aloud (read-aloud D2; chat-view
// spec, "Answers can be read aloud"): marks dropped, headings, list items and
// paragraph lines as sentences, a code block as "Code, <n> lines", a link by
// its text, a table as "Table, <n> rows" and then one sentence per row.

/** What a code block is read as. */
fun codePhrase(lines: Int): String = if (lines == 1) "Code, 1 line." else "Code, $lines lines."

/** What opens a table's rows. */
fun tablePhrase(rows: Int): String = if (rows == 1) "Table, 1 row." else "Table, $rows rows."

/** The marks a sentence may already end with; any other end gets a full stop. */
private const val ENDS = ".!?:;…"

private fun sentence(text: String): String {
    val t = text.trim()
    return if (t.isEmpty() || t.last() in ENDS) t else "$t."
}

/** Inline Markdown as its words: the chat's own reading of marks, code and links. */
private fun plain(markdown: String): String = inline(markdown).text.trim()

/** A table row: each non-empty cell after its column's name, the name left out where the header is empty. */
private fun rowSentence(header: List<String>, cells: List<String>): String {
    val said = cells.mapIndexedNotNull { i, cell ->
        val text = plain(cell).takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
        val name = header.getOrNull(i)?.let(::plain).orEmpty()
        if (name.isEmpty()) text else "$name: $text"
    }
    return sentence(said.joinToString(", "))
}

private fun partsOf(blocks: List<MdBlock>): List<String> = blocks.flatMap { b ->
    when (b) {
        is MdBlock.Heading -> listOf(sentence(plain(b.text)))
        // A line break inside a paragraph ends a sentence: "**Done:** x" then "**Next:** y".
        is MdBlock.Para -> listOf(b.text.lines().map { sentence(plain(it)) }.filter { it.isNotEmpty() }.joinToString(" "))
        is MdBlock.Item -> listOf(sentence(plain(b.text)))
        is MdBlock.Code -> listOf(codePhrase(if (b.text.isEmpty()) 0 else b.text.lines().size))
        is MdBlock.Table -> listOf(tablePhrase(b.rows.size)) + b.rows.map { rowSentence(b.header, it) }
        is MdBlock.Quote -> partsOf(b.blocks)
    }
}.filter { it.isNotEmpty() }

/**
 * The sentences [markdown] is read as, in order: one part per heading, list
 * item, paragraph, code block, table opening and table row. A long answer is
 * split only between parts.
 */
fun speechParts(markdown: String): List<String> = partsOf(markdownBlocks(markdown))

/** The whole answer as read: its parts joined. Language detection runs on this. */
fun speechText(markdown: String): String = speechParts(markdown).joinToString(" ")

/** A part longer than [max]: its sentences, and a sentence still too long its words (a word too long cut). */
private fun fit(part: String, max: Int): List<String> {
    if (part.length <= max) return listOf(part)
    return part.split(Regex("(?<=[.!?…])\\s+")).flatMap { s ->
        if (s.length <= max) listOf(s) else s.split(' ').filter { it.isNotEmpty() }.flatMap { it.chunked(max) }
    }
}

/**
 * The answer in pieces of at most [max] characters for the engine
 * (`getMaxSpeechInputLength`), split between parts: at paragraph ends and
 * between a table's rows. A part longer than [max] is split at sentence ends,
 * then at spaces.
 */
fun speechChunks(markdown: String, max: Int): List<String> {
    val out = mutableListOf<String>()
    val piece = StringBuilder()
    for (p in speechParts(markdown).flatMap { fit(it, max) }) {
        if (piece.isNotEmpty() && piece.length + 1 + p.length > max) {
            out += piece.toString()
            piece.clear()
        }
        if (piece.isNotEmpty()) piece.append(' ')
        piece.append(p)
    }
    if (piece.isNotEmpty()) out += piece.toString()
    return out
}
