package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.binance.Interval
import io.github.kaboom420.chart.*
import io.github.kaboom420.chart.binance.BinanceChart
import io.github.kaboom420.replay.*
import kotlin.math.*

@Composable
internal fun AssetBadge(symbol: String, n: Int = 24) {
    val tint = when {
        symbol.startsWith("BTC") -> Color(0xFFF7931A)
        symbol.startsWith("ETH") -> Color(0xFF687DE9)
        symbol.startsWith("SOL") -> Color(0xFF7956D5)
        symbol.startsWith("BNB") -> Color(0xFFE6AD24)
        else -> Color(0xFF287CA2)
    }
    Box(Modifier.size(n.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
        if (symbol.startsWith("BTC")) Glyph(Lucide.Bitcoin, Color.White, n * 4 / 5)
        else T(symbol.take(1), color = Color.White, size = n / 2, weight = bold)
    }
}

@Composable
internal fun ChartBar(d: Desk) {
    val symbol = if (d.live) d.liveSymbol else d.market?.symbol ?: "BTCUSDT"
    val active = if (d.live) d.liveFrame else d.market?.bars?.minutes ?: 15
    val opts = d.toolbar
    BoxWithConstraints(Modifier.fillMaxWidth().height(51.dp).background(panel)) {
        val compact = maxWidth < 814.dp
        if (maxWidth < 562.dp) {
            PhoneChartBar(d, symbol, active)
            return@BoxWithConstraints
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(corner()).tap("Change market") { d.modal = Modal.SYMBOL }.testTag("choose-market")
                .padding(start = 4.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AssetBadge(symbol)
                H(9)
                T(symbol, size = 14, weight = strong)
                H(5)
                Glyph(Lucide.ChevronDown, dim, 14)
            }
            H(5)
            VRule()
            H(7)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically) {
                val times = if (this@BoxWithConstraints.maxWidth < 695.dp) listOf(5, 15, 60) else listOf(1, 5, 15, 60, 240, 1440)
                for (n in (times + active).distinct().sorted()) {
                    Action(intervalName(n), active = n == active, tag = "frame-$n", height = 29,
                        size = 12, color = subtle, enabled = d.busy == null) { d.frame(n) }
                }
                ToolButton(Lucide.ChevronDown, "All intervals", n = 27, glyph = 15) { d.modal = Modal.TIMEFRAME }
                H(6)
                VRule()
                H(6)
                ToolButton(Lucide.ChartCandlestick, "Chart type and scale", tag = "chart-type", glyph = 19) {
                    opts.menu = ChartMenu.APPEARANCE
                }
                Action(if (compact) "" else "Indicators", Lucide.ChartSpline, label = "Indicators", height = 32,
                    color = if (opts.studies.isEmpty()) subtle else mint, glyph = 18, tag = "indicators") {
                    if (opts.studies.isEmpty()) opts.edit() else opts.menu = ChartMenu.STUDIES
                }
                if (!d.live) {
                    val on = opts.options.showTrades
                    Action(if (compact) "" else "Trades", Lucide.ArrowLeftRight,
                        label = if (on) "Hide trades" else "Show trades", color = if (on) mint else dim,
                        height = 32, tag = "trade-rectangles") { opts.options = opts.options.copy(showTrades = !on) }
                }
            }
            HistoryActions(d.state, labels = this@BoxWithConstraints.maxWidth >= 940.dp)
            if (!d.live) ToolButton(Lucide.Scan, "Fit all candles", tag = "fit") { d.chart.fit(d.revealed) }
            ToolButton(Lucide.RotateCcw, "Reset chart") { d.state.reset() }
            ToolButton(Lucide.Settings2, "Chart settings", tag = "appearance") { opts.menu = ChartMenu.APPEARANCE }
            ToolButton(if (d.maximized) Lucide.Minimize2 else Lucide.Maximize2,
                if (d.maximized) "Exit chart focus" else "Focus chart", tag = "maximize") { d.maximized = !d.maximized }
        }
    }
}

