package dev.kudde.android.ui.keys

data class TextKey(val id: Int, val label: String, val text: String, val enter: Boolean) {
    val keyId: String get() = "text:$id"
}

sealed interface KeyBarAction {
    data object Up : KeyBarAction
    data object Down : KeyBarAction
    data class ToRow(val row: Int) : KeyBarAction
    data object NewRow : KeyBarAction
    data object Remove : KeyBarAction
    data object Edit : KeyBarAction
}

/** Positions are zero-based. A refused operation returns null, preserving the previous bar. */
class KeyBar private constructor(val rows: List<List<String>>, val texts: List<TextKey>) {
    fun text(id: String): TextKey? = texts.firstOrNull { it.keyId == id }

    private fun rowOf(id: String): Int = rows.indexOfFirst { id in it }
    private fun room(row: List<String>, id: String): Boolean = row.sumOf(::places) + places(id) <= ROW_PLACES

    fun add(id: String): KeyBar? {
        if ((id !in offered && text(id) == null) || rowOf(id) >= 0) return null
        val row = rows.indexOfLast { room(it, id) }
        return when {
            row >= 0 -> KeyBar(rows.mapIndexed { i, keys -> if (i == row) keys + id else keys }, texts)
            rows.size < MAX_ROWS -> KeyBar(rows + listOf(listOf(id)), texts)
            else -> null
        }
    }

    /** The destination index is in the row after the dragged key has been taken out. */
    fun moveTo(id: String, row: Int, index: Int): KeyBar? {
        val source = rowOf(id)
        if (source < 0 || row !in 0..rows.size || row >= MAX_ROWS) return null
        // A key alone in its row has no new row to go to: the menu offers none (moveToNewRow).
        if (row == rows.size && rows[source].size <= 1) return null
        val target = rows.getOrNull(row).orEmpty().filterNot { it == id }
        if (index !in 0..target.size || !room(target, id)) return null
        val moved = target.toMutableList().apply { add(index, id) }.toList()
        val result = rows.mapIndexed { i, keys ->
            when (i) {
                row -> moved
                source -> keys - id
                else -> keys
            }
        }
        return KeyBar(if (row == rows.size) result + listOf(moved) else result, texts)
    }

    fun endDrag(): KeyBar = KeyBar(rows.filter { it.isNotEmpty() }, texts)

    fun moveUp(id: String): KeyBar? {
        val row = rowOf(id)
        val index = rows.getOrNull(row)?.indexOf(id) ?: return null
        return moveTo(id, row, index - 1)
    }

    fun moveDown(id: String): KeyBar? {
        val row = rowOf(id)
        val index = rows.getOrNull(row)?.indexOf(id) ?: return null
        return moveTo(id, row, index + 1)
    }

    fun moveToRow(id: String, row: Int): KeyBar? {
        val target = rows.getOrNull(row) ?: return null
        if (id in target) return null
        return moveTo(id, row, target.size)?.endDrag()
    }

    fun moveToNewRow(id: String): KeyBar? {
        if ((rows.getOrNull(rowOf(id))?.size ?: 0) <= 1) return null
        return moveTo(id, rows.size, 0)
    }

    fun actions(id: String): List<KeyBarAction> {
        val row = rowOf(id)
        val keys = rows.getOrNull(row) ?: return emptyList()
        val index = keys.indexOf(id)
        return buildList {
            if (index > 0) add(KeyBarAction.Up)
            if (index < keys.lastIndex) add(KeyBarAction.Down)
            rows.forEachIndexed { i, target ->
                if (i != row && room(target, id)) add(KeyBarAction.ToRow(i))
            }
            if (rows.size < MAX_ROWS && keys.size > 1) add(KeyBarAction.NewRow)
            if (id != KEYBOARD) add(KeyBarAction.Remove)
            if (text(id) != null) add(KeyBarAction.Edit)
        }
    }

    fun remove(id: String): KeyBar? {
        if (id == KEYBOARD || rowOf(id) < 0) return null
        return KeyBar(rows.map { it - id }, texts).endDrag()
    }

    fun reset(): KeyBar = KeyBar(standard.rows, texts)

