package dev.kudde.android.ui.chat

import androidx.compose.ui.unit.dp
import dev.kudde.android.testing.KuddeTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.kudde_mobile.ChatCall
import uniffi.kudde_mobile.ChatRefusal
import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatWindow
import uniffi.kudde_mobile.UsageNote
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// The chat's own state: sheets follow their row by key, refusal and gauge
// texts (spec "The tool sheet shows each call", "Sending goes only to the
// agent whose log is shown", "A context gauge shows in the top bar", "Photos
// can be attached from the phone").
@RunWith(KuddeTestRunner::class)
class ChatStateTest {
    private fun call(title: String, done: Boolean = true, out: String = "") = ChatCall("Bash", title, title, out, done, false, emptyList())
    private fun tools(key: String, vararg calls: ChatCall) = ChatRow(key, "tools", "", "", emptyList(), calls.toList())

    @Test
    fun theDialogRefusalGoesWhenTheWaitingLineEnds() {
        // Seen on the test phone: after Dismiss the line went, but
        // "Answer the dialog in the terminal first" stayed under it.
        val s = ChatState()
        s.draft = "/usage"
        val out = s.send(emptyList(), "idle", now = 0)!!
        s.typed(out.pending.id, now = 5_000)
        s.draft = "hi"
        assertNull(s.send(emptyList(), "idle", now = 5_500))
        assertEquals(DIALOG_FIRST, s.refusal?.text)
        s.update(out.pending.id) { it.dismissWait() }
        assertNull("dismissed", s.refusal)
        assertEquals("the draft stays", "hi", s.draft)

        val r = ChatState()
        r.draft = "/usage"
        r.send(emptyList(), "idle", now = 0)!!
        r.draft = "hi"
        r.send(emptyList(), "idle", now = 3_500)
        assertEquals(DIALOG_FIRST, r.refusal?.text)
        r.pending = emptyList()
        assertNull("its row arrived", r.refusal)

        val other = ChatState()
        other.refusal = refusalOf(ChatRefusal.Exited)
        other.pending = emptyList()
        assertEquals("other refusals stay", refusalOf(ChatRefusal.Exited), other.refusal)
    }

    @Test
    fun oneToolOpensItsDetailAtOnce() {
        val s = ChatState()
        val one = tools("10:0", call("Run the tests"))
        s.openTools(one)
        assertEquals("10:0", s.sheet)
        assertEquals(0, s.detail)
        s.closeDetail(one.calls)
        assertNull("back from a lone call closes the sheet", s.sheet)
        val many = tools("20:0", call("a"), call("b"))
        s.openTools(many)
        assertNull(s.detail)
        s.detail = 1
        s.closeDetail(many.calls)
        assertEquals("back from one of several shows the list", "20:0", s.sheet)
        assertNull(s.detail)
    }

    @Test
    fun anOpenDetailFollowsItsRunningCallUntilItEnds() {
        // Spec scenario "A running command's detail": the sheet reads the row by key from each poll.
        val running = listOf(ChatRow("0:0", "said", "Testing.", "", emptyList(), emptyList()), tools("40:0", call("Run the tests", done = false)))
        assertEquals(false, sheetCalls(running, "40:0")!!.single().done)
        // Older rows read back in front and the call ended: the same key still finds it.
        val later = listOf(ChatRow("0:0", "user", "older", "", emptyList(), emptyList())) + running.dropLast(1) +
            tools("40:0", call("Run the tests", done = true, out = "ok"))
        assertEquals("ok", sheetCalls(later, "40:0")!!.single().output)
        assertNull("its row is gone (a new session)", sheetCalls(listOf(tools("0:0", call("x"))), "40:0"))
        assertNull(sheetCalls(later, null))
    }