/** Keep edit commands reachable even when the remaining controls scroll horizontally. */
@Composable
internal fun HistoryActions(state: ChartState, labels: Boolean) {
    H(4)
    VRule()
    H(4)
    state.selectionName?.let { name ->
        Action(if (labels) "Delete" else "", Lucide.Trash2, label = "Delete $name",
            color = red, fill = red.copy(alpha = 0.1f), height = 32, size = 12,
            tag = "delete-selection", tip = "Delete $name · Delete or Backspace") {
            state.deleteSelection()
        }
        H(3)
    }
    Action(if (labels) "Undo" else "", Lucide.Undo2, label = "Undo", tag = "undo",
        color = if (state.canUndo) mint else subtle, height = 33, size = 12, glyph = 17,
        enabled = state.canUndo, tip = "Undo chart edit · Ctrl/⌘ Z") { state.undo() }
    ToolButton(Lucide.Redo2, "Redo chart edit · Ctrl/⌘ Shift Z", enabled = state.canRedo,
        n = 33, tag = "redo") { state.redo() }
    H(4)
    VRule()
    H(4)
}

@Composable
private fun Tools(d: Desk) {
    val s = d.state
    Column(Modifier.width(48.dp).fillMaxHeight().background(rail).padding(vertical = 9.dp)
        .verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        @Composable fun item(t: Tool, image: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
            ToolButton(image, text, s.tool == t, glyph = 18, tag = "tool-$t") {
                s.tool = if (s.tool == t) Tool.CURSOR else t
                if (t == Tool.TEXT) d.toolbar.menu = ChartMenu.DRAWINGS
            }
        }
        item(Tool.CURSOR, Lucide.Crosshair, "Cursor and pan")
        item(Tool.TREND, Lucide.TrendingUp, "Trend line")
        item(Tool.HORIZONTAL, Lucide.Minus, "Horizontal line")
        item(Tool.CHANNEL, Lucide.Equal, "Parallel channel")
        item(Tool.FIBONACCI, Lucide.ListFilter, "Fibonacci retracement")
        item(Tool.RECTANGLE, Lucide.Square, "Rectangle")
        item(Tool.TEXT, Lucide.Type, "Text annotation")
        item(Tool.MEASURE, Lucide.Ruler, "Measure")
        ToolButton(Lucide.Shapes, "All drawing tools", tag = "all-tools") { d.toolbar.menu = ChartMenu.DRAWINGS }
        Rule(Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        ToolButton(Lucide.Magnet, "Snap to candle", s.magnet) { s.magnet = !s.magnet }
        item(Tool.ERASER, Lucide.Eraser, "Erase drawing")
    }
}

@Composable
internal fun ChartWorkspace(d: Desk, modifier: Modifier) {
    val ui = d.run
    val state = d.state
    Column(modifier) {
        ChartBar(d)
        Rule()
        Row(Modifier.fillMaxWidth().weight(1f)) {
            if (!d.small) {
                Tools(d)
                Box(Modifier.fillMaxHeight().width(1.dp).background(divider))
            }
            if (d.live) {
                val interval = Interval.entries.first { it.wire == intervalName(d.liveFrame).lowercase() }
                BinanceChart(Modifier.weight(1f), d.liveSymbol, interval, toolbar = false,
                    feed = d.liveFeed, controls = d.liveControls, state = d.liveState)
            } else if (ui != null) {
                val r = ui.result
                val tabs = remember(r) { { trade: Trade -> r.explain(trade) } }
                MarketChart(ui.history, Modifier.weight(1f).fillMaxHeight().testTag("market-chart"), state,
                    controls = d.controls, toolbar = false,
                    tradeBook = ui.book, revealed = d.revealed, plots = ui.plots, panes = ui.panes,
                    onTradeSelected = { d.select(it) }, tradeTabs = tabs,
                    onStopChange = if (d.complete && d.branch == null) { t, px -> d.move(t, px) } else null,
                    tradeFooter = { t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Action("Inspect", Lucide.Search, height = 29, color = mint, tag = "inspect") { d.explore(t) }
                            if (d.complete) Action("Find similar", Lucide.ScanLine, height = 29, color = blue) {
                                d.chart.dismiss()
                                d.select(t)
                                d.maximized = false
                                r.deal(t.id)?.let { d.find(it) }
                            }
                        }
                    })
            } else Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Brand(46)
                    V(16)
                    T(d.busy?.label ?: "Choose a history to start", color = subtle, size = 16, weight = medium)
                    if (d.busy == null) {
                        V(12)
                        Row {
                            Action("Generated sample", Lucide.ChartCandlestick) { d.demo() }
                            H(6)
                            Button("History", Lucide.CalendarDays) { d.modal = Modal.HISTORY }
                        }
                    }
                }
            }
        }
        if (!d.live && ui != null) {
            Rule()
            Transport(d)
        }
    }
}

