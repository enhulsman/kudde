package dev.kudde.android.ui.chat

import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.TitleBarMenuItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kudde_mobile.ChatRow
import java.util.Locale
import kotlin.coroutines.CoroutineContext

// Read answers aloud (issue 29; chat-view spec, "Answers can be read aloud";
// read-aloud design D1 to D5). The texts are the owner's, word for word.

const val READ_ALOUD = "Read answers aloud"
const val READING_ALOUD = "Reading aloud"
const val STOP_READING = "Stop"
const val NO_VOICE = "No voice for reading aloud on this phone"

/** The voices an answer can be read in (D3). */
enum class Voice { English, Dutch }

/** How sure the detection must be that an answer is Dutch before a Dutch voice reads it. */
const val DUTCH_AT = 0.8f

/** Why an answer got its voice (D3). */
enum class VoiceWhy {
    Dutch,

    /** Detection's confidence for Dutch is under [DUTCH_AT]. */
    NotDutchEnough,

    /** Dutch enough, but the engine has no usable Dutch voice (missing data, not supported). */
    NoDutchVoice,

    /** Detection failed or there is none: no score to go on. */
    NoDetection,
}

/**
 * The voice for one answer and why. [score] is detection's confidence that
 * the answer is Dutch (null: it could not tell); [dutchVoice] is the engine's
 * `isLanguageAvailable` code for Dutch.
 */
data class VoicePick(val voice: Voice, val why: VoiceWhy, val score: Float?, val dutchVoice: Int) {
    /** The logcat line: the reason and its numbers, never the answer's text. */
    fun line(): String {
        val s = score?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "none"
        val code = when (dutchVoice) {
            TextToSpeech.LANG_MISSING_DATA -> " missing-data"
            TextToSpeech.LANG_NOT_SUPPORTED -> " not-supported"
            else -> ""
        }
        return "voice=$voice why=$why score=$s nl=$dutchVoice$code"
    }
}

/**
 * D3: Dutch at or above [DUTCH_AT] with a Dutch voice installed; English
 * otherwise. The text decides first: a voice is only blamed for an answer
 * that was Dutch enough.
 */
fun pickVoice(score: Float?, dutchVoice: Int): VoicePick {
    val why = when {
        score == null -> VoiceWhy.NoDetection
        score < DUTCH_AT -> VoiceWhy.NotDutchEnough
        dutchVoice < TextToSpeech.LANG_AVAILABLE -> VoiceWhy.NoDutchVoice
        else -> VoiceWhy.Dutch
    }
    return VoicePick(if (why == VoiceWhy.Dutch) Voice.Dutch else Voice.English, why, score, dutchVoice)
}

/** The tag of read-aloud's logcat lines: `adb logcat -s KuddeRead`. */
const val READ_LOG_TAG = "KuddeRead"

/** One debug line per answer: why it got its voice (issue 29's phone check). */
private fun logPick(pick: VoicePick) {
    runCatching { Log.d(READ_LOG_TAG, pick.line()) }
}

/**
 * Android's text-to-speech, as far as read-aloud uses it (D1, D4); tests pass
 * a fake. Called on the main thread; its callbacks run there.
 */
interface Speaker {
    /** Starts the engine; [ready] runs once: true with an English voice, false with no engine or none. */
    fun start(ready: (Boolean) -> Unit)

    /** The engine's `isLanguageAvailable` code for [voice]; below `LANG_AVAILABLE` it cannot read it. */
    fun availability(voice: Voice): Int

    /** Whether [voice] is installed. */
    fun has(voice: Voice): Boolean = availability(voice) >= TextToSpeech.LANG_AVAILABLE

    /** The longest text one utterance takes. */
    val maxInput: Int

    /** Queues [text] in [voice]. Returns false on refusal; [done] reports whether synthesis completed. */
    fun speak(text: String, voice: Voice, done: (Boolean) -> Unit): Boolean

    /** Ends speech at once and drops the queue. */
    fun stop()

    /** Returns whether transient, ducking focus was granted; [lost] runs on subsequent loss. */
    fun focus(lost: () -> Unit): Boolean

    fun unfocus()

    fun shutdown()
}

/** The platform's language detection (D3). Blocks: called off the main thread. */
fun interface Languages {
    /** How sure the platform is that [text] is Dutch, from 0 to 1; null when it cannot tell at all. */
    fun dutch(text: String): Float?
}

/** What the chat screen shows of read-aloud: the menu item's check, the bar, and their taps. */
class ReadAloudControls(val on: Boolean, val speaking: Boolean, val onToggle: () -> Unit, val onStop: () -> Unit)

/** The title-bar menu's item, checked while on. */
fun readAloudMenuItem(on: Boolean, onClick: () -> Unit) = TitleBarMenuItem(READ_ALOUD, LineIcon.Speaker, onClick = onClick, checked = on)

/** The rows read aloud: the agent's answers, as TalkBack is given them ([Announced]). */
private const val SAID = "said"

/**
 * One chat's read-aloud mode (D1): off until the menu turns it on, off again
 * when the chat is left. Turning it on reads the last answer; [next] reads
 * each new answer once, in order, each in its own voice. Main thread.
 * [open] makes the speaker when the mode turns on (null: no engine), and
 * [noVoice] shows the note when there is no engine or no English voice.
 * [picked] hears why each answer got its voice, once per answer (logcat).
 */
