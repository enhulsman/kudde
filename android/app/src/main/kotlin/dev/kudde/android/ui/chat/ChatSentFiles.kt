package dev.kudde.android.ui.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.content.FileProvider
import dev.kudde.android.R
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kudde_mobile.ChatFileFetch
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSentFile
import uniffi.kudde_mobile.SentFileProgress

// Files the agent sends (sent-files, #45; chat-view delta "Files the agent
// sends show in the chat" and the requirements after it), apart from drawing
// them (ChatSentViews.kt). The bridge brings a file into the app's cache
// folder in pieces (Chat.sentFile); a tap opens it by its type, Save copies
// the cached file to where Android's save dialog says.

/** The image key of a sent image: the chat's thumbnail, cache and viewer take it like any other. */
const val SENT_KEY = "sent:"

fun sentKey(f: ChatSentFile): String = SENT_KEY + f.cacheKey

/** The sent file behind a [SENT_KEY] image key; null for any other key. */
fun sentFileOf(rows: List<ChatRow>, key: String): ChatSentFile? =
    if (!key.startsWith(SENT_KEY)) null else rows.asSequence().flatMap { it.files }.firstOrNull { sentKey(it) == key }

/** The sent file behind [key] in the row keyed [row] only: the viewer's Save is its own row's file. */
fun sentFileIn(rows: List<ChatRow>, row: String, key: String): ChatSentFile? = sentFileOf(rows.filter { it.key == row }, key)

private val UNITS = listOf("KB", "MB", "GB", "TB")

/** "4.8 MB", "20 MB", "312 KB": decimal units as Android shows file sizes; one decimal under 10. */
fun sizeText(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    var v = bytes / 1000.0
    var i = 0
    while (true) {
        val shown = if (v < 10) Math.round(v * 10) / 10.0 else Math.round(v).toDouble()
        if (shown >= 1000 && i < UNITS.lastIndex) {
            v /= 1000
            i++
            continue
        }
        return if (shown < 10) String.format(Locale.ROOT, "%.1f %s", shown, UNITS[i]) else "${shown.toLong()} ${UNITS[i]}"
    }
}

/** A tile's and row's text: "clip.mp4, 4.8 MB"; the name alone when the log has no size. */
fun fileLabel(f: ChatSentFile): String = f.size?.let { "${f.name}, ${sizeText(it.toLong())}" } ?: f.name

/** How a file is drawn in its item. */
enum class Look { Thumb, Tile, Row }

/** Where the phone is with one file: nothing yet, pieces arriving, or why it cannot be had. */
sealed interface SentState {
    data object Idle : SentState
    data class Fetching(val done: Long, val total: Long) : SentState
    data object Gone : SentState
    data object Changed : SentState
    data object TooLarge : SentState

    /** Delivered, but its thumbnail could not be had (fetch failed, or not an image Android decodes): a row, no text. */
    data object Unshown : SentState
}

/**
 * Attached: every file a row. Rendered (or no display in an older log, or a
 * value not known): images thumbnails, videos tiles, the rest rows. A file
 * that was not delivered, or that a fetch found gone or changed, is a row,
 * which carries the text saying so. An image whose thumbnail could not be
 * had is a row too: a tap tries again in the viewer, and it has its Save.
 */
fun lookOf(f: ChatSentFile, display: String, state: SentState): Look = when {
    !f.delivered || display == "attach" -> Look.Row
    state is SentState.Gone || state is SentState.Changed || state is SentState.TooLarge || state is SentState.Unshown -> Look.Row
    f.kind == "image" -> Look.Thumb
    f.kind == "video" -> Look.Tile
    else -> Look.Row
}

/** What a tap does: by the file's type, also when it is drawn as a row (design 7). */
enum class Tap { None, Viewer, Player, Markdown, OpenWith }

/** The largest Markdown file the app lays out itself; a larger one opens with another app (design 6). */
const val MARKDOWN_MAX = 1_000_000L

fun markdownFits(bytes: Long) = bytes <= MARKDOWN_MAX

fun tapOf(f: ChatSentFile): Tap = when {
    !f.delivered -> Tap.None
    f.kind == "image" -> Tap.Viewer
    f.kind == "video" -> Tap.Player
    f.kind == "markdown" -> if (f.size?.let { !markdownFits(it.toLong()) } == true) Tap.OpenWith else Tap.Markdown
    else -> Tap.OpenWith
}