@Composable
private fun Transport(d: Desk) {
    val r = d.result ?: return
    val current = d.revealed
    val n = r.until
    val move: (Float) -> Unit = { position ->
        d.playing = false
        d.seek((position * (n - 1)).roundToInt() + 1)
    }
    val onMove by rememberUpdatedState(move)
    BoxWithConstraints(Modifier.fillMaxWidth().height(46.dp).background(rail)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolButton(Lucide.SkipBack, "First candle", n = 28, glyph = 14) { d.playing = false; d.seek(1) }
            ToolButton(Lucide.StepBack, "Previous candle", n = 28, glyph = 15) { d.playing = false; d.seek(current - 1) }
            H(3)
            Action("", if (d.playing) Lucide.Pause else Lucide.Play, label = if (d.playing) "Pause" else "Replay",
                color = mint, fill = tealSurface, tag = "replay", height = 30) { d.togglePlayback() }
            H(3)
            ToolButton(Lucide.StepForward, "Next candle", n = 28, glyph = 15, tag = "next-bar") {
                d.playing = false
                d.seek(current + 1)
            }
            ToolButton(Lucide.SkipForward, "Last candle", n = 28, glyph = 14, tag = "latest") { d.seek(n) }
            H(5)
            Action("${d.speed}×", height = 27, size = 12, fill = elevated, tip = "Change replay speed") {
                val list = listOf(1, 2, 4, 8, 16, 32, 64, 256)
                d.speed = list[(list.indexOf(d.speed) + 1) % list.size]
            }
            H(17)
            val fraction = if (n > 1) (current - 1).toFloat() / (n - 1) else 1f
            Canvas(Modifier.weight(1f).height(32.dp).testTag("scrub").pointerHoverIcon(PointerIcon.Hand)
                .semantics {
                    contentDescription = "Replay position"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { move(it); true }
                }.pointerInput(n) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        onMove((down.position.x / max(1, size.width)).coerceIn(0f, 1f))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            onMove((change.position.x / max(1, size.width)).coerceIn(0f, 1f))
                            if (!change.pressed) break
                        }
                    }
                }) {
                val y = size.height / 2
                val x = size.width * fraction
                drawLine(outline, Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(mint, Offset(0f, y), Offset(x, y), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(tealSurface, 8.dp.toPx(), Offset(x, y))
                drawCircle(mint, 5.dp.toPx(), Offset(x, y))
            }
            H(17)
            if (this@BoxWithConstraints.maxWidth >= 842.dp) {
                T("${count(current)} / ${count(n)}", color = dim, size = 11, code = true)
                H(14)
                VRule(14)
                H(14)
            }
            if (this@BoxWithConstraints.maxWidth >= 545.dp) {
                T(r.market.bars.time(current - 1).utc(), color = subtle, size = 12, code = true)
                H(9)
                T("UTC", color = quiet, size = 11, weight = strong)
                H(8)
            }
            ToolButton(if (d.minimized) Lucide.PanelBottomOpen else Lucide.PanelBottomClose, "Toggle results",
                n = 28, glyph = 15, tag = "toggle-bottom") { d.minimized = !d.minimized }
        }
    }
}
