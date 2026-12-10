package dev.kudde.android.ui.chat

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.click
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.ui.agents.ProgramIcon
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TerminalHeader
import dev.kudde.android.ui.terminal.TitleBarMenuPanel
import dev.kudde.android.ui.terminal.TitleBarMenuState
import dev.kudde.android.ui.theme.KuddeTheme
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSession
import uniffi.kudde_mobile.ChatSessions

// Switching an agent's session from the chat (session-switch, spec "An
// agent's session can be switched from the chat"): the menu item, enabled
// only while the agent waits; the sheet's rows, its empty and failed texts;
// the draft left alone.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ChatSessionsTest {
    private val rows = listOf(ChatRow("10:0", "said", "Done.", "", emptyList(), emptyList()))

    private fun poll(
        status: String = "idle",
        agent: String = "claude",
        found: ChatFound = ChatFound.FOUND,
        exited: Boolean = false,
        queued: List<String> = emptyList(),
    ) = ChatPoll(
        found = found, answered = true, agent = agent, title = "Upload retry", version = "2.1.335", status = status,
        health = ChatHealth.Ok, problem = "", exited = exited, canSend = !exited, cut = false, rows = rows,
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = queued, timings = "",
    )

    private fun session(id: String, title: String = "", first: String = "", modified: ULong = 1_800_000_000u) =
        ChatSession(id, title, first, modified)

    // ---- when the item can be picked

    @Test
    fun theItemCanBePickedOnlyWhileTheAgentWaits() {
        assertTrue(switchEnabled(poll("idle"), emptyList(), now = 0))
        assertTrue(switchEnabled(poll("done"), emptyList(), now = 0))
        assertFalse(switchEnabled(poll("working"), emptyList(), now = 0))
    }

    @Test
    fun aQueuedMessageKeepsTheItemDimmed() {
        assertFalse("Claude Code holds one queued", switchEnabled(poll("idle", queued = listOf("Then push it")), emptyList(), now = 0))
        val s = ChatState()
        s.draft = "Run the tests"
        val out = s.send(rows, "idle", now = 1_000)!!
        assertFalse("a message on its way", switchEnabled(poll("idle"), s.pending, now = 1_100))
        s.update(out.pending.id) { it.typed(1_200).copy(queued = true) }
        assertFalse("a message shown queued", switchEnabled(poll("idle"), s.pending, now = 1_300))
        s.update(out.pending.id) { it.copy(queued = false) }
        assertTrue("one that never arrived waits for nobody", switchEnabled(poll("idle"), s.pending, now = 1_200 + ARRIVE_MS))
    }

    @Test
    fun theItemIsOfferedForAShownLogOfEitherAgent() {
        assertTrue(switchOffered(poll(agent = "claude")))
        assertTrue("Codex takes /resume <id> inline (task 1.2)", switchOffered(poll(agent = "codex")))
        assertFalse("no log before the first message", switchOffered(poll(found = ChatFound.EMPTY)))
        assertFalse(switchOffered(poll(found = ChatFound.MISSED)))
        assertFalse(switchOffered(poll(exited = true, found = ChatFound.NONE)))
        assertFalse(switchOffered(null))
    }

    @Test
    fun theMenuItemReadsSwitchSessionAndSaysWhenItWaits() {
        var opened = 0
        val ready = switchMenuItem(poll("idle"), emptyList(), now = 0) { opened++ }!!
        assertEquals("Switch session", ready.label)
        assertTrue(ready.enabled)
        assertNull(ready.note)
        val busy = switchMenuItem(poll("working"), emptyList(), now = 0) { opened++ }!!
        assertFalse(busy.enabled)
        assertEquals("When the agent is not working", busy.note)
        assertNull(switchMenuItem(poll(found = ChatFound.EMPTY), emptyList(), now = 0) { opened++ })
    }

    // ---- the rows

    @Test
    fun aRowShowsItsTitleElseItsFirstMessageElseUntitled() {
        assertEquals("upload retry", sessionLabel(session("a", title = "upload retry", first = "Fix the upload retry")))
        assertEquals("Fix the upload retry and its test", sessionLabel(session("a", first = "Fix the upload retry\nand  its test")))
        assertEquals("Untitled session", sessionLabel(session("a")))
        assertEquals("Untitled session", sessionLabel(session("a", title = "  ", first = " ")))
    }

    @Test
    fun whenARowWasLastWritten() {
        val zone = ZoneOffset.UTC
        val now = LocalDateTime.of(2026, 12, 3, 16, 40).toInstant(zone).toEpochMilli()
        fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).toEpochSecond(zone).toULong()
        assertEquals("14:02", sessionWhen(at(2026, 12, 3, 14, 2), now, zone))
        assertEquals("00:05", sessionWhen(at(2026, 12, 3, 0, 5), now, zone))
        assertEquals("Yesterday", sessionWhen(at(2026, 12, 2, 23, 59), now, zone))
        assertEquals("28 Nov", sessionWhen(at(2026, 11, 28, 9, 0), now, zone))
        assertEquals("28 Nov 2025", sessionWhen(at(2025, 11, 28, 9, 0), now, zone))
    }

    @Test
    fun anOutOfRangeSessionTimeHasNoDate() {
        assertEquals("", sessionWhen(ULong.MAX_VALUE / 2u, 0, ZoneOffset.UTC))
        assertEquals("", sessionWhen(ULong.MAX_VALUE, 0, ZoneOffset.UTC))
    }

    @Test
    fun aDisconnectedPollDoesNotOfferSessionSwitch() {
        val disconnected = poll("idle").copy(status = "", canSend = false, connected = false)
        assertFalse(switchOffered(disconnected))
    }

    @Test
    fun theDayFollowsThePhonesZone() {
        // 23:30 UTC on 2 December is 00:30 on 3 December in Amsterdam: today there.
        val now = LocalDateTime.of(2026, 12, 3, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val late = LocalDateTime.of(2026, 12, 2, 23, 30).toEpochSecond(ZoneOffset.UTC).toULong()
        assertEquals("00:30", sessionWhen(late, now, ZoneId.of("Europe/Amsterdam")))
        assertEquals("Yesterday", sessionWhen(late, now, ZoneOffset.UTC))
    }

    @Test
    fun theSheetTakesOnlyTheListItAskedFor() {
        val sheet = SessionSheet()
        val first = sheet.show(nowMs = 1_000)
        sheet.close()
        val second = sheet.show(nowMs = 2_000)
        assertFalse(sheet.took(first, ChatSessions.Listed(listOf(session("old")))))
        assertNull("still loading", sheet.listed)
        assertTrue(sheet.took(second, ChatSessions.Listed(emptyList())))
        assertEquals(ChatSessions.Listed(emptyList()), sheet.listed)
        sheet.close()
        assertFalse("closed meanwhile", sheet.took(second, ChatSessions.Listed(emptyList())))
    }

    // ---- on screen

    private val header = TerminalHeader("upload retry", ProgramIcon.Claude, "website · workstation")
    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val noImages = object : ChatImageSource {
        override fun cached(key: String) = null
        override suspend fun load(key: String) = null
    }
    private var controller: ActivityController<ComponentActivity>? = null
    private var listAsked = 0
    private val picked = mutableListOf<String>()

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun show(p: ChatPoll, state: ChatState = ChatState()): ChatState {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent {
            KuddeTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(
                        header, actions, p, state, noImages, { 0L },
                        onTerminal = {}, onPick = {}, onSend = {}, animate = false,
                        menuState = TitleBarMenuState(),
                        onSessions = { listAsked++ },
                        onSwitchSession = { session, _ -> picked += session.id },
                    )
                }
            }
        }
        idle()
        return state
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * The menu's panel as the open menu draws it, with the item the chat screen builds. Not the
     * open menu itself: its popup never lets a bare activity's looper go idle (any item, the
     * existing Changes one included), so the panel is shown directly, as the screenshot test does.
     */
    private fun showMenu(p: ChatPoll) {
        val c = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = c
        c.get().setContent {
            KuddeTheme(dark = true) {
                TitleBarMenuPanel(listOfNotNull(switchMenuItem(p, emptyList(), now = 0) { listAsked++ })) { it.onClick() }
            }
        }
        idle()
    }

    private fun node(text: String): SemanticsNode? =
        semanticsNodes().firstOrNull { text in it.descriptions() || it.texts().any { t -> t == text } }

    private fun disabled(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Disabled) != null

    @Test
    fun theMenuOffersSwitchSessionWhileTheAgentWaits() {
        showMenu(poll("idle"))
        val item = node("Switch session")
        assertNotNull(item)
        assertFalse(disabled(item!!))
        assertTrue(item.click())
        idle()
        assertEquals(1, listAsked)
    }

    @Test
    fun whileTheAgentWorksTheItemIsDimmedAndSaysWhen() {
        showMenu(poll("working"))
        val item = node("Switch session")
        assertNotNull(item)
        assertTrue("dimmed: TalkBack says it is unavailable", disabled(item!!))
        assertTrue("its note is read with it", "When the agent is not working" in item.texts())
        item.click()
        idle()
        assertEquals("a tap does nothing", 0, listAsked)
    }

    @Test
    fun theSheetListsTheSessionsAndAPickSwitches() {
        val state = ChatState()
        state.draft = "Half a thought"
        val token = state.sessions.show(nowMs = 0)
        state.sessions.took(token, ChatSessions.Listed(listOf(
            session("bbbbbbbb-3333-4333-8333-333333333333", title = "upload retry"),
            session("cccccccc-4444-4444-8444-444444444444", first = "Draft the pricing page"),
            session("dddddddd-5555-4555-8555-555555555555"),
        )))
        show(poll("idle"), state)
        assertNotNull(node("Sessions in this folder"))
        assertNotNull(node("upload retry"))
        assertNotNull(node("Draft the pricing page"))
        assertNotNull(node("Untitled session"))
        val row = semanticsNodes().first { "Draft the pricing page" in it.texts() && it.clickable() }
        assertTrue(row.click())
        idle()
        assertEquals(listOf("cccccccc-4444-4444-8444-444444444444"), picked)
        assertFalse("the sheet closes on a pick", state.sessions.open)
        assertEquals("the draft stays in the box", "Half a thought", state.draft)
    }

    @Test
    fun anEmptyFolderSaysSo() {
        val state = ChatState()
        state.sessions.took(state.sessions.show(nowMs = 0), ChatSessions.Listed(emptyList()))
        show(poll("idle"), state)
        assertNotNull(node("No other sessions in this folder"))
    }

    @Test
    fun aListThatCouldNotBeReadSaysWhy() {
        val state = ChatState()
        state.sessions.took(state.sessions.show(nowMs = 0), ChatSessions.Failed("the output was cut"))
        show(poll("idle"), state)
        assertNotNull(node("Could not read the sessions: the output was cut"))
    }

    @Test
    fun theSheetClosesFromItsCloseButton() {
        val state = ChatState()
        state.sessions.took(state.sessions.show(nowMs = 0), ChatSessions.Listed(emptyList()))
        show(poll("idle"), state)
        val close = semanticsNodes().first { "Close" in it.descriptions() }
        assertTrue(close.click())
        idle()
        assertFalse(state.sessions.open)
        assertNull(node("Sessions in this folder"))
    }
}
