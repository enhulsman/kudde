package dev.kudde.android.ui.rename

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kudde.android.testing.BoundedFrames
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.testing.captureWithMenuWindow
import dev.kudde.android.testing.descriptions
import dev.kudde.android.testing.semanticsNodes
import dev.kudde.android.ui.agents.AgentsActions
import dev.kudde.android.ui.agents.agentsUi
import dev.kudde.android.ui.changes.changesMenuItem
import dev.kudde.android.ui.chat.ChatImageSource
import dev.kudde.android.ui.chat.ChatScreen
import dev.kudde.android.ui.chat.ChatState
import dev.kudde.android.ui.rename.RenameFixtures.hub
import dev.kudde.android.ui.spaces.SpacesScreen
import dev.kudde.android.ui.spaces.spacesTexts
import dev.kudde.android.ui.spaces.spacesUi
import dev.kudde.android.ui.terminal.TerminalActions
import dev.kudde.android.ui.terminal.TitleBarMenuPanel
import dev.kudde.android.ui.terminal.TitleBarMenuState
import dev.kudde.android.ui.terminal.terminalUi
import dev.kudde.android.ui.theme.KuddeTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.kudde_mobile.ChatFound
import uniffi.kudde_mobile.ChatHealth
import uniffi.kudde_mobile.ChatPoll
import uniffi.kudde_mobile.RenameTarget

