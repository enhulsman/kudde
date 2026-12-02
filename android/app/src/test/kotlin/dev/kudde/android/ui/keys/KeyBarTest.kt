package dev.kudde.android.ui.keys

import org.junit.Assert.*
import org.junit.Test

class KeyBarTest {
    @Test
    fun standardOrderAndOfferedIds() {
        assertEquals(listOf(
            "esc ctrl alt tab keyboard dash slash up tilde".split(' '),
            "ctrl:c shift_tab backslash enter compose pipe left down right".split(' '),
        ), KeyBar.standard.rows)
        assertEquals(
            ("esc ctrl alt tab shift_tab enter keyboard compose up down left right arrows " +
                "dash slash tilde backslash pipe home end pgup pgdn del").split(' ').toSet() +
                (1..12).map { "f$it" } + ('a'..'z').map { "ctrl:$it" },
            KeyBar.offered.toSet(),
        )
        assertEquals(KeyBar.offered.size, KeyBar.offered.distinct().size)
    }

    @Test
    fun addingUsesTheLowestRowWithRoomThenStartsANewRow() {
        val standard = KeyBar.standard
        assertNull(standard.add("esc"))
        assertNull(standard.add("unknown"))
        val two = standard.remove("esc")!!
        assertEquals("pgup", two.add("pgup")!!.rows[0].last())
        val three = standard.add("pgup")!!
        assertEquals(listOf("pgup"), three.rows[2])
        assertEquals(listOf("pgup", "home"), three.add("home")!!.rows[2])
        val full = (1..8).fold(three) { bar, n -> bar.add("f$n")!! }
        assertNull(full.add("end"))
        val nearFull = full.remove("f8")!!.saveText(null, "clear", "/clear", true)!!
        assertNull(nearFull.add("text:1"))
        assertEquals(9, nearFull.remove("f7")!!.add("text:1")!!.rows.last().sumOf(KeyBar::places))
        assertEquals(2, KeyBar.places("text:1"))
        assertEquals(1, KeyBar.places("keyboard"))
    }

    @Test
    fun dragKeepsTheLastAcceptedPositionAndDefersEmptyRowCleanup() {
        val start = KeyBar.standard
        val first = start.moveTo("esc", 0, 2)!!
        assertEquals(listOf("ctrl", "alt", "esc"), first.rows.first().take(3))
        assertNull(first.moveTo("esc", -1, 0))
        assertNull(first.moveTo("esc", 1, 0))
        assertNull(first.moveTo("esc", 2, 1))
        val newRow = first.moveTo("esc", 2, 0)!!
        assertEquals(listOf("esc"), newRow.rows[2])
        val back = newRow.moveTo("esc", 0, 1)!!
        assertEquals(listOf("ctrl", "esc", "alt"), back.rows[0].take(3))
        assertTrue(back.rows[2].isEmpty())
        assertNull(back.moveTo("esc", 3, 0))
        assertEquals(back.rows.take(2), back.endDrag().rows)
        assertEquals(newRow, newRow.endDrag())
    }

    // Report 166 M3: a key alone in its row has no Move to a new row, so no drag step makes one either.
    @Test
    fun aLoneKeyIsNotMovedToANewRow() {
        val lone = KeyBar.repair(listOf(listOf("esc"), KeyBar.standard.rows[0].filterNot { it == "esc" } + "pipe"), emptyList())
        assertNull(lone.moveToNewRow("esc"))
        assertNull(lone.moveTo("esc", 2, 0))
        // Not alone: a new row as before.
        assertEquals(listOf("pipe"), lone.moveTo("pipe", 2, 0)!!.rows[2])
    }

    // Report 168 L3: a label with a line break, or any control, fails validation like a text with one.
    @Test
    fun aLabelWithALineBreakIsInvalid() {
        for (label in listOf("a\nb", "a\rb", "a\tb", "a\u2028b", "a\u0085b")) {
            assertNull("\"$label\"", KeyBar.validatedText(1, label, "x", false))
        }
        assertEquals(TextKey(1, "a b", "x", false), KeyBar.validatedText(1, " a b ", "x", false))
    }