    @Test
    fun aSentMessageIsShownAtOnceAndFollowsTheBottom() {
        val s = ChatState()
        s.stick = false
        s.refusal = Refusal("The agent has exited", false)
        val p = s.sent("Run the tests", 0, emptyList(), "idle", now = 5)
        assertEquals(listOf(p), s.pending)
        assertEquals(true, s.stick)
        assertNull(s.refusal)
        val q = s.sent("And push", 0, emptyList(), "idle", now = 6)
        assertEquals("each message its own id", 2, s.pending.map { it.id }.toSet().size)
        s.update(p.id) { it.typed(10) }
        assertEquals(10L, s.pending.first().typedAt)
        s.drop(p.id)
        assertEquals(listOf(q), s.pending)
    }

    @Test
    fun refusalsSayWhyAndOfferTheTerminalWhereItHelps() {
        assertEquals(Refusal("The agent is waiting for you in the terminal", true), refusalOf(ChatRefusal.Waiting))
        assertEquals(Refusal("The agent has exited", false), refusalOf(ChatRefusal.Exited))
        assertEquals(Refusal("This is a different session now", true), refusalOf(ChatRefusal.Changed))
        assertEquals(Refusal("Not connected", false), refusalOf(ChatRefusal.Failed("Not connected")))
    }

    @Test
    fun theGaugeDetailShowsCodexsShareAndClaudeCodesTokens() {
        // Spec scenarios "A Codex session" and "A Claude Code session"; the bar shows no text since
        // the ring (usage-gauge), so only the context's line remains.
        assertEquals("223k of 475k tokens", gaugeDetail(223_000u, 475_000u))
        assertEquals("283k tokens used", gaugeDetail(283_000u, null))
        assertEquals("rounded to the nearest thousand", "284k tokens used", gaugeDetail(283_600u, null))
        assertNull(gaugeDetail(null, null))
    }

    // Usage gauge, task 4.1 (spec "The usage sheet shows the context and the
    // plan limits", "Old limit readings are marked", "The gauge and the sheet
    // can be heard and reached").
    private val utc = ZoneId.of("UTC")
    private fun at(day: Int, h: Int, m: Int): Long = java.time.ZonedDateTime.of(2026, 12, day, h, m, 0, 0, utc).toEpochSecond()

    @Test
    fun theRingIsSpokenWithItsShareOrItsTokens() {
        assertEquals("Context, 47% used", gaugeSpoken(223_000u, 475_000u, 47u))
        assertEquals("Context, 283k tokens used", gaugeSpoken(283_000u, null, null))
        assertEquals("Context, 115% used", gaugeSpoken(230_000u, 200_000u, 115u))
        assertNull("nothing without tokens", gaugeSpoken(null, null, null))
        assertNull(gaugeSpoken(null, 475_000u, 47u))
    }

    @Test
    fun tokensReadInThousandsAndMillions() {
        assertEquals("900", tokens(900u))
        assertEquals("223k", tokens(223_000u))
        assertEquals("1M", tokens(1_000_000u))
        assertEquals("1.5M", tokens(1_500_000u))
        assertEquals("rounded to the nearest thousand", "284k", tokens(283_600u))
        assertEquals("never 1000k", "1M", tokens(999_700u))
        // Check 194: the step from plain counts to thousands, side by side.
        assertEquals("999", tokens(999u))
        assertEquals("1k", tokens(1_000u))
    }

    @Test
    fun windowsAreNamedFromTheirLength() {
        assertEquals("5 hours", windowName(300u))
        assertEquals("Week", windowName(10_080u))
        assertEquals("2 hours", windowName(120u))
        assertEquals("2 days", windowName(2_880u))
        assertEquals("Window", windowName(null))
        // Check 194: lengths that are not whole hours or days take the whole part.
        assertEquals("2 hours", windowName(150u))
        assertEquals("2 days", windowName(4_000u))
    }