    fun saveText(id: Int?, label: String, text: String, enter: Boolean): KeyBar? {
        if (id != null && texts.none { it.id == id }) return null
        if (id == null && texts.size >= MAX_TEXTS) return null
        val number = id ?: generateSequence(1) { it + 1 }.first { candidate -> texts.none { it.id == candidate } }
        val record = validatedText(number, label, text, enter) ?: return null
        val records = if (id == null) texts + record else texts.map { if (it.id == id) record else it }
        return KeyBar(rows, records)
    }

    fun deleteText(id: Int): KeyBar? {
        val record = texts.firstOrNull { it.id == id } ?: return null
        return KeyBar(rows.map { it - record.keyId }, texts - record).endDrag()
    }

    override fun equals(other: Any?): Boolean = other is KeyBar && rows == other.rows && texts == other.texts
    override fun hashCode(): Int = 31 * rows.hashCode() + texts.hashCode()

    companion object {
        const val KEYBOARD = "keyboard"
        const val MAX_ROWS = 3
        const val ROW_PLACES = 9
        const val MAX_TEXTS = 24

        val standard = KeyBar(listOf(
            listOf("esc", "ctrl", "alt", "tab", KEYBOARD, "dash", "slash", "up", "tilde"),
            listOf("ctrl:c", "shift_tab", "backslash", "enter", "compose", "pipe", "left", "down", "right"),
        ), emptyList())

        val offered = listOf(
            "esc", "ctrl", "alt", "tab", "shift_tab", "enter", KEYBOARD, "compose",
            "up", "down", "left", "right", "arrows", "dash", "slash", "tilde", "backslash",
            "pipe", "home", "end", "pgup", "pgdn", "del",
        ) + (1..12).map { "f$it" } + ('a'..'z').map { "ctrl:$it" }

        fun places(id: String): Int = if (id.startsWith("text:")) 2 else 1

        fun ctrlId(letter: String): String? =
            letter.singleOrNull()?.takeIf { it in 'a'..'z' }?.let { "ctrl:$it" }

        internal fun validatedText(id: Int, label: String, text: String, enter: Boolean): TextKey? {
            val trimmed = label.trim()
            if (id <= 0 || trimmed.codePointCount(0, trimmed.length) !in 1..6) return null
            if (text.codePointCount(0, text.length) !in 1..200) return null
            if (!oneLine(text) || !oneLine(trimmed)) return null
            return TextKey(id, trimmed, text, enter)
        }

        /** No controls (a line break or a tab among them), no line or paragraph separator, no unpaired surrogate. */
        internal fun oneLine(s: String): Boolean =
            s.none { Character.isISOControl(it) || it in '\u2028'..'\u2029' } &&
                // Unpaired UTF-16 surrogates cannot be sent verbatim as Unicode.
                s.codePoints().noneMatch { it in 0xd800..0xdfff }

        internal fun repair(rawRows: List<List<String>>, records: List<TextKey>): KeyBar {
            val texts = records.distinctBy { it.id }.take(MAX_TEXTS)
            val known = offered.toSet() + texts.map { it.keyId }
            val seen = mutableSetOf<String>()
            val rows = rawRows.take(MAX_ROWS).map { row ->
                buildList {
                    var used = 0
                    for (id in row) {
                        if (id !in known || id in seen) continue
                        val width = places(id)
                        if (used + width > ROW_PLACES) break
                        add(id)
                        seen.add(id)
                        used += width
                    }
                }
            }.filter { it.isNotEmpty() }
            val bar = KeyBar(rows, texts)
            if (KEYBOARD in seen) return bar
            val row = rows.indexOfLast { bar.room(it, KEYBOARD) }
            return when {
                row >= 0 -> KeyBar(rows.mapIndexed { i, keys -> if (i == row) keys + KEYBOARD else keys }, texts)
                rows.isEmpty() -> KeyBar(listOf(listOf(KEYBOARD)), texts)
                else -> KeyBar(rows.dropLast(1) + listOf(rows.last().dropLast(1) + KEYBOARD), texts)
            }
        }
    }
}
