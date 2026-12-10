package dev.kudde.android.ui.agent

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.RecomposerInfo
import androidx.compose.runtime.snapshots.Snapshot
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.AgentsHome
import dev.kudde.android.ui.chat.ChatStates
import dev.kudde.android.ui.chat.FakeLanguages
import dev.kudde.android.ui.chat.FakeSpeaker
import dev.kudde.android.ui.chat.Languages
import dev.kudde.android.ui.chat.Speaker
import dev.kudde.android.ui.chat.ChatViewSetting
import dev.kudde.android.ui.terminal.ZoomMemory
import dev.kudde.android.ui.spaces.SpacesFixtures
import dev.kudde.android.ui.terminal.FrameCipher
import dev.kudde.android.ui.terminal.TerminalCache
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.FCell
import dev.kudde.android.ui.terminal.cellsOf
import dev.kudde.android.ui.terminal.frameOf
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAccessibilityManager
import org.robolectric.shadows.ShadowChoreographer
import uniffi.kudde_mobile.ChangesInterface
import uniffi.kudde_mobile.ChangesList
import uniffi.kudde_mobile.ChangesView
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatAnswer
import uniffi.kudde_mobile.ChatChoice
import uniffi.kudde_mobile.ChatFileFetch
import uniffi.kudde_mobile.ChatInterface
import uniffi.kudde_mobile.ChatTakeBack
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSent
import uniffi.kudde_mobile.ChatSentFile
import uniffi.kudde_mobile.ChatSessions
import uniffi.kudde_mobile.ChatUpload
import uniffi.kudde_mobile.HubSnapshot
import uniffi.kudde_mobile.SentFileProgress
import uniffi.kudde_mobile.TermPhase
import uniffi.kudde_mobile.TermState
import uniffi.kudde_mobile.TerminalListener
import uniffi.kudde_mobile.TerminalViewInterface

/** Fixtures and a bounded clock only. The tests themselves compose the production routes. */
class AgentRouteRig {
    val app = RuntimeEnvironment.getApplication() as KuddeApp
    val key = AgentKey("workstation", "t1")
    val ports = FakeAgentPorts()
    var home = AgentsHome(app.hubHost, now = ports::now) { true }
    var snapshot = SpacesFixtures.overviewRender
        private set

    private var restore: (() -> Unit)? = null
    private var cacheDir: File? = null
    lateinit var cache: TerminalCache
        private set
    private var priorRecomposers = emptySet<RecomposerInfo>()
    private val recomposers = mutableSetOf<RecomposerInfo>()