    @Test
    fun oneHourAndOneDayAreSingular() {
        // The owner's wording (2 December): "1 hour" for 60 to 119 minutes, "1 day" for 1,440 to 2,879.
        assertEquals("1 hour", windowName(60u))
        assertEquals("1 hour", windowName(119u))
        assertEquals("2 hours", windowName(120u))
        assertEquals("1 day", windowName(1_440u))
        assertEquals("1 day", windowName(2_879u))
        assertEquals("2 days", windowName(2_880u))
        // The spoken row takes the sheet's name.
        val now = at(1, 9, 0)
        assertEquals("1 hour, 41% used, resets at 09:30", windowSpoken(ChatWindow(60u, 41.0, now + 1_800), usageWindowName(60u, null), now, utc, true, Locale.US))
        assertEquals("1 day · Turbo, 5% used", windowSpoken(ChatWindow(1_440u, 5.0, null), usageWindowName(1_440u, "Turbo"), now, utc, true, Locale.US))
    }

    @Test
    fun aResetReadsTodayOrWithItsDay() {
        val now = at(1, 9, 0) // a Tuesday
        assertEquals("Resets 15:00", resetLine(at(1, 15, 0), now, utc, true, Locale.US))
        assertEquals("Resets Tue 07:00", resetLine(at(8, 7, 0), now, utc, true, Locale.US))
        assertEquals("Resets 3:00 PM", resetLine(at(1, 15, 0), now, utc, false, Locale.US))
        assertEquals("Resets Tue 7:00 AM", resetLine(at(8, 7, 0), now, utc, false, Locale.US))
    }

    @Test
    fun anOldReadingIsMarkedAfterFifteenMinutes() {
        assertNull("14 minutes", asOfLine(at(1, 14, 2), at(1, 14, 16), utc, true, Locale.US))
        assertNull("exactly 15", asOfLine(at(1, 14, 2), at(1, 14, 17), utc, true, Locale.US))
        assertEquals("As of 14:02", asOfLine(at(1, 14, 2), at(1, 14, 18), utc, true, Locale.US))
        assertEquals("As of 2:02 PM", asOfLine(at(1, 14, 2), at(1, 15, 30), utc, false, Locale.US))
        assertEquals("another day", "As of Tue 14:02", asOfLine(at(1, 14, 2), at(2, 9, 0), utc, true, Locale.US))
    }

    // Check 194: a time that cannot be shown gives no line; the age is not taken by wrapping.
    @Test
    fun anUnshowableTimeGivesNoAsOfLine() {
        assertNull("now wraps", asOfLine(1, Long.MIN_VALUE, utc, true, Locale.US))
        assertNull("now unshowable", asOfLine(at(1, 14, 2), Long.MAX_VALUE, utc, true, Locale.US))
        assertNull("at unshowable", asOfLine(Long.MIN_VALUE, at(1, 14, 18), utc, true, Locale.US))
    }

    @Test
    fun aPassedResetSaysSoWithoutAShare() {
        assertEquals("Reset at 15:00, no reading since", resetPassedLine(at(1, 15, 0), utc, true, Locale.US))
        assertEquals("Reset at 3:00 PM, no reading since", resetPassedLine(at(1, 15, 0), utc, false, Locale.US))
    }

    @Test
    fun aWindowRowIsHeardAsOneLine() {
        val now = at(1, 9, 0)
        val w = ChatWindow(300u, 41.0, at(1, 15, 0))
        assertEquals("5 hours, 41% used, resets at 15:00", windowSpoken(w, "5 hours", now, utc, true, Locale.US))
        val later = ChatWindow(10_080u, 6.0, at(8, 7, 0))
        assertEquals("Week, 6% used, resets at Tue 07:00", windowSpoken(later, "Week", now, utc, true, Locale.US))
        val none = ChatWindow(300u, 41.4, null)
        assertEquals("no reset, no reset words", "5 hours, 41% used", windowSpoken(none, "5 hours", now, utc, true, Locale.US))
        val passed = ChatWindow(300u, 92.0, at(1, 15, 0))
        assertEquals("5 hours, reset at 15:00, no reading since", windowSpoken(passed, "5 hours", at(1, 15, 20), utc, true, Locale.US))
    }

