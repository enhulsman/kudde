package dev.kudde.android.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.kudde_mobile.ChatRow

// read-aloud tasks 2.1a and 2.2 (the mode's own rules); design D1, D3, D4;
// chat-view spec, "Answers can be read aloud". The speaker is a fake and
// detection runs inline.
class ReadAloudTest {
    private fun row(key: String, text: String, kind: String = "said") = ChatRow(key, kind, text, "", emptyList(), emptyList())

    private class Rig(
        val speaker: FakeSpeaker? = FakeSpeaker(),
        val languages: FakeLanguages = FakeLanguages(),
    ) {
        var notes = 0
        var opened = 0
        /** Why each answer got its voice, as the mode logs it. */
        val picks = mutableListOf<VoicePick>()
        val live = LiveRows()
        var rows = emptyList<ChatRow>()
        private var now = 0L
        val mode = ReadAloud(
            open = { opened++; speaker },
            languages = { languages },
            noVoice = { notes++ },
            scope = CoroutineScope(Dispatchers.Unconfined),
            detectOn = Dispatchers.Unconfined,
            picked = { picks += it },
        )

        /** The chat's first read: history. */
        fun history(vararg r: ChatRow) {
            rows = r.toList()
            live.saw(rows, ++now, live = false)
            mode.next(rows, live)
        }

        /** A live poll adds [r]. */
        fun arrive(vararg r: ChatRow) {
            rows = rows + r
            live.saw(rows, ++now, live = true)
            mode.next(rows, live)
        }

        /** A live poll adds [r] with TalkBack on: the route's order, announcements first. */
        fun arriveHeard(heard: MutableList<String>, vararg r: ChatRow) {
            rows = rows + r
            live.saw(rows, ++now, live = true)
            mode.announce(announced.next(rows, live)) { heard += it }
            mode.next(rows, live)
        }
        private val announced = Announced()

        fun said() = speaker!!.said.map { it.text }
        fun voices() = speaker!!.said.map { it.voice }
    }

    // --- The voice pick (D3) ---

    private val installed = TextToSpeech.LANG_COUNTRY_AVAILABLE
    private val missing = TextToSpeech.LANG_MISSING_DATA

    @Test
    fun dutchAtAndAboveTheThresholdWithADutchVoice() {
        assertEquals(VoicePick(Voice.Dutch, VoiceWhy.Dutch, 0.8f, installed), pickVoice(0.8f, installed))
        assertEquals(VoicePick(Voice.Dutch, VoiceWhy.Dutch, 0.99f, TextToSpeech.LANG_AVAILABLE), pickVoice(0.99f, TextToSpeech.LANG_AVAILABLE))
    }

    @Test
    fun dutchBelowTheThresholdIsEnglishBecauseNotDutchEnough() {
        assertEquals(VoicePick(Voice.English, VoiceWhy.NotDutchEnough, 0.79f, installed), pickVoice(0.79f, installed))
        assertEquals(VoicePick(Voice.English, VoiceWhy.NotDutchEnough, 0f, installed), pickVoice(0f, installed))
    }

    @Test
    fun noDutchVoiceIsEnglishWithTheEnginesCode() {
        assertEquals(VoicePick(Voice.English, VoiceWhy.NoDutchVoice, 1f, missing), pickVoice(1f, missing))
        assertEquals(
            VoicePick(Voice.English, VoiceWhy.NoDutchVoice, 0.9f, TextToSpeech.LANG_NOT_SUPPORTED),
            pickVoice(0.9f, TextToSpeech.LANG_NOT_SUPPORTED),
        )
    }

    @Test
    fun anAnswerTooLittleDutchIsNotBlamedOnTheVoice() {
        // The text decides first: with no Dutch voice either, a low score is the reason.
        assertEquals(VoiceWhy.NotDutchEnough, pickVoice(0.4f, missing).why)
    }

    @Test
    fun noDetectionIsEnglishBecauseDetectionFailed() {
        assertEquals(VoicePick(Voice.English, VoiceWhy.NoDetection, null, installed), pickVoice(null, installed))
        assertEquals(VoiceWhy.NoDetection, pickVoice(null, missing).why)
    }

