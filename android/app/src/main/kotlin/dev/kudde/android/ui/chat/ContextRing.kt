package dev.kudde.android.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.accessibilityClassName
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.kudde.android.ui.theme.KuddeColors
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme

// The chat's context gauge as a small ring (usage-gauge design D4, render
// usage-ring, components.contextRing): an 18 dp ring with a 2.5 dp track in
// the border colour and the share drawn clockwise from the top, capped at
// full, in [shareColor]; track only without a share. A 48 dp button, read as
// one node: its spoken value, the role of a button, the action "Show usage",
// and range information only with a share. Compose UI (1.11.4) names a node
// with range information android.widget.ProgressBar to Android, over its role;
// the ring names itself a button again, which Compose applies last (review 202).

const val SHOW_USAGE = "Show usage"

private const val ANDROID_BUTTON = "android.widget.Button"

/** A share's colour (decision 7): the text colour below 80%, working from 80%, needs-you from 95%. */
fun shareColor(percent: UInt, c: KuddeColors): Color = when {
    percent >= 95u -> c.blocked
    percent >= 80u -> c.working
    else -> c.fg
}

/** The ring for [used] tokens of [window], [percent] full; nothing without tokens. A tap calls [onShow]. */
@Composable
fun ContextRing(used: ULong?, window: ULong?, percent: UInt?, onShow: () -> Unit) {
    val spoken = gaugeSpoken(used, window, percent) ?: return
    val share = percent?.takeIf { window != null }
    val c = KuddeTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(KuddeRadius.button))
            .clickable(role = Role.Button, onClickLabel = SHOW_USAGE, onClick = onShow)
            .clearAndSetSemantics {
                role = Role.Button
                accessibilityClassName = ANDROID_BUTTON
                stateDescription = spoken
                onClick(label = SHOW_USAGE) { onShow(); true }
                if (share != null) progressBarRangeInfo = ProgressBarRangeInfo(minOf(share, 100u).toFloat(), 0f..100f)
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val stroke = 2.5.dp.toPx()
            // The stroke's middle on a 7.75 dp radius, as the render's circle: the ring's outer edge is the 18 dp.
            val inset = Offset(stroke / 2, stroke / 2)
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(c.border, 0f, 360f, useCenter = false, topLeft = inset, size = arc, style = Stroke(stroke))
            if (share != null && share > 0u) {
                val sweep = 360f * minOf(share, 100u).toFloat() / 100f
                drawArc(shareColor(share, c), -90f, sweep, useCenter = false, topLeft = inset, size = arc, style = Stroke(stroke))
            }
        }
    }
}
