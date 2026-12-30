package dev.kudde.android.ui.chat

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.windowRoots
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.nodeSaying
import dev.kudde.android.testing.role
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agent.AgentRouteScenario
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.agents.SPINNER_TAG
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.ChatPull
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatTakeBack
import uniffi.kudde_mobile.ChatTakeBackRefusal

// take-back-queued task 2.3 (chat-view "Queued messages can be taken back
// from a Claude Code agent", design D3): the dimmed queued bubble, the cancel
// button on the newest only with its TalkBack label, the two notes, the
// draft order, Codex without it and a stray tap on the bubble doing nothing.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatTakeBackTest {
    private val rows = listOf(ChatRow("10:0", "said", "Looking at the job first.", "", emptyList(), emptyList()))
    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val noImages = object : ChatImageSource {
        override fun cached(key: String) = null
        override suspend fun load(key: String) = null
    }
    private var controller: ActivityController<ComponentActivity>? = null
    private var taps = 0

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun poll(agent: String = "claude", queued: List<String> = emptyList()) = ChatPoll(
        found = ChatFound.FOUND, answered = true, agent = agent, title = "", version = "", status = "working",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = rows,
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = queued, timings = "",
    )

    /** [texts] sent while the agent worked, oldest first, each shown queued when [queued]. */
    private fun sent(vararg texts: String, queued: Boolean = true): ChatState = ChatState().apply {
        for (t in texts) typed(sent(t, 0, rows, "working", now = 0).id, now = 0)
        pending = followPending(pending, rows, "working", now = 1_000) { queued }
    }

    private fun show(p: ChatPoll, state: ChatState): ChatState {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent {
            KuddeTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(
                        header, actions, p, state, noImages, { 1_000L },
                        onTerminal = {}, onPick = {}, onSend = {}, animate = false,
                        onTakeBack = { taps++ },
                    )
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        return state
    }

    private fun buttons(): List<SemanticsNode> = semanticsNodes().filter { n -> n.descriptions().any { it.startsWith("Take back") } }
    private fun text(t: String): SemanticsNode = semanticsNodes().single { t in it.texts() }

    // ---- the labels and the notes, word for word

    @Test
    fun theLabelNamesHowManyItTakesBack() {
        assertEquals("Take back", takeBackLabel(1))
        assertEquals("Take back all 2", takeBackLabel(2))
        assertEquals("Take back all 3", takeBackLabel(3))
    }

    @Test
    fun theNotesReadAsApproved() {
        assertEquals("The agent already took it in", ALREADY_TAKEN)
        assertEquals("Could not take it back cleanly. Check the agent's box at the desk.", NOT_CLEAN)
    }

    // ---- which bubbles are dimmed

    @Test
    fun onlyClaudeCodesQueuedBubblesAreDimmed() {
        val s = sent("First", "Second")
        assertEquals(s.pending, takeBackable("claude", s.pending))
        assertEquals("Codex: not dimmed, no button", emptyList<Pending>(), takeBackable("codex", s.pending))
        assertEquals("not yet queued: as today", emptyList<Pending>(), takeBackable("claude", sent("Third", queued = false).pending))
        assertEquals("no poll yet", emptyList<Pending>(), takeBackable(null, s.pending))
    }

    @Test
    fun aSendingBubbleNextToQueuedOnesIsNotDimmed() {
        val s = sent("First", "Second")
        s.typed(s.sent("Third", 0, rows, "working", now = 0).id, now = 0)
        assertEquals(listOf("First", "Second"), takeBackable("claude", s.pending).map { it.text })
    }

    // ---- the button

    @Test
    fun oneQueuedMessageHasTheButtonReadAsTakeBack() {
        show(poll(queued = listOf("Then push it")), sent("Then push it"))
        val b = buttons().single()
        assertEquals(listOf("Take back"), b.descriptions())
        assertEquals(Role.Button, b.role())
        assertTrue(b.clickable())
        assertNotNull("the bubble keeps Queued for TalkBack", nodeSaying("Queued"))
    }

    @Test
    fun severalQueuedShowOneButtonOnTheNewestReadAsTakeBackAllN() {
        show(poll(queued = listOf("First", "Second", "Third")), sent("First", "Second", "Third"))
        val b = buttons().single()
        assertEquals(listOf("Take back all 3"), b.descriptions())
        val newest = text("Third").boundsInRoot
        val button = b.boundsInRoot
        assertTrue("on the bubble's right: $button vs $newest", button.left >= newest.right - 1f)
        assertTrue("beside the newest bubble: $button vs $newest", button.center.y in newest.top..newest.bottom)
        for (older in listOf("First", "Second")) {
            val o = text(older).boundsInRoot
            assertFalse("not beside $older", button.center.y in o.top..o.bottom)
        }
        assertEquals("each bubble still reads Queued", 3, semanticsNodes().count { "Queued" in it.texts() })
    }

    @Test
    fun theButtonTakesEveryQueuedMessageBackInOneTap() {
        show(poll(queued = listOf("First", "Second")), sent("First", "Second"))
        assertTrue(buttons().single().click())
        assertEquals(1, taps)
    }

    @Test
    fun theBubbleItselfTakesNothingBack() {
        show(poll(queued = listOf("Then push it")), sent("Then push it"))
        val bubble = text("Then push it")
        assertFalse("a stray tap on the bubble does nothing", bubble.clickable())
        assertEquals(0, taps)
    }

    @Test
    fun codexQueuedBubblesHaveNoButton() {
        show(poll(agent = "codex"), sent("Then push it"))
        assertNotNull(nodeSaying("Queued"))
        assertEquals(emptyList<SemanticsNode>(), buttons())
    }

    @Test
    fun aMessageNotQueuedHasNoButton() {
        show(poll(), sent("Then push it", queued = false))
        assertEquals(emptyList<SemanticsNode>(), buttons())
    }

    // ---- the outcomes

    @Test
    fun aReturnedMessageGoesBeforeTheDraftAfterALineBreak() {
        val s = sent("Then push it")
        s.draft = "also check the tests"
        assertTrue(s.takeBackStarted())
        s.tookBack(ChatTakeBack.Returned(listOf("Then push it")))
        assertEquals("Then push it\nalso check the tests", s.draft)
        assertEquals("its bubble is gone", emptyList<Pending>(), s.pending)
        assertNull(s.refusal)
        assertFalse(s.takingBack)
    }

    @Test
    fun threeComeBackInOrderOnePerLine() {
        val s = sent("First", "Second", "Third")
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.Returned(listOf("First", "Second", "Third")))
        assertEquals("First\nSecond\nThird", s.draft)
        assertEquals(emptyList<Pending>(), s.pending)
    }

    @Test
    fun aBubbleNotQueuedStaysWhenTheOthersComeBack() {
        val s = sent("First", "Second")
        val sending = s.sent("Third", 0, rows, "working", now = 0)
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.Returned(listOf("First", "Second")))
        assertEquals(listOf(sending.id), s.pending.map { it.id })
    }

    @Test
    fun theAgentWasFasterShowsTheNoteAndLeavesTheBoxAlone() {
        val s = sent("Then push it")
        s.draft = "also check the tests"
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.AlreadyTaken)
        assertEquals(Refusal("The agent already took it in", terminal = false), s.refusal)
        assertEquals("also check the tests", s.draft)
        assertEquals("the bubble follows the conversation as usual", 1, s.pending.size)
        assertFalse(s.takingBack)
    }

    @Test
    fun anUncleanDeskBoxShowsTheNote() {
        val s = sent("Then push it")
        s.draft = "also check the tests"
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.Unclean)
        assertEquals(Refusal("Could not take it back cleanly. Check the agent's box at the desk.", terminal = false), s.refusal)
        assertEquals("also check the tests", s.draft)
        assertEquals(1, s.pending.size)
    }

    @Test
    fun refusalsShowAsASendsRefusalDoes() {
        for ((r, want) in listOf(
            ChatTakeBackRefusal.Waiting to Refusal("The agent is waiting for you in the terminal", terminal = true),
            ChatTakeBackRefusal.Exited to Refusal("The agent has exited", terminal = false),
            ChatTakeBackRefusal.Changed to Refusal("This is a different session now", terminal = true),
            ChatTakeBackRefusal.Failed("Not connected") to Refusal("Not connected", terminal = false),
        )) {
            val s = sent("Then push it")
            s.draft = "draft"
            s.takeBackStarted()
            s.tookBack(ChatTakeBack.Refused(r))
            assertEquals(want, s.refusal)
            assertEquals("draft", s.draft)
            assertEquals(1, s.pending.size)
            assertFalse(s.takingBack)
        }
    }

    @Test
    fun refusalsWithNoTextOfTheirOwnShowNothingAndLeaveTheBubble() {
        for (r in listOf(ChatTakeBackRefusal.NotClaude, ChatTakeBackRefusal.NotQueued, ChatTakeBackRefusal.NotOnScreen)) {
            assertNull(takeBackRefusal(r))
            val s = sent("Then push it")
            s.draft = "draft"
            s.takeBackStarted()
            s.tookBack(ChatTakeBack.Refused(r))
            assertNull(s.refusal)
            assertEquals("draft", s.draft)
            assertEquals(1, s.pending.size)
            assertFalse(s.takingBack)
        }
    }

    @Test
    fun aSecondTapWhileOneRunsDoesNothing() {
        val s = sent("Then push it")
        assertTrue(s.takeBackStarted())
        assertFalse(s.takeBackStarted())
        s.tookBack(ChatTakeBack.Unclean)
        assertTrue(s.takeBackStarted())
    }

    // ---- check 249: no Enter or send into a take-back, one bubble per queue entry

    private val boxHolding = listOf("● Looking at the job first.", "─".repeat(40), "❯ Then push it", "─".repeat(40))

    @Test
    fun afterAnUncleanTakeBackNoEnterGoesForTheTextAtTheDesk() {
        val s = sent("Then push it")
        assertTrue(s.takeBackStarted())
        s.tookBack(ChatTakeBack.Unclean)
        assertNull("the desk box may hold it: never sent from the phone", s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun afterTheAgentWasFasterNoEnterGoesForIt() {
        val s = sent("Then push it")
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.AlreadyTaken)
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun aRefusedTakeBackLeavesTheEnterAsBefore() {
        // Never queued, so its Enter may have been dropped.
        val s = sent("Then push it", queued = false)
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.Refused(ChatTakeBackRefusal.NotOnScreen))
        assertNotNull("nothing was pressed: the dropped Enter is still due", s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun afterAnUncleanTakeBackNoEqualTextSendEntersTheTextAtTheDesk() {
        // Check 251: the second "Then push it" never showed queued, but the desk box holds the same text.
        val s = ChatState()
        val first = s.sent("Then push it", 0, rows, "working", now = 0)
        val second = s.sent("Then push it", 0, rows, "working", now = 0)
        s.typed(first.id, now = 0)
        s.typed(second.id, now = 0)
        s.pending = followPending(s.pending, rows, "working", now = 1_000, queued = claudeQueued(listOf("Then push it")))
        assertTrue(s.takeBackStarted())
        s.tookBack(ChatTakeBack.Unclean)
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun afterTheAgentWasFasterNoEqualTextSendEntersEither() {
        val s = ChatState()
        val first = s.sent("Then push it", 0, rows, "working", now = 0)
        val second = s.sent("Then push it", 0, rows, "working", now = 0)
        s.typed(first.id, now = 0)
        s.typed(second.id, now = 0)
        s.pending = followPending(s.pending, rows, "working", now = 1_000, queued = claudeQueued(listOf("Then push it")))
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.AlreadyTaken)
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun noEnterGoesWhileATakeBackRuns() {
        val s = sent("Then push it")
        assertTrue(s.takeBackStarted())
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun aSendWhileATakeBackRunsTypesNothingAndKeepsTheDraft() {
        val s = sent("Then push it")
        assertTrue(s.takeBackStarted())
        s.draft = "also check the tests"
        assertNull(s.send(rows, "working", now = 2_000))
        assertEquals("also check the tests", s.draft)
        assertEquals(1, s.pending.size)
    }

    @Test
    fun aTakeBackWaitsForASendStillOnItsWay() {
        val s = sent("Then push it")
        s.sent("And the docs", 0, rows, "working", now = 0)
        assertFalse("its paste could land between Up and the clearing keys", s.takeBackStarted())
        assertFalse(s.takingBack)
    }

    @Test
    fun equalTextsAreQueuedOncePerQueueEntry() {
        val s = ChatState()
        val first = s.sent("Run the tests", 0, rows, "working", now = 0)
        val second = s.sent("Run the tests", 0, rows, "working", now = 0)
        s.typed(first.id, now = 0)
        s.typed(second.id, now = 0)
        s.pending = followPending(s.pending, rows, "working", now = 1_000, queued = claudeQueued(listOf("Run the tests")))
        assertEquals("only the oldest holds the one queue entry", listOf(first.id), takeBackable("claude", s.pending).map { it.id })
        s.pending = followPending(s.pending, rows, "working", now = 2_000, queued = claudeQueued(listOf("Run the tests", "Run the tests")))
        assertEquals(listOf(first.id, second.id), takeBackable("claude", s.pending).map { it.id })
    }

    @Test
    fun theButtonSitsOnTheBubbleThatHoldsTheQueueEntry() {
        val s = ChatState()
        val first = s.sent("Run the tests", 0, rows, "working", now = 0)
        s.sent("Run the tests", 0, rows, "working", now = 0)
        s.typed(first.id, now = 0)
        s.pending = followPending(s.pending, rows, "working", now = 1_000, queued = claudeQueued(listOf("Run the tests")))
        show(poll(queued = listOf("Run the tests")), s)
        assertEquals(listOf("Take back"), buttons().single().descriptions())
        val b = buttons().single().boundsInRoot
        val bubbles = semanticsNodes().filter { "Run the tests" in it.texts() }.map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals(2, bubbles.size)
        assertTrue("beside the older bubble: $b vs ${bubbles[0]}", b.center.y in bubbles[0].top..bubbles[0].bottom)
    }

    @Test
    fun oneReturnedTextTakesOneBubble() {
        val s = ChatState()
        val first = s.sent("Run the tests", 0, rows, "working", now = 0)
        val second = s.sent("Run the tests", 0, rows, "working", now = 0)
        s.typed(first.id, now = 0)
        s.typed(second.id, now = 0)
        s.pending = followPending(s.pending, rows, "working", now = 1_000) { true }
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.Returned(listOf("Run the tests")))
        assertEquals(listOf(second.id), s.pending.map { it.id })
        assertEquals("Run the tests", s.draft)
    }

    @Test
    fun aSendingBubbleWithTheSameTextStaysWhenTheQueuedOneComesBack() {
        val s = sent("Run the tests")
        val sending = s.sent("Run the tests", 0, rows, "working", now = 0)
        s.tookBack(ChatTakeBack.Returned(listOf("Run the tests")))
        assertEquals(listOf(sending.id), s.pending.map { it.id })
    }

    @Test
    fun aMessageQueuedSinceTheLastPollLosesItsBubbleToo() {
        val s = sent("First")
        s.typed(s.sent("Second", 0, rows, "working", now = 1_100).id, now = 1_200)
        s.tookBack(ChatTakeBack.Returned(listOf("First", "Second")))
        assertEquals(emptyList<Pending>(), s.pending)
        assertEquals("First\nSecond", s.draft)
    }

    @Test
    fun theButtonTurnsIntoTheSpinnerFromTheTapToTheAnswer() {
        val s = show(poll(queued = listOf("Then push it")), sent("Then push it"))
        // The button merges its contents, so the spinner's tag is only in the unmerged tree.
        fun count(n: SemanticsNode): Int =
            (if (n.config.getOrNull(SemanticsProperties.TestTag) == SPINNER_TAG) 1 else 0) + n.children.sumOf(::count)
        fun spinners() = windowRoots().flatMap(::composeRoots).sumOf { count(it.semanticsOwner.unmergedRootSemanticsNode) }
        assertEquals(0, spinners())
        assertTrue(s.takeBackStarted())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, spinners())
        assertEquals("TalkBack still names it", listOf("Take back"), buttons().single().descriptions())
        s.tookBack(ChatTakeBack.Refused(ChatTakeBackRefusal.NotOnScreen))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, spinners())
    }

    @Test
    fun theNoteShowsAboveTheMessageBox() {
        val s = sent("Then push it")
        s.takeBackStarted()
        s.tookBack(ChatTakeBack.AlreadyTaken)
        show(poll(queued = listOf("Then push it")), s)
        assertNotNull(nodeSaying("The agent already took it in"))
    }

    // ---- through the real route: off the main thread, into the phone's box

    private fun AgentRouteScenario.queuedAtTheDesk(answer: ChatTakeBack) {
        val chat = rig.ports.chat(rig.key)
        chat.current = chat.current.copy(status = "working", queued = listOf("Then push it"))
        chat.takeBackAnswer = answer
        val now = SystemClock.uptimeMillis()
        state.typed(state.sent("Then push it", 0, emptyList(), "working", now).id, now)
        show(chat = true)
        rig.await("the poll shows it queued") { state.pending.singleOrNull()?.queued == true }
        draw()
    }

    @Test
    fun theRouteTakesItBackOffTheMainThreadIntoTheBox() = AgentRouteScenario().use {
        it.queuedAtTheDesk(ChatTakeBack.Returned(listOf("Then push it")))
        it.edit("also check the tests")
        it.tap("Take back")
        it.rig.await("the take-back answered") { it.state.draft == "Then push it\nalso check the tests" }
        it.draw()
        assertEquals("Then push it\nalso check the tests", it.fieldText())
        assertTrue(it.state.pending.isEmpty())
        val chat = it.rig.ports.chat(it.rig.key)
        assertNotEquals("the hub call blocks: never on the main thread", Looper.getMainLooper().thread, chat.takeBacks.single())
    }

    @Test
    fun theRouteShowsTheNoteWhenTheAgentWasFaster() = AgentRouteScenario().use {
        it.queuedAtTheDesk(ChatTakeBack.AlreadyTaken)
        it.tap("Take back")
        it.rig.await("the note shows") { nodeSaying("The agent already took it in") != null }
        assertEquals("", it.state.draft)
    }

    @Test
    fun aRealTapOnTheBubbleTakesNothingBack() = AgentRouteScenario().use {
        it.queuedAtTheDesk(ChatTakeBack.Returned(listOf("Then push it")))
        val b = semanticsNodes().single { n -> "Then push it" in n.texts() }.boundsInWindow
        val down = SystemClock.uptimeMillis()
        it.touch(MotionEvent.ACTION_DOWN, b.center.x, b.center.y, down)
        it.touch(MotionEvent.ACTION_UP, b.center.x, b.center.y, down)
        it.rig.advance(500)
        Thread.sleep(200)
        it.rig.frames(4)
        assertTrue(it.rig.ports.chat(it.rig.key).takeBacks.isEmpty())
        assertEquals(1, it.state.pending.size)
        assertEquals("", it.state.draft)
    }

    // ---- an Up at the desk (sitting, 10 December): the message is in the agent's box

    private fun pull(serial: Int, text: String) = ChatPull(serial.toULong(), text)

    private fun ChatState.polled(pulls: List<ChatPull>, queue: List<String> = emptyList()) {
        pending = followPending(pending, rows, "working", now = 2_000, pulled = newPulls(pulls), queued = claudeQueued(queue))
    }

    private fun ChatState.shown() = pending.map { it.text to it.queued }

    @Test
    fun aMessagePulledBackAtTheDeskLeavesNoBubble() {
        val s = sent("First", "Second")
        s.polled(listOf(pull(1, "First")), queue = listOf("Second"))
        assertEquals(listOf("Second" to true), s.shown())
    }

    @Test
    fun aMessageQueuedAndPulledBetweenTwoPollsGoesToo() {
        // Else the phone finds its text in the desk box and presses Enter for it.
        val s = sent("First", queued = false)
        s.polled(listOf(pull(1, "First")))
        assertEquals(emptyList<Pair<String, Boolean>>(), s.shown())
        val box = listOf("────", "❯ First", "────")
        assertNull(s.enterAgain("claude", box, now = 5_000, canSend = true))
    }

    @Test
    fun aPullIsFollowedOnce() {
        val s = ChatState().apply { newPulls(listOf(pull(1, "Yes"))) }
        s.typed(s.sent("Yes", 0, rows, "working", now = 0).id, now = 0)
        s.polled(listOf(pull(1, "Yes")))
        assertEquals("sent after that pull", listOf("Yes" to false), s.shown())
        s.polled(listOf(pull(1, "Yes"), pull(2, "Yes")))
        assertEquals(emptyList<Pair<String, Boolean>>(), s.shown())
    }

    @Test
    fun ofTwoEqualMessagesPulledTheOneQueuedAgainStays() {
        val s = sent("Yes", "Yes")
        s.polled(listOf(pull(1, "Yes"), pull(2, "Yes")), queue = listOf("Yes"))
        assertEquals(listOf("Yes" to true), s.shown())
    }

    @Test
    fun aPullBeforeTheSendsReplyTakesTheMessageToo() {
        val s = ChatState()
        val p = s.sent("Then push it", 0, rows, "working", now = 0)
        s.polled(listOf(pull(1, "Then push it")))
        s.typed(p.id, now = 2_500)
        assertNull(s.enterAgain("claude", boxHolding, now = 9_000, canSend = true))
    }

    @Test
    fun noEnterGoesForAMessageOnceShownQueued() {
        // The Up came after the poll read the log: the screen already shows the text in the box.
        val s = sent("Then push it")
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
        s.polled(emptyList())
        assertNull(s.enterAgain("claude", boxHolding, now = 5_000, canSend = true))
    }

    @Test
    fun aPhotoWithoutTextGoesOnlyWithItsOwnPull() {
        val s = ChatState()
        s.typed(s.sent("", 1, rows, "working", now = 0).id, now = 0)
        s.polled(listOf(pull(1, "Yes")))
        assertEquals(1, s.pending.size)
        s.polled(listOf(pull(2, "/work/files/photo.jpg")))
        assertEquals(0, s.pending.size)
    }

    @Test
    fun aMessageTheAgentTookInKeepsItsBubbleUntilItsRow() {
        val s = sent("First")
        s.polled(emptyList())
        assertEquals(PendingState.Sending, s.pending.single().state(2_000))
    }
}
