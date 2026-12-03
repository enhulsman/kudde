package dev.kudde.android.ui.rename

import dev.kudde.android.ui.agents.AgentKey
import dev.kudde.android.ui.agents.connected
import dev.kudde.android.ui.agents.other
import dev.kudde.android.ui.agents.row
import dev.kudde.android.ui.agents.snapshot
import dev.kudde.android.ui.agents.unreachable
import uniffi.kudde_mobile.AgentAttention
import uniffi.kudde_mobile.DeskCellView
import uniffi.kudde_mobile.DeskPaneView
import uniffi.kudde_mobile.DeskSpaceView
import uniffi.kudde_mobile.DeskTabView
import uniffi.kudde_mobile.DeskView
import uniffi.kudde_mobile.HubSnapshot

// A desk to rename in, with invented names: workstation's space "website"
// (tabs "main": a pane named "server" holding Pricing page copy beside og tags;
// "2", called by its number: readme; and "two", whose id the reading made up,
// so it cannot be renamed) and the space "api", called after its folder (tab
// "test": api tests); changelog in no pane; zsh in a pane without an id.
object RenameFixtures {
    const val NOW = 1_800_000_000_000L

    private fun cell(address: String, x: Float, w: Float, pane: String?, title: String? = null) =
        DeskCellView(DeskPaneView.Terminal(address), x, 0f, w, 1f, pane, title)

    val MAIN = DeskTabView("tb-main", "main", listOf(cell("t1", 0f, .5f, "p-1", "server"), cell("t2", .5f, .5f, "p-2")), "main", true)
    val TWO = DeskTabView("tb-2", "2", listOf(cell("t5", 0f, 1f, "p-5")), "", true)
    val MADE_UP = DeskTabView("tb-main#3", "two", listOf(cell("t8", 0f, 1f, null)), "two", false)
    val WEBSITE = DeskSpaceView("sp-web", "website", 0u, listOf(MAIN, TWO, MADE_UP), "website", true)
    val API = DeskSpaceView("sp-api", "api", 0u, listOf(DeskTabView("tb-test", "test", listOf(cell("t6", 0f, 1f, "p-6")), "test", true)), "", true)

    val pricing = AgentKey("workstation", "t1")
    val ogTags = AgentKey("workstation", "t2")
    val changelog = AgentKey("workstation", "t7")
    val zsh = AgentKey("workstation", "t8")

    private val agents = listOf(
        row("t1", AgentAttention.IDLE, name = "server", place = "website / main"),
        row("t2", AgentAttention.WORKING, name = "og tags", place = "website / main", program = "codex"),
        row("t5", AgentAttention.DONE, name = "readme", place = "website / 2"),
        row("t6", AgentAttention.IDLE, name = "api tests", place = "api / test", program = "codex"),
        row("t7", AgentAttention.WORKING, name = "changelog", folder = "docs", program = "codex"),
    )
    private val others = listOf(other("t8", name = "zsh", place = "website / two", program = "zsh"))

    val hub: HubSnapshot = snapshot(
        machines = listOf(connected("workstation").copy(desk = DeskView(listOf(WEBSITE, API), listOf("t7"), null))),
        agents = agents,
        others = others,
    )

    /** The same desk while the machine is out of reach: its last layout still shows. */
    val offline: HubSnapshot = snapshot(
        machines = listOf(unreachable("workstation", NOW).copy(desk = DeskView(listOf(WEBSITE, API), listOf("t7"), null))),
        agents = agents,
        others = others,
    )
}
