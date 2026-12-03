package dev.kudde.android.ui.chat

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.kudde.android.R
import dev.kudde.android.ui.components.Chevron
import dev.kudde.android.ui.components.ChevronIcon
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import kotlinx.coroutines.delay
import uniffi.kudde_mobile.ChatImage
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSentFile

// Drawing the files the agent sends (sent-files, #45): the item in the chat,
// the full-screen player and Markdown view, Save, and the notice. What they
// do is in ChatSentFiles.kt.

private val TOUCH = 48.dp
private val TILE_WIDTH = 240.dp
private val SCRIM = Color(0x66000000)

/**
 * The item, as the agent's message: the caption (drawn by [caption], as an
 * answer), the thumbnails in one strip, then tiles and rows in the order sent.
 */
@Composable
internal fun SentItem(row: ChatRow, files: SentFileStates, images: ChatImageSource, actions: SentActions, caption: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (row.text.isNotBlank()) caption()
        val looks = row.files.map { it to lookOf(it, row.display, files.of(it)) }
        val thumbs = looks.filter { it.second == Look.Thumb }.map { it.first }
        if (thumbs.isNotEmpty()) {
            Thumbs(
                thumbs.map { ChatImage(sentKey(it), mediaTypeOf(it)) }, images, end = false,
                // No picture to show: the file draws as a row with its Save, a tap tries again.
                onMissing = { key -> sentFileOf(listOf(row), key)?.let { if (files.of(it) == SentState.Idle) files.set(it, SentState.Unshown) } },
            ) { key ->
                sentFileOf(listOf(row), key)?.let { actions.open(row, it) }
            }
        }
        for ((f, look) in looks) {
            when (look) {
                Look.Thumb -> Unit
                Look.Tile -> SentTile(f, files.of(f)) { actions.open(row, f) }
                Look.Row -> SentFileRow(f, files.of(f), onOpen = { actions.open(row, f) }, onSave = { actions.save(f) })
            }
        }
    }
}

/** One stop for TalkBack: "<name>, <size>, sent by the agent", with its state and a fetch's pieces. */
private fun SemanticsPropertyReceiver.file(spoken: String, why: String?, state: SentState, onOpen: (() -> Unit)?) {
    contentDescription = spoken
    if (why != null) stateDescription = why
    if (onOpen != null) {
        role = Role.Button
        onClick { onOpen(); true }
    }
    if (state is SentState.Fetching) progressBarRangeInfo = ProgressBarRangeInfo(fraction(state), 0f..1f)
}

private fun fraction(s: SentState.Fetching): Float = if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f

/** A video: a dark frame with a play mark, its name and size under it. */
@Composable
private fun SentTile(f: ChatSentFile, state: SentState, onOpen: () -> Unit) {
    val c = KuddeTheme.colors
    val spoken = stringResource(R.string.sent_file_spoken, fileLabel(f))
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.width(TILE_WIDTH).clip(shape).background(c.raised)
            .clickable(onClick = onOpen)
            .clearAndSetSemantics { file(spoken, null, state, onOpen) },
    ) {
        Box(Modifier.fillMaxWidth().height(124.dp).background(c.canvas), contentAlignment = Alignment.Center) { PlayMark() }
        BasicText(
            fileLabel(f), style = KuddeType.secondary.copy(color = c.fg), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
        Pieces(state)
    }
}

/** A white triangle in a dark disc, as a video player's. */
@Composable
private fun PlayMark() {
    Box(Modifier.size(48.dp).clip(CircleShape).background(SCRIM), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val p = Path().apply {
                moveTo(size.width * 0.18f, 0f)
                lineTo(size.width, size.height / 2)
                lineTo(size.width * 0.18f, size.height)
                close()
            }
            drawPath(p, Color.White)
        }
    }
}

/**
 * Markdown, other files, and anything attached: name and size, why it cannot
 * be had, Save beside it; a file known gone from the machine has no Save (it
 * could only repeat the row's text).
 */