    /** Called by @Before, never by a field initializer. Every replacement has an exact inverse. */
    fun install() {
        check(restore == null) { "rig is already installed" }
        val wasPaused = ShadowChoreographer.isPaused()
        val motion = Settings.Global.getString(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE)
        val oldCache = app.terminalCache
        val oldStates = app.chatStates
        val oldZoom = app.terminalZoom
        val oldChoice = app.chatView
        val oldSnapshot = snapshotFlow().value
        val oldIdle = idleSignal().value
        val manager = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = manager.isEnabled
        val exploration = manager.isTouchExplorationEnabled
        val events = accessibilityEvents().toList()
        val preferences = "agent_route_" + UUID.randomUUID().toString()
        priorRecomposers = Recomposer.runningRecomposers.value
        restorePlatform = {
            try {
                accessibilityEvents().apply { clear(); addAll(events) }
            } finally {
                ShadowChoreographer.setPaused(wasPaused)
            }
        }
        restore = {
            replace("terminalCache", oldCache)
            replace("chatStates", oldStates)
            replace("terminalZoom", oldZoom)
            replace("chatView", oldChoice)
            snapshotFlow().value = oldSnapshot
            idleSignal().value = oldIdle
            app.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().clear().commit()
            app.deleteSharedPreferences(preferences)
            Settings.Global.putString(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, motion)
            shadowOf(manager).setTouchExplorationEnabled(exploration)
            shadowOf(manager).setEnabled(enabled)
        }
        try {
            PopupSafeClock.paused()
            cacheDir = File(app.cacheDir, preferences).apply { mkdirs() }
            cache = TerminalCache(cacheDir!!, object : FrameCipher {
                override fun seal(plain: ByteArray) = plain.copyOf()
                override fun open(sealed: ByteArray) = sealed.copyOf()
            }, System::currentTimeMillis)
            replace("terminalCache", cache)
            replace("chatStates", ChatStates())
            replace("terminalZoom", ZoomMemory())
            replace("chatView", ChatViewSetting(app.getSharedPreferences(preferences, Context.MODE_PRIVATE)))
            Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            publish(snapshot)
        } catch (failure: Throwable) {
            try { close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    private var restorePlatform: (() -> Unit)? = null

    private fun replace(name: String, value: Any) =
        app.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(app, value)

    @Suppress("UNCHECKED_CAST")
    private fun snapshotFlow(): MutableStateFlow<HubSnapshot> =
        app.hubHost.javaClass.getDeclaredField("state").apply { isAccessible = true }
            .get(app.hubHost) as MutableStateFlow<HubSnapshot>

    @Suppress("UNCHECKED_CAST")
    private fun idleSignal(): MutableStateFlow<Int> =
        app.javaClass.getDeclaredField("idle").apply { isAccessible = true }.get(app) as MutableStateFlow<Int>

    @Suppress("UNCHECKED_CAST")
    private fun accessibilityEvents(): MutableList<AccessibilityEvent> =
        ShadowAccessibilityManager::class.java.getDeclaredField("sentAccessibilityEvents")
            .apply { isAccessible = true }.get(null) as MutableList<AccessibilityEvent>

    /** The snapshot is normally published by HubHost's native callback; no native hub in this rig. */
    fun publish(value: HubSnapshot) {
        snapshot = value
        snapshotFlow().value = value
    }

    /** The activity must already be destroyed. Finish IO and its main-thread cancellations before restoring globals. */
    fun close() {
        val undo = restore ?: return
        restore = null
        try {
            ports.stopIo()
            await("route recomposers and fake hub IO finish teardown") {
                ports.io.inFlight == 0 && recomposers.all(::shutDown)
            }
            app.terminalCacheExecutor.submit {}.get(2, TimeUnit.SECONDS)
        } finally {
            try {
                undo()
                cacheDir?.deleteRecursively()
                // Restoring app state and accessibility can themselves enqueue Compose work.
                Snapshot.sendApplyNotifications()
                BoundedFrames.settle(minFrames = 4)
            } finally {
                restorePlatform?.invoke()
                restorePlatform = null
            }
        }
    }

    @Suppress("UNCHECKED_CAST", "DEPRECATION")
    private fun shutDown(info: RecomposerInfo): Boolean =
        (info.state as StateFlow<Recomposer.State>).value == Recomposer.State.ShutDown

    fun frames(n: Int = 4) {
        recomposers += Recomposer.runningRecomposers.value - priorRecomposers
        BoundedFrames.step(n)
        recomposers += Recomposer.runningRecomposers.value - priorRecomposers
    }

    fun advance(ms: Long) {
        var remaining = (ms + BoundedFrames.FRAME_MS - 1) / BoundedFrames.FRAME_MS
        while (remaining > 0) {
            val n = remaining.coerceAtMost(BoundedFrames.MAX_FRAMES.toLong()).toInt()
            frames(n)
            remaining -= n
        }
    }

    /** IO and coroutine default delays need wall-clock time as well as Robolectric frames. */
    fun await(reason: String, realWaitMs: Long = 500, ready: () -> Boolean) {
        require(realWaitMs in 1..5_000) { "wall-clock budget must be bounded" }
        val sleepMs = (realWaitMs + 99) / 100
        repeat(100) {
            frames(2)
            if (ready()) return
            Thread.sleep(sleepMs)
        }
        throw AssertionError("Not observed after 200 bounded frames: $reason; " +
            "open=${home.openKey}, step=${home.arrivedByStep}, now=${ports.now()}, " +
            "attaches=${ports.opens.size}, IO=${ports.io.inFlight}, " +
            "route recomposers=${recomposers.size}, shut down=${recomposers.count(::shutDown)}")
    }
}

class FakeAgentPorts : AgentPorts {
    val io = AgentIoTracker()
    fun stopIo() = io.stop()
    data class Open(
        val key: AgentKey,
        val cols: UShort,
        val rows: UShort,
        val lead: Boolean,
        val listener: TerminalListener,
        val initialTheme: uniffi.kudde_mobile.TerminalTheme?,
        val view: FakeTerminalView = FakeTerminalView(),
    ) {
        /** Rows back from live; the wire offset is the first row in the whole history. */
        var offset = 0
        var theme = initialTheme
        var phase = if (lead) TermPhase.Typing else TermPhase.Watching
        var markScrollback = false

        fun paint(text: String = "terminal output") {
            val content = mutableMapOf(0 to cellsOf(text))
            if (markScrollback && rows.toInt() > 1) {
                // A cell colour encodes the scrollback position in the displayed frame.
                content[1] = listOf(FCell(bg = 0x456700 or offset))
            }
            listener.onState(TermState(phase, cols, rows))
            listener.onFrame(frameOf(
                cols.toInt(), rows.toInt(), content,
                fg = theme?.fg?.toInt() ?: 0xd2d4d9, bg = theme?.bg?.toInt() ?: 0x17191d,
                live = offset == 0, total = rows.toInt() + 120, offset = 120 - offset,
            ))
        }
    }

    /** One plain-text screen read of the tab overview, and the thread it ran on. */
    data class ScreenRead(val key: AgentKey, val thread: Thread)

    val screenReads = CopyOnWriteArrayList<ScreenRead>()
    @Volatile var screens: (AgentKey) -> String? = { null }
    override fun readScreen(key: AgentKey): String? = io.call {
        screenReads += ScreenRead(key, Thread.currentThread())
        screens(key)
    }

    val opens = mutableListOf<Open>()
    var paintOnThemeChange = true
    var markScrollback = false
    val watches = mutableListOf<Open>()
    var beforeOpen: (Open) -> Unit = {}
    var paintOnOpen: (Open) -> Boolean = { true }
    val chats = mutableMapOf<AgentKey, FakeAgentChat>()
    val changes = mutableListOf<AgentKey>()
    var clock: () -> Long = SystemClock::uptimeMillis
    override fun now(): Long = clock()
    fun chat(key: AgentKey) = chats.getOrPut(key) { FakeAgentChat(io) }

    override fun openTerminal(key: AgentKey, cols: UShort, rows: UShort, lead: Boolean, listener: TerminalListener, theme: uniffi.kudde_mobile.TerminalTheme?): TerminalViewInterface {
        val opened = Open(key, cols, rows, lead, listener, theme)
        opened.markScrollback = markScrollback
        beforeOpen(opened)
        if (!lead && cols == 1.toUShort() && rows == 1.toUShort()) watches += opened
        else opens += opened
        if (paintOnOpen(opened)) opened.paint()
        return object : TerminalViewInterface by opened.view, AutoCloseable {
            override fun setTheme(theme: uniffi.kudde_mobile.TerminalTheme) {
                opened.view.setTheme(theme)
                opened.theme = theme
                if (paintOnThemeChange) opened.paint("scrollback ${opened.offset}")
            }

            override fun scroll(rows: Int) {
                opened.view.scroll(rows)
                opened.offset = (opened.offset - rows).coerceIn(0, 120)
                opened.paint("scrollback ${opened.offset}")
            }
            override fun lead() {
                opened.view.lead()
                opened.phase = TermPhase.Typing
                opened.paint()
            }
            override fun watch() {
                opened.view.watch()
                opened.phase = TermPhase.Watching
                opened.paint()
            }
            override fun live() {
                opened.view.live()
                opened.offset = 0
                opened.paint()
            }
            override fun close() = opened.view.close()
        }
    }

    override fun openChat(key: AgentKey): ChatInterface = chat(key)

    /** Read-aloud's speakers, one per turn-on; [speakerEnglish] false is a phone with no English voice. */
    val speakers = CopyOnWriteArrayList<FakeSpeaker>()
    @Volatile var speakerEnglish = true
    @Volatile var dutch: Map<String, Float> = emptyMap()
    var speakerStartsImmediately = true
    override fun openSpeaker(context: Context): Speaker =
        FakeSpeaker(english = speakerEnglish, startNow = speakerStartsImmediately).also { speakers += it }
    override fun languages(context: Context): Languages = FakeLanguages(dutch)

    override fun openChanges(key: AgentKey): ChangesInterface {
        changes += key
        return object : ChangesInterface {
            private val signal = io.signal()
            private val view = ChangesView(ChangesList.NotARepo, null, null)
            override fun read() = io.call { view }
            override fun open(path: String?) = io.call { view }
            override fun openCommit(id: String?) = io.call { view }
            override fun waitChange(timeoutMs: UInt): Boolean = io.waitForEvent(signal)
            override fun resume() = Unit
            override fun leave() = io.call { signal.release() }
        }
    }
}

class FakeAgentChat(private val io: AgentIoTracker) : ChatInterface {
    @Volatile var current = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = "claude", title = "", version = "", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false,
        rows = emptyList(), gaugeUsed = null, gaugeWindow = null, gaugePercent = null,
        limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false,
        queued = emptyList(), timings = "", generation = 1uL, refreshed = true,
    )
    private val signal = io.signal()
    override fun held(): ChatPoll = current
    /** Called as each poll starts, on the poll's own thread: the chat state it sees is what the last read left. */
    @Volatile var onPoll: (ChatPoll) -> Unit = {}
    override fun poll(event: Boolean): ChatPoll = io.call { current.also { onPoll(it) } }
    override fun watch(event: Boolean): ChatPoll = io.call { current }
    override fun older(): ChatPoll = io.call { current }
    @Volatile var autoPoll = true
    @Volatile var pollPaused = false
        private set
    override fun waitChange(timeoutMs: UInt): Boolean = io.waitForEvent(signal) {
        pollPaused = !autoPoll
        pollPaused
    }.also { pollPaused = false }
    override fun leave() = io.call { signal.release() }
    override fun image(key: String): ByteArray? = null
    override fun sentFile(dir: String, file: ChatSentFile, progress: SentFileProgress?): ChatFileFetch = ChatFileFetch.Failed
    /** Runs on the IO thread when the poll presses Enter again; the test may hold it there. */
    @Volatile var onEnterAgain: () -> Unit = {}
    override fun enterAgain(): Boolean {
        sent += "enter again"
        io.call { onEnterAgain() }
        return false
    }
    /** Every sheet open and close the route told the hub, in order. */
    val usageOpens = CopyOnWriteArrayList<Boolean>()
    override fun setUsageOpen(open: Boolean) = io.call { usageOpens += open; Unit }
    /** Everything the route handed to the terminal session through the chat, in order. */
    val sent = CopyOnWriteArrayList<String>()
    override fun send(text: String): ChatSent { sent += "send $text"; return ChatSent.Typed }
    override fun sendWithImages(text: String, images: List<ChatUpload>): ChatSent { sent += "send $text"; return ChatSent.Typed }
    override fun answerQuestion(id: String, step: UInt, choice: ChatChoice): ChatAnswer = io.call { sent += "answer $id"; ChatAnswer.Done }
    override fun sendAnswers(id: String, answers: List<ChatChoice>, from: UInt): ChatAnswer = io.call { sent += "answers $id"; ChatAnswer.Done }

    /** What [sessions] answers, and each session id [switchSession] was asked for. */
    @Volatile var listing: ChatSessions = ChatSessions.Listed(emptyList())
    @Volatile var switchAnswer: ChatSent = ChatSent.Typed
    val listed = AtomicInteger()
    @Volatile var beforeListReturns: () -> Unit = {}
    @Volatile var beforeSwitchReturns: () -> Unit = {}
    val switched = CopyOnWriteArrayList<String>()
    /** The opening each [switchSession] call carried, in order. */
    val switchedOpenings = CopyOnWriteArrayList<ULong>()
    override fun sessions(): ChatSessions = io.call {
        listed.incrementAndGet()
        beforeListReturns()
        listing
    }
    /** How often the route withdrew the sheet's offer. */
    val cancelledSwitches = AtomicInteger()
    override fun cancelSessionSwitch() {
        cancelledSwitches.incrementAndGet()
    }
    override fun switchSession(id: String, opening: ULong): ChatSent = io.call {
        switched += id
        switchedOpenings += opening
        beforeSwitchReturns()
        switchAnswer
    }
    /** What the next take-back answers, and the threads each one ran on. */
    @Volatile var takeBackAnswer: ChatTakeBack = ChatTakeBack.Unclean
    val takeBacks = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    /** Runs on the IO thread inside the take-back, while it holds the visit's lock. */
    @Volatile var onTakeBack: () -> Unit = {}
    override fun takeBack(): ChatTakeBack = io.call {
        takeBacks += Thread.currentThread()
        onTakeBack()
        takeBackAnswer
    }
    fun answer(row: ChatRow) {
        publish(current.copy(rows = current.rows + row))
    }

    fun publish(poll: ChatPoll) {
        current = poll
        signal.release()
    }
}

/** Tracks the blocking fake calls so no IO completion can arrive after Robolectric resets its looper. */
class AgentIoTracker {
    private val active = AtomicInteger()
    private val signals = CopyOnWriteArrayList<Semaphore>()
    @Volatile private var stopped = false
    val inFlight: Int get() = active.get()

    fun signal(): Semaphore = Semaphore(0).also { signals += it }

    fun <T> call(block: () -> T): T {
        active.incrementAndGet()
        try {
            return block()
        } finally {
            active.decrementAndGet()
        }
    }

    fun waitForEvent(signal: Semaphore, retry: () -> Boolean = { false }): Boolean = call {
        var signalled = false
        while (!stopped) {
            signalled = signal.tryAcquire(50, TimeUnit.MILLISECONDS)
            if (signalled || !retry()) break
        }
        signalled
    }

    fun stop() {
        stopped = true
        signals.forEach { it.release() }
    }
}

/** Advance an exact interval, including a partial final frame for the 399/400 ms boundary. */
fun AgentRouteRig.advanceExactly(ms: Long) {
    require(ms >= 0)
    val full = ms / BoundedFrames.FRAME_MS
    repeat((full / BoundedFrames.MAX_FRAMES).toInt()) { frames(BoundedFrames.MAX_FRAMES) }
    frames((full % BoundedFrames.MAX_FRAMES).toInt())
    val tail = ms % BoundedFrames.FRAME_MS
    if (tail != 0L) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(tail))
    }
}

