package dev.kudde.android.ui.chat

import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.windowRoots
import dev.kudde.android.ui.agent.AgentRouteScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatAsk
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatOption
import uniffi.kudde_mobile.ChatQuestion
import uniffi.kudde_mobile.ChatRow

// read-aloud task 2.2 through the real route with a fake speaker: chat-view
// spec, "Answers can be read aloud", and accessibility spec, "The chat
// announces new answers" (its read-aloud exception).
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatReadAloudTest {
    private fun row(key: String, text: String, kind: String = "said") = ChatRow(key, kind, text, "", emptyList(), emptyList())

    private fun AgentRouteScenario.chat() = rig.ports.chat(rig.key)
    private fun AgentRouteScenario.speaker() = rig.ports.speakers.last()
    private fun AgentRouteScenario.said() = speaker().said.map { it.text }

    /** The chat opens on [rows] as history. */
    private fun AgentRouteScenario.open(vararg rows: ChatRow) {
        chat().current = chat().current.copy(rows = rows.toList())
        show(chat = true)
        rig.await("the first read is drawn") { state.poll?.rows == rows.toList() }
    }

    private fun AgentRouteScenario.menuItem() = nodeSaying(READ_ALOUD)

    /** The menu item's check, read with the menu open, then the menu closed by Back. */
    private fun AgentRouteScenario.checked(): ToggleableState? {
        tap("More options")
        val item = menuItem()
        assertNotNull("the menu holds $READ_ALOUD", item)
        val state = item!!.config.getOrNull(SemanticsProperties.ToggleableState)
        val popup = windowRoots().last()
        popup.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        popup.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        rig.frames()
        return state
    }

    private fun AgentRouteScenario.turnOn() {
        tap("More options")
        tap(READ_ALOUD)
    }

    private fun AgentRouteScenario.arrive(r: ChatRow) {
        chat().answer(r)
        rig.await("the answer reaches the real poll") { state.poll?.rows?.contains(r) == true }
    }

    private fun AgentRouteScenario.awaitSaid(text: String) =
        rig.await("\"$text\" is handed to the speaker") { rig.ports.speakers.isNotEmpty() && text in said() }

    /** Scenario "Turning it on". */
    @Test
    fun turningItOnReadsTheLastAnswer() = AgentRouteScenario().use { host ->
        host.open(row("1", "Looking at the job."), row("2", "Fix it", kind = "user"), row("3", "Done. Two files changed."))
        assertEquals("nothing is made before the mode is on", 0, host.rig.ports.speakers.size)
        assertEquals(ToggleableState.Off, host.checked())
        host.turnOn()
        host.awaitSaid("Done. Two files changed.")
        assertEquals(listOf("Done. Two files changed."), host.said())
        assertEquals(ToggleableState.On, host.checked())
    }

    @Test
    fun eachNewAnswerIsReadOnceAndTheBarShowsWhileSpeaking() = AgentRouteScenario().use { host ->
        host.open(row("1", "Earlier."))
        host.turnOn()
        host.awaitSaid("Earlier.")
        host.speaker().finishAll()
        host.rig.frames()
        assertNull("no bar while silent", nodeSaying(READING_ALOUD))
        host.arrive(row("2", "All green."))
        host.awaitSaid("All green.")
        host.rig.frames(12)
        host.draw()
        assertEquals(listOf("Earlier.", "All green."), host.said())
        assertNotNull(nodeSaying(READING_ALOUD))
        assertNotNull(nodeSaying(STOP_READING))
        host.speaker().finishAll()
        host.rig.frames()
        assertNull("the bar goes when speech ends", nodeSaying(READING_ALOUD))
    }

    /** Scenario "Tools and own messages". */
    @Test
    fun onlyTheAnswerIsRead() = AgentRouteScenario().use { host ->
        host.open()
        host.turnOn()
        host.arrive(row("1", "Run the tests", kind = "user"))
        host.arrive(row("2", "", kind = "tools"))
        host.arrive(row("3", "Thinking", kind = "update"))
        host.arrive(row("4", "Tests pass."))
        host.awaitSaid("Tests pass.")
        host.rig.frames(12)
        assertEquals(listOf("Tests pass."), host.said())
    }

    @Test
    fun stopEndsSpeechAndKeepsTheModeOn() = AgentRouteScenario().use { host ->
        host.open(row("1", "A long answer."))
        host.turnOn()
        host.awaitSaid("A long answer.")
        host.rig.frames()
        host.tap(STOP_READING)
        assertEquals(1, host.speaker().stops)
        assertNull(nodeSaying(READING_ALOUD))
        assertEquals(ToggleableState.On, host.checked())
        host.arrive(row("2", "Next."))
        host.awaitSaid("Next.")
    }

    /** Scenario "Dictating a reply". */
    @Test
    fun aTapInTheMessageBoxStopsSpeechAndKeepsTheModeOn() = AgentRouteScenario().use { host ->
        host.open(row("1", "A long answer."))
        host.turnOn()
        host.awaitSaid("A long answer.")
        host.rig.frames()
        host.focusChat()
        assertEquals(1, host.speaker().stops)
        assertFalse(host.speaker().focused)
        assertNull(nodeSaying(READING_ALOUD))
        host.arrive(row("2", "Next."))
        host.awaitSaid("Next.")
    }

    /** Scenario "Leaving the chat". */
    @Test
    fun leavingTheChatStopsAndTheModeIsOffOnReturn() = AgentRouteScenario().use { host ->
        host.open(row("1", "Done."))
        host.turnOn()
        host.awaitSaid("Done.")
        val first = host.speaker()
        host.tap("Terminal")
        assertTrue("speech stops and the engine goes", first.shutDown)
        host.tap("Chat")
        assertEquals(ToggleableState.Off, host.checked())
        host.arrive(row("2", "Back again."))
        host.rig.frames(12)
        assertEquals("nothing more is read", listOf("Done."), first.said.map { it.text })
        assertEquals(1, host.rig.ports.speakers.size)
    }

    @Test
    fun leavingTheAgentLetsTheSpeakerGo() = AgentRouteScenario().use { host ->
        host.open(row("1", "Done."))
        host.turnOn()
        host.awaitSaid("Done.")
        host.back()
        host.rig.advance(800)
        assertTrue(host.speaker().shutDown)
    }

    /** Scenario "TalkBack on", and the accessibility spec's "Read answers aloud on". */
    @Test
    fun withTalkBackOnAnAnswerIsReadOnceAndNotAnnounced() = AgentRouteScenario().use { host ->
        val manager = host.rig.app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val reader = shadowOf(manager)
        reader.setEnabled(true)
        reader.setTouchExplorationEnabled(true)
        fun heard(text: String) = reader.sentAccessibilityEvents.count { e ->
            e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && text in e.text.map { it.toString() }
        }
        host.open()
        val control = row("1", "Announced while off.")
        host.arrive(control)
        host.rig.frames(12)
        assertEquals("control: with the mode off TalkBack hears the answer", 1, heard(control.text))
        host.turnOn()
        host.awaitSaid(control.text)
        val r = row("2", "Read while on.")
        host.arrive(r)
        host.awaitSaid(r.text)
        host.rig.frames(12)
        assertEquals(1, host.said().count { it == r.text })
        assertEquals("not handed to TalkBack", 0, heard(r.text))
    }

    @Test
    fun noEngineShowsTheNoteAndTheModeStaysOff() = AgentRouteScenario().use { host ->
        host.rig.ports.speakerEnglish = false
        host.open(row("1", "Done."))
        host.turnOn()
        host.rig.frames()
        assertNotNull(nodeSaying(NO_VOICE))
        assertEquals(ToggleableState.Off, host.checked())
        assertTrue(host.speaker().shutDown)
        assertEquals(emptyList<String>(), host.said())
    }

    @Test
    fun aSecondTextBlockUnderTheSameAssistantMessageIdIsReadOnce() = AgentRouteScenario().use { host ->
        host.open()
        host.turnOn()
        val first = row("message:1", "First block.")
        host.arrive(first)
        host.awaitSaid(first.text)
        val extended = first.copy(text = "First block.\n\nSecond block.")
        host.chat().publish(host.chat().current.copy(rows = listOf(extended)))
        host.rig.await("the second text block is polled") { host.state.poll?.rows == listOf(extended) }
        host.arrive(row("message:2", "Next answer."))
        host.awaitSaid("Next answer.")
        assertEquals(listOf("First block.", "Second block.", "Next answer."), host.said())
    }

    @Test
    fun theFirstTranscriptAfterAnUnansweredPollIsHistory() = AgentRouteScenario().use { host ->
        host.chat().current = host.chat().current.copy(
            found = ChatFound.MISSED, answered = false, agent = "", generation = null, refreshed = false,
        )
        host.open()
        assertNotNull(nodeSaying(LOOKING))
        host.turnOn()
        val initial = listOf(row("1:0:0", "Existing answer."))
        host.chat().publish(host.chat().current.copy(
            found = ChatFound.FOUND, answered = true, agent = "claude", rows = initial, generation = 1uL, refreshed = true,
        ))
        host.rig.await("the initial transcript is drawn") { host.state.poll?.rows == initial }
        host.arrive(row("1:100:0", "Live answer."))
        host.awaitSaid("Live answer.")
        assertEquals(listOf("Live answer."), host.said())
    }

    @Test
    fun aReplacementTranscriptIsHistoryEvenWithPriorSpeechInTheQueue() = AgentRouteScenario().use { host ->
        host.open(row("1:0:0", "Original answer."))
        host.turnOn()
        host.awaitSaid("Original answer.")
        val replacement = listOf(row("2:0:0", "Replacement history."))
        host.chat().publish(host.chat().current.copy(rows = replacement, generation = 2uL))
        host.rig.await("the replacement transcript is drawn") { host.state.poll?.rows == replacement }
        host.arrive(row("2:100:0", "Live answer."))
        host.awaitSaid("Live answer.")
        assertEquals(listOf("Original answer.", "Live answer."), host.said())
        assertEquals(listOf("Live answer."), host.speaker().queued.map { it.text })
    }

    @Test
    fun stoppingTheActivityDropsSpeechAndTheFirstPollBackIsHistory() = AgentRouteScenario().use { host ->
        host.open(row("1", "Reading now."))
        host.turnOn()
        host.awaitSaid("Reading now.")
        host.arrive(row("2", "Queued now."))
        host.awaitSaid("Queued now.")

        val controller = host.controller!!
        controller.pause().stop()
        host.rig.frames()
        val queuedAtStop = host.speaker().queued.toList()
        val focusedAtStop = host.speaker().focused
        val missed = row("3", "Arrived while stopped.")
        host.chat().answer(missed)
        controller.restart().start().resume().visible()
        host.rig.await("the first poll back is drawn") { missed in host.state.poll?.rows.orEmpty() }
        assertEquals(ToggleableState.On, host.checked())
        host.arrive(row("4", "Arrived while visible."))
        host.awaitSaid("Arrived while visible.")
        assertEquals(listOf("Reading now.", "Queued now.", "Arrived while visible."), host.said())
        assertTrue("the queue was empty at ON_STOP", queuedAtStop.isEmpty())
        assertFalse("audio focus was released at ON_STOP", focusedAtStop)
    }

    @Test
    fun aLiveAnswerHeldDuringAFailedStartGoesToTalkBackOnce() = AgentRouteScenario().use { host ->
        val manager = host.rig.app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val reader = shadowOf(manager)
        reader.setEnabled(true)
        reader.setTouchExplorationEnabled(true)
        fun heard(text: String) = reader.sentAccessibilityEvents.count { event ->
            event.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && event.text.any { it.toString() == text }
        }

        host.rig.ports.speakerEnglish = false
        host.rig.ports.speakerStartsImmediately = false
        host.open(row("1", "History."))
        host.turnOn()
        val answer = row("2", "Arrived during startup.")
        host.arrive(answer)
        host.rig.frames(12)
        assertEquals(0, heard(answer.text))
        assertTrue(host.said().isEmpty())

        host.speaker().comeUp()
        host.rig.await("the failed start's note is drawn") { nodeSaying(NO_VOICE) != null }
        assertEquals(1, heard(answer.text))
        assertEquals(0, heard("History."))
        assertTrue(host.said().isEmpty())
    }

    @Test
    fun theNoVoiceNoteKeepsTheSendRefusalAndItsAction() = AgentRouteScenario().use { host ->
        host.rig.ports.speakerEnglish = false
        host.open()
        val refusal = Refusal("The agent is waiting for you in the terminal", terminal = true)
        host.state.refusal = refusal
        host.rig.frames()
        assertNotNull(nodeSaying(SHOW_TERMINAL))
        host.turnOn()
        assertNotNull(nodeSaying(NO_VOICE))
        assertEquals(refusal, host.state.refusal)
        assertNotNull(nodeSaying(refusal.text))
        assertNotNull(nodeSaying(SHOW_TERMINAL))
    }

    @Test
    fun theNoVoiceNoteIsVisibleWithAQuestionCard() = AgentRouteScenario().use { host ->
        host.rig.ports.speakerEnglish = false
        val ask = ChatAsk("Which checks?", "Checks", false, true, listOf(ChatOption("Unit", "", null)))
        val question = ChatQuestion("checks", true, listOf(ask), emptyList(), 0u, false)
        host.chat().current = host.chat().current.copy(question = question)
        host.open()
        assertNotNull(nodeSaying(ask.text))
        host.turnOn()
        assertNotNull(nodeSaying(NO_VOICE))
        assertNotNull(nodeSaying(ask.text))
    }

    @Test
    fun aDutchAnswerIsReadInTheDutchVoice() = AgentRouteScenario().use { host ->
        val text = "Klaar. Twee bestanden aangepast, de tests zijn groen."
        host.rig.ports.dutch = mapOf(text to 0.95f)
        host.open()
        host.turnOn()
        host.arrive(row("1", text))
        host.awaitSaid(text)
        assertEquals(Voice.Dutch, host.speaker().said.single().voice)
    }
}