    @Test
    fun menuOnlyOffersMovesWithAnAvailableDestination() {
        val start = KeyBar.standard
        assertEquals(listOf(KeyBarAction.Down, KeyBarAction.NewRow, KeyBarAction.Remove), start.actions("esc"))
        assertEquals(listOf(KeyBarAction.Up, KeyBarAction.Down, KeyBarAction.NewRow), start.actions("keyboard"))
        assertNull(start.remove("keyboard"))
        assertEquals("keyboard", start.moveDown("keyboard")!!.rows[0][5])
        assertEquals("alt", start.moveUp("alt")!!.rows[0][1])
        assertNull(start.moveUp("esc"))
        assertNull(start.moveDown("tilde"))
        assertNull(start.moveToRow("esc", 1))
        val moved = start.remove("right")!!.moveToRow("esc", 1)!!
        assertEquals("esc", moved.rows[1].last())
        val three = moved.moveToNewRow("esc")!!
        assertEquals(listOf("esc"), three.rows.last())
        assertEquals(listOf(KeyBarAction.ToRow(0), KeyBarAction.ToRow(1), KeyBarAction.Remove), three.actions("esc"))
        assertEquals(2, three.remove("esc")!!.rows.size)
        assertEquals(2, three.moveToRow("esc", 0)!!.rows.size)
        assertNull(three.moveToNewRow("esc"))
    }

    @Test
    fun textRecordsAreSeparateFromTheArrangement() {
        val start = KeyBar.standard.saveText(null, " clear ", " /clear ", true)!!
        assertEquals(TextKey(1, "clear", " /clear ", true), start.texts.single())
        val placed = start.add("text:1")!!
        val edited = placed.saveText(1, "commit", "git status", false)!!
        assertEquals(placed.rows, edited.rows)
        assertTrue(KeyBarAction.Edit in edited.actions("text:1"))
        assertEquals(edited.texts, edited.remove("text:1")!!.texts)
        assertEquals(edited.texts, edited.reset().texts)
        assertEquals(KeyBar.standard.rows, edited.reset().rows)
        val deleted = edited.deleteText(1)!!
        assertTrue(deleted.texts.isEmpty())
        assertEquals(KeyBar.standard.rows, deleted.rows)
    }

    @Test
    fun validatesUnicodeLabelsAndVerbatimTextAndCapsRecords() {
        var bar = KeyBar.standard
        val crab = "🦀"
        assertNull(bar.saveText(null, "  ", "x", false))
        assertNull(bar.saveText(null, "seven!!", "x", false))
        assertNull(bar.saveText(null, crab.repeat(7), "x", false))
        assertNull(bar.saveText(null, "label", "", true))
        assertNull(bar.saveText(null, "label", crab.repeat(201), true))
        assertNotNull(bar.saveText(null, "  " + crab.repeat(6) + "  ", crab.repeat(200), true))
        for (c in (0..0x1f) + (0x7f..0x9f) + listOf(0x2028, 0x2029)) {
            assertNull("U+${c.toString(16)}", bar.saveText(null, "x", "a${c.toChar()}b", true))
        }
        repeat(24) { bar = bar.saveText(null, "x", " ", false)!! }
        assertEquals(24, bar.texts.size)
        assertNull(bar.saveText(null, "x", "y", true))
        assertNotNull(bar.saveText(24, "x", "y", true))
    }

    @Test
    fun controlIdsUseOneLowercaseAsciiLetter() {
        for (letter in 'a'..'z') assertEquals("ctrl:$letter", KeyBar.ctrlId(letter.toString()))
        for (invalid in listOf("", "rr", "R", "9", "é")) assertNull(KeyBar.ctrlId(invalid))
        assertNull(KeyBar.standard.add(KeyBar.ctrlId("c")!!))
        assertNotNull(KeyBar.standard.add(KeyBar.ctrlId("r")!!))
    }
}