    @Test
    fun aWindowShareIsRoundedToWholePercents() {
        assertEquals("41% used", windowShare(41.0))
        assertEquals("6% used", windowShare(6.0))
        assertEquals("42% used", windowShare(41.6))
    }

    private val tokyo = ZoneId.of("Asia/Tokyo")

    @Test
    fun timesFollowThePhonesZone() {
        // Tokyo is UTC+9: 09:00 UTC on Tue 1 Dec is 18:00 there.
        val now = at(1, 9, 0)
        assertEquals("still today in Tokyo", "Resets 23:00", resetLine(at(1, 14, 0), now, tokyo, true, Locale.US))
        assertEquals("tomorrow in Tokyo, though today in UTC", "Resets Wed 00:00", resetLine(at(1, 15, 0), now, tokyo, true, Locale.US))
        assertEquals("Resets Wed 12:00 AM", resetLine(at(1, 15, 0), now, tokyo, false, Locale.US))
        assertEquals("As of Tue 23:02", asOfLine(at(1, 14, 2), at(2, 9, 0), tokyo, true, Locale.US))
        assertEquals("As of 03:02", asOfLine(at(1, 18, 2), at(1, 19, 0), tokyo, true, Locale.US))
        assertEquals("Reset at 00:00, no reading since", resetPassedLine(at(1, 15, 0), tokyo, true, Locale.US))
    }

    /** The phone's short weekday name: CLDR and COMPAT data differ ("Mi." and "Mi"), so it is derived (check 194). */
    private fun day(d: DayOfWeek, locale: Locale) = d.getDisplayName(TextStyle.SHORT, locale)

    @Test
    fun weekdaysFollowThePhonesLocale() {
        val now = at(1, 9, 0)
        val de = Locale.GERMANY
        val nl = Locale("nl", "NL")
        val wed = DayOfWeek.WEDNESDAY
        val tue = DayOfWeek.TUESDAY
        assertEquals("Resets ${day(wed, de)} 07:00", resetLine(at(2, 7, 0), now, utc, true, de))
        assertEquals("Resets ${day(wed, nl)} 07:00", resetLine(at(2, 7, 0), now, utc, true, nl))
        assertEquals("As of ${day(tue, de)} 14:02", asOfLine(at(1, 14, 2), at(2, 9, 0), utc, true, de))
        assertEquals("As of ${day(tue, nl)} 23:02", asOfLine(at(1, 14, 2), at(2, 9, 0), tokyo, true, nl))
        assertEquals("5 hours, 41% used, resets at ${day(wed, de)} 07:00", windowSpoken(ChatWindow(300u, 41.0, at(2, 7, 0)), "5 hours", now, utc, true, de))
        assertEquals("Week, 6% used, resets at ${day(wed, nl)} 07:00", windowSpoken(ChatWindow(10_080u, 6.0, at(2, 7, 0)), "Week", now, utc, true, nl))
        assertTrue("not the English name", day(wed, de) != "Wed")
    }

    private val newYork = ZoneId.of("America/New_York")

    @Test
    fun anAsOfLineAndARowFollowAZoneBehindUtc() {
        // Check 194: New York is UTC-5 in December; 03:00 UTC on Wed 2 Dec is Tue 22:00 there.
        val now = at(2, 3, 0)
        assertEquals("As of 21:02", asOfLine(at(2, 2, 2), now, newYork, true, Locale.US))
        assertEquals("As of Mon 23:02", asOfLine(at(1, 4, 2), now, newYork, true, Locale.US))
        assertEquals("5 hours, 41% used, resets at 23:00", windowSpoken(ChatWindow(300u, 41.0, at(2, 4, 0)), "5 hours", now, newYork, true, Locale.US))
        assertEquals("Week, 6% used, resets at Wed 07:00", windowSpoken(ChatWindow(10_080u, 6.0, at(2, 12, 0)), "Week", now, newYork, true, Locale.US))
        assertEquals("5 hours, reset at 21:00, no reading since", windowSpoken(ChatWindow(300u, 92.0, at(2, 2, 0)), "5 hours", now, newYork, true, Locale.US))
        assertEquals("in Tokyo", "5 hours, 41% used, resets at 13:00", windowSpoken(ChatWindow(300u, 41.0, at(2, 4, 0)), "5 hours", now, tokyo, true, Locale.US))
    }

