package dev.kudde.android.ui.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.theme.KuddeColors
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.kuddeColors
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import uniffi.kudde_mobile.ArrowDirection
import uniffi.kudde_mobile.Armed
import uniffi.kudde_mobile.PasteOutcome
import uniffi.kudde_mobile.RowKeyTap
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState
import uniffi.kudde_mobile.TerminalListener
import uniffi.kudde_mobile.TerminalTheme
import uniffi.kudde_mobile.TerminalViewInterface

/**
 * One open terminal on the phone. The Rust core (crates/kudde-mobile/src/term.rs)
 * owns the session: observe and active attaches, reattaching on size events and
 * reconnects, the phone size while typing. This side keeps the grid its frames
 * describe, the state and the held modifiers for the screen, and passes input
 * on. The [listener] hands everything to [main], so state changes only on the
 * main thread; after [close] nothing is applied or sent. Tested with a fake
 * terminal (TerminalSessionTest).
 */
class TerminalSession(
    val key: AgentKey,
    private val main: Executor,
    initialTheme: TerminalTheme,
) {
    constructor(key: AgentKey, main: Executor) : this(key, main, kuddeColors(ThemeName.Graphite).terminalTheme())

    var grid = TerminalGrid()
        private set
    private var theme = initialTheme

    /** Bumps with every frame applied, so the terminal redraws. */
    var version by mutableIntStateOf(0)
        private set

    /** The grid's size and whether its view is live; null before the first frame. Changes far less than [version]. */
    var shape by mutableStateOf<GridShape?>(null)
        private set

    /** Rows changed since the renderer last drew. */
    val damage = RowDamage()

    var state by mutableStateOf<TermState?>(null)
        private set

    /** A peek keeps its last frame even if a retry reports a different state. */
    var ended by mutableStateOf(false)
        private set

    /** Ctrl and alt held for the next key (the keys row shows them latched). */
    var armed by mutableStateOf(Armed(ctrl = false, alt = false))
        private set

    /** The last interrupt's report, until the screen has shown it. */
    var report by mutableStateOf<String?>(null)
        private set

    /** The live first paint arrived; before it the grid may hold the cached screen. */
    var painted by mutableStateOf(false)
        private set

    var showingWatchedFrame by mutableStateOf(false)
        private set

    /**
     * Changes with every state the core reports: the end of an attachment, a
     * new one (also a same-phase reattach after a resize at the desk) and a
     * resize. The core sends a full frame after each live one.
     */
    var attachmentId = Any()
        private set

    /** The current attachment once its first live full frame has been applied. */
    var liveAttachment by mutableStateOf<Any?>(null)
        private set

    private var view: TerminalViewInterface? = null
    private var closed by mutableStateOf(false)
    private var followingChat by mutableStateOf(false)
    internal val arrowsReady get() = !closed && !followingChat && state?.phase == TermPhase.Typing

    /**
     * Called before input when no view is attached yet (design D5): the route
     * sets it to the opener's openNow, which attaches the view in the same call,
     * so the input that ended a step's wait is delivered right after, once.
     */
    var onInputWithoutView: (() -> Unit)? = null

    val listener: TerminalListener = object : TerminalListener {
        override fun onFrame(frame: ByteArray) = main.execute { applyLive(frame) }
        override fun onState(state: TermState) = main.execute { applyState(state) }
        override fun onInterrupt(report: String) = main.execute { if (!closed) this@TerminalSession.report = report }
    }

    internal fun markEnded() {
        ended = true
    }

    fun attach(view: TerminalViewInterface) {
        if (closed) return
        this.view = view
    }

    /** The defaults travel with open, before the engine can deliver its first frame. */
    fun open(open: (TerminalTheme, TerminalListener) -> TerminalViewInterface?): TerminalViewInterface? {
        if (closed) return null
        return open(theme, listener)?.also(::attach)
    }

    /** Only changes the local engine; no input, resize or reattach for a theme. */
    fun setTheme(theme: TerminalTheme) {
        if (closed || this.theme == theme) return
        view?.setTheme(theme)
        this.theme = theme
        // A cached first paint can already be visible when the mode changes.
        // Live frames may have defaults set by a program, so leave those alone.
        if (!painted && !grid.isEmpty &&
            (grid.defaultFg.toUInt() != theme.fg || grid.defaultBg.toUInt() != theme.bg)
        ) {
            grid = TerminalGrid()
            shape = null
            damage.markAll()
            version++
        }
    }

    private fun applyState(next: TermState) {
        if (closed) return
        attachmentId = Any()
        liveAttachment = null
        state = next
        if (next.phase is TermPhase.Ended) markEnded()
    }

    private fun applyLive(frame: ByteArray) {
        if (closed) return
        val applied = applyFrame(frame, requireComplete = showingWatchedFrame) ?: return
        painted = true
        showingWatchedFrame = false
        if (!grid.live) {
            liveAttachment = null
        } else if (applied.full && liveScreen(state?.phase)) {
            liveAttachment = attachmentId
        }
    }

    private fun applyFrame(frame: ByteArray, requireComplete: Boolean = false): FrameResult.Applied? {
        val result = grid.apply(frame, requireComplete) as? FrameResult.Applied ?: return null
        if (result.full) damage.markAll() else damage.mark(result.rows)
        val now = GridShape(grid.cols, grid.rows, grid.live)
        if (now != shape) shape = now
        version++
        return result
    }

    /** The cached last screen, shown only while nothing live has been drawn; true when shown. */
    fun showCached(frame: ByteArray): Boolean {
        if (closed || painted || showingWatchedFrame) return false
        if (frame.size < TerminalGrid.HEADER_LEN) return false
        val header = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        if ((header.getInt(12) and TerminalGrid.RGB).toUInt() != theme.fg ||
            (header.getInt(16) and TerminalGrid.RGB).toUInt() != theme.bg
        ) return false
        return applyFrame(frame) != null
    }

    /** A complete observer image for this visit, replaced by the shown attach's first frame. */
    fun showWatched(frame: ByteArray) {
        if (!closed && !painted && applyFrame(frame, requireComplete = true) != null) showingWatchedFrame = true
    }

    /** The person's input: ends a step's wait first ([onInputWithoutView]). */
    private inline fun send(block: TerminalViewInterface.() -> Unit) {
        if (closed) return
        if (view == null) onInputWithoutView?.invoke()
        view?.block()
    }

    /** The screen's own bookkeeping, not input: never ends a wait. */
    private inline fun control(block: TerminalViewInterface.() -> Unit) {
        if (closed) return
        view?.block()
    }

    fun type(text: String) = send { armed = typeText(text) }
    fun typePlain(text: String, enter: Boolean) {
        if (state?.phase == TermPhase.Typing && !followingChat) {
            control { armed = typePlain(text, enter) }
        }
    }

    internal fun beginArrows(): ULong? = if (arrowsReady) view?.beginArrows() else null

    internal fun arrow(drag: ULong, direction: ArrowDirection, repeat: Boolean): Boolean {
        if (!arrowsReady) return false
        armed = view?.arrow(drag, direction, repeat) ?: return false
        return true
    }

    internal fun cancelArrowRepeat(drag: ULong) = control { cancelArrowRepeat(drag) }
    internal fun endArrows(drag: ULong) = control { endArrows(drag) }

    fun backspace() = send { armed = backspace() }
    fun tap(key: RowKeyTap) = send { armed = tap(key) }
    /**
     * [Paste.REFUSED] when the core refused it (a line break the program would
     * take as Enter); [Paste.NOT_ATTACHED] when no terminal took it: no view,
     * or a view the core cannot deliver to yet (its machine not connected, a
     * failed attach waiting to retry). So nothing reports text as sent that was
     * not handed to an attached terminal.
     */
    fun paste(text: String): Paste {
        if (closed) return Paste.NOT_ATTACHED
        if (view == null) onInputWithoutView?.invoke()
        val attached = view ?: return Paste.NOT_ATTACHED
        return when (attached.paste(text)) {
            PasteOutcome.SENT -> Paste.SENT
            PasteOutcome.REFUSED -> Paste.REFUSED
            PasteOutcome.NOT_ATTACHED -> Paste.NOT_ATTACHED
        }
    }

    /** The person asked to type (the chip above the keys): ends a step's wait. */
    fun wantInput() = send { }
    fun scroll(rows: Int) = send { if (rows != 0) scroll(rows) }
    fun scrollLocal(rows: Int) = control { if (rows != 0) scrollLocal(rows) }

    /** Takes over at the phone's size without typing (a tap while watching). */
    fun lead() = send { lead() }

    /**
     * The terminal takes the phone's size only while it shows: under the chat
     * it watches at the desk's size, and shown again it takes over.
     */
    fun follow(chat: Boolean) {
        followingChat = chat
        control { if (chat) watch() else lead() }
    }

    /** A tap on cell ([col], [row]) of the phone's grid; the core clicks a program that takes clicks. */
    fun click(col: Int, row: Int) = send { click(col.coerceIn(0, 0xFFFF).toUShort(), row.coerceIn(0, 0xFFFF).toUShort()) }
    fun live() = send { live() }
    fun interrupt() = send { interrupt() }
    fun phoneSize(size: GridSize) = control {
        phoneSize(size.cols.coerceIn(1, 0xFFFF).toUShort(), size.rows.coerceIn(1, 0xFFFF).toUShort())
    }

    fun reportShown() {
        report = null
    }

    /**
     * Detaches and frees the terminal; returns the last live screen as a full
     * frame for the instant-open cache, or null when nothing live was drawn.
     */
    fun close(): ByteArray? {
        if (closed) return null
        closed = true
        attachmentId = Any()
        liveAttachment = null
        view?.let {
            it.detach()
            (it as? AutoCloseable)?.close()
        }
        view = null
        return if (painted) grid.toFullFrameOrNull() else null
    }
}

