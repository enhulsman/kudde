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
    private val done = HashMap<String, () -> Unit>()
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
            override fun onDone(utteranceId: String) = finished(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = finished(utteranceId)
            override fun onError(utteranceId: String, errorCode: Int) = finished(utteranceId)
            override fun onStop(utteranceId: String, interrupted: Boolean) = finished(utteranceId)
        })
        tts = engine
    }

    private fun finished(id: String) {
        main.post { done.remove(id)?.invoke() }
    }

    override fun has(voice: Voice): Boolean =
        (tts?.isLanguageAvailable(voice.locale()) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE

    override val maxInput: Int get() = TextToSpeech.getMaxSpeechInputLength()

    override fun speak(text: String, voice: Voice, done: () -> Unit) {
        val engine = tts
        if (engine == null) {
            main.post(done)
            return
        }
        val id = "read-${ids++}"
        this.done[id] = done
        engine.setLanguage(voice.locale())
        if (engine.speak(text, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
            this.done.remove(id)
            main.post(done)
        }
    }

    override fun stop() {
        done.clear()
        tts?.stop()
    }

    override fun focus(lost: () -> Unit) {
        if (focused != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change ->
                // A duck request lowers us and is no loss; a call or another player taking over is.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) lost()
            }, main)
            .build()
        focused = request
        // Refused (a call is going): as if lost at once.
        if (audio?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            focused = null
            main.post(lost)
        }
    }

    override fun unfocus() {
        focused?.let { audio?.abandonAudioFocusRequest(it) }
        focused = null
    }

    override fun shutdown() {
        stop()
        unfocus()
        tts?.shutdown()
        tts = null
    }
}

/** TextClassifier's language detection (API 29); 0 when it cannot tell. */
class PlatformLanguages(private val context: Context) : Languages {
    override fun dutch(text: String): Float {
        if (text.isBlank()) return 0f
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return 0f
        val found = classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        return found.getConfidenceScore(ULocale.forLanguageTag("nl"))
    }
}