    @Test
    fun theTwelveHourMarkFollowsThePhonesLocale() {
        // Check 194: the AM/PM mark is the locale's own, never a fixed "PM".
        val ko = Locale.KOREA
        val pm = DateTimeFormatter.ofPattern("a", ko).format(LocalTime.of(15, 0))
        assertTrue("a mark of its own", pm != "PM")
        val now = at(1, 9, 0)
        assertEquals("Resets 3:00 $pm", resetLine(at(1, 15, 0), now, utc, false, ko))
        assertEquals("As of 3:00 $pm", asOfLine(at(1, 15, 0), at(1, 16, 0), utc, false, ko))
        assertEquals("5 hours, 41% used, resets at 3:00 $pm", windowSpoken(ChatWindow(300u, 41.0, at(1, 15, 0)), "5 hours", now, utc, false, ko))
    }

    @Test
    fun aReadingIsMarkedFromOneSecondPastFifteenMinutes() {
        val read = at(1, 14, 2)
        assertNull("exactly 15:00 old", asOfLine(read, read + 15 * 60, utc, true, Locale.US))
        assertEquals("15:01 old", "As of 14:02", asOfLine(read, read + 15 * 60 + 1, utc, true, Locale.US))
    }

    @Test
    fun aResetAtNowHasPassedAndOneSecondLaterHasNot() {
        val now = at(1, 9, 0)
        val w = { reset: Long -> ChatWindow(300u, 41.0, reset) }
        assertEquals("5 hours, reset at 09:00, no reading since", windowSpoken(w(now), "5 hours", now, utc, true, Locale.US))
        assertEquals("5 hours, 41% used, resets at 09:00", windowSpoken(w(now + 1), "5 hours", now, utc, true, Locale.US))
    }

    @Test
    fun tokenCutoffsAndTenthsRoundHalfUp() {
        assertEquals("999k", tokens(999_499u))
        assertEquals("1M", tokens(999_500u))
        assertEquals("1M", tokens(1_049_999u))
        assertEquals("1.1M", tokens(1_050_000u))
        assertEquals("1.4M", tokens(1_449_999u))
        assertEquals("1.5M", tokens(1_450_000u))
    }

    @Test
    fun aHalfPercentRoundsUp() {
        assertEquals("13% used", windowShare(12.5))
        assertEquals("12% used", windowShare(11.5))
        assertEquals("0% used", windowShare(0.4))
    }

    @Test
    fun theRingIsSpokenInTokensUnlessBothWindowAndShareAreKnown() {
        assertEquals("Context, 283k tokens used", gaugeSpoken(283_000u, 475_000u, null))
        assertEquals("Context, 223k tokens used", gaugeSpoken(223_000u, null, 47u))
    }

    @Test
    fun aWindowRowIsHeardInTwelveHourForm() {
        val now = at(1, 9, 0)
        assertEquals("5 hours, 41% used, resets at 3:00 PM", windowSpoken(ChatWindow(300u, 41.0, at(1, 15, 0)), "5 hours", now, utc, false, Locale.US))
        assertEquals("Week, 6% used, resets at Tue 7:00 AM", windowSpoken(ChatWindow(10_080u, 6.0, at(8, 7, 0)), "Week", now, utc, false, Locale.US))
        assertEquals("5 hours, reset at 3:00 PM, no reading since", windowSpoken(ChatWindow(300u, 92.0, at(1, 15, 0)), "5 hours", at(1, 15, 20), utc, false, Locale.US))
    }

