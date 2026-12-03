package dev.kudde.android.ui.chat

import dev.kudde.android.R
import dev.kudde.android.ui.chat.SentFixtures.archive
import dev.kudde.android.ui.chat.SentFixtures.clip
import dev.kudde.android.ui.chat.SentFixtures.file
import dev.kudde.android.ui.chat.SentFixtures.files
import dev.kudde.android.ui.chat.SentFixtures.notes
import dev.kudde.android.ui.chat.SentFixtures.page
import dev.kudde.android.ui.chat.SentFixtures.refused
import dev.kudde.android.ui.chat.SentFixtures.report
import dev.kudde.android.ui.chat.SentFixtures.second
import dev.kudde.android.ui.chat.SentFixtures.shot
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uniffi.kudde_mobile.ChatFileFetch

// sent-files 2.3, the parts apart from drawing: how a file is drawn per kind
// and display, what a tap does, the texts a row reads and the sizes it shows
// (chat-view delta "Files the agent sends show in the chat" and after).
class SentFilesTest {
    // --- sizes: "clip.mp4, 4.8 MB" ---

    @Test
    fun sizesReadAsThePhoneShowsThem() {
        assertEquals("4.8 MB", sizeText(4_800_000))
        assertEquals("20 MB", sizeText(20_000_000))
        assertEquals("312 KB", sizeText(312_000))
        assertEquals("2.4 KB", sizeText(2_400))
        assertEquals("999 B", sizeText(999))
        assertEquals("0 B", sizeText(0))
        assertEquals("rounding up never shows 1000 of a unit", "1.0 MB", sizeText(999_950))
        assertEquals("30 MB", sizeText(30_100_000))
        assertEquals("1.2 GB", sizeText(1_200_000_000))
    }

    @Test
    fun aTileOrRowShowsItsNameAndSize() {
        assertEquals("clip.mp4, 4.8 MB", fileLabel(clip))
        assertEquals("an older log without a size: the name alone", "clip.mp4", fileLabel(clip.copy(size = null)))
    }

    // --- how a file is drawn ---

    @Test
    fun renderedFilesAreThumbnailsTilesAndRows() {
        val idle = SentState.Idle
        assertEquals(Look.Thumb, lookOf(shot, "render", idle))
        assertEquals(Look.Tile, lookOf(clip, "render", idle))
        assertEquals(Look.Row, lookOf(notes, "render", idle))
        assertEquals(Look.Row, lookOf(report, "render", idle))
        assertEquals("HTML is a file row like any other", Look.Row, lookOf(page, "render", idle))
    }

    @Test
    fun anOlderLogWithoutDisplayDrawsAsRender() {
        assertEquals(Look.Thumb, lookOf(shot, "", SentState.Idle))
        assertEquals(Look.Tile, lookOf(clip, "", SentState.Idle))
        assertEquals("an unknown value too", Look.Thumb, lookOf(shot, "gallery", SentState.Idle))
    }

    @Test
    fun attachedFilesAreAllRows() {
        for (f in listOf(shot, clip, notes, report)) assertEquals(f.name, Look.Row, lookOf(f, "attach", SentState.Idle))
    }

    @Test
    fun aFileNotDeliveredGoneOrChangedIsARow() {
        assertEquals(Look.Row, lookOf(shot.copy(delivered = false), "render", SentState.Idle))
        assertEquals(Look.Row, lookOf(shot, "render", SentState.Gone))
        assertEquals(Look.Row, lookOf(clip, "render", SentState.Changed))
        assertEquals("a fetch on its way keeps the tile", Look.Tile, lookOf(clip, "render", SentState.Fetching(1, 2)))
    }

    // --- what a tap does follows the type, not display ---

    @Test
    fun aTapFollowsTheFilesType() {
        assertEquals(Tap.Viewer, tapOf(shot))
        assertEquals(Tap.Player, tapOf(clip))
        assertEquals(Tap.Markdown, tapOf(notes))
        assertEquals(Tap.OpenWith, tapOf(report))
        assertEquals(Tap.OpenWith, tapOf(page))
        assertEquals(Tap.OpenWith, tapOf(archive))
        assertEquals("not delivered: nothing", Tap.None, tapOf(refused))
    }

