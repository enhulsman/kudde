package dev.kudde.android.ui.terminal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// The terminal screen's line icons, as in design/renders/screens.html (`ico`):
// the compose key's square pen (lucide square-pen, design/renders/icons/), the
// keyboard key's keyboard (lucide keyboard) and
// the watching chip's eye. Stroked in the caller's colour.

enum class LineIcon(val strokeWidth: Float, val paths: List<String>) {
    Pen(
        2f,
        listOf(
            "M12 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7",
            "M18.375 2.625a1 1 0 0 1 3 3l-9.013 9.014a2 2 0 0 1-.853.505l-2.873.84a.5.5 0 0 1-.62-.62l.84-2.873" +
                "a2 2 0 0 1 .506-.852z",
        ),
    ),
    // lucide keyboard (ISC), the rectangle as a path.
    Keyboard(
        2f,
        listOf(
            "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
            "M6 8h.01", "M10 8h.01", "M14 8h.01", "M18 8h.01",
            "M8 12h.01", "M12 12h.01", "M16 12h.01",
            "M7 16h10",
        ),
    ),
    Arrows(1.8f, listOf("M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3")),
    // The Agents top bar's "New" (`ico.plus`) and the sheet's Terminal (`ico.shell`).
    Plus(1.8f, listOf("M12 5v14", "M5 12h14")),
    Shell(2f, listOf("M4 17l6-6-6-6", "M12 19h8")),
    // The chat's copy button: lucide copy (ISC), the square as a path.
    Copy(
        2f,
        listOf(
            "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z",
            "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
        ),
    ),
    Eye(
        1.8f,
        listOf(
            "M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z",
            "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0z",
        ),
    ),
    // The chat's tool sheet, lucide (ISC): search, file, x, arrow-left, a
    // check-and-circle list for agents, wrench; circles as two arcs.
    Search(2f, listOf("M19 11a8 8 0 1 1-16 0a8 8 0 1 1 16 0z", "m21 21-4.3-4.3")),
    File(2f, listOf("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7z", "M14 2v4a2 2 0 0 0 2 2h4")),
    Close(2f, listOf("M18 6 6 18", "m6 6 12 12")),
    // Changes in the title bar's menu (render terminal-map; first render 13, `ico.changes`): a file with a plus over a minus.
    Changes(
        1.7f,
        listOf("M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5", "M12 10.5v5", "M9.5 13h5", "M9.5 17.5h5"),
    ),
    Back(2f, listOf("m12 19-7-7 7-7", "M19 12H5")),
    // The question card's previous and next question (lucide chevron-left, chevron-right; ISC).
    ChevronLeft(2f, listOf("m15 18-6-6 6-6")),
    ChevronRight(2f, listOf("m9 18 6-6-6-6")),
    // The quieter title bar (render terminal-map, `ico.more`, `ico.chat`, `ico.term`; lucide, ISC):
    // the menu button's three dots (ellipsis-vertical, circles of radius 1 as two arcs), and the
    // view switch's chat (message-square-text) and terminal (square-terminal, the square as a path).
    // "Switch session" in the chat's title bar menu: lucide history (ISC), the circle as a path.
    History(2f, listOf("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2")),
    More(
        2f,
        listOf("M13 5a1 1 0 1 1-2 0a1 1 0 1 1 2 0z", "M13 12a1 1 0 1 1-2 0a1 1 0 1 1 2 0z", "M13 19a1 1 0 1 1-2 0a1 1 0 1 1 2 0z"),
    ),
    Chat(1.8f, listOf("M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z", "M13 8H7", "M17 12H7")),
    TerminalBox(
        1.8f,
        listOf("M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "m7 11 2-2-2-2", "M11 13h4"),
    ),
    // Read answers aloud in the chat's menu (lucide volume-2, ISC), and the check of a menu item that is on (lucide check).
    Speaker(
        2f,
        listOf(
            "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416" +
                "a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z",
            "M16 9a5 5 0 0 1 0 6",
            "M19.364 18.364a9 9 0 0 0 0-12.728",
        ),
    ),
    Check(2f, listOf("M20 6 9 17l-5-5")),
    // mute-session (lucide bell-off and bell, ISC): the crossed bell after a muted agent's name and on
    // "Mute alerts", the bell on "Unmute alerts".
    BellOff(
        2f,
        listOf(
            "M10.268 21a2 2 0 0 0 3.464 0",
            "M17 17H4a1 1 0 0 1-.74-1.673C4.59 13.956 6 12.499 6 8a6 6 0 0 1 .258-1.742",
            "m2 2 20 20",
            "M8.668 3.01A6 6 0 0 1 18 8c0 2.687.77 4.653 1.707 6.05",
        ),
    ),
    Bell(
        2f,
        listOf(
            "M10.268 21a2 2 0 0 0 3.464 0",
            "M3.262 15.326A1 1 0 0 0 4 17h16a1 1 0 0 0 .74-1.673C19.41 13.956 18 12.499 18 8A6 6 0 0 0 6 8" +
                "c0 4.499-1.411 5.956-2.738 7.326",
        ),
    ),
    Tasks(2f, listOf("m3 7 2 2 4-4", "M8 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0z", "M13 7h8", "M13 17h8")),
    Wrench(
        2f,
        listOf(
            "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91" +
                "a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z",
        ),
    ),
}

@Composable
fun LineIconImage(icon: LineIcon, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val vector = remember(icon, color) {
        val builder = ImageVector.Builder(icon.name, 24.dp, 24.dp, 24f, 24f)
        for (path in icon.paths) {
            builder.addPath(
                addPathNodes(path),
                stroke = SolidColor(color),
                strokeLineWidth = icon.strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        builder.build()
    }
    Image(vector, contentDescription = null, modifier = modifier.size(size))
}

/** The crossed bell after a muted agent's name (mute-session), read by a screen reader as "muted". */
@Composable
fun MutedMark(color: Color, size: Dp = 14.dp) {
    val word = androidx.compose.ui.res.stringResource(dev.kudde.android.R.string.agent_muted)
    LineIconImage(
        LineIcon.BellOff, color, size,
        // Text, not a description: in a merged row a description would replace the row's text.
        Modifier.semantics { text = AnnotatedString(word) },
    )
}

/** A name on one line, ellipsised, with the crossed bell after it while [muted]. */
@Composable
fun NameWithMark(name: String, muted: Boolean, style: TextStyle, markColor: Color, modifier: Modifier = Modifier) {
    if (!muted) {
        BasicText(name, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MUTED_GAP)) {
        BasicText(name, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        MutedMark(markColor)
    }
}

/** Between a name and its crossed bell. */
val MUTED_GAP = 6.dp