    /** The logcat line carries the reason, the score and the engine's code, never the answer. */
    @Test
    fun theLogLineSaysWhyWithScoreAndCode() {
        assertEquals("voice=Dutch why=Dutch score=0.97 nl=1", pickVoice(0.97f, installed).line())
        assertEquals("voice=English why=NotDutchEnough score=0.42 nl=1", pickVoice(0.42f, installed).line())
        assertEquals("voice=English why=NoDutchVoice score=0.97 nl=-1 missing-data", pickVoice(0.97f, missing).line())
        assertEquals(
            "voice=English why=NoDutchVoice score=0.97 nl=-2 not-supported",
            pickVoice(0.97f, TextToSpeech.LANG_NOT_SUPPORTED).line(),
        )
        assertEquals("voice=English why=NoDetection score=none nl=1", pickVoice(null, installed).line())
    }

    // --- The reason per answer, through the mode ---

    @Test
    fun eachAnswerReportsWhyOnce() {
        val dutch = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        val english = "Done. Two files changed, the tests are green."
        val rig = Rig(languages = FakeLanguages(mapOf(dutch to 0.97f, english to 0.01f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", dutch), row("2", english))
        assertEquals(listOf(VoiceWhy.Dutch, VoiceWhy.NotDutchEnough), rig.picks.map { it.why })
        assertEquals(listOf(0.97f, 0.01f), rig.picks.map { it.score })
    }

    @Test
    fun aLongAnswerInPiecesReportsOnce() {
        val rig = Rig(speaker = FakeSpeaker(maxInput = 60))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", (1..8).joinToString("\n\n") { "Paragraph number $it is here." }))
        assertTrue(rig.speaker!!.said.size > 1)
        assertEquals(1, rig.picks.size)
    }

    /** The owner's phone: a Dutch answer, a Dutch voice whose data is not installed. */
    @Test
    fun aDutchAnswerWithoutDutchVoiceDataSaysSoWithTheCode() {
        val text = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        val rig = Rig(speaker = FakeSpeaker(dutchCode = missing), languages = FakeLanguages(mapOf(text to 0.97f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", text))
        assertEquals(listOf(Voice.English), rig.voices())
        assertEquals(listOf(VoicePick(Voice.English, VoiceWhy.NoDutchVoice, 0.97f, missing)), rig.picks)
    }

    @Test
    fun detectionThatCannotTellIsNoDetection() {
        val rig = Rig(languages = FakeLanguages(cannotTell = true))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "Klaar."))
        assertEquals(listOf(Voice.English), rig.voices())
        assertEquals(listOf(VoiceWhy.NoDetection), rig.picks.map { it.why })
        assertEquals(null, rig.picks.single().score)
    }

    @Test
    fun detectionThatThrowsIsNoDetection() {
        val picks = mutableListOf<VoicePick>()
        val speaker = FakeSpeaker()
        val mode = ReadAloud(
            { speaker }, { Languages { error("no classifier") } }, {},
            CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, picked = { picks += it },
        )
        mode.turnOn(listOf(row("1", "Klaar.")))
        assertEquals(listOf(Voice.English), speaker.said.map { it.voice })
        assertEquals(listOf(VoiceWhy.NoDetection), picks.map { it.why })
    }

    @Test
    fun noDetectionAtAllIsNoDetection() {
        val picks = mutableListOf<VoicePick>()
        val speaker = FakeSpeaker()
        val mode = ReadAloud(
            { speaker }, { error("no detection service") }, {},
            CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, picked = { picks += it },
        )
        mode.turnOn(listOf(row("1", "Klaar.")))
        assertEquals(listOf(Voice.English), speaker.said.map { it.voice })
        assertEquals(listOf(VoiceWhy.NoDetection), picks.map { it.why })
    }

    /** Scenario "A Dutch answer". */
    @Test
    fun aDutchAnswerIsReadInTheDutchVoice() {
        val text = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        val rig = Rig(languages = FakeLanguages(mapOf(text to 0.97f)))
        rig.history(row("1", "Done."))
        rig.mode.turnOn(rig.rows)
        rig.arrive(row("2", text))
        assertEquals(listOf(Voice.English, Voice.Dutch), rig.voices())
        assertEquals(text, rig.said().last())
    }

    @Test
    fun aDutchAnswerJustUnderTheThresholdIsEnglish() {
        val text = "Klaar, de tests zijn groen."
        val rig = Rig(languages = FakeLanguages(mapOf(text to 0.79f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", text))
        assertEquals(listOf(Voice.English), rig.voices())
    }

    /** Scenario "Too short to tell". */
    @Test
    fun tooShortToTellIsEnglish() {
        val rig = Rig(languages = FakeLanguages(mapOf("Done." to 0.3f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "Done."))
        assertEquals(listOf(FakeSpeaker.Said("Done.", Voice.English)), rig.speaker!!.said)
    }

    /** Scenario "No Dutch voice". */
    @Test
    fun noDutchVoiceInstalledReadsADutchAnswerInEnglish() {
        val text = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        val rig = Rig(speaker = FakeSpeaker(dutch = false), languages = FakeLanguages(mapOf(text to 0.97f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", text))
        assertEquals(listOf(Voice.English), rig.voices())
    }

    @Test
    fun detectionRunsOnTheSpeechTextNotTheMarkdown() {
        val rig = Rig()
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "**Klaar.** Zie [de docs](https://example.org)"))
        assertEquals(listOf("Klaar. Zie de docs."), rig.languages.asked)
    }

    @Test
    fun aQueuedEnglishAnswerBehindADutchOneKeepsItsVoice() {
        val dutch = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        val english = "Done. Two files changed, the tests are green."
        val rig = Rig(languages = FakeLanguages(mapOf(dutch to 0.97f, english to 0.01f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", dutch), row("2", english))
        assertEquals(listOf(FakeSpeaker.Said(dutch, Voice.Dutch), FakeSpeaker.Said(english, Voice.English)), rig.speaker!!.said)
        // Both still queued: the Dutch one did not re-voice the English one behind it.
        assertEquals(2, rig.speaker.queued.size)
    }

    @Test
    fun theFixedPhrasesAreReadInTheAnswersVoice() {
        val text = "Klaar.\n\n```\na\nb\n```"
        val rig = Rig(languages = FakeLanguages(mapOf("Klaar. Code, 2 lines." to 0.9f)))
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", text))
        assertEquals(listOf(FakeSpeaker.Said("Klaar. Code, 2 lines.", Voice.Dutch)), rig.speaker!!.said)
    }

    // --- No engine ---

    @Test
    fun noEnginePutsTheNoteUpAndTheModeStaysOff() {
        val rig = Rig(speaker = null)
        rig.mode.turnOn(listOf(row("1", "Done.")))
        assertEquals(1, rig.notes)
        assertFalse(rig.mode.on)
        assertFalse(rig.mode.speaking)
    }

    @Test
    fun noEnglishVoiceIsNoEngine() {
        val speaker = FakeSpeaker(english = false)
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(listOf(row("1", "Done.")))
        assertEquals(1, rig.notes)
        assertFalse(rig.mode.on)
        assertTrue("the engine is let go", speaker.shutDown)
        assertEquals(emptyList<FakeSpeaker.Said>(), speaker.said)
    }

    @Test
    fun anEngineThatFailsLateTurnsTheModeOff() {
        val speaker = FakeSpeaker(english = false, startNow = false)
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(listOf(row("1", "Done.")))
        assertTrue(rig.mode.on)
        speaker.comeUp()
        assertEquals(1, rig.notes)
        assertFalse(rig.mode.on)
    }

    @Test
    fun answersWaitForTheEngineAndKeepTheirOrder() {
        val speaker = FakeSpeaker(startNow = false)
        val rig = Rig(speaker = speaker)
        rig.history(row("1", "First."))
        rig.mode.turnOn(rig.rows)
        rig.arrive(row("2", "Second."))
        assertEquals(emptyList<String>(), rig.said())
        assertTrue("queued speech shows the bar", rig.mode.speaking)
        speaker.comeUp()
        assertEquals(listOf("First.", "Second."), rig.said())
    }

    // --- Which answers, and once (2.2's rules) ---

    /** Scenario "Turning it on". */
    @Test
    fun turningItOnReadsTheLastAnswer() {
        val rig = Rig()
        rig.history(row("1", "Looking at the job."), row("2", "Fix it?", kind = "user"), row("3", "Done. Two files changed."), row("4", "", kind = "tools"))
        assertEquals(0, rig.opened)
        rig.mode.turnOn(rig.rows)
        assertTrue(rig.mode.on)
        assertEquals(listOf("Done. Two files changed."), rig.said())
    }

    @Test
    fun turningItOnWithNoAnswerReadsNothing() {
        val rig = Rig()
        rig.history(row("1", "Hi", kind = "user"))
        rig.mode.turnOn(rig.rows)
        assertTrue(rig.mode.on)
        assertEquals(emptyList<String>(), rig.said())
        assertFalse(rig.mode.speaking)
    }

    @Test
    fun eachNewAnswerIsReadOnce() {
        val rig = Rig()
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "First."))
        rig.mode.next(rig.rows, rig.live)
        rig.arrive(row("2", "Second."))
        rig.mode.next(rig.rows, rig.live)
        assertEquals(listOf("First.", "Second."), rig.said())
    }

    /** Scenario "Tools and own messages". */
    @Test
    fun onlyAnswersAreRead() {
        val rig = Rig()
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "Run the tests", kind = "user"), row("2", "", kind = "tools"), row("3", "Thinking it over", kind = "update"),
            row("4", "Checked the docs", kind = "agent"), row("5", "Conversation compacted", kind = "note"), row("6", "All green."))
        assertEquals(listOf("All green."), rig.said())
    }

    @Test
    fun historyIsNotReadAfterTurningOn() {
        val rig = Rig()
        rig.history(row("1", "Old."), row("2", "Last."))
        rig.mode.turnOn(rig.rows)
        // A read-back brings older rows: history, not read.
        val older = listOf(row("0", "Older.")) + rig.rows
        rig.live.saw(older, 99, live = false)
        rig.mode.next(older, rig.live)
        assertEquals(listOf("Last."), rig.said())
    }

    @Test
    fun ofTheAnswersBeforeTurningOnOnlyTheLastIsRead() {
        val rig = Rig()
        rig.arrive(row("1", "One."), row("2", "Two."))
        assertEquals(0, rig.opened)
        rig.mode.turnOn(rig.rows)
        rig.mode.next(rig.rows, rig.live)
        rig.arrive(row("3", "After."))
        assertEquals(listOf("Two.", "After."), rig.said())
    }

    @Test
    fun aLongAnswerGoesOutInPiecesUnderTheLimit() {
        val speaker = FakeSpeaker(maxInput = 60)
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        val text = (1..8).joinToString("\n\n") { "Paragraph number $it is here." }
        rig.arrive(row("1", text))
        assertTrue(speaker.said.size > 1)
        speaker.said.forEach { assertTrue(it.text.length <= 60) }
        assertEquals(speechText(text), rig.said().joinToString(" "))
    }

    // --- Speaking, Stop, focus, off ---

    @Test
    fun speakingWhileAnythingIsQueued() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        assertFalse(rig.mode.speaking)
        rig.arrive(row("1", "First."), row("2", "Second."))
        assertTrue(rig.mode.speaking)
        speaker.finish()
        assertTrue(rig.mode.speaking)
        speaker.finish()
        assertFalse(rig.mode.speaking)
    }

    /** D4: focus for each burst, let go when it ends. */
    @Test
    fun focusIsHeldForEachBurst() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        assertFalse(speaker.focused)
        rig.arrive(row("1", "First."), row("2", "Second."))
        assertTrue(speaker.focused)
        assertEquals(1, speaker.focusRequests)
        speaker.finishAll()
        assertFalse(speaker.focused)
        rig.arrive(row("3", "Third."))
        assertEquals(2, speaker.focusRequests)
    }

    /** Scenario "Dictating a reply" and the Stop button: the same call. */
    @Test
    fun stopEndsSpeechAndKeepsTheModeOn() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "First."), row("2", "Second."))
        rig.mode.stop()
        assertEquals(1, speaker.stops)
        assertFalse(rig.mode.speaking)
        assertFalse(speaker.focused)
        assertTrue(rig.mode.on)
        // Stopped answers are not read again; the next new one is.
        rig.mode.next(rig.rows, rig.live)
        rig.arrive(row("3", "Third."))
        assertEquals(listOf("First.", "Second.", "Third."), rig.said())
        assertTrue(rig.mode.speaking)
    }

    @Test
    fun aDoneAfterStopDoesNotEndTheNextBurst() {
        var late: (() -> Unit)? = null
        val speaker = object : Speaker by FakeSpeaker() {
            var n = 0
            override fun speak(text: String, voice: Voice, done: (Boolean) -> Unit): Boolean {
                if (n++ == 0) late = { done(true) }
                return true
            }
        }
        val rig = Rig(speaker = null)
        val mode = ReadAloud({ speaker }, { FakeLanguages() }, {}, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
        mode.turnOn(emptyList())
        rig.arrive(row("1", "First."))
        mode.next(rig.rows, rig.live)
        mode.stop()
        rig.arrive(row("2", "Second."))
        mode.next(rig.rows, rig.live)
        assertTrue(mode.speaking)
        late!!.invoke()
        assertTrue("the stopped utterance's late callback must not count for the new one", mode.speaking)
    }

    @Test
    fun losingFocusStopsAndKeepsTheModeOn() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "First."))
        speaker.loseFocus()
        assertEquals(1, speaker.stops)
        assertFalse(rig.mode.speaking)
        assertTrue(rig.mode.on)
    }

    /** Scenario "Leaving the chat": the route turns it off. */
    @Test
    fun turningOffStopsAndLetsTheSpeakerGo() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "First."))
        rig.mode.turnOff()
        assertFalse(rig.mode.on)
        assertFalse(rig.mode.speaking)
        assertTrue(speaker.shutDown)
        rig.arrive(row("2", "Second."))
        assertEquals(listOf("First."), rig.said())
    }

    @Test
    fun toggleTurnsOnAndOff() {
        val rig = Rig()
        rig.history(row("1", "Last."))
        rig.mode.toggle(rig.rows)
        assertTrue(rig.mode.on)
        rig.mode.toggle(rig.rows)
        assertFalse(rig.mode.on)
        rig.mode.toggle(rig.rows)
        assertEquals("a fresh turn-on reads the last answer again", listOf("Last.", "Last."), rig.said())
        assertEquals(2, rig.opened)
    }

    @Test
    fun turningOffWhileTheEngineStartsDropsItsLateAnswer() {
        val speaker = FakeSpeaker(startNow = false)
        val rig = Rig(speaker = speaker)
        rig.history(row("1", "Last."))
        rig.mode.turnOn(rig.rows)
        rig.mode.turnOff()
        speaker.comeUp()
        assertFalse(rig.mode.on)
        assertEquals(emptyList<String>(), rig.said())
    }

    @Test
    fun anEmptyAnswerIsSkipped() {
        val rig = Rig()
        rig.mode.turnOn(emptyList())
        rig.arrive(row("1", "  "), row("2", "Next."))
        assertEquals(listOf("Next."), rig.said())
    }

    // --- TalkBack gets back what speech could not say (review 277, finding 3) ---

    private fun refusing(fake: FakeSpeaker = FakeSpeaker()) = object : Speaker by fake {
        override fun speak(text: String, voice: Voice, done: (Boolean) -> Unit): Boolean = false
    }

    @Test
    fun aLiveAnswerARunningEngineRefusesGoesToTalkBack() {
        val r = Rig(speaker = null)
        val heard = mutableListOf<String>()
        var notes = 0
        val mode = ReadAloud({ refusing() }, { FakeLanguages() }, { notes++ }, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
        mode.turnOn(emptyList())
        assertTrue(mode.on)
        r.rows = listOf(row("1", "First."))
        r.live.saw(r.rows, 1, live = true)
        mode.announce(Announced().next(r.rows, r.live)) { heard += it }
        mode.next(r.rows, r.live)
        assertFalse(mode.on)
        assertEquals(1, notes)
        assertEquals(listOf("First."), heard)
    }

    @Test
    fun aSynthesisErrorHandsTheUnsaidAnswerToTalkBackOnce() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        val heard = mutableListOf<String>()
        rig.mode.turnOn(emptyList())
        rig.arriveHeard(heard, row("1", "First."))
        assertEquals("not announced while it is being read", emptyList<String>(), heard)
        speaker.finish()
        rig.arriveHeard(heard, row("2", "Second."))
        speaker.fail()
        assertFalse(rig.mode.on)
        assertEquals("only the answer speech did not finish", listOf("Second."), heard)
    }

    @Test
    fun anAnswerHeldDuringAGoodStartThatTheEngineThenRefusesGoesToTalkBack() {
        val fake = FakeSpeaker(startNow = false)
        val speaker = refusing(fake)
        val r = Rig(speaker = null)
        val heard = mutableListOf<String>()
        val mode = ReadAloud({ speaker }, { FakeLanguages() }, {}, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
        mode.turnOn(emptyList())
        r.rows = listOf(row("1", "First."))
        r.live.saw(r.rows, 1, live = true)
        mode.announce(Announced().next(r.rows, r.live)) { heard += it }
        mode.next(r.rows, r.live)
        assertEquals(emptyList<String>(), heard)
        fake.comeUp()
        assertFalse(mode.on)
        assertEquals(listOf("First."), heard)
    }

    @Test
    fun answersStoppedByThePersonAreNotHandedToTalkBackLater() {
        val speaker = FakeSpeaker()
        val rig = Rig(speaker = speaker)
        val heard = mutableListOf<String>()
        rig.mode.turnOn(emptyList())
        rig.arriveHeard(heard, row("1", "First."))
        rig.mode.stop()
        rig.arriveHeard(heard, row("2", "Second."))
        speaker.fail()
        assertEquals(listOf("Second."), heard)
    }
}