    @Test
    fun aResetJavaTimeCannotHoldIsLeftOut() {
        // A Codex log can carry any i64 as resets_at.
        val now = at(1, 9, 0)
        for (bad in listOf(Long.MAX_VALUE, Long.MIN_VALUE)) {
            assertNull("resetLine $bad", resetLine(bad, now, utc, true, Locale.US))
            assertNull("resetPassedLine $bad", resetPassedLine(bad, utc, true, Locale.US))
            assertNull("asOfLine $bad", asOfLine(bad, now, utc, true, Locale.US))
            assertEquals("windowSpoken $bad", "5 hours, 41% used", windowSpoken(ChatWindow(300u, 41.0, bad), "5 hours", now, utc, true, Locale.US))
        }
    }

    @Test
    fun eachUsageNoteHasItsText() {
        assertEquals("Codex has not reported its limits yet.", usageNoteText(UsageNote.CODEX_NOT_YET))
        assertEquals(
            "Claude Code shares its limits only with its status line. Run kudde-push usage on at the machine to see them here.",
            usageNoteText(UsageNote.SENSOR_OFF),
        )
        assertEquals("This Claude Code does not report its limits to its status line.", usageNoteText(UsageNote.SENSOR_NO_LIMITS))
        assertEquals(
            "No reading yet. It comes when Claude Code draws its status line, unless this project sets its own.",
            usageNoteText(UsageNote.SENSOR_NO_READING),
        )
    }

    @Test
    fun uploadsAreScaledOnlyWhenLarge() {
        assertEquals(null, uploadLongEdge(1080, 1920, 900_000))
        assertEquals(2000, uploadLongEdge(4000, 3000, 2_000_000))
        assertEquals("too many bytes: re-encoded at its own size", 1600, uploadLongEdge(1600, 1200, 5_000_000))
    }

    @Test
    fun thumbnailsKeepTheirShapeWithinLimits() {
        assertEquals(112.dp, thumbWidth(1000, 1000))
        assertEquals("a tall phone screenshot is clamped", 72.dp, thumbWidth(1080, 2340))
        assertEquals(168.dp, thumbWidth(1200, 800))
        assertEquals(240.dp, thumbWidth(4000, 500))
    }