/**
 * The row's text, or null. Over 30 MiB at fetch time: a delivered file was
 * under Claude Code's limit when sent, so it changed; without a logged size
 * (an older log) Claude Code could not have delivered it.
 */
@StringRes
fun stateText(f: ChatSentFile, state: SentState): Int? = when {
    !f.delivered -> R.string.sent_not_delivered
    state is SentState.Gone -> R.string.sent_gone
    state is SentState.Changed -> R.string.sent_changed
    state is SentState.TooLarge -> if (f.size != null) R.string.sent_changed else R.string.sent_not_delivered
    else -> null
}

/** The type the save dialog and "Open with" are given. */
fun mediaTypeOf(f: ChatSentFile): String = f.mediaType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"

/** A file open full screen. */
sealed interface Opened {
    val file: ChatSentFile

    data class Player(override val file: ChatSentFile, val path: String) : Opened
    data class Markdown(override val file: ChatSentFile, val text: String) : Opened
}

/** A line over the chat after a save or a tap no app took; [save] adds that file's Save. */
class SentNotice(@StringRes val text: Int, val save: ChatSentFile? = null)

/** One chat's sent files: each file's state by its cache key, what is open, the notice. */
class SentFileStates {
    private val states = mutableStateMapOf<String, SentState>()

    fun of(f: ChatSentFile): SentState = states[f.cacheKey] ?: SentState.Idle

    fun set(f: ChatSentFile, s: SentState) {
        if (s == SentState.Idle) states.remove(f.cacheKey) else states[f.cacheKey] = s
    }

    var opened by mutableStateOf<Opened?>(null)
    var notice by mutableStateOf<SentNotice?>(null)
}

/** Brings a sent file into the cache (Chat.sentFile); blocks. A fake in tests. */
fun interface SentFetch {
    fun fetch(file: ChatSentFile, progress: SentFileProgress): ChatFileFetch
}

/** The fetch, run off the main thread on [io], its pieces shown in the chat's [SentFileStates]. */
class SentFiles(private val fetch: SentFetch?, val io: CoroutineDispatcher = Dispatchers.IO) {
    /**
     * [f] in the cache, or why not; a fetch on its way shows its pieces. The
     * caller's scope ending (the chat left) stops it at the next piece.
     */
    suspend fun get(f: ChatSentFile, states: SentFileStates): ChatFileFetch {
        if (!f.delivered) return ChatFileFetch.NotDelivered
        val fetch = fetch ?: return ChatFileFetch.Failed
        states.set(f, SentState.Fetching(0, f.size?.toLong() ?: 0))
        var got: ChatFileFetch = ChatFileFetch.Failed
        try {
            got = withContext(io) {
                val job = coroutineContext.job
                fetch.fetch(
                    f,
                    object : SentFileProgress {
                        override fun onPiece(done: ULong, total: ULong): Boolean {
                            if (!job.isActive) return false
                            states.set(f, SentState.Fetching(done.toLong(), total.toLong()))
                            return true
                        }
                    },
                )
            }
        } finally {
            states.set(f, after(got))
        }
        return got
    }

    /** A sent image's bytes for its thumbnail or the viewer; null when it cannot be had (its row says why). Blocks. */
    fun imageBytes(f: ChatSentFile, states: SentFileStates): ByteArray? {
        if (!f.delivered) return null
        val got = fetch?.fetch(f, ALWAYS) ?: return null
        states.set(f, after(got))
        return (got as? ChatFileFetch.Ready)?.let { runCatching { File(it.path).readBytes() }.getOrNull() }
    }

    companion object {
        val None = SentFiles(null)

        private val ALWAYS = object : SentFileProgress {
            override fun onPiece(done: ULong, total: ULong) = true
        }

        /** A failed or stopped fetch leaves nothing to say: a tap tries again. */
        private fun after(r: ChatFileFetch): SentState = when (r) {
            ChatFileFetch.Gone -> SentState.Gone
            ChatFileFetch.Changed -> SentState.Changed
            ChatFileFetch.TooLarge -> SentState.TooLarge
            else -> SentState.Idle
        }
    }
}

