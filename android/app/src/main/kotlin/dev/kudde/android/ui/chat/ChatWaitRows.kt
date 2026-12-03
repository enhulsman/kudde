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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import uniffi.kudde_mobile.TermPhase

// The terminal's bottom rows under a slash command's waiting line (waiting-rows,
// issue 39): the rows the wait decision read, plain, unwrapped, look only.

/** How many of the terminal's bottom rows the panel shows. */
const val WAIT_ROWS = 16

/** The share of the chat's height the panel may take; taller scrolls. */
const val WAIT_ROWS_HEIGHT = 0.45f

/** The screen's last [WAIT_ROWS] rows, blank rows at the bottom left out. */
fun bottomRows(lines: List<String>): List<String> = lines.dropLastWhile { it.isBlank() }.takeLast(WAIT_ROWS)

/** The terminal's screen copy is live: attached and drawn, not waiting for its machine or failed. */
fun liveScreen(phase: TermPhase?): Boolean = when (phase) {
    TermPhase.Watching, TermPhase.Typing -> true
    else -> false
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
internal fun WaitRows(rows: List<String>, maxHeight: Dp) {
    val c = KuddeTheme.colors
    // Two nodes, one scroll each, so each scroll keeps its own accessibility actions.
    Box(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).clip(RoundedCornerShape(KuddeRadius.row)).background(c.canvas)
            .verticalScroll(rememberScrollState(), reverseScrolling = true),
    ) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(10.dp)) {
            val style = KuddeType.terminalPhone.copy(color = c.dimText)
            for (row in rows) BasicText(row, style = style, softWrap = false, maxLines = 1)
        }
    }
}
