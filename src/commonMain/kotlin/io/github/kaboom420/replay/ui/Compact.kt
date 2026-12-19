package io.github.kaboom420.replay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.ChartMenu
import io.github.kaboom420.replay.intervalName

@Composable
internal fun CompactHeader(d: Desk) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(54.dp).background(rail)) {
        val tight = maxWidth < 462.dp
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Brand(27)
            H(5)
            if (this@BoxWithConstraints.maxWidth > 366.dp || d.live) {
                T(if (tight && this@BoxWithConstraints.maxWidth < 376.dp) "Replay" else "Market Replay", weight = bold, size = 16, spacing = -0.5f)
            }
            Spacer(Modifier.weight(1f))
            when (d.workspace) {
                Workspace.REPLAY -> {
                    ToolButton(Lucide.CalendarRange, "Load history", tag = "history", n = 39) { d.modal = Modal.HISTORY }
                    ToolButton(Lucide.CodeXml, "Strategy editor", active = d.drawer == Drawer.STRATEGY,
                        tag = "strategy-drawer", n = 39) {
                        d.drawer = if (d.drawer == Drawer.STRATEGY) null else Drawer.STRATEGY
                    }
                    ToolButton(Lucide.Sparkles, "Assistant", active = d.drawer == Drawer.ASSISTANT,
                        color = violet, tag = "assistant", n = 39) {
                        d.drawer = if (d.drawer == Drawer.ASSISTANT) null else Drawer.ASSISTANT
                    }
                    H(6)
                    Button("Run", Lucide.Play, enabled = d.busy == null && d.market != null, tag = "run") {
                        d.backtest()
                        if (d.assessment.error == null) d.drawer = null
                    }
                }
                Workspace.FORWARD -> StationActions(d, true)
                Workspace.LIVE -> {
                    Dot(blue)
                    H(8)
                    T("Public feed", size = 12, color = subtle)
                }
                Workspace.CHALLENGE -> {
                    ToolButton(Lucide.LockKeyhole, "Blind challenge", enabled = false, color = mint) {}
                    Action("New round", Lucide.RefreshCcw, border = outline, enabled = d.busy == null) { d.newRound() }
                }
            }
        }
    }
}

@Composable
internal fun CompactNav(d: Desk) {
    Row(Modifier.fillMaxWidth().height(56.dp).background(rail).padding(horizontal = 6.dp, vertical = 4.dp)) {
        @Composable fun next(title: String, icon: ImageVector, workspace: Workspace, tag: String, enter: () -> Unit) {
            val active = d.workspace == workspace
            val color = if (active) mint else dim
            Column(Modifier.weight(1f).fillMaxHeight().clip(corner(9)).background(if (active) tealSurface else clear)
                .tap(title) { d.playing = false; enter() }.testTag(tag),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Glyph(icon, color, 18)
                V(3)
                T(title, color = color, weight = if (active) strong else medium, size = 11)
            }
        }
        next("Live chart", Lucide.Activity, Workspace.LIVE, "workspace-live", d::openLive)
        next("Backtest", Lucide.ChartCandlestick, Workspace.REPLAY, "workspace-replay") {
            d.workspace = Workspace.REPLAY
            d.drawer = null
        }
        next("Forward", Lucide.Radio, Workspace.FORWARD, "workspace-forward", d::openStation)
        next("Challenge", Lucide.Trophy, Workspace.CHALLENGE, "workspace-game") {
            if (d.round != null) d.workspace = Workspace.CHALLENGE
            else if (d.result != null) d.newRound()
            else d.message("Load a backtest first")
        }
    }
}

@Composable
internal fun PhoneChartBar(d: Desk, symbol: String, active: Int) {
    Row(Modifier.fillMaxSize().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(corner()).tap("Change market") { d.modal = Modal.SYMBOL }.testTag("choose-market")
                .padding(start = 4.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AssetBadge(symbol, 21)
                H(6)
                T(symbol, size = 13, weight = strong)
                H(3)
                Glyph(Lucide.ChevronDown, dim, 13)
            }
            Action(intervalName(active), active = true, down = true, height = 32, size = 12,
                tag = "choose-interval") { d.modal = Modal.TIMEFRAME }
            H(3)
            ToolButton(Lucide.ChartSpline, "Indicators", active = d.toolbar.studies.isNotEmpty(), n = 36,
                tag = "indicators") {
                if (d.toolbar.studies.isEmpty()) d.toolbar.edit() else d.toolbar.menu = ChartMenu.STUDIES
            }
            ToolButton(Lucide.Shapes, "Drawing tools", n = 36, tag = "all-tools") { d.toolbar.menu = ChartMenu.DRAWINGS }
            ToolButton(Lucide.Settings2, "Chart settings", n = 36, tag = "appearance") { d.toolbar.menu = ChartMenu.APPEARANCE }
            ToolButton(if (d.maximized) Lucide.Minimize2 else Lucide.Maximize2,
                "Toggle chart focus", n = 36, tag = "maximize") { d.maximized = !d.maximized }
            ToolButton(Lucide.RotateCcw, "Reset chart", n = 36) { d.state.reset() }
        }
        HistoryActions(d.state, labels = false)
    }
}
