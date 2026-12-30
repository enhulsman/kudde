package dev.kudde.android.ui.chat

import android.content.Context
import android.icu.util.ULocale
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLanguage
import dev.kudde.android.testing.KuddeTestRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowTextToSpeech
import uniffi.kudde_mobile.ChatRow
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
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
    fun theManifestDeclaresVisibilityForSpeechEngines() {
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val queries = document.getElementsByTagName("queries")
        val android = "http://schemas.android.com/apk/res/android"
        val actions = (0 until queries.length).flatMap { index ->
            val entries = (queries.item(index) as org.w3c.dom.Element).getElementsByTagName("action")
            (0 until entries.length).map {
                (entries.item(it) as org.w3c.dom.Element).getAttributeNS(android, "name")
            }
        }
        assertTrue(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE in actions)
    }

    private fun answer(key: String) = ChatRow(key, "said", "Answer $key.", "", emptyList(), emptyList())

    private fun turnOn(languages: Languages = Languages { 0f }, noVoice: () -> Unit): ReadAloud {
        ShadowTextToSpeech.addLanguageAvailability(Locale.US)
        val mode = ReadAloud(
            { TtsSpeaker(context) }, { languages }, noVoice,
            CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined,
        )
        mode.turnOn(emptyList())
        val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(mode.on)
        return mode
    }

    private fun ReadAloud.arrive() {
        val rows = listOf(answer("one"))
        val live = LiveRows().apply { saw(rows, 1, live = true) }
        next(rows, live)
    }

    @Test
    @Config(shadows = [VoiceAtSubmission::class])
    fun theLanguageIsSetBeforeEachSubmission() {
        val (speaker, _) = started(TextToSpeech.SUCCESS, Locale.US, Locale.forLanguageTag("nl-NL"))
        val shadow = Shadow.extract<VoiceAtSubmission>(ShadowTextToSpeech.getLastTextToSpeechInstance())
        speaker.speak("Klaar.", Voice.Dutch) {}
        speaker.speak("Done.", Voice.English) {}
        assertEquals(listOf("nl", "en"), shadow.languagesAtSpeak)
    }

    @Test
    @Config(shadows = [VoiceAtSubmission::class])
    fun aVoiceThatFailsToLoadIsNeverSubmittedWithThePreviousVoice() {
        var noVoice = 0
        val mode = turnOn { noVoice++ }
        val engine = ShadowTextToSpeech.getLastTextToSpeechInstance()
        ShadowTextToSpeech.addLanguageAvailability(Locale.forLanguageTag("nl-NL"))
        engine.language = Locale.forLanguageTag("nl-NL")
        val shadow = Shadow.extract<VoiceAtSubmission>(engine)
        shadow.failEnglish = true
        mode.arrive()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadow.languagesAtSpeak.isEmpty())
        assertFalse(mode.on)
        assertEquals(1, noVoice)
    }

    @Test
    @Config(shadows = [VoiceAtSubmission::class])
    fun aSynthesisErrorTakesTheNoVoicePath() {
        var noVoice = 0
        val mode = turnOn { noVoice++ }
        val shadow = Shadow.extract<VoiceAtSubmission>(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadow.holdSynthesis = true
        mode.arrive()
        assertTrue(mode.speaking)
        shadow.utteranceProgressListener.onError(shadow.lastId, TextToSpeech.ERROR_SYNTHESIS)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(mode.on)
        assertFalse(mode.speaking)
        assertEquals(1, noVoice)
    }

    @Test
    fun refusedFocusAbandonsItsRequestAndNeverSubmitsSpeech() {
        val mode = turnOn { throw AssertionError("an audio focus refusal is not a voice failure") }
        val audio = shadowOf(context.getSystemService(AudioManager::class.java))
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        mode.arrive()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).spokenTextList.isEmpty())
        assertNotNull(audio.lastAudioFocusRequest.audioFocusRequest)
        assertSame(audio.lastAudioFocusRequest.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
        assertTrue(mode.on)
        assertFalse(mode.speaking)
    }

    /** The pick's reason needs the engine's own answer for Dutch, not only yes or no. */
    @Test
    @Config(shadows = [VoiceAtSubmission::class])
    fun availabilityIsTheEnginesCode() {
        val (speaker, _) = started(TextToSpeech.SUCCESS, Locale.US)
        val shadow = Shadow.extract<VoiceAtSubmission>(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadow.dutchCode = TextToSpeech.LANG_MISSING_DATA
        assertEquals(TextToSpeech.LANG_MISSING_DATA, speaker.availability(Voice.Dutch))
        assertFalse(speaker.has(Voice.Dutch))
        shadow.dutchCode = TextToSpeech.LANG_COUNTRY_AVAILABLE
        assertEquals(TextToSpeech.LANG_COUNTRY_AVAILABLE, speaker.availability(Voice.Dutch))
        assertTrue(speaker.has(Voice.Dutch))
        assertTrue(speaker.availability(Voice.English) >= TextToSpeech.LANG_AVAILABLE)
    }

    @Test
    fun noEngineHasNoVoice() {
        assertEquals(TextToSpeech.LANG_NOT_SUPPORTED, TtsSpeaker(context).availability(Voice.Dutch))
    }

    /** One debug line per answer under KuddeRead: the reason, the score and the code, never the answer. */
    @Test
    @Config(shadows = [VoiceAtSubmission::class])
    fun eachAnswersPickIsLoggedOnceWithoutItsText() {
        val mode = turnOn(Languages { 0.97f }) {}
        val shadow = Shadow.extract<VoiceAtSubmission>(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadow.dutchCode = TextToSpeech.LANG_MISSING_DATA
        mode.arrive()
        shadowOf(Looper.getMainLooper()).idle()
        val lines = ShadowLog.getLogsForTag(READ_LOG_TAG)
        assertEquals(1, lines.size)
        assertEquals(Log.DEBUG, lines.single().type)
        assertEquals("voice=English why=NoDutchVoice score=0.97 nl=-1 missing-data", lines.single().msg)
        assertFalse(lines.single().msg.contains("Answer"))
    }

    @Implements(TextToSpeech::class)
    class VoiceAtSubmission : ShadowTextToSpeech() {
        val languagesAtSpeak = mutableListOf<String?>()
        var failEnglish = false
        var holdSynthesis = false
        var lastId: String? = null
        /** The engine's answer for Dutch; null leaves it to the voices added. */
        var dutchCode: Int? = null

        @Implementation
        override fun isLanguageAvailable(locale: Locale): Int =
            dutchCode?.takeIf { locale.language == "nl" } ?: super.isLanguageAvailable(locale)

        @Implementation
        override fun setLanguage(locale: Locale): Int =
            if (failEnglish && locale.language == "en") TextToSpeech.LANG_MISSING_DATA else super.setLanguage(locale)

        @Implementation
        override fun speak(text: CharSequence, queueMode: Int, params: Bundle?, utteranceId: String): Int {
            languagesAtSpeak += currentLanguage?.language
            lastId = utteranceId
            return if (holdSynthesis) TextToSpeech.SUCCESS else super.speak(text, queueMode, params, utteranceId)
        }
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

    private fun classifying(result: TextLanguage) {
        context.getSystemService(TextClassificationManager::class.java)!!.setTextClassifier(object : TextClassifier {
            override fun detectLanguage(request: TextLanguage.Request): TextLanguage = result
        })
    }

    /** A classifier that names no language at all cannot tell: not the same as "not Dutch". */
    @Test
    fun detectionThatNamesNoLanguageCannotTell() {
        classifying(TextLanguage.Builder().build())
        assertNull(PlatformLanguages(context).dutch("Klaar, de tests zijn groen."))
    }

    @Test
    fun detectionGivesTheConfidenceForDutch() {
        classifying(
            TextLanguage.Builder()
                .putLocale(ULocale.forLanguageTag("en"), 0.6f)
                .putLocale(ULocale.forLanguageTag("nl"), 0.4f)
                .build(),
        )
        assertEquals(0.4f, PlatformLanguages(context).dutch("Klaar, de tests zijn groen.")!!, 0.001f)
    }

    @Test
    fun detectionThatFindsOnlyAnotherLanguageIsNotDutch() {
        classifying(TextLanguage.Builder().putLocale(ULocale.forLanguageTag("en"), 0.9f).build())
        assertEquals(0f, PlatformLanguages(context).dutch("Done, the tests are green.")!!, 0f)
    }
}
