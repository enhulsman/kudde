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

/** Each non-empty cell after its column's name, if it has one. */
private fun spokenCells(header: List<String>, cells: List<String>): List<String> =
    cells.mapIndexedNotNull { i, cell ->
        val text = plain(cell).takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
        val name = header.getOrNull(i)?.let(::plain).orEmpty()
        if (name.isEmpty()) text else "$name: $text"
    }

private fun rowParts(cells: List<String>, max: Int): List<String> {
    val row = sentence(cells.joinToString(", "))
    if (row.length <= max) return listOf(row)
    return cells.mapIndexed { i, cell ->
        if (i == cells.lastIndex) sentence(cell) else "$cell,"
    }
}

private fun partsOf(blocks: List<MdBlock>, max: Int): List<String> = blocks.flatMap { b ->
    when (b) {
        is MdBlock.Heading -> listOf(sentence(plain(b.text)))
        // A line break inside a paragraph ends a sentence: "**Done:** x" then "**Next:** y".
        is MdBlock.Para -> listOf(b.text.lines().map { sentence(plain(it)) }.filter { it.isNotEmpty() }.joinToString(" "))
        is MdBlock.Item -> listOf(sentence(plain(b.text)))
        is MdBlock.Code -> listOf(codePhrase(if (b.text.isEmpty()) 0 else b.text.lines().size))
        is MdBlock.Table -> listOf(tablePhrase(b.rows.size)) + b.rows.flatMap { rowParts(spokenCells(b.header, it), max) }
        is MdBlock.Quote -> partsOf(b.blocks, max)
    }
}.filter { it.isNotEmpty() }

/**
 * The sentences [markdown] is read as, in order: one part per heading, list
 * item, paragraph, code block, table opening and table row. A long answer is
 * split only between parts.
 */
fun speechParts(markdown: String): List<String> = partsOf(markdownBlocks(markdown), Int.MAX_VALUE)

/** The whole answer as read: its parts joined. Language detection runs on this. */
fun speechText(markdown: String): String = speechParts(markdown).joinToString(" ")

/** A part longer than [max]: its sentences, and a sentence still too long its words (a word too long cut). */
private fun fit(part: String, max: Int): List<String> {
    if (part.length <= max) return listOf(part)
    return part.split(Regex("(?<=[.!?…])\\s+")).flatMap { sentence ->
        if (sentence.length <= max) {
            listOf(sentence)
        } else {
            val spaces = sentence.filter(Char::isWhitespace).toSet().toCharArray()
            sentence.split(*spaces).filter { it.isNotEmpty() }.flatMap { cut(it, max) }
        }
    }
}

/** A word longer than [max] in pieces of at most [max], never between the two halves of a surrogate pair. */
private fun cut(word: String, max: Int): List<String> {
    val out = mutableListOf<String>()
    var i = 0
    while (i < word.length) {
        var end = minOf(i + max, word.length)
        if (end < word.length && end - i > 1 && Character.isHighSurrogate(word[end - 1])) end--
        out += word.substring(i, end)
        i = end
    }
    return out
}

/**
 * The answer in pieces of at most [max] characters for the engine
 * (`getMaxSpeechInputLength`), split between parts: at paragraph ends and
 * between a table's rows. Oversized rows split between cells first.
 * Parts still over the limit split at sentence ends, then at whitespace.
 */
fun speechChunks(markdown: String, max: Int): List<String> {
    val out = mutableListOf<String>()
    val piece = StringBuilder()
    for (p in partsOf(markdownBlocks(markdown), max).flatMap { fit(it, max) }) {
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