/**
 * Listed files for real ChangesRoute hit tests; no navigation or screen state in the fake.
 * Opening a file answers as the hub does, with that file open: a fake that answered with the
 * list again would undo a wrong open as soon as its IO call returned, and a test would catch
 * the open only when it looked before that (a race with the IO thread).
 */
fun FakeAgentPorts.withListedChanges(paths: List<String> = listOf("docs/guide.md")): AgentPorts {
    val delegate = this
    return object : AgentPorts by delegate {
        override fun openChanges(key: AgentKey): ChangesInterface {
            changes += key
            val signal = io.signal()
            val view = java.util.concurrent.atomic.AtomicReference(ChangesView(ChangesList.Listed(paths.map { path ->
                uniffi.kudde_mobile.ChangesEntry(path, "changed", 2uL, 1uL, true)
            }, false), null, null))
            return object : ChangesInterface {
                override fun read() = io.call { view.get() }
                override fun open(path: String?) = io.call {
                    view.updateAndGet { v ->
                        v.copy(open = path, diff = if (path == null) null else uniffi.kudde_mobile.ChangesDiff.Reading)
                    }
                }
                override fun openCommit(id: String?) = io.call { view.get() }
                override fun waitChange(timeoutMs: UInt) = io.waitForEvent(signal)
                override fun resume() = Unit
                override fun leave() = io.call { signal.release() }
            }
        }
    }
}

/**
 * Lets [ms] pass on both clocks: Robolectric's (frames) and the wall clock, because the
 * routes' delay() calls (the 400 ms dwell, the size settle) run on a real-time timer in
 * Compose, not on Robolectric's looper. Bounded: at most 2 s of real time.
 */
fun AgentRouteRig.advanceBoth(ms: Long) {
    require(ms in 0..2_000) { "wall-clock budget must be bounded" }
    val start = System.nanoTime()
    advance(ms)
    while ((System.nanoTime() - start) / 1_000_000 < ms + 50) {
        Thread.sleep(10)
        frames(1)
    }
    frames(2)
}