class ReadAloud(
    private val open: () -> Speaker?,
    private val languages: () -> Languages,
    private val noVoice: () -> Unit,
    private val scope: CoroutineScope = MainScope(),
    private val detectOn: CoroutineContext = Dispatchers.Default,
    private val picked: (VoicePick) -> Unit = ::logPick,
) {
    var on by mutableStateOf(false)
        private set

    /** Speech is going or queued: the bar shows. */
    var speaking by mutableStateOf(false)
        private set

    private var speaker: Speaker? = null
    private var detect: Languages = Languages { null }
    private var ready = false

    /** Latest text read, queued or passed over, by row key. */
    private val read = HashMap<String, String>()

    /**
     * Live answers kept from TalkBack while the mode is on (D5), by text, until
     * their speech finishes: when the engine refuses or fails first, they go to
     * TalkBack after all.
     */
    private val unheard = mutableListOf<Pair<String, () -> Unit>>()

    /** Answers not yet handed to the speaker, in order. */
    private val waiting = ArrayDeque<String>()

    /** An answer is between its language detection and its speak. */
    private var busy = false

    /** Utterances handed to the speaker and not done. */
    private var out = 0

    /** Counts stops: a detection or a done from before the last stop counts for nothing. */
    private var round = 0

    /** The menu item: on reads the last answer of [rows]; off stops and lets the speaker go. */
    fun toggle(rows: List<ChatRow>) = if (on) turnOff() else turnOn(rows)

    fun turnOn(rows: List<ChatRow>) {
        if (on) return
        val answers = rows.filter { it.kind == SAID }
        val sp = runCatching(open).getOrNull()
        if (sp == null) {
            noVoice()
            return
        }
        history(answers)
        waiting.clear()
        answers.lastOrNull()?.let { waiting += it.text }
        detect = runCatching(languages).getOrDefault(Languages { null })
        speaker = sp
        ready = false
        on = true
        refresh()
        sp.start { ok ->
            // Turned off (or off and on again) while the engine started: this start is not ours.
            if (speaker !== sp) return@start
            if (ok) {
                ready = true
                pump()
            } else {
                voiceFailed()
            }
        }
    }

    fun turnOff() {
        stop()
        on = false
        ready = false
        speaker?.shutdown()
        speaker = null
        read.clear()
        refresh()
    }

    /** Records a transcript window whose contents were already present. */
    fun history(rows: List<ChatRow>) {
        read.clear()
        for (row in rows) if (row.kind == SAID) read[row.key] = row.text
    }

    /** A live poll can append another text block to an existing assistant row. */
    fun next(rows: List<ChatRow>, live: LiveRows) {
        if (!on) return
        read.keys.retainAll(rows.mapTo(HashSet()) { it.key })
        for (row in rows) {
            if (row.kind != SAID) continue
            val previous = read.put(row.key, row.text)
            val added = when {
                previous == null && live.since(row.key) != null -> row.text
                previous != null && row.text.startsWith(previous) -> row.text.substring(previous.length).trimStart()
                else -> ""
            }
            if (added.isNotBlank()) waiting += added
        }
        pump()
    }

    fun announce(answers: List<String>, announce: (String) -> Unit) {
        if (!on) {
            answers.forEach(announce)
        } else {
            for (a in answers) unheard += a to { announce(a) }
        }
    }

    /** The engine refused or failed: the mode turns off, and TalkBack gets the answers not yet said. */
    private fun voiceFailed() {
        val missed = unheard.map { it.second }
        turnOff()
        noVoice()
        missed.forEach { it() }
    }

    /** [text] was said in full: TalkBack need not have it. */
    private fun said(text: String) {
        val i = unheard.indexOfFirst { it.first == text }
        if (i >= 0) unheard.removeAt(i)
    }

    /** "Stop" and a tap in the message box: speech ends at once, the mode stays on. */
    fun stop() {
        round++
        waiting.clear()
        unheard.clear()
        busy = false
        out = 0
        speaker?.stop()
        speaker?.unfocus()
        refresh()
    }

    /** The next waiting answer: its language off the main thread, then its pieces in its voice. */
    private fun pump() {
        refresh()
        val sp = speaker ?: return
        if (!ready || busy) return
        val text = waiting.removeFirstOrNull() ?: return
        busy = true
        refresh()
        val r = round
        scope.launch {
            try {
                val pieces = speechChunks(text, sp.maxInput)
                if (pieces.isEmpty()) {
                    said(text)
                    return@launch
                }
                val dutch = withContext(detectOn) { runCatching { detect.dutch(pieces.joinToString(" ")) }.getOrNull() }
                if (r != round) return@launch
                val pick = pickVoice(dutch, sp.availability(Voice.Dutch))
                picked(pick)
                val voice = pick.voice
                if (out == 0 && !sp.focus(::stop)) {
                    stop()
                    return@launch
                }
                var left = pieces.size
                for (p in pieces) {
                    out++
                    val queued = sp.speak(p, voice) { completed ->
                        if (r == round) {
                            if (completed) {
                                out--
                                if (--left == 0) said(text)
                                settle()
                            } else {
                                voiceFailed()
                            }
                        }
                    }
                    if (!queued) {
                        voiceFailed()
                        return@launch
                    }
                }
            } finally {
                if (r == round) {
                    busy = false
                    pump()
                    settle()
                }
            }
        }
    }

    /** A burst ends when nothing is queued, waiting or being detected: the focus goes back. */
    private fun settle() {
        if (out == 0 && !busy && waiting.isEmpty()) {
            speaker?.unfocus()
            // All said: an announcement no answer matched is not kept for a later failure.
            if (ready) unheard.clear()
        }
        refresh()
    }

    private fun refresh() {
        speaking = on && (waiting.isNotEmpty() || busy || out > 0)
    }
}
