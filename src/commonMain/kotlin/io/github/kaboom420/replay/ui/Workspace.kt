package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.ChartEditor
import io.github.kaboom420.replay.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.*

private val theme = darkColorScheme(primary = mint, onPrimary = onMint, surface = panel,
    onSurface = ink, background = canvas, onBackground = ink, error = red)

@Composable
private fun Header(d: Desk) {
    val r = d.result
    BoxWithConstraints(Modifier.fillMaxWidth().height(61.dp).background(rail)) {
        val tight = maxWidth < 1240.dp
        val short = maxWidth < 1145.dp
        Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Brand(32)
            H(5)
            if (!short) {
                T("Market Replay", size = 18, weight = bold, spacing = -0.65f)
                H(22)
                VRule(24)
                H(10)
            }
            Nav("Live chart", d.live, if (tight) null else Lucide.Activity, height = 60,
                tag = "workspace-live", onClick = d::openLive)
            Nav("Backtest", d.workspace == Workspace.REPLAY, height = 60,
                icon = if (tight) null else Lucide.ChartCandlestick, tag = "workspace-replay") {
                d.workspace = Workspace.REPLAY
                d.playing = false
            }
            Nav("Forward", d.forward, if (tight) null else Lucide.Radio, height = 60,
                tag = "workspace-forward", onClick = d::openStation)
            Nav("Challenge", d.workspace == Workspace.CHALLENGE,
                icon = if (tight) null else Lucide.Trophy, height = 60, tag = "workspace-game") {
                if (r == null) d.message("Load a backtest first") else if (d.round == null) d.newRound() else {
                    d.playing = false
                    d.workspace = Workspace.CHALLENGE
                }
            }
            Spacer(Modifier.weight(1f))
            when (d.workspace) {
                Workspace.REPLAY -> {
                    val m = r?.market
                    val range = when {
                        m == null || short -> "History"
                        m.origin == Origin.SAMPLE -> "Sample · Load history"
                        else -> "${m.bars.start.utcDay().shortDate()}  –  ${(m.bars.until - 1).utcDay().shortDate()}"
                    }
                    Action(range, Lucide.CalendarRange, size = 12, border = outline, down = true, tag = "history",
                        tip = "Load history and change dates") { d.modal = Modal.HISTORY }
                    H(9)
                    ToolButton(Lucide.PanelRight, "Strategy editor", active = d.drawer == Drawer.STRATEGY,
                        tag = "strategy-drawer") {
                        d.drawer = if (d.drawer == Drawer.STRATEGY) null else Drawer.STRATEGY
                    }
                    H(7)
                    Action(if (tight) "AI" else "Assistant", Lucide.Sparkles, color = violet, border = outline,
                        tag = "assistant", active = d.drawer == Drawer.ASSISTANT) {
                        d.drawer = if (d.drawer == Drawer.ASSISTANT) Drawer.STRATEGY else Drawer.ASSISTANT
                    }
                    H(11)
                    Button(if (short) "Run" else "Run backtest", Lucide.Play, tag = "run",
                        enabled = d.busy == null && d.market != null, onClick = d::backtest)
                }
                Workspace.FORWARD -> StationActions(d, short)
                Workspace.LIVE -> {
                    Dot(mint)
                    H(8)
                    T("Public market data", color = subtle, size = 13, weight = medium)
                    H(14)
                    Action("Open backtest", Lucide.ChartCandlestick, border = outline) { d.workspace = Workspace.REPLAY }
                }
                Workspace.CHALLENGE -> {
                    Glyph(Lucide.LockKeyhole, dim)
                    H(7)
                    T(if (d.outcome != null) "Revealed" else if (d.lock != null) "Picks locked" else "Future hidden",
                        color = subtle, size = 13, weight = medium)
                    H(20)
                    Action("New round", Lucide.RefreshCcw, border = outline, enabled = d.busy == null) { d.newRound() }
                }
            }
        }
    }
}