@Composable
private fun SentFileRow(f: ChatSentFile, state: SentState, onOpen: () -> Unit, onSave: () -> Unit) {
    val c = KuddeTheme.colors
    val spoken = stringResource(R.string.sent_file_spoken, fileLabel(f))
    val why = stateText(f, state)?.let { stringResource(it) }
    val shape = RoundedCornerShape(KuddeRadius.row)
    Row(Modifier.fillMaxWidth().clip(shape).border(1.dp, c.border, shape), verticalAlignment = Alignment.CenterVertically) {
        val tap = if (f.delivered) Modifier.clickable(onClick = onOpen) else Modifier
        Column(
            Modifier.weight(1f).heightIn(min = TOUCH).then(tap)
                .clearAndSetSemantics { file(spoken, why, state, onOpen.takeIf { f.delivered }) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            BasicText(fileLabel(f), style = KuddeType.settingRow.copy(color = c.fg), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (why != null) BasicText(why, style = KuddeType.secondary.copy(color = c.dimText))
            if (state is SentState.Fetching) Pieces(state, Modifier.padding(top = 6.dp).clip(RoundedCornerShape(2.dp)))
        }
        if (f.delivered && state !is SentState.Gone) SaveButton(f.name, onSave, Modifier.padding(end = 6.dp))
    }
}

/** A fetch's pieces so far, as a thin bar. */
@Composable
private fun Pieces(state: SentState, modifier: Modifier = Modifier) {
    if (state !is SentState.Fetching) return
    val c = KuddeTheme.colors
    Box(modifier.fillMaxWidth().height(3.dp).background(c.border)) {
        Box(Modifier.fillMaxWidth(fraction(state)).fillMaxHeight().background(c.fg))
    }
}

/** "Save", read as "Save <name>"; [onDark] over the viewer's and player's black. */
@Composable
internal fun SaveButton(name: String, onSave: () -> Unit, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val c = KuddeTheme.colors
    val spoken = stringResource(R.string.sent_save_named, name)
    Box(
        modifier.heightIn(min = TOUCH).clip(RoundedCornerShape(KuddeRadius.chip)).clickable(onClick = onSave)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick { onSave(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            stringResource(R.string.sent_save),
            style = KuddeType.pill.copy(color = if (onDark) Color.White else c.fg),
            modifier = Modifier.clip(RoundedCornerShape(KuddeRadius.chip)).background(if (onDark) SCRIM else c.raised)
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/** The round close button of the full-screen views over black, as the image viewer's. */
@Composable
private fun CloseButton(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val close = stringResource(R.string.sheet_close)
    Box(
        modifier.size(44.dp).clip(CircleShape).background(SCRIM).clickable(onClick = onClose).semantics { contentDescription = close },
        contentAlignment = Alignment.Center,
    ) {
        BasicText("✕", style = KuddeType.terminalTitle.copy(color = Color.White))
    }
}

/** A notice over the chat, heard by TalkBack; it goes after a few seconds, or when its Save is tapped. */
@Composable
internal fun SentNoticeBar(notice: SentNotice, onSave: (ChatSentFile) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val c = KuddeTheme.colors
    LaunchedEffect(notice) {
        delay(if (notice.save != null) 8_000L else 4_000L)
        onDone()
    }
    val shape = RoundedCornerShape(KuddeRadius.notice)
    Row(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape).background(c.popover).border(1.dp, c.border, shape)
            .padding(start = 14.dp, end = 6.dp).heightIn(min = TOUCH),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            stringResource(notice.text), style = KuddeType.secondary.copy(color = c.fg),
            modifier = Modifier.weight(1f).padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        notice.save?.let { f ->
            SaveButton(f.name, {
                onDone()
                onSave(f)
            })
        }
    }
}

/** Takes every touch over a full-screen view, so none reaches the chat behind it. */
internal fun Modifier.takesTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent()
    }
}

/**
 * A video full screen: Android's own player with play, pause and a seek bar
 * (design 5), from the cached file; Save at the top. A video Android cannot
 * play says so instead. The chat behind it takes no touch.
 */
@Composable
internal fun SentPlayer(
    name: String,
    path: String,
    onSave: () -> Unit,
    onClose: () -> Unit,
    failed: MutableState<Boolean> = remember(path) { mutableStateOf(false) },
) {
    Box(Modifier.fillMaxSize().takesTouches().background(Color.Black)) {
        if (failed.value) {
            BasicText(
                stringResource(R.string.sent_cannot_play),
                style = KuddeType.body.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        } else {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val controls = MediaController(ctx)
                            controls.setAnchorView(this)
                            setMediaController(controls)
                            keepScreenOn = true
                            setOnPreparedListener { start() }
                            // Handled: no system dialog, the text below instead.
                            setOnErrorListener { _, _, _ ->
                                failed.value = true
                                true
                            }
                            setVideoPath(path)
                        }
                    },
                    onRelease = { it.stopPlayback() },
                )
            }
        }
        OverBlack(name, onSave, onClose)
    }
}

/** Close at the top start, Save at the top end, as the image viewer and the Markdown view have them. */
@Composable
internal fun OverBlack(name: String, onSave: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        CloseButton(onClose)
        Spacer(Modifier.weight(1f))
        SaveButton(name, onSave, onDark = true)
    }
}

/** A Markdown file full screen, titled with its name and drawn as the chat draws an answer (design 6). */
@Composable
internal fun SentMarkdownView(name: String, text: String, onSave: () -> Unit, onBack: () -> Unit) {
    val c = KuddeTheme.colors
    val back = stringResource(R.string.back)
    Column(Modifier.fillMaxSize().takesTouches().background(c.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().height(KuddeLayout.topBarHeight).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(TOUCH).clip(CircleShape).clickable(onClick = onBack).semantics { contentDescription = back },
                contentAlignment = Alignment.Center,
            ) { ChevronIcon(Chevron.Left, 22.dp, c.fg) }
            BasicText(
                name, style = KuddeType.subScreenTitle.copy(color = c.fg), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
            )
            SaveButton(name, onSave, Modifier.padding(end = 6.dp))
        }
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            SelectionContainer { Said(text) }
        }
    }
}