/** An attached phase may precede the first frame. */
internal fun liveScreen(phase: TermPhase?): Boolean = when (phase) {
    TermPhase.Watching, TermPhase.Typing -> true
    else -> false
}

/** What became of the compose text (design D5). */
enum class Paste { SENT, REFUSED, NOT_ATTACHED }

/** Opened under the chat, the terminal watches at the desk's size (see [TerminalSession.follow]). */
fun atPhoneSizeOnOpen(chat: Boolean) = !chat

data class GridShape(val cols: Int, val rows: Int, val live: Boolean)

/** Rows to redraw, collected across frames until [take]. */
class RowDamage {
    class Taken(val all: Boolean, val rows: Set<Int>) {
        val isEmpty: Boolean get() = !all && rows.isEmpty()
    }

    private var all = false
    private val rows = HashSet<Int>()

    fun markAll() {
        all = true
        rows.clear()
    }

    fun mark(changed: IntArray) {
        if (!all) changed.forEach { rows += it }
    }

    fun take(): Taken = Taken(all, rows.toSet()).also {
        all = false
        rows.clear()
    }
}

/** UniFFI takes RGB words, without Compose's alpha byte. */
fun KuddeColors.terminalTheme() = TerminalTheme(
    fg = (termFg.toArgb() and TerminalGrid.RGB).toUInt(),
    bg = (bg.toArgb() and TerminalGrid.RGB).toUInt(),
    ansi = ansi.map { (it.toArgb() and TerminalGrid.RGB).toUInt() },
)
