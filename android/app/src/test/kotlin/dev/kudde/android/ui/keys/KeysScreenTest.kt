package dev.kudde.android.ui.keys

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.PopupSafeClock
import dev.kudde.android.testing.click
import dev.kudde.android.testing.composeRoots
import dev.kudde.android.testing.windowRoots
import dev.kudde.android.testing.clickable
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.role
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.testing.texts
import dev.kudde.android.testing.unmergedSemanticsNodes
import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.chat.ChatTextKeysSetting
import dev.kudde.android.ui.terminal.FakeTerminalView
import dev.kudde.android.ui.terminal.TerminalSession
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The Keys screen (key-bar spec, "A Keys screen arranges the bar" and "Reset
// brings back the standard bar"; design D6; task 5.3), driven as a person and
// a screen reader drive it: drags injected on a handle, taps on the menu
// button, the rows' accessibility actions, the add lists and the dialogs. What
// is kept is read back through a fresh KeyBarSetting on the same preferences.
// The class runs under PopupSafeClock with frames stepped by BoundedFrames: the
// key menu is a Popup, which never lets a free-running frame end here.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h2400dp-xhdpi")
class KeysScreenTest {
    @Suppress("unused")
    private val clock = PopupSafeClock.paused()
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("keys-screen-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    private var rig: Rig? = null

    @After
    fun close() {
        rig?.close()
    }

    private val res get() = app.resources
    private val dp get() = res.displayMetrics.density

    /** The screen on a stored [bar], fed and stored through a KeyBarSetting as KeysRoute does. */
    private inner class Rig(bar: KeyBar, fontScale: Float = 1f, val state: KeysScreenState = KeysScreenState()) {
        val setting = KeyBarSetting(prefs).also { it.save(bar) }
        val chatKeys = ChatTextKeysSetting(prefs)
        val announced = mutableListOf<String>()
        /** Runs as each announcement is made, before the test looks again. */
        var onAnnounce: (String) -> Unit = {}
        val notices = mutableListOf<String>()
        val list = LazyListState()
        var backs = 0
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity: ComponentActivity = controller.get()
        private var began = 0L

        init {
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    KuddeTheme(dark = true) {
                        val stored by setting.bar.collectAsState()
                        val showInChat by chatKeys.on.collectAsState()
                        KeysScreen(
                            stored, setting::save, { backs++ }, state = state, listState = list,
                            announce = { announced += it; onAnnounce(it) }, notify = { notices += it },
                            chatKeys = showInChat, onChatKeys = chatKeys::set,
                        )
                    }
                }
            }
            idle()
        }

        fun idle() = BoundedFrames.settle(minFrames = 3)

        /** Scrolls the list to its end, where the keys to add are. */
        fun toEnd() {
            list.dispatchRawDelta(100_000f)
            idle()
        }

        /** What a restart would read. */
        fun stored(): KeyBar = KeyBarSetting(prefs).bar.value

        fun nodes(): List<SemanticsNode> = semanticsNodes()

        fun tagged(tag: String): SemanticsNode =
            unmergedSemanticsNodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

        /** The key row a screen reader lands on for [id], by its spoken place. */
        fun row(id: String): SemanticsNode {
            val name = keyName(id, setting.bar.value, res)
            return nodes().single { node -> node.descriptions().singleOrNull()?.startsWith("$name. Row ") == true }
        }

        fun touch(action: Int, x: Float, y: Float) {
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) began = now
            val event = MotionEvent.obtain(began, now, action, x, y, 0)
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
            BoundedFrames.step(1)
        }

        /**
         * A finger on [id]'s handle moved [dy] pixels in small steps with frames
         * between; [during] runs before the finger ends with [end] (a lift, or a
         * cancel as when the screen locks).
         */
        fun drag(id: String, dy: Float, end: Int = MotionEvent.ACTION_UP, during: () -> Unit = {}) {
            val start = tagged("handle:$id").boundsInWindow.center
            dragFrom(start.x, start.y, dy, end, during)
        }

        fun dragFrom(x: Float, y: Float, dy: Float, end: Int = MotionEvent.ACTION_UP, during: () -> Unit = {}) {
            touch(MotionEvent.ACTION_DOWN, x, y)
            slide(x, y, y + dy)
            BoundedFrames.step(20)
            during()
            touch(end, x, y + dy)
            idle()
        }

        /** A finger already down moved from [fromY] to [toY] in 4 dp steps, a frame after each. */
        fun slide(x: Float, fromY: Float, toY: Float) {
            val step = 4 * dp * Math.signum(toY - fromY)
            var at = fromY
            while (at != toY) {
                at = if (Math.abs(toY - at) <= Math.abs(step)) toY else at + step
                touch(MotionEvent.ACTION_MOVE, x, at)
            }
        }

        fun tap(bounds: Rect) {
            touch(MotionEvent.ACTION_DOWN, bounds.center.x, bounds.center.y)
            touch(MotionEvent.ACTION_UP, bounds.center.x, bounds.center.y)
            idle()
        }

        /** The menu's items, in order, from the popup's window. */
        fun menuItems(): List<String> = nodes().filter { it.clickable() && it.texts().size == 1 }
            .map { it.texts().single() }.filter { it in MENU_WORDS || it.startsWith("Move to row ") }

        fun openMenu(id: String) {
            tap(tagged("menu:$id").boundsInWindow)
            BoundedFrames.step(2)
        }

        /** Taps what reads [text]; the last such, so a dialog's or menu's button wins over the list under it. */
        fun clickText(text: String) {
            val node = nodes().filter { it.texts() == listOf(text) || (it.texts().firstOrNull() == text && it.clickable()) }
                .lastOrNull { it.clickable() }
            assertNotNull("nothing to tap reads \"$text\"", node)
            assertTrue(node!!.click())
            idle()
        }

        fun type(field: Int, text: String) {
            val fields = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
            fields[field].config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
            idle()
        }

        fun fieldText(field: Int): String = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }[field]
            .config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

        /** Measures and lays out every Compose window now, as a phone does each frame. */
        fun layout() = windowRoots().flatMap(::composeRoots).forEach { it.measureAndLayoutForTest() }

        fun showsText(text: String): Boolean = unmergedSemanticsNodes().any { it.texts() == listOf(text) }

        fun close() {
            controller.pause().stop().destroy()
            BoundedFrames.settle(minFrames = 3)
        }
    }

    private fun open(bar: KeyBar = KeyBar.standard, fontScale: Float = 1f, state: KeysScreenState = KeysScreenState()) =
        Rig(bar, fontScale, state).also { rig = it }

    private fun bar(vararg rows: String): KeyBar = KeyBar.repair(rows.map { it.split(' ') }, emptyList())

    private val standardTop = KeyBar.standard.rows[0]
    private val standardBottom = KeyBar.standard.rows[1]

    // ---- The list maps to the model and back ---------------------------------------

    @Test
    fun theListIndexMapsToARowAndAPlaceHeadersIncluded() {
        val entries = keysEntries(KeyBar.standard)
        assertEquals(KeysEntry.Preview, entries[0])
        assertEquals(KeysEntry.Header(0, 9), entries[1])
        assertEquals(KeysEntry.Key("esc", 0, 0, 9), entries[2])
        assertEquals(KeysEntry.Key("tilde", 0, 8, 9), entries[10])
        assertEquals(KeysEntry.Header(1, 9), entries[11])
        assertEquals(KeysEntry.Key("ctrl:c", 1, 0, 9), entries[12])
        assertEquals(KeysEntry.NewRow, entries.last())
        assertEquals(22, entries.size)
        // Three rows: no target for a fourth.
        assertTrue(keysEntries(bar("esc", "tab", "keyboard")).none { it == KeysEntry.NewRow })

        // Within a row, any place; back to the list it reads the same.
        val moved = dropAt(KeyBar.standard, "ctrl", 2)!!
        assertEquals(listOf("ctrl", "esc", "alt"), moved.rows[0].take(3))
        assertEquals(KeysEntry.Key("ctrl", 0, 0, 9), keysEntries(moved)[2])
        // Above the first header, or on the preview: refused.
        assertNull(dropAt(KeyBar.standard, "esc", 1))
        assertNull(dropAt(KeyBar.standard, "esc", 0))
        // Past a header into a full row: refused; into a row with room: accepted.
        assertNull(dropAt(KeyBar.standard, "tilde", 12))
        val roomy = KeyBar.standard.remove("right")!!
        val across = dropAt(roomy, "tilde", 17)!!
        assertEquals(listOf("ctrl:c", "shift_tab", "backslash", "enter", "compose", "pipe", "tilde", "left", "down"), across.rows[1])
        assertEquals(8, across.rows[0].size)
        // Below the empty target: a new row.
        val third = dropAt(KeyBar.standard, "pipe", 21)!!
        assertEquals(listOf(listOf("pipe")), third.rows.drop(2))
        // An emptied row stays until the lift.
        val emptied = dropAt(bar("keyboard esc", "tab"), "tab", 3)!!
        assertEquals(listOf(listOf("keyboard", "tab", "esc"), emptyList()), emptied.rows)
        assertEquals(listOf(listOf("keyboard", "tab", "esc")), emptied.endDrag().rows)
        // Its header stands for that row while it is empty: from above (report 166 M3)...
        assertEquals(listOf(listOf("keyboard", "esc"), listOf("tab")), dropAt(emptied, "tab", 5)!!.rows)
        // ...and from below.
        val middle = dropAt(bar("keyboard", "esc", "tab"), "esc", 2)!!
        assertEquals(listOf(listOf("esc", "keyboard"), emptyList(), listOf("tab")), middle.rows)
        assertEquals(listOf(listOf("esc", "keyboard"), listOf("tab"), emptyList()), dropAt(middle, "tab", 4)!!.rows)
    }

    // ---- Dragging --------------------------------------------------------------------

    // Scenario "Dragging within a row".
    @Test
    fun draggingCtrlAboveEscStoresItAtOnce() {
        val r = open()
        val esc = r.row("esc").boundsInWindow.center.y
        val ctrl = r.row("ctrl").boundsInWindow.center.y
        r.drag("ctrl", esc - ctrl)
        assertEquals(listOf("ctrl", "esc", "alt"), r.stored().rows[0].take(3))
        assertEquals(r.stored(), r.setting.bar.value)
    }

    // Scenario "Dragging into another row".
    @Test
    fun draggingTildePastTheRow2HeaderPutsItAfterPipe() {
        val start = KeyBar.standard.remove("right")!!
        val r = open(start)
        val dy = r.row("pipe").boundsInWindow.center.y - r.row("tilde").boundsInWindow.center.y
        r.drag("tilde", dy)
        val rows = r.stored().rows
        assertEquals(listOf("ctrl:c", "shift_tab", "backslash", "enter", "compose", "pipe", "tilde", "left", "down"), rows[1])
        assertEquals(standardTop - "tilde", rows[0])
        assertTrue(r.showsText("8 of 9 places"))
        assertTrue(r.showsText("9 of 9 places"))
    }

    // Scenario "Dragging toward a full row": a refused step leaves the key at the last accepted place.
    @Test
    fun draggingTowardAFullRowLeavesTheKeyAtItsLastAcceptedPlace() {
        val r = open()
        val dy = r.row("shift_tab").boundsInWindow.center.y - r.row("tilde").boundsInWindow.center.y
        r.drag("tilde", dy)
        assertEquals(KeyBar.standard, r.stored())

        // One accepted step (up after tilde), then on past the full row's header: up stays after tilde.
        val down = r.row("ctrl:c").boundsInWindow.center.y - r.row("up").boundsInWindow.center.y
        r.drag("up", down)
        assertEquals(listOf("esc", "ctrl", "alt", "tab", "keyboard", "dash", "slash", "tilde", "up"), r.stored().rows[0])
        assertEquals(standardBottom, r.stored().rows[1])
    }

    // Nothing above the first header.
    @Test
    fun aKeyDraggedAboveTheFirstHeaderStaysInRow1() {
        val r = open()
        r.drag("alt", -600 * dp)
        assertEquals(listOf("alt", "esc", "ctrl", "tab"), r.stored().rows[0].take(4))
    }

    // Scenario "Starting a third row by dragging".
    @Test
    fun draggingPipeBelowTheEmptyTargetStartsAThirdRow() {
        val r = open()
        val target = r.nodes().single { it.texts() == listOf("Row 3", "0 of 9 places") }.boundsInWindow
        r.drag("pipe", target.bottom + 20 * dp - r.row("pipe").boundsInWindow.center.y)
        val rows = r.stored().rows
        assertEquals(3, rows.size)
        assertEquals(listOf("pipe"), rows[2])
        assertEquals(standardBottom - "pipe", rows[1])
    }

    // Scenario "A drag that is interrupted": two accepted steps, then the screen locks.
    @Test
    fun anInterruptedDragKeepsTheLastAcceptedPlaceStored() {
        val r = open()
        val dy = r.row("slash").boundsInWindow.center.y - r.row("tilde").boundsInWindow.center.y
        r.drag("tilde", dy, end = MotionEvent.ACTION_CANCEL)
        assertEquals(listOf("esc", "ctrl", "alt", "tab", "keyboard", "dash", "tilde", "slash", "up"), r.stored().rows[0])
        assertNull("the drag ended", r.state.dragging)
        assertNull(r.state.draft)
    }

    // An emptied row vanishes on the lift, not under the finger.
    @Test
    fun aRowEmptiedByADragGoesOnlyWhenTheFingerLifts() {
        val r = open(bar("keyboard esc", "tab"))
        val dy = r.row("esc").boundsInWindow.center.y - r.row("tab").boundsInWindow.center.y
        var emptyRow = false
        var thirdTarget = false
        r.drag("tab", dy) {
            // Mid-drag: Row 2 is still listed, empty, and the new-row target is Row 3.
            emptyRow = r.nodes().any { it.texts() == listOf("Row 2", "0 of 9 places") }
            thirdTarget = r.nodes().any { it.texts() == listOf("Row 3", "0 of 9 places") }
            assertEquals(listOf(listOf("keyboard", "tab", "esc"), emptyList()), r.state.draft?.rows)
            // Each accepted step is kept at once, already without the empty row.
            assertEquals(listOf(listOf("keyboard", "tab", "esc")), r.stored().rows)
        }
        assertTrue("the emptied row stays while the finger is down", emptyRow)
        assertTrue(thirdTarget)
        // After the lift the row is gone: the only empty header left is the target, Row 2 again.
        assertTrue(r.nodes().none { it.texts().firstOrNull() == "Row 3" })
        assertEquals(1, r.nodes().count { it.texts() == listOf("Row 2", "0 of 9 places") })
        assertEquals(listOf(listOf("keyboard", "tab", "esc")), r.stored().rows)
    }

    // Drag and menu agree (report 166 M3): a row the drag has just emptied takes the key back
    // during the same drag, as the menu's Move to row 2 would.
    @Test
    fun aRowEmptiedByADragTakesTheKeyBackBeforeTheLift() {
        val start = bar("keyboard esc", "tab")
        val r = open(start)
        val handle = r.tagged("handle:tab").boundsInWindow.center
        val up = handle.y + r.row("esc").boundsInWindow.center.y - r.row("tab").boundsInWindow.center.y
        r.touch(MotionEvent.ACTION_DOWN, handle.x, handle.y)
        r.slide(handle.x, handle.y, up)
        BoundedFrames.step(20)
        assertEquals("first into Row 1", listOf(listOf("keyboard", "tab", "esc"), emptyList()), r.state.draft?.rows)
        // Back down, onto the emptied Row 2 while it still shows (laid out first: Robolectric
        // runs no layout pass for an item that only appeared).
        r.layout()
        val emptied = r.nodes().single { it.texts() == listOf("Row 2", "0 of 9 places") }.boundsInWindow
        r.slide(handle.x, up, emptied.bottom)
        BoundedFrames.step(20)
        assertEquals("back in Row 2 before the lift", listOf(listOf("keyboard", "esc"), listOf("tab")), r.state.draft?.rows)
        r.touch(MotionEvent.ACTION_UP, handle.x, emptied.bottom)
        r.idle()
        assertEquals(start, r.stored())
    }

    // Drag and menu agree (report 166 M3): the menu has no Move to a new row for a key alone in
    // its row (KeyBar.moveToNewRow), so a drag cannot put it on the new-row target either.
    @Test
    fun aLoneKeyCannotBeDroppedOnTheNewRowTarget() {
        val start = bar("esc", "keyboard ctrl alt tab dash slash up tilde pipe")
        assertFalse(KeyBarAction.NewRow in start.actions("esc"))
        assertNull("the model refuses the drop as the menu does", dropAt(start, "esc", keysEntries(start).lastIndex))
        val r = open(start)
        val target = r.nodes().single { it.texts() == listOf("Row 3", "0 of 9 places") }.boundsInWindow
        r.drag("esc", target.bottom + 20 * dp - r.row("esc").boundsInWindow.center.y)
        assertEquals(start, r.stored())
    }

    @Test
    fun aTouchOnARowOutsideItsHandleScrollsAndDoesNotDrag() {
        RuntimeEnvironment.setQualifiers("w412dp-h700dp-xhdpi")
        val r = open()
        val row = r.row("tilde").boundsInWindow
        val before = r.list.firstVisibleItemIndex to r.list.firstVisibleItemScrollOffset
        r.dragFrom(row.center.x, row.center.y, -300 * dp)
        val after = r.list.firstVisibleItemIndex to r.list.firstVisibleItemScrollOffset
        assertTrue("the list did not scroll: $before -> $after", after != before)
        assertEquals(KeyBar.standard, r.stored())
        assertNull(r.state.dragging)
    }

    // ---- The menu and the screen reader's actions ---------------------------------------

    // Scenario "What the menu leaves out", then "Moving with the menu".
    @Test
    fun theMenuOffersExactlyTheModelsActionsAndMoveDownCallsIt() {
        val r = open()
        r.openMenu("esc")
        assertEquals("esc", r.state.menu)
        assertEquals(listOf("Move down", "Move to a new row", "Remove"), r.menuItems())
        r.clickText("Move down")
        assertNull("the menu closed", r.state.menu)
        assertEquals(KeyBar.standard.moveDown("esc"), r.stored())

        r.openMenu("esc")
        assertEquals(listOf("Move up", "Move down", "Move to a new row", "Remove"), r.menuItems())
        r.clickText("Move up")
        assertEquals(KeyBar.standard, r.stored())
    }

    @Test
    fun eachMenuItemCallsItsModelFunction() {
        val start = KeyBar.standard.remove("right")!!
        val expected = mapOf(
            "Move up" to start.moveUp("tilde"),
            "Move to row 2" to start.moveToRow("tilde", 1),
            "Move to a new row" to start.moveToNewRow("tilde"),
            "Remove" to start.remove("tilde"),
        )
        for ((item, result) in expected) {
            val r = open(start)
            r.openMenu("tilde")
            assertEquals(listOf("Move up", "Move to row 2", "Move to a new row", "Remove"), r.menuItems())
            r.clickText(item)
            assertEquals(item, result, r.stored())
            r.close()
            rig = null
        }
    }

    // Scenario "The keyboard key stays".
    @Test
    fun theKeyboardKeysMenuHasNoRemoveAndItsRowSaysWhy() {
        val r = open()
        r.openMenu("keyboard")
        assertEquals(listOf("Move up", "Move down", "Move to a new row"), r.menuItems())
        // Its words line, drawn beside the key (the row is read by its name and place).
        assertEquals("The keyboard key stays. It is the only way to open the keyboard.", keyWords(KeyBar.KEYBOARD, KeyBar.standard, res))
    }

    // Scenario "With a screen reader".
    @Test
    fun aKeyRowIsOneStopReadOnceWithTheMenusItemsAsActions() {
        val r = open(KeyBar.standard.remove("right")!!)
        val tilde = r.nodes().filter { "Tilde. Row 1, key 9 of 9" in it.descriptions() }
        assertEquals("read once", 1, tilde.size)
        val row = tilde.single()
        assertEquals(listOf("Tilde. Row 1, key 9 of 9"), row.descriptions())
        assertEquals("no label or words read after its name", emptyList<String>(), row.texts())
        assertEquals("handle and menu button are not stops of their own", emptyList<SemanticsNode>(), row.children)
        assertNull("the row itself is no button", row.config.getOrNull(SemanticsActions.OnClick))
        val actions = row.config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Move up", "Move to row 2", "Move to a new row", "Remove"), actions)
        r.openMenu("tilde")
        assertEquals(actions, r.menuItems())
    }

    // Scenario "Moving with a screen reader action".
    @Test
    fun anActionMovesTheKeyKeepsItsRowAndAnnouncesItsNewPlace() {
        val r = open(KeyBar.standard.remove("right")!!)
        val before = r.row("tilde")
        val move = before.config[SemanticsActions.CustomActions].single { it.label == "Move to row 2" }
        assertTrue(move.action())
        r.idle()
        assertEquals("tilde", r.stored().rows[1].last())
        assertEquals(listOf("Row 2, key 9 of 9"), r.announced)
        val after = r.row("tilde")
        assertEquals(listOf("Tilde. Row 2, key 9 of 9"), after.descriptions())
        assertEquals("the same node, so the reader's focus stays on it", before.id, after.id)
    }

    /** Whether [id] is laid out at its place in [bar] and wholly inside the list's viewport. */
    private fun Rig.inView(id: String, bar: KeyBar): Boolean {
        val index = keysEntries(bar).indexOfFirst { it is KeysEntry.Key && it.id == id }
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return false
        return item.index == index && item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset
    }

    // Report 166 M2: a move that takes the key out of view scrolls to it first, so the reader's
    // focus stays on it and its new place is said with the key on screen.
    @Test
    fun moveToANewRowScrollsToTheKeyBeforeItsPlaceIsSaid() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xhdpi")
        val r = open()
        assertTrue("Row 3 starts below the viewport", r.list.layoutInfo.visibleItemsInfo.none { it.key == "new-row" })
        val expected = KeyBar.standard.moveToNewRow("esc")!!
        val inViewWhenSaid = mutableListOf<Boolean>()
        r.onAnnounce = { inViewWhenSaid += r.inView("esc", expected) }
        val before = r.row("esc")
        assertTrue(before.config[SemanticsActions.CustomActions].single { it.label == "Move to a new row" }.action())
        // Frame by frame, each laid out as a phone lays out every frame (Robolectric draws none).
        var frames = 0
        while (r.announced.isEmpty() && frames++ < 30) {
            BoundedFrames.step(1)
            r.layout()
        }
        r.idle()
        r.layout()
        assertEquals(expected, r.stored())
        assertEquals(listOf("Row 3, key 1 of 1"), r.announced)
        assertEquals("the key was in view when its place was said", listOf(true), inViewWhenSaid)
        val after = r.nodes().singleOrNull { it.descriptions() == listOf("Escape. Row 3, key 1 of 1") }
        assertNotNull("the moved key's row is on screen", after)
        assertEquals("the same node, so the reader's focus stays on it", before.id, after!!.id)
        assertTrue("on screen: ${after.boundsInWindow}", after.boundsInWindow.top >= 0f &&
            after.boundsInWindow.bottom <= r.activity.window.decorView.height)
    }

    // Report 166 M1: a key's menu near the screen's bottom edge opens on screen, at 360 dp and 2x.
    @Test
    fun aMenuNearTheBottomEdgeStaysOnScreen() {
        RuntimeEnvironment.setQualifiers("w360dp-h700dp-xhdpi")
        val r = open(fontScale = 2f)
        val height = r.activity.window.decorView.height.toFloat()
        fun button() = unmergedSemanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "menu:right" }?.boundsInWindow
        var guard = 0
        while ((button()?.height ?: 0f) < 48 * dp - 0.5f) {
            assertTrue("right's menu button never came into view", guard++ < 60)
            r.list.dispatchRawDelta(60 * dp)
            r.idle()
        }
        r.list.dispatchRawDelta(button()!!.bottom - (height - 2 * dp))
        r.idle()
        val b = button()!!
        assertTrue("the button sits at the bottom edge, whole: $b of $height", b.bottom > height - 6 * dp && b.height >= 48 * dp - 0.5f)
        r.openMenu("right")
        // Robolectric runs no layout pass for a window whose content only moved: the popup
        // places its panel once it knows the button, so lay every window out, then settle.
        r.layout()
        r.idle()
        assertEquals("right", r.state.menu)
        val items = r.nodes().filter { it.clickable() && it.texts().size == 1 && it.texts().single() in MENU_WORDS }
        assertEquals(listOf("Move up", "Move to a new row", "Remove"), items.map { it.texts().single() })
        val screenTop = IntArray(2).also { r.activity.window.decorView.getLocationOnScreen(it) }[1]
        for (item in items) {
            val top = item.positionOnScreen.y - screenTop
            assertTrue("${item.texts()} spans $top..${top + item.size.height} in a $height px screen",
                top >= -0.5f && top + item.size.height <= height + 0.5f)
        }
        r.clickText("Remove")
        assertFalse("right" in r.stored().rows.flatten())
    }

    // Report 166 L4: D6 and the render show a text key's text and whether it presses Enter.
    @Test
    fun aTextKeysRowSaysWhatItTypesAndWhetherItPressesEnter() {
        val made = KeyBar.standard.remove("tilde")!!.remove("right")!!
            .saveText(null, "clear", "/clear", true)!!.saveText(null, "yes", "yes, go ahead", false)!!
        val start = made.add("text:1")!!.add("text:2")!!
        assertEquals("Types /clear, then Enter", keyWords("text:1", start, res))
        assertEquals("Types yes, go ahead", keyWords("text:2", start, res))
        // Drawn beside the key (keys-three-rows and keys-screen-360-2x goldens), silent: the row
        // is read once, by its spoken name, which says the same.
        val r = open(start)
        assertEquals(listOf("clear. Types /clear, then Enter. Row 3, key 1 of 2"), r.row("text:1").descriptions())
    }

    // Report 166 L4: "Move or remove %s" is the menu button's tooltip, on a long press.
    @Test
    fun theMenuButtonShowsMoveOrRemoveAsItsTooltip() {
        val r = open()
        val b = r.tagged("menu:tilde").boundsInWindow
        r.touch(MotionEvent.ACTION_DOWN, b.center.x, b.center.y)
        var waited = 0
        while (!r.showsText("Move or remove Tilde") && waited++ < 100) {
            Thread.sleep(20)
            BoundedFrames.step(2)
        }
        assertTrue("the tooltip shows while held", r.showsText("Move or remove Tilde"))
        r.touch(MotionEvent.ACTION_UP, b.center.x, b.center.y)
        r.idle()
        assertFalse("it goes with the finger", r.showsText("Move or remove Tilde"))
        assertNull("a long press opens no menu", r.state.menu)
        assertEquals(KeyBar.standard, r.stored())
    }

    // Report 166 L5: one ASCII letter, after trimming; nothing that only lowercases to one.
    @Test
    fun ctrlLetterTakesOnlyOneAsciiLetter() {
        val r = open(KeyBar.standard.remove("tilde")!!)
        r.clickText("Ctrl + letter")
        fun add() = r.nodes().single { it.texts() == listOf("Add") }
        // The Kelvin sign lowercases to "k"; fullwidth and dotless letters are not a to z.
        for (input in listOf("K", "ｒ", "ı", "r r", " r r ", "r r")) {
            r.type(0, input)
            assertNotNull("Add with \"$input\"", add().config.getOrNull(SemanticsProperties.Disabled))
        }
        // The key shows the capital (^K), so a capital is that letter.
        r.type(0, " K ")
        assertNull(add().config.getOrNull(SemanticsProperties.Disabled))
        assertTrue(add().click())
        r.idle()
        assertEquals("ctrl:k", r.stored().rows[0].last())
    }

    @Test
    fun headersAreHeadingsAndThePreviewIsSkippedAndTakesNoTap() {
        val r = open()
        val headings = r.nodes().filter { it.config.getOrNull(SemanticsProperties.Heading) != null }.map { it.texts() }
        assertTrue(listOf("Row 1", "9 of 9 places") in headings)
        assertTrue(listOf("Row 2", "9 of 9 places") in headings)
        // The preview's keys are drawn, not read: only the list rows say "Tilde".
        assertTrue(r.nodes().none { it.descriptions() == listOf("Tilde") })
        val preview = r.nodes().filter { it.boundsInWindow.top >= 60 * dp && it.boundsInWindow.bottom <= (60 + 96) * dp }
        assertTrue("nothing in the preview is touchable: ${preview.map { it.texts() }}", preview.none { it.clickable() })
        r.tap(Rect(20 * dp, 70 * dp, 40 * dp, 100 * dp))
        assertEquals(KeyBar.standard, r.stored())
        assertTrue(r.notices.isEmpty())
    }

    // ---- The keys to add ------------------------------------------------------------

    private fun addRows(r: Rig): List<List<String>> {
        r.toEnd()
        val title = r.nodes().single { it.texts() == listOf("Add a key") }.boundsInWindow.top
        return r.nodes().filter { it.clickable() && it.boundsInWindow.top > title }.map { it.texts() }
    }

    @Test
    fun theListsShowExactlyTheKeysNotInTheBarInTheirGroups() {
        val withText = KeyBar.standard.saveText(null, "clear", "/clear", true)!!
        val r = open(withText)
        assertEquals(
            listOf(
                listOf("Arrows, one key you drag"), listOf("Home"), listOf("End"), listOf("Page up"), listOf("Page down"),
                listOf("Delete"), listOf("Ctrl + letter"),
            ) + (1..12).map { listOf("F $it") } + listOf(listOf("clear", "/clear"), listOf("New text key"), listOf("Reset to the standard keys")) +
                // compose-shortcuts: the chat's switch, the last row, after Reset.
                listOf(listOf("Show text keys in the chat", "A tap puts the text in the message box. It does not send.")),
            addRows(r),
        )
        for (caption in listOf("Add a key", "Keys", "Function keys", "Your text keys")) assertTrue(caption, r.showsText(caption))

        // Scenario "Removing a key": ~ leaves the bar and is listed.
        r.row("tilde").config[SemanticsActions.CustomActions].single { it.label == "Remove" }.action()
        r.idle()
        assertTrue(listOf("Tilde") in addRows(r))
        assertFalse("tilde" in r.stored().rows.flatten())
    }

    // Scenario "Adding a key".
    @Test
    fun aListedKeyGoesToTheLowestRowWithRoom() {
        val r = open(KeyBar.standard.remove("tilde")!!)
        r.clickText("Page up")
        assertEquals("pgup", r.stored().rows[0].last())
        assertEquals(standardBottom, r.stored().rows[1])
        // No row with room: a new last row.
        r.clickText("Home")
        assertEquals(listOf("home"), r.stored().rows[2])
    }

    // Scenario "A text key needs two places".
    @Test
    fun withNoRoomTheKeyIsNotAddedAndTheScreenSaysSo() {
        val texts = KeyBar.standard.saveText(null, "yes", "yes", false)!!.texts
        val full = KeyBar.repair(
            listOf(standardTop, standardBottom, listOf("home", "end", "pgup", "pgdn", "del", "f1", "f2", "f3")),
            texts,
        )
        val r = open(full)
        r.clickText("yes")
        assertEquals(full, r.stored())
        assertEquals(listOf("The bar is full. Remove a key first."), r.notices)
    }

    // Scenario "The twenty-fifth text key".
    @Test
    fun newTextKeyIsDimmedAt24() {
        var bar = KeyBar.standard
        repeat(24) { bar = bar.saveText(null, "k$it", "text $it", false)!! }
        val r = open(bar)
        val entry = r.nodes().single { it.texts().firstOrNull() == "New text key" }
        assertEquals(listOf("New text key", "24 text keys is the most"), entry.texts())
        assertFalse(entry.clickable())
        assertNotNull(entry.config.getOrNull(SemanticsProperties.Disabled))
    }

    // ---- Dialogs -----------------------------------------------------------------------

    @Test
    fun theTextKeyDialogRefusesWhatTheSpecRefusesAndSavesNothing() {
        val r = open()
        r.clickText("New text key")
        assertTrue(r.showsText("Kept on this phone as plain text. Not for passwords."))
        val cases = listOf(
            Triple("   ", "x", "Give the key a label"),
            Triple("commits", "x", "Up to 6 characters"),
            Triple("ok", "", "Give the key some text"),
            Triple("ok", "a\nb", "One line only"),
            Triple("ok", "a\tb", "One line only"),
            // Report 168 L3: a label with a line break is refused as well.
            Triple("a\nb", "x", "One line only"),
            Triple("ok", "a b", "One line only"),
        )
        for ((label, text, error) in cases) {
            r.type(0, label)
            r.type(1, text)
            r.clickText("Save")
            assertTrue("\"$label\"/\"$text\" should say $error", r.showsText(error))
            assertTrue(r.stored().texts.isEmpty())
        }
        r.clickText("Cancel")
        assertNull(r.state.dialog)
        assertEquals(KeyBar.standard, r.stored())
    }

    @Test
    fun textToTypeKeepsAtMost200CodePoints() {
        val r = open()
        r.clickText("New text key")
        r.type(1, "😀".repeat(201))
        assertEquals("😀".repeat(200), r.fieldText(1))
        r.type(1, "a".repeat(250))
        assertEquals("a".repeat(200), r.fieldText(1))
    }

    // Scenarios "A key that clears the conversation" (made here) and "Editing a text key in place".
    @Test
    fun aNewTextKeyIsKeptAndPlacedAndEditKeepsItsPlace() {
        val r = open(bar("esc ctrl alt tab keyboard", "enter"))
        r.clickText("New text key")
        r.type(0, "clear")
        r.type(1, "/clear")
        r.clickText("Press Enter after")
        r.clickText("Save")
        val made = r.stored().texts.single()
        assertEquals(TextKey(made.id, "clear", "/clear", true), made)
        assertEquals("text:${made.id}", r.stored().rows[1].last())

        val moved = r.stored().moveTo("text:${made.id}", 0, 2)!!.endDrag()
        r.setting.save(moved)
        r.idle()
        r.openMenu("text:${made.id}")
        r.clickText("Edit")
        assertEquals("clear", r.fieldText(0))
        assertEquals("/clear", r.fieldText(1))
        r.type(0, "clr")
        r.clickText("Save")
        assertEquals("text:${made.id}", r.stored().rows[0][2])
        assertEquals("clr", r.stored().text("text:${made.id}")!!.label)
    }

    // Scenario "Deleting a text key".
    @Test
    fun deleteAsksAndThenTheKeyIsGoneFromBarAndList() {
        val start = KeyBar.standard.saveText(null, "clear", "/clear", true)!!
        val id = start.texts.single().keyId
        val r = open(start.add(id)!!)
        r.openMenu(id)
        r.clickText("Edit")
        r.clickText("Delete")
        assertTrue(r.showsText("Delete the key \"clear\"?"))
        assertTrue(r.showsText("Its text is not kept."))
        r.clickText("Cancel")
        assertEquals(1, r.stored().texts.size)
        r.clickText("Delete")
        r.nodes().filter { it.clickable() && it.texts() == listOf("Delete") }.last().click()
        r.idle()
        assertTrue(r.stored().texts.isEmpty())
        assertFalse(id in r.stored().rows.flatten())
        assertEquals(KeyBar.standard, r.stored())
    }

    // Scenarios "A ctrl + letter key" and "A letter that already has a key".
    @Test
    fun ctrlLetterAddsUnlessTheLetterIsInTheBarAndAddWaitsForALetter() {
        val r = open(KeyBar.standard.remove("tilde")!!)
        r.clickText("Ctrl + letter")
        fun add() = r.nodes().single { it.texts() == listOf("Add") }
        for (input in listOf("", "1", "rr", "é", " ")) {
            r.type(0, input)
            assertNotNull("Add with \"$input\"", add().config.getOrNull(SemanticsProperties.Disabled))
            assertFalse(r.showsText("Already in the bar"))
        }
        r.type(0, "c")
        assertTrue(r.showsText("Already in the bar"))
        assertNotNull(add().config.getOrNull(SemanticsProperties.Disabled))
        add().click()
        r.idle()
        assertEquals(1, r.stored().rows.flatten().count { it == "ctrl:c" })

        r.type(0, "r")
        assertFalse(r.showsText("Already in the bar"))
        assertNull(add().config.getOrNull(SemanticsProperties.Disabled))
        assertTrue(add().click())
        r.idle()
        assertEquals("ctrl:r", r.stored().rows[0].last())
        assertNull(r.state.dialog)
        assertTrue(listOf("Control R. Row 1, key 9 of 9") in r.nodes().map { it.descriptions() })
    }

    // Scenarios "Reset" and "Reset cancelled".
    @Test
    fun resetAsksFirstAndKeepsTheTextKeys() {
        var start = KeyBar.repair(listOf(listOf("keyboard")), emptyList())
        start = start.saveText(null, "clear", "/clear", true)!!
        start = start.saveText(null, "yes", "yes", false)!!
        start = start.add("text:1")!!.add("text:2")!!
        val r = open(start)
        r.clickText("Reset to the standard keys")
        assertTrue(r.showsText("Reset the keys?"))
        assertTrue(r.showsText("The bar goes back to the standard two rows. Your text keys are kept."))
        r.clickText("Cancel")
        assertEquals(start, r.stored())
        r.clickText("Reset to the standard keys")
        r.clickText("Reset")
        assertEquals(KeyBar.standard.rows, r.stored().rows)
        assertEquals(start.texts, r.stored().texts)
        assertTrue(listOf("clear", "/clear") in addRows(r))
        assertTrue(listOf("yes", "yes") in addRows(r))
    }

    // compose-shortcuts: the switch "Show text keys in the chat" with its detail line, after
    // Reset as rendered (chatTextKeySetting); on for a fresh install, a tap stores it.
    @Test
    fun theChatSwitchComesAfterResetAndStoresTheSetting() {
        val r = open()
        r.toEnd()
        fun switch() = r.nodes().single { "Show text keys in the chat" in it.texts() }
        assertEquals(
            listOf("Show text keys in the chat", "A tap puts the text in the message box. It does not send."),
            switch().texts(),
        )
        assertEquals(Role.Switch, switch().role())
        assertEquals(ToggleableState.On, switch().config.getOrNull(SemanticsProperties.ToggleableState))
        val reset = r.nodes().single { it.texts().firstOrNull() == "Reset to the standard keys" && it.clickable() }
        assertTrue("the switch is under Reset", switch().boundsInWindow.top >= reset.boundsInWindow.bottom)
        assertTrue(switch().click())
        r.idle()
        assertFalse("off is kept", ChatTextKeysSetting(prefs).on.value)
        assertEquals(ToggleableState.Off, switch().config.getOrNull(SemanticsProperties.ToggleableState))
        assertTrue(switch().click())
        r.idle()
        assertTrue("on is kept", ChatTextKeysSetting(prefs).on.value)
        assertEquals("the bar is untouched", KeyBar.standard, r.stored())
        assertTrue("its row is a full target", switch().size.height >= 48 * dp - 0.5f)
    }

    @Test
    fun backLeavesTheScreen() {
        val r = open()
        assertTrue(r.nodes().single { "Back" in it.descriptions() }.click())
        assertEquals(1, r.backs)
    }

    // ---- Targets, and nothing reaches a terminal ----------------------------------------------

    private val threeFull = KeyBar.repair(
        listOf(standardTop, standardBottom, listOf("home", "end", "pgup", "pgdn", "del", "f1", "f2", "f3", "f4")),
        emptyList(),
    )

    private fun targetsOf(r: Rig): List<Pair<String, Rect>> =
        unmergedSemanticsNodes().mapNotNull { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.startsWith("handle:") || it.startsWith("menu:") }
                ?.let { it to node.boundsInWindow }
        } + r.nodes().filter { it.clickable() }.map { (it.texts().firstOrNull() ?: it.descriptions().firstOrNull() ?: "?") to it.boundsInWindow }

    private fun assertTargets(width: Int, fontScale: Float) {
        RuntimeEnvironment.setQualifiers("w${width}dp-h3200dp-xhdpi")
        val r = open(threeFull, fontScale)
        val min = 48 * dp - 0.5f
        val seen = mutableListOf<Pair<String, Rect>>()
        val bottom = r.activity.window.decorView.height - 1
        fun check() {
            // Only targets wholly on screen: one cut by the window's edge is measured after the scroll.
            val targets = targetsOf(r).filter { (_, b) -> b.height > 0 && b.width > 0 && b.bottom < bottom }
            for ((name, b) in targets) {
                assertTrue("$name is ${b.width / dp} x ${b.height / dp} dp at ${width}dp, ${fontScale}x", b.width >= min && b.height >= min)
            }
            for (i in targets.indices) for (j in i + 1 until targets.size) {
                val (a, ab) = targets[i]
                val (b, bb) = targets[j]
                val overlap = ab.intersect(bb)
                assertTrue("$a and $b overlap at ${width}dp, ${fontScale}x", overlap.width <= 0.5f || overlap.height <= 0.5f)
            }
            for (id in threeFull.rows.flatten()) {
                val row = r.nodes().firstOrNull { node -> node.descriptions().singleOrNull()?.startsWith(keyName(id, threeFull, res) + ". Row ") == true }
                if (row != null) assertTrue("$id row is ${row.size.height / dp} dp", row.size.height >= min)
            }
            seen += targets
        }
        check()
        r.toEnd()
        check()
        assertTrue("handles measured", seen.count { it.first.startsWith("handle:") } >= 27)
        assertTrue("menus measured", seen.count { it.first.startsWith("menu:") } >= 27)
        assertTrue("add rows measured", seen.any { it.first == "Reset to the standard keys" })
    }

    // Scenario "Targets on a narrow phone".
    @Test fun targetsAt360dp() = assertTargets(360, 1f)

    @Test fun targetsAt360dpTwiceTheFont() = assertTargets(360, 2f)

    @Test fun targetsAt412dp() = assertTargets(412, 1f)

    @Test fun targetsAt412dpTwiceTheFont() = assertTargets(412, 2f)

    @Test
    fun noTapOnTheScreenReachesATerminal() {
        val view = FakeTerminalView()
        val session = TerminalSession(AgentKey("workstation", "t1")) { it.run() }
        session.attach(view)
        val before = view.calls.toList()
        val r = open()
        for (id in KeyBar.standard.rows.flatten()) {
            r.tap(r.tagged("handle:$id").boundsInWindow)
        }
        r.tap(Rect(20 * dp, 70 * dp, 400 * dp, 150 * dp))
        r.openMenu("tilde")
        r.clickText("Move up")
        r.clickText("Home")
        assertEquals("nothing reached the terminal", before, view.calls)
        session.close()
    }

    private companion object {
        val MENU_WORDS = setOf("Move up", "Move down", "Move to a new row", "Remove", "Edit")
    }
}
