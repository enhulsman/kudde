package dev.kudde.android.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import dev.kudde.android.ui.terminal.TerminalGrid
import kotlin.math.roundToInt

// The terminal's bottom rows under a slash command's waiting line (waiting-rows,
// issue 39): the rows the wait decision read, plain, unwrapped, look only.

/** How many of the terminal's bottom rows the panel shows. */
const val WAIT_ROWS = 16

/** The share of the chat's height the panel may take; taller scrolls. */
const val WAIT_ROWS_HEIGHT = 0.45f

/** The displayed text plus the desk's cell positions when the row has wide glyphs. */
data class WaitRow(val text: String, val cells: List<WaitCell> = emptyList())
data class WaitCell(val column: Int, val text: String)

/** Used when supplying a screen directly, for example in a Compose preview. */
internal val standaloneWaitScreen = Any()

private fun bottomRowIndices(lines: List<String>): IntRange {
    val end = lines.indexOfLast { it.isNotBlank() } + 1
    return (end - WAIT_ROWS).coerceAtLeast(0) until end
}

/** The screen's last [WAIT_ROWS] rows, blank rows at the bottom left out. */
fun bottomRows(lines: List<String>): List<String> = bottomRowIndices(lines).map(lines::get)

internal fun TerminalGrid.waitRows(lines: List<String>): List<WaitRow> = bottomRowIndices(lines).map { y ->
    val cells = if ((0 until cols).any { isWide(it, y) || isSpacer(it, y) }) {
        (0 until cols).mapNotNull { x -> text(x, y).takeIf { it.isNotBlank() }?.let { WaitCell(x, it) } }
    } else {
        emptyList()
    }
    WaitRow(lines[y], cells)
}

/**
 * The rows under the waiting line (design D2): the terminal's font in the
 * chat's dim text colour, no cell colours, rows not wrapped so a dialog's box
 * lines stay straight. At most [maxHeight] tall, starting at the bottom (where
 * dialogs put their choices); one sideways scroll moves all rows. No tap
 * handler: the dialog is answered in the terminal. Each row is its own text,
 * so TalkBack reads them one by one.
 */
@Composable
internal fun WaitRows(rows: List<WaitRow>, maxHeight: Dp) {
    val c = KuddeTheme.colors
    // Two nodes, one scroll each, so each scroll keeps its own accessibility actions.
    Box(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).clip(RoundedCornerShape(KuddeRadius.row)).background(c.canvas)
            .verticalScroll(rememberScrollState(), reverseScrolling = true),
    ) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(10.dp)) {
            val style = KuddeType.terminalPhone.copy(color = c.dimText)
            for (row in rows) {
                if (row.cells.isEmpty()) BasicText(row.text, style = style, softWrap = false, maxLines = 1)
                else WideWaitRow(row, style)
            }
        }
    }
}

/** Position glyphs by desk column. Font fallback can give a wide glyph any advance. */
@Composable
private fun WideWaitRow(row: WaitRow, style: TextStyle) {
    val measure = rememberTextMeasurer()
    val advance = measure.measure("M", style, softWrap = false).getHorizontalPosition(1, usePrimaryDirection = true)
    Layout(
        modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(row.text) },
        content = {
            for (cell in row.cells) BasicText(cell.text, style = style, softWrap = false, maxLines = 1)
        },
    ) { measurables, constraints ->
        val glyphs = measurables.map { it.measure(Constraints()) }
        val offsets = row.cells.map { (it.column * advance).roundToInt() }
        val width = glyphs.indices.maxOf { offsets[it] + glyphs[it].width }
        val height = glyphs.maxOf { it.height }
        layout(width.coerceIn(constraints.minWidth, constraints.maxWidth), height) {
            glyphs.forEachIndexed { index, glyph -> glyph.place(offsets[index], (height - glyph.height) / 2) }
        }
    }
}