@Composable
private fun Footer(d: Desk) {
    val r = d.result
    val m = r?.market
    Row(Modifier.fillMaxWidth().height(29.dp).background(canvas).padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Dot(if (m?.origin == Origin.SAMPLE && d.workspace == Workspace.REPLAY) gold else mint)
        H(7)
        T(when (d.workspace) {
            Workspace.FORWARD -> "Virtual accounts · Binance USD-M"
            Workspace.LIVE -> "Binance USD-M · Public feed"
            Workspace.CHALLENGE -> "Blind replay"
            Workspace.REPLAY -> when (m?.origin) {
                Origin.ARCHIVE -> "Binance USD-M · Verified cache"
                Origin.REST -> "Binance USD-M · REST snapshot"
                Origin.SAMPLE -> "Generated sample · No exchange data"
                Origin.IMPORT -> "Local CSV"
                null -> "No data"
            }
        }, color = subtle, size = 11, weight = medium)
        if (d.workspace == Workspace.REPLAY && r != null) {
            H(14)
            VRule(12)
            H(13)
            T("${count(r.until)} bars", color = dim, size = 11)
            H(14)
            T("${r.elapsedMs} ms", color = dim, size = 11, code = true)
            H(14)
            T(if (r.costs.funding) "Funding included" else "Funding off", color = dim, size = 11)
            if (d.branch != null) {
                H(10)
                T(if (r == d.branch?.base) "Original" else "Edited stop", color = gold, size = 11, weight = strong)
            }
        }
        Spacer(Modifier.weight(1f))
        Glyph(Lucide.ShieldCheck, dim, 14)
        H(6)
        T("Simulation only", color = dim, size = 11, weight = medium)
        H(15)
        VRule(12)
        H(12)
        if (browser) {
            val uri = LocalUriHandler.current
            T("About", Modifier.tap("About this demo and local storage") { uri.openUri("about.html") },
                color = subtle, size = 11, weight = medium)
            H(12)
        }
        T("MCP", Modifier.tap("Connect a local MCP client") { d.modal = Modal.INTEGRATIONS }
            .testTag("mcp").padding(horizontal = 3.dp, vertical = 2.dp), subtle, 11, strong)
        H(14)
        T("v$APP_VERSION", color = quiet, size = 11, code = true)
    }
}

@Composable
private fun Status(d: Desk) {
    val task = d.busy
    val msg = d.notice
    LaunchedEffect(msg) {
        if (msg != null && !msg.warning) {
            delay(4200)
            if (d.notice === msg) d.notice = null
        }
    }
    if (task == null && msg == null) return
    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 42.dp), contentAlignment = Alignment.BottomCenter) {
        Row(Modifier.widthIn(max = 630.dp).shadow(16.dp, corner(10)).clip(corner(10)).background(elevated)
            .border(1.dp, if (msg?.warning == true) red else outline, corner(10)).padding(start = 16.dp, end = 9.dp,
                top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (task != null) {
                Glyph(Lucide.Clock3, mint)
                H(9)
                T(task.label, Modifier.weight(1f), weight = medium, lines = 2)
                if (task.progress != null) T("${(task.progress * 100).roundToInt()}%", color = mint, code = true)
                H(12)
                Action("Cancel", color = ink, border = outline, height = 29, tag = "cancel-work", onClick = d::cancel)
            } else if (msg != null) {
                Glyph(if (msg.warning) Lucide.CircleAlert else Lucide.CircleCheck, if (msg.warning) gold else mint)
                H(10)
                T(msg.text, Modifier.weight(1f, fill = false), lines = 5, size = 13)
                H(14)
                ToolButton(Lucide.X, "Dismiss message", n = 27) { d.notice = null }
            }
        }
    }
}

@Composable
private fun EditorWatch(d: Desk) {
    val tick = d.costs.tickSize
    LaunchedEffect(d, tick) {
        snapshotFlow { d.source.text.toString() }.collectLatest { text ->
            delay(175)
            val state = withContext(Dispatchers.Default) { validate(text, tick) }
            d.assessment = state
            if (state.error == null) {
                val keys = state.fields.map { it.key }.toSet()
                if (d.overrides.keys.any { it !in keys }) d.overrides = d.overrides.filterKeys { it in keys }
            }
        }
    }
    LaunchedEffect(d.playing, d.speed) {
        val speed = d.speed
        while (d.playing) {
            delay(maxOf(16L, 1000L / speed))
            d.seek(d.revealed + max(1, speed / 60))
        }
    }
}

