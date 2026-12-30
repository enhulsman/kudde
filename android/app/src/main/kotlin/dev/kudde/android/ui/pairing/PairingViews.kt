package dev.kudde.android.ui.pairing

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.kudde.android.R
import dev.kudde.android.ui.components.DialogButton
import dev.kudde.android.ui.components.DialogButtons
import dev.kudde.android.ui.components.OutlineButton
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeScrim
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType

// The scan screens (design/renders/qr-pairing.html, qr-reason and qr-scan).

private val bodyText = KuddeType.body.copy(fontSize = 14.sp, lineHeight = 1.5.em)

/** The render's camera area: graphite canvas in both themes, the frame in graphite fg (`.qr-camera`, `.qr-finder`). */
private val CameraCanvas = Color(0xFF131518)
private val FinderLine = Color(0xFFEEEEEF)

/** Render 8's dialog top, where ModalDialog places its card. */
private val ReasonTop = 164.dp

/** A decoder that draws the camera's picture (the app's CameraX decoder); test fakes have none. */
interface CameraPreviewSource {
    /** The view the camera's preview is drawn into; the same one for every call. */
    fun previewView(context: Context): View
}

/** Kudde's reason before Android's camera dialog, over step 1 (lines 6 and 7); the scrim is "Not now". */
@Composable
fun CameraReason(onNotNow: () -> Unit, onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.dialog)
    Box(
        modifier
            .fillMaxSize()
            .background(KuddeScrim)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onNotNow),
    ) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(start = KuddeSpacing.s20, end = KuddeSpacing.s20, top = ReasonTop, bottom = KuddeSpacing.s20)
                .fillMaxWidth()
                .clip(shape)
                .background(c.popover)
                .border(KuddeBorder.thin, c.border, shape)
                .padding(KuddeBorder.thin)
                // Taps inside the card are not taps on the scrim.
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(start = 22.dp, end = 22.dp, top = KuddeSpacing.s24, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s14),
        ) {
            BasicText(stringResource(R.string.scan_reason), style = KuddeType.body.copy(color = c.fg))
            DialogButtons {
                DialogButton(stringResource(R.string.scan_reason_not_now), onNotNow)
                DialogButton(stringResource(R.string.scan_reason_continue), onContinue, solid = true)
            }
        }
    }
}

/**
 * The scan screen (lines 3, 4, 5, 10 and 11): the camera only while it shows.
 * [decoder] starts when the screen appears and stops when it goes.
 */
@Composable
fun ScanScreen(
    message: ScanMessage?,
    decoder: CodeDecoder,
    onText: (String) -> Unit,
    onCameraFailed: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = KuddeTheme.colors
    val read by rememberUpdatedState(onText)
    val failed by rememberUpdatedState(onCameraFailed)
    DisposableEffect(decoder) {
        val handle = decoder.start({ read(it) }, { failed() })
        onDispose { handle.stop() }
    }
    val cameraView = stringResource(R.string.scan_camera_view)
    Column(modifier.fillMaxSize().background(c.chrome).safeDrawingPadding()) {
        Box(
            Modifier.fillMaxWidth().height(KuddeLayout.topBarHeight).padding(horizontal = KuddeSpacing.s20),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicText(
                stringResource(R.string.scan_title),
                Modifier.semantics { heading() },
                style = KuddeType.subScreenTitle.copy(color = c.fg, letterSpacing = KuddeType.screenTitle.letterSpacing),
            )
        }
        // The preview: spoken as "Camera view", never a button and no visible text.
        Box(
            Modifier.fillMaxWidth().weight(1f).background(CameraCanvas).semantics { contentDescription = cameraView },
            contentAlignment = Alignment.Center,
        ) {
            if (decoder is CameraPreviewSource) {
                AndroidView(
                    factory = { context -> decoder.previewView(context).also { (it.parent as? ViewGroup)?.removeView(it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(Modifier.size(248.dp).border(2.dp, FinderLine, RoundedCornerShape(16.dp)))
        }
        Column(
            Modifier.fillMaxWidth().padding(start = KuddeSpacing.s20, end = KuddeSpacing.s20, top = KuddeSpacing.s16, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(KuddeSpacing.s12),
        ) {
            BasicText(
                stringResource(R.string.scan_point),
                Modifier.fillMaxWidth(),
                style = bodyText.copy(color = c.muted, textAlign = TextAlign.Center),
            )
            message?.let {
                val shape = RoundedCornerShape(KuddeRadius.field)
                Box(
                    Modifier.fillMaxWidth().clip(shape).background(c.canvas).border(KuddeBorder.thin, c.border, shape)
                        .padding(KuddeBorder.thin).padding(KuddeSpacing.s14)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    BasicText(
                        stringResource(if (it == ScanMessage.NEWER) R.string.scan_newer else R.string.scan_not_kudde),
                        style = bodyText.copy(color = c.fg),
                    )
                }
            }
        }
        Column(Modifier.padding(start = KuddeSpacing.s20, end = KuddeSpacing.s20, top = KuddeSpacing.s12, bottom = KuddeSpacing.s8)) {
            OutlineButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth())
        }
    }
}
