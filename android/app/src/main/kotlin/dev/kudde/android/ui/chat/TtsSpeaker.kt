package dev.kudde.android.ui.chat

import android.content.Context
import android.icu.util.ULocale
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import java.util.Locale

// Read-aloud's speaker on Android's TextToSpeech (D1, D3, D4) and the
// platform's language detection (D3).

/** Whether the engine can read: it started, and it has an English voice. */
fun speechReady(status: Int, english: Int?): Boolean =
    status == TextToSpeech.SUCCESS && english != null && english >= TextToSpeech.LANG_AVAILABLE

private fun Voice.locale(): Locale = when (this) {
    Voice.English -> Locale.ENGLISH
    Voice.Dutch -> Locale.forLanguageTag("nl")
}

/**
 * One TextToSpeech for a chat while read-aloud is on. Every call on the main
 * thread; the engine's callbacks are posted back to it. Each utterance sets
 * its own language right before it is queued (D3), so a queued English
 * answer keeps its voice behind a Dutch one.
 */
class TtsSpeaker(context: Context) : Speaker {
    private val app = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private val done = HashMap<String, (Boolean) -> Unit>()
    private var ids = 0L
    private val audio = app.getSystemService(AudioManager::class.java)
    private var focused: AudioFocusRequest? = null
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun start(ready: (Boolean) -> Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(app) { status ->
            main.post {
                val english = engine?.takeIf { status == TextToSpeech.SUCCESS }?.isLanguageAvailable(Locale.ENGLISH)
                ready(speechReady(status, english))
            }
        }
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = finished(utteranceId, completed = true)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = finished(utteranceId, completed = false)
            override fun onError(utteranceId: String, errorCode: Int) = finished(utteranceId, completed = false)
            override fun onStop(utteranceId: String, interrupted: Boolean) = finished(utteranceId, completed = false)
        })
        tts = engine
    }

    private fun finished(id: String, completed: Boolean) {
        main.post { done.remove(id)?.invoke(completed) }
    }

    override fun availability(voice: Voice): Int =
        tts?.isLanguageAvailable(voice.locale()) ?: TextToSpeech.LANG_NOT_SUPPORTED

    override val maxInput: Int get() = TextToSpeech.getMaxSpeechInputLength()

    override fun speak(text: String, voice: Voice, done: (Boolean) -> Unit): Boolean {
        val engine = tts ?: return false
        if (engine.setLanguage(voice.locale()) < TextToSpeech.LANG_AVAILABLE) return false
        val id = "read-${ids++}"
        this.done[id] = done
        if (engine.speak(text, TextToSpeech.QUEUE_ADD, null, id) == TextToSpeech.SUCCESS) return true
        this.done.remove(id)
        return false
    }

    override fun stop() {
        done.clear()
        tts?.stop()
    }

    override fun focus(lost: () -> Unit): Boolean {
        if (focused != null) return true
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change ->
                if (focused === request &&
                    (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                ) lost()
            }, main)
            .build()
        if (audio?.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            audio?.abandonAudioFocusRequest(request)
            return false
        }
        focused = request
        return true
    }

    override fun unfocus() {
        val request = focused ?: return
        focused = null
        audio?.abandonAudioFocusRequest(request)
    }

    override fun shutdown() {
        stop()
        unfocus()
        tts?.shutdown()
        tts = null
    }
}

/**
 * TextClassifier's language detection (API 29): 0 for a blank text, null
 * when there is no classifier or it names no language at all (it cannot tell).
 */
class PlatformLanguages(private val context: Context) : Languages {
    override fun dutch(text: String): Float? {
        if (text.isBlank()) return 0f
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return null
        val found = classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        if (found.localeHypothesisCount == 0) return null
        return found.getConfidenceScore(ULocale.forLanguageTag("nl"))
    }
}