@Composable
internal fun WorkspaceSurface(
    d: Desk, tools: @Composable (Drawer) -> Unit, modal: @Composable (Modal) -> Unit,
    game: @Composable () -> Unit,
) {
    EditorWatch(d)
    ObservePairs(d)
    LaunchedEffect(d.station) {
        try { d.station.load() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { d.message(e.message ?: "Journal unavailable", true) }
    }
    MaterialTheme(colorScheme = theme) {
        Box(Modifier.fillMaxSize().background(canvas).testTag("workspace").onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                it.key == Key.Escape -> { d.dismiss(); true }
                d.modal != null || d.toolbar.menu != null -> false
                it.key == Key.F11 && d.workspace != Workspace.CHALLENGE -> { d.maximized = !d.maximized; true }
                d.workspace != Workspace.REPLAY -> false
                (it.isCtrlPressed || it.isMetaPressed) && it.key == Key.Enter -> { d.backtest(); true }
                (it.isCtrlPressed || it.isMetaPressed) && it.key == Key.S -> { d.modal = Modal.SAVE; true }
                (it.isCtrlPressed || it.isMetaPressed) && it.key == Key.O -> { d.modal = Modal.OPEN; true }
                else -> false
            }
        }) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val phone = maxWidth < 905.dp
                val short = maxHeight < 530.dp
                LaunchedEffect(phone) {
                    if (phone && !d.small && d.drawer == Drawer.STRATEGY) d.drawer = null
                    if (phone != d.small) {
                        val width = if (phone) 80.dp else 97.dp
                        d.controls.options = d.controls.options.copy(priceWidth = width)
                        d.liveControls.options = d.liveControls.options.copy(priceWidth = width)
                        d.paperControls.options = d.paperControls.options.copy(priceWidth = width)
                        for (chart in listOf(d.chart, d.liveState, d.paperState)) {
                            chart.show(0.0, if (phone) 52.0 else 106.0)
                            chart.follow()
                        }
                    }
                    d.small = phone
                }
                Column(Modifier.fillMaxSize()) {
                    if (!d.maximized) {
                        if (phone) CompactHeader(d) else Header(d)
                        Rule()
                    }
                    if (d.forward) {
                        Box(Modifier.fillMaxWidth().weight(1f)) { Forward(d) }
                    } else if (d.workspace == Workspace.CHALLENGE) {
                        Box(Modifier.fillMaxWidth().weight(1f)) { game() }
                    } else BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val workspaceWidth = maxWidth
                        val item = d.drawer?.takeIf { !d.maximized && !d.live }
                        val expanded = d.wideEditor && item == Drawer.STRATEGY
                        val width = if (phone && maxWidth < 590.dp) maxWidth else if (expanded) (maxWidth * 0.47f).coerceIn(400.dp, 860.dp)
                            else (maxWidth * 0.294f).coerceIn(334.dp, 525.dp)
                        val stacked = phone || expanded && maxWidth < 1170.dp
                        val compact = maxHeight < 745.dp
                        val report = when {
                            phone && d.shelf == Shelf.OVERVIEW -> 138.dp
                            d.shelf == Shelf.OVERVIEW -> if (compact) 150.dp else 175.dp
                            d.shelf == Shelf.EQUITY -> (maxHeight * 0.30f).coerceIn(170.dp, 300.dp)
                            else -> (maxHeight * 0.33f).coerceIn(170.dp, 355.dp)
                        }
                        @Composable fun side() {
                            if (item != null) Row(Modifier.width(width).fillMaxHeight().background(panel)) {
                                Box(Modifier.fillMaxHeight().width(1.dp).background(divider))
                                Column(Modifier.weight(1f).fillMaxHeight()) {
                                    if (item == Drawer.STRATEGY) StrategyPanel(d) else tools(item)
                                }
                            }
                        }
                        Row(Modifier.fillMaxSize()) {
                            if (!phone && !d.maximized) {
                                PairRail(d, workspaceWidth)
                                Box(Modifier.fillMaxHeight().width(1.dp).background(divider))
                            }
                            Column(Modifier.weight(1f)) {
                                if (phone && !d.maximized) PairStrip(d, short)
                                ChartWorkspace(d, Modifier.fillMaxWidth().weight(1f))
                                if (d.run != null && !d.live && !d.maximized && !d.minimized && !short) {
                                    ShelfPanel(d, Modifier.fillMaxWidth().height(report))
                                }
                            }
                            if (!stacked) side()
                        }
                        if (stacked && item != null) Box(Modifier.align(Alignment.CenterEnd).shadow(16.dp)) { side() }
                    }
                    if (!d.maximized && (!short || phone)) {
                        Rule()
                        if (phone) CompactNav(d) else Footer(d)
                    }
                }
            }
            if (d.workspace != Workspace.CHALLENGE) ChartEditor(d.state, d.toolbar)
            d.modal?.let { modal(it) }
            Status(d)
        }
    }
}
