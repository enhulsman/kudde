package dev.kudde.android.ui.chat

/**
 * A speaker with no engine behind it: it records every utterance with its
 * voice, keeps them queued until [finish], and reports stop, focus and
 * shutdown. [startNow] false holds the engine's start until [comeUp].
 */
class FakeSpeaker(
    var english: Boolean = true,
    var dutch: Boolean = true,
    override val maxInput: Int = 4000,
    private val startNow: Boolean = true,
) : Speaker {
    data class Said(val text: String, val voice: Voice)

    /** Every utterance handed over, in order. */
    val said = mutableListOf<Said>()
    private val queue = ArrayDeque<Pair<Said, (Boolean) -> Unit>>()
    var stops = 0
        private set
    var shutDown = false
        private set
    var focused = false
        private set
    var focusRequests = 0
        private set
    private var lost: (() -> Unit)? = null
    private var ready: ((Boolean) -> Unit)? = null

    val queued: List<Said> get() = queue.map { it.first }

    override fun start(ready: (Boolean) -> Unit) {
        if (startNow) ready(english) else this.ready = ready
    }

    /** The engine comes up late. */
    fun comeUp() {
        ready?.invoke(english)
        ready = null
    }

    override fun has(voice: Voice) = when (voice) {
        Voice.English -> english
        Voice.Dutch -> dutch
    }

    override fun speak(text: String, voice: Voice, done: (Boolean) -> Unit): Boolean {
        val s = Said(text, voice)
        said += s
        queue += s to done
        return true
    }

    /** The engine finishes the oldest utterance. */
    fun finish() {
        queue.removeFirstOrNull()?.second?.invoke(true)
    }

    /** The engine reports a synthesis error for the oldest utterance. */
    fun fail() {
        queue.removeFirstOrNull()?.second?.invoke(false)
    }

    fun finishAll() {
        while (queue.isNotEmpty()) finish()
    }

    override fun stop() {
        stops++
        queue.clear()
    }

    override fun focus(lost: () -> Unit): Boolean {
        focused = true
        focusRequests++
        this.lost = lost
        return true
    }

    /** Another app takes the audio focus (a call). */
    fun loseFocus() {
        lost?.invoke()
    }

    override fun unfocus() {
        focused = false
    }

    override fun shutdown() {
        shutDown = true
        queue.clear()
    }
}

/** A detection that knows its answers: the confidence for Dutch of each text, 0 for any other. */
class FakeLanguages(private val dutch: Map<String, Float> = emptyMap()) : Languages {
    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    override fun dutch(text: String): Float {
        asked += text
        return dutch[text] ?: 0f
    }
}