// Renaming from the phone (rename-from-phone, #44), in paper and graphite: the
// three dialogs (pane over the chat, tab and space over the Spaces view), one
// after "the desk kept changing", the title bar's menu with Rename under
// Changes, and the long press's menu on a tab line and on a space header.
// Reference phone 412 x 915 dp at density 2. Goldens: src/test/snapshots/rename-<case>-<theme>.png.
@RunWith(KuddeTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class RenameScreenshotTest {
    private val res = RuntimeEnvironment.getApplication().resources
    private val themes = listOf(false to "paper", true to "graphite")

    private fun spaces(rename: RenameDialogState): @Composable () -> Unit {
        val ui = spacesUi(hub, agentsUi(hub, 0L, res, { "" }), spacesTexts(res))
        return { SpacesScreen(ui, mutableLongStateOf(0L), spin = false, actions = AgentsActions.Preview, onTab = { _, _, _ -> }, rename = rename) }
    }

    private val actions = TerminalActions(onBack = {}, onOpen = {}, onSwipe = { false }, onPhoneGrid = {})
    private val images = object : ChatImageSource {
        override fun cached(key: String): ImageBitmap? = null
        override suspend fun load(key: String): ImageBitmap? = null
    }
    private val poll = ChatPoll(
        found = ChatFound.EMPTY, answered = true, agent = "claude", title = "", version = "", status = "idle",
        health = ChatHealth.Ok, problem = "", exited = false, canSend = true, cut = false, rows = emptyList(),
        gaugeUsed = null, gaugeWindow = null, gaugePercent = null, limits = emptyList(), limitsAt = null, limitsName = null, usageNote = null, sensorWindowMissing = false, queued = emptyList(), timings = "",
    )

    private fun chat(rename: RenameDialogState, menuOpen: Boolean = false): @Composable () -> Unit {
        val ui = terminalUi(hub, RenameFixtures.pricing, res)
        return {
            ChatScreen(ui.header, actions, poll, ChatState(), images, { 0L }, onTerminal = {}, onPick = {}, onSend = {}, animate = false,
                onChanges = {}, map = ui.map, onMap = {}, menuState = TitleBarMenuState(open = menuOpen), paneRename = ui.rename, rename = rename)
        }
    }

    /** The dialog for [ask] open over [screen], its field unfocused (a focused cursor blinks forever). */
    private fun dialog(scene: String, ask: RenameAsk, screen: (RenameDialogState) -> @Composable () -> Unit, problem: Boolean = false) {
        for ((dark, theme) in themes) {
            val state = RenameDialogState { _, _ -> uniffi.kudde_mobile.RenameOutcome.DESK_KEPT_CHANGING }.apply {
                focusField = false
                open(ask)
            }
            if (problem) {
                state.text = androidx.compose.ui.text.input.TextFieldValue("tests")
                kotlinx.coroutines.runBlocking { state.submit() }
            }
            val content = screen(state)
            captureRoboImage("src/test/snapshots/rename-$scene-$theme.png") { KuddeTheme(dark = dark) { content() } }
        }
    }

    @Test
    fun paneDialog() = dialog("pane", RenameAsk("workstation", RenameTarget.Pane("p-1"), RenameKind.Pane, "server"), ::chat)

    @Test
    fun tabDialog() = dialog("tab", RenameAsk("workstation", RenameTarget.Tab("tb-2"), RenameKind.Tab, ""), ::spaces)

    @Test
    fun spaceDialog() = dialog("space", RenameAsk("workstation", RenameTarget.Space("sp-web"), RenameKind.Space, "website"), ::spaces)

    @Test
    fun deskKeptChangingDialog() =
        dialog("kept-changing", RenameAsk("workstation", RenameTarget.Tab("tb-2"), RenameKind.Tab, ""), ::spaces, problem = true)

    /** The chat's title bar with its menu open: Changes, then Rename (its own window: drawn where it puts it, as ChatScreenshotTest does). */
    @Test
    fun titleBarMenu() {
        RuntimeEnvironment.setQualifiers("w412dp-h260dp-xhdpi")
        for ((dark, theme) in themes) {
            val bar = chat(RenameDialogState(), menuOpen = true)
            captureWithMenuWindow("src/test/snapshots/rename-menu-pane-$theme.png") {
                KuddeTheme(dark = dark) {
                    Box {
                        bar()
                        Box(Modifier.align(Alignment.TopEnd).padding(top = 62.dp, end = 8.dp)) {
                            TitleBarMenuPanel(listOf(changesMenuItem {}, renameMenuItem(RenameKind.Pane) {})) {}
                        }
                    }
                }
            }
        }
    }

    /**
     * The long press's menu under the row spoken as [prefix]. A Popup's window is not in a
     * screen capture here and gets no anchor (TitleBarMenuTest passes its own), so the panel
     * is drawn over the screen where [underRow] puts it under that row, as ChatScreenshotTest
     * draws the title bar's menu.
     */
    private fun longPress(scene: String, prefix: String, kind: RenameKind) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val row = try {
            val content = spaces(RenameDialogState())
            controller.get().setContent { KuddeTheme(dark = true) { content() } }
            BoundedFrames.settle(minFrames = 3)
            semanticsNodes().first { n -> n.descriptions().any { it.startsWith(prefix) } }.boundsInWindow
        } finally {
            controller.pause().stop().destroy()
            BoundedFrames.settle(minFrames = 3)
        }
        val density = androidx.compose.ui.unit.Density(res.displayMetrics.density)
        val anchor = androidx.compose.ui.unit.IntRect(row.left.toInt(), row.top.toInt(), row.right.toInt(), row.bottom.toInt())
        val window = androidx.compose.ui.unit.IntSize(res.displayMetrics.widthPixels, res.displayMetrics.heightPixels)
        for ((dark, theme) in themes) {
            val content = spaces(RenameDialogState())
            captureRoboImage("src/test/snapshots/rename-menu-$scene-$theme.png") {
                KuddeTheme(dark = dark) {
                    Box {
                        content()
                        var size by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
                        Box(
                            Modifier
                                .offset { underRow(anchor, window, size, density) }
                                .onSizeChanged { size = it },
                        ) { TitleBarMenuPanel(listOf(renameMenuItem(kind) {})) {} }
                    }
                }
            }
        }
    }

    @Test
    fun tabLineMenu() = longPress("tab", "Tab 2,", RenameKind.Tab)

    @Test
    fun spaceHeaderMenu() = longPress("space", "api", RenameKind.Space)
}