/** Android's save dialog (as the Machines export), with the file's own type and name filled in. */
internal class SaveAs : ActivityResultContract<ChatSentFile, Uri?>() {
    override fun createIntent(context: Context, input: ChatSentFile): Intent =
        ActivityResultContracts.CreateDocument(mediaTypeOf(input)).createIntent(context, input.name)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        ActivityResultContracts.CreateDocument("application/octet-stream").parseResult(resultCode, intent)
}

/** The cached file at [path] written to [uri]; false when anything fails. */
internal fun copyTo(context: Context, path: String, uri: Uri): Boolean = try {
    val out = context.contentResolver.openOutputStream(uri, "w")
    out?.use { o -> File(path).inputStream().use { it.copyTo(o) } } != null
} catch (_: Exception) {
    false
}

/** "Open with": the phone's apps for the file's type, read access to this one cached copy; false when there are none. */
internal fun openWithApps(context: Context, f: ChatSentFile, path: String): Boolean {
    val uri = try {
        FileProvider.getUriForFile(context, context.packageName + ".sentfiles", File(path))
    } catch (_: IllegalArgumentException) {
        return false
    }
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mediaTypeOf(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** What the chat does with a sent file: open it by its type, save it. */
class SentActions(val open: (ChatRow, ChatSentFile) -> Unit, val save: (ChatSentFile) -> Unit)

/**
 * The taps on sent files, in the chat's composition: a fetch runs in its
 * scope, so leaving the chat stops it. Opening puts the file in front: the
 * keyboard closes first.
 */
@Composable
internal fun rememberSentActions(sent: SentFiles, state: ChatState): SentActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val files = state.files
    // One Save at a time, from its fetch to the dialog's answer: the last Save
    // tapped is the one whose dialog opens, no Save opens one over an open
    // dialog, and the cached file the answer is written from is kept over the
    // activity's recreation (the dialog may outlive it).
    val turn = remember { mutableStateOf<Any?>(null) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val dialog = rememberLauncherForActivityResult(SaveAs()) { uri ->
        val path = asking ?: return@rememberLauncherForActivityResult
        asking = null
        // Cancelled: nothing written, nothing said.
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(sent.io) { copyTo(context, path, uri) }
            files.notice = SentNotice(if (ok) R.string.sent_saved else R.string.sent_save_failed)
        }
    }
    fun front(open: () -> Unit) {
        keyboard?.hide()
        focus.clearFocus()
        open()
    }
    fun openWith(f: ChatSentFile, path: String) {
        if (!openWithApps(context, f, path)) files.notice = SentNotice(R.string.sent_no_app, save = f)
    }
    fun save(f: ChatSentFile) {
        if (!f.delivered || asking != null) return
        val mine = Any()
        turn.value = mine
        scope.launch {
            when (val got = sent.get(f, files)) {
                is ChatFileFetch.Ready -> {
                    // A later Save took the turn, or a dialog opened meanwhile: this one is dropped.
                    if (turn.value !== mine || asking != null) return@launch
                    turn.value = null
                    asking = got.path
                    dialog.launch(f)
                }
                // Gone or changed: the row says so (and, over a viewer, the notice); nothing is written.
                else -> stateText(f, files.of(f))?.let { files.notice = SentNotice(it) }
            }
        }
    }
    fun open(row: ChatRow, f: ChatSentFile) {
        when (tapOf(f)) {
            Tap.None -> Unit
            Tap.Viewer -> front { state.viewer = Viewer(row.key, sentKey(f)) }
            Tap.Player -> scope.launch {
                val got = sent.get(f, files) as? ChatFileFetch.Ready ?: return@launch
                front { files.opened = Opened.Player(f, got.path) }
            }
            Tap.Markdown -> scope.launch {
                val got = sent.get(f, files) as? ChatFileFetch.Ready ?: return@launch
                // Decoded as UTF-8, a malformed byte becoming U+FFFD; too long a file goes to another app.
                val text = withContext(sent.io) {
                    val file = File(got.path)
                    if (markdownFits(file.length())) runCatching { String(file.readBytes(), Charsets.UTF_8) }.getOrNull() else null
                }
                if (text == null) openWith(f, got.path) else front { files.opened = Opened.Markdown(f, text) }
            }
            Tap.OpenWith -> scope.launch {
                val got = sent.get(f, files) as? ChatFileFetch.Ready ?: return@launch
                openWith(f, got.path)
            }
        }
    }
    return SentActions(::open, ::save)
}