    @Test
    fun cameraPhotosAreTurnedUprightBeforeSending() {
        // Mirror first (left to right), then turn clockwise.
        assertEquals(ExifTurn(0f, false), exifTurn(android.media.ExifInterface.ORIENTATION_NORMAL))
        assertEquals(ExifTurn(0f, false), exifTurn(android.media.ExifInterface.ORIENTATION_UNDEFINED))
        assertEquals(ExifTurn(90f, false), exifTurn(android.media.ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(ExifTurn(180f, false), exifTurn(android.media.ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(ExifTurn(270f, false), exifTurn(android.media.ExifInterface.ORIENTATION_ROTATE_270))
        assertTrue(exifTurn(android.media.ExifInterface.ORIENTATION_NORMAL).none)
    }

    @Test
    fun mirroredPhotosAreTurnedUprightToo() {
        assertEquals(ExifTurn(0f, true), exifTurn(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(ExifTurn(180f, true), exifTurn(android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL))
        // Transpose (5): mirrored, then a quarter turn back, so (x, y) lands on (y, x).
        assertEquals(ExifTurn(270f, true), exifTurn(android.media.ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(ExifTurn(90f, true), exifTurn(android.media.ExifInterface.ORIENTATION_TRANSVERSE))
        assertFalse(exifTurn(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL).none)
    }

    @Test
    fun attachedPhotosGetDistinctNames() {
        assertEquals(4, List(4) { photoName(stamp = 4242L, index = it, ext = "jpg") }.toSet().size)
    }

    // Issue #22: a picked file is read only up to a limit, so a huge one (or a
    // provider that never stops) cannot fill the app's memory.
    @Test
    fun aPickedFileIsReadUpToALimit() {
        val small = ByteArray(10) { it.toByte() }
        assertTrue(small.contentEquals(readAtMost(java.io.ByteArrayInputStream(small), 10)))
        assertNull(readAtMost(java.io.ByteArrayInputStream(ByteArray(11)), 10))
        val endless = object : java.io.InputStream() {
            var read = 0L
            override fun read(): Int { read++; return 0 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { read += len; return len }
        }
        assertNull(readAtMost(endless, 1000))
        assertTrue("read ${endless.read} bytes", endless.read <= 1000 + 8192)
    }

    // compose-shortcuts, "Text keys show above the message box": a tap on a text key
    // adds its text at the end of the draft, with one space before it when the draft
    // is not empty and does not end in a space or a line break.
    @Test
    fun aTextKeyIntoAnEmptyDraftIsTheTextAlone() {
        val s = ChatState()
        s.addText("/clear")
        assertEquals("/clear", s.draft)
    }

    @Test
    fun aTextKeyAfterALetterOrPunctuationGetsOneSpace() {
        val s = ChatState()
        s.draft = "Looks good,"
        s.addText("commit this")
        assertEquals("Looks good, commit this", s.draft)
        val t = ChatState()
        t.draft = "Run"
        t.addText("the tests")
        assertEquals("Run the tests", t.draft)
    }

    @Test
    fun aTextKeyAfterASpaceOrALineBreakGetsNoSpace() {
        val s = ChatState()
        s.draft = "Please "
        s.addText("run the tests")
        assertEquals("Please run the tests", s.draft)
        val t = ChatState()
        t.draft = "First line\n"
        t.addText("yes")
        assertEquals("First line\nyes", t.draft)
        // Any whitespace at the end counts like a space (report 111): a tab gets no space added.
        val u = ChatState()
        u.draft = "draft\t"
        u.addText("/clear")
        assertEquals("draft\t/clear", u.draft)
    }

    @Test
    fun aSlashTextAfterOtherWordsIsAddedAsItIs() {
        val s = ChatState()
        s.draft = "and then"
        s.addText("/compact")
        assertEquals("and then /compact", s.draft)
    }

    @Test
    fun aTextKeyAddsNoEnterAndSendsNothing() {
        // The key's own "Press Enter after" is not the chat's business: the text goes in as it is.
        val s = ChatState()
        s.draft = "ok"
        s.addText("yes, go ahead")
        assertEquals("ok yes, go ahead", s.draft)
        assertFalse(s.draft.contains('\n') || s.draft.contains('\r'))
        assertTrue("nothing was sent", s.pending.isEmpty())
        assertNull(s.refusal)
    }

    @Test
    fun whileASendIsRefusedATextKeyStillAddsAndTheSendStaysRefused() {
        val s = ChatState()
        s.draft = "/usage"
        val usage = s.send(emptyList(), "idle", now = 0)!!
        s.typed(usage.pending.id, now = 0)
        s.draft = "hi"
        assertNull(s.send(emptyList(), "idle", now = WAIT_MS))
        assertEquals(DIALOG_FIRST, s.refusal?.text)
        s.addText("/clear")
        assertEquals("hi /clear", s.draft)
        assertEquals("the refusal stays", DIALOG_FIRST, s.refusal?.text)
        assertEquals(1, s.pending.size)
        assertNull("a send is still refused", s.send(emptyList(), "idle", now = WAIT_MS + 1))
        assertEquals("hi /clear", s.draft)
    }

    @Test
    fun aTextKeyChangesOnlyItsOwnTerminalsDraft() {
        val states = ChatStates()
        val first = states.open(dev.kudde.android.ui.agents.AgentKey("workstation", "t1"))
        val second = states.open(dev.kudde.android.ui.agents.AgentKey("workstation", "t2"))
        second.draft = "other"
        first.addText("/clear")
        assertEquals("/clear", first.draft)
        assertEquals("other", second.draft)
    }
}