    @Test
    fun markdownOverOneMegabyteOpensWithAnotherApp() {
        assertEquals(Tap.Markdown, tapOf(notes.copy(size = 1_000_000uL)))
        assertEquals(Tap.OpenWith, tapOf(notes.copy(size = 1_000_001uL)))
        assertEquals("size unknown: read in the app, checked once fetched", Tap.Markdown, tapOf(notes.copy(size = null)))
        assertEquals(true, markdownFits(1_000_000))
        assertEquals(false, markdownFits(1_000_001))
    }

    // --- the texts a row reads ---

    @Test
    fun aRowReadsWhyItCannotBeOpened() {
        assertEquals(R.string.sent_not_delivered, stateText(refused, SentState.Idle))
        assertEquals(R.string.sent_gone, stateText(report, SentState.Gone))
        assertEquals(R.string.sent_changed, stateText(report, SentState.Changed))
        assertNull("idle, or after a failed fetch: nothing (a tap tries again)", stateText(report, SentState.Idle))
        assertNull(stateText(report, SentState.Fetching(1, 2)))
    }

    @Test
    fun overThirtyMegabytesAtFetchTimeReadsAsChangedOrNotDelivered() {
        // A delivered file was under Claude Code's limit when sent: over it now, it changed.
        assertEquals(R.string.sent_changed, stateText(report, SentState.TooLarge))
        // No logged size (an older log): Claude Code could not have delivered it.
        assertEquals(R.string.sent_not_delivered, stateText(report.copy(size = null), SentState.TooLarge))
    }

    @Test
    fun theSaveDialogGetsTheMediaTypeOrOctetStream() {
        assertEquals("video/mp4", mediaTypeOf(clip))
        assertEquals("application/octet-stream", mediaTypeOf(file("app.apk", "other", mediaType = null)))
        assertEquals("application/octet-stream", mediaTypeOf(file("x.bin", "other", mediaType = "")))
    }

    // --- the viewer swipes across the item's images ---

    @Test
    fun theViewerSwipesAcrossTheItemsImages() {
        val row = files("40:0", "Before and after", shot, clip, second, refused)
        assertEquals(listOf(sentKey(shot), sentKey(second)), imageKeys(row))
        assertEquals(sentKey(second), stepImage(viewerImages(listOf(row), Viewer("40:0", sentKey(shot))), sentKey(shot), +1))
        val attached = files("41:0", "", shot, second, display = "attach")
        assertEquals("attached images swipe too", listOf(sentKey(shot), sentKey(second)), imageKeys(attached))
    }

    @Test
    fun aSentImageKeyFindsItsFile() {
        val rows = listOf(files("40:0", "", shot, clip), files("50:0", "", report))
        assertEquals(shot, sentFileOf(rows, sentKey(shot)))
        assertEquals(report, sentFileOf(rows, sentKey(report)))
        assertNull(sentFileOf(rows, "log:s:100:0"))
    }

    // --- a thumbnail comes through the same fetch and cache ---

    @Test
    fun aThumbnailIsFetchedIntoTheCacheAndAGoneOneBecomesItsRow() {
        val cached = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        val states = SentFileStates()
        var answer: ChatFileFetch = ChatFileFetch.Ready(cached.path)
        val sent = SentFiles({ _, _ -> answer })
        assertArrayEquals(byteArrayOf(1, 2, 3), sent.imageBytes(shot, states))
        assertEquals(SentState.Idle, states.of(shot))
        answer = ChatFileFetch.Gone
        assertNull(sent.imageBytes(shot, states))
        assertEquals(SentState.Gone, states.of(shot))
        assertEquals(Look.Row, lookOf(shot, "render", states.of(shot)))
    }

    @Test
    fun aFileNotDeliveredIsNeverFetched() {
        var asked = 0
        val sent = SentFiles({ _, _ -> asked++; ChatFileFetch.Failed })
        assertNull(sent.imageBytes(shot.copy(delivered = false), SentFileStates()))
        assertEquals(0, asked)
    }
}
