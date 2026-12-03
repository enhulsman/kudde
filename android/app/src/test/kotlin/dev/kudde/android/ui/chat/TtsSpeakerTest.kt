package dev.kudde.android.ui.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import dev.kudde.android.testing.KuddeTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

// read-aloud tasks 2.1a and 2.2 on Android's side: the engine's readiness
// (no engine, no English voice), the voice bound to each utterance (D3), and
// the audio focus (D4). Robolectric's TextToSpeech has no engine behind it.
@RunWith(KuddeTestRunner::class)
class TtsSpeakerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() = ShadowTextToSpeech.reset()

    private fun started(status: Int = TextToSpeech.SUCCESS, vararg voices: Locale): Pair<TtsSpeaker, Boolean?> {
        voices.forEach(ShadowTextToSpeech::addLanguageAvailability)
        val speaker = TtsSpeaker(context)
        var ready: Boolean? = null
        speaker.start { ready = it }
        val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertNotNull("the speaker starts Android's TextToSpeech", tts)
        shadowOf(tts).onInitListener.onInit(status)
        shadowOf(Looper.getMainLooper()).idle()
        return speaker to ready
    }

    @Test
    fun readyWithAnEngineAndAnEnglishVoice() {
        assertTrue(speechReady(TextToSpeech.SUCCESS, TextToSpeech.LANG_AVAILABLE))
        assertTrue(speechReady(TextToSpeech.SUCCESS, TextToSpeech.LANG_COUNTRY_AVAILABLE))
        assertTrue(speechReady(TextToSpeech.SUCCESS, TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE))
    }

    @Test
    fun notReadyWithoutAnEngineOrAnEnglishVoice() {
        assertFalse(speechReady(TextToSpeech.ERROR, TextToSpeech.LANG_AVAILABLE))
        assertFalse(speechReady(TextToSpeech.SUCCESS, TextToSpeech.LANG_MISSING_DATA))
        assertFalse(speechReady(TextToSpeech.SUCCESS, TextToSpeech.LANG_NOT_SUPPORTED))
        assertFalse(speechReady(TextToSpeech.SUCCESS, null))
    }

    @Test
    fun theEngineStartsWithAnEnglishVoice() {
        val (_, ready) = started(TextToSpeech.SUCCESS, Locale.US)
        assertEquals(true, ready)
    }

    @Test
    fun noEnglishVoiceIsNotReady() {
        val (_, ready) = started(TextToSpeech.SUCCESS, Locale.forLanguageTag("nl-NL"))
        assertEquals(false, ready)
    }

    @Test
    fun anEngineThatFailsIsNotReady() {
        val (_, ready) = started(TextToSpeech.ERROR, Locale.US)
        assertEquals(false, ready)
    }

    @Test
    fun aDutchVoiceIsSeenWhenInstalled() {
        val (with, _) = started(TextToSpeech.SUCCESS, Locale.US, Locale.forLanguageTag("nl-NL"))
        assertTrue(with.has(Voice.Dutch))
        assertTrue(with.has(Voice.English))
        ShadowTextToSpeech.reset()
        val (without, _) = started(TextToSpeech.SUCCESS, Locale.US)
        assertFalse(without.has(Voice.Dutch))
    }

    /** D3: the locale goes with each utterance, set right before its speak, queued behind the others. */
    @Test
    fun eachUtteranceIsSpokenInItsOwnVoice() {
        val (speaker, _) = started(TextToSpeech.SUCCESS, Locale.US, Locale.forLanguageTag("nl-NL"))
        val shadow = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        var done = 0
        speaker.speak("Klaar.", Voice.Dutch) { done++ }
        assertEquals("nl", shadow.currentLanguage.language)
        assertEquals(TextToSpeech.QUEUE_ADD, shadow.queueMode)
        speaker.speak("Done.", Voice.English) { done++ }
        assertEquals("en", shadow.currentLanguage.language)
        assertEquals(TextToSpeech.QUEUE_ADD, shadow.queueMode)
        assertEquals(listOf("Klaar.", "Done."), shadow.spokenTextList)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("each utterance reports done on the main thread", 2, done)
    }

    @Test
    fun theLimitIsTheEngines() {
        assertEquals(TextToSpeech.getMaxSpeechInputLength(), TtsSpeaker(context).maxInput)
    }

    @Test
    fun stopAndShutdownReachTheEngine() {
        val (speaker, _) = started(TextToSpeech.SUCCESS, Locale.US)
        val shadow = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        speaker.speak("Done.", Voice.English) {}
        speaker.stop()
        assertTrue(shadow.isStopped)
        speaker.shutdown()
        assertTrue(shadow.isShutdown)
    }

    /** D4: transient and ducking, for an assistant. */
    @Test
    fun focusIsTransientAndDucking() {
        val audio = shadowOf(context.getSystemService(AudioManager::class.java))
        val speaker = TtsSpeaker(context)
        speaker.focus {}
        val request = audio.lastAudioFocusRequest.audioFocusRequest
        assertNotNull(request)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, request.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANT, request.audioAttributes.usage)
        speaker.unfocus()
        assertSame(request, audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun anotherAppTakingFocusIsALoss() {
        val audio = shadowOf(context.getSystemService(AudioManager::class.java))
        val speaker = TtsSpeaker(context)
        var lost = 0
        speaker.focus { lost++ }
        val listener = audio.lastAudioFocusRequest.listener
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a duck request is not a loss", 0, lost)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a call takes the focus", 1, lost)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, lost)
    }

    @Test
    fun detectionOfABlankAnswerIsNotDutch() {
        assertEquals(0f, PlatformLanguages(context).dutch("  "))
    }
}
