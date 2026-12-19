package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.Deal
import kotlin.math.*

@Composable
internal fun ShelfPanel(d: Desk, modifier: Modifier) {
    val r = d.result ?: return
    val known = r.countAt(d.revealed)
    Column(modifier.background(panel)) {
        Rule()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 876.dp
            if (maxWidth < 580.dp) {
                Row(Modifier.fillMaxWidth().height(41.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    for ((page, label) in listOf(Shelf.OVERVIEW to "Overview", Shelf.TRADES to "Trades",
                        Shelf.EQUITY to "Equity", Shelf.AUDIT to "Audit")) {
                        if (page == Shelf.AUDIT && !d.complete) continue
                        val chosen = d.shelf == page
                        Column(Modifier.weight(1f).fillMaxHeight().tap(label) { d.shelf = page }
                            .testTag("tab-$page"), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                T(label, color = if (chosen) mint else dim, size = 12, weight = if (chosen) strong else medium)
                            }
                            Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) mint else clear))
                        }
                    }
                    if (d.complete) ToolButton(Lucide.Ellipsis, "Backtest tools", n = 36) { d.modal = Modal.ACTIONS }
                }
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    Nav("Overview", d.shelf == Shelf.OVERVIEW, if (compact) null else Lucide.ChartNoAxesCombined,
                        tag = "summary") { d.shelf = Shelf.OVERVIEW }
                    Nav("Trades", d.shelf == Shelf.TRADES, count = count(known), tag = "trades") { d.shelf = Shelf.TRADES }
                    Nav(if (compact) "Equity" else "Equity curve", d.shelf == Shelf.EQUITY, tag = "equity") { d.shelf = Shelf.EQUITY }
                    if (d.complete) Nav("Fill audit", d.shelf == Shelf.AUDIT,
                        count = if (r.metrics.unresolved > 0) count(r.metrics.unresolved) else null, tag = "audit") {
                        d.shelf = Shelf.AUDIT
                    }
                }
                if (d.complete) {
                    if (compact) ToolButton(Lucide.FlaskConical, "Walk-forward validation") { d.drawer = Drawer.VALIDATE }
                    else Action("Validate", Lucide.FlaskConical, tag = "validate", height = 30, size = 12) { d.drawer = Drawer.VALIDATE }
                    if (d.branch != null) ToolButton(Lucide.GitCompareArrows, "Compare paths", active = true) { d.drawer = Drawer.COMPARE }
                    ToolButton(Lucide.Download, "Export results", tag = "export") { d.modal = Modal.EXPORT }
                }
                if (d.complete) ToolButton(Lucide.Info, "Calculation methods", tag = "methods") { d.modal = Modal.METHODS }
            }
        }
        Rule()
        when (d.shelf) {
            Shelf.OVERVIEW -> Summary(d, known)
            Shelf.TRADES -> TradeList(d, known)
            Shelf.EQUITY -> Equity(d)
            Shelf.AUDIT -> if (d.complete) Audit(d)
        }
    }
}

@Composable
private fun Metric(
    label: String, value: String, note: String, modifier: Modifier = Modifier,
    color: Color = ink, noteColor: Color = dim, compact: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        T(label, color = subtle, size = if (compact) 11 else 12, weight = medium)
        V(if (compact) 3 else 6)
        T(value, color = color, weight = strong, size = if (compact) 17 else 20, spacing = -0.5f)
        if (note.isNotEmpty()) {
            V(if (compact) 2 else 4)
            T(note, color = noteColor, size = if (compact) 11 else 12, weight = medium)
        }
    }
}

@Composable
private fun Summary(d: Desk, known: Int) {
    val display = d.run ?: return
    val r = display.result
    val m = r.metrics
    val equity = r.equity[d.revealed - 1]
    val net = equity - m.initial
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 7.dp)) {
        val dense = maxWidth < 855.dp || maxHeight < 88.dp
        val wide = maxWidth > 1000.dp
        val small = maxWidth < 720.dp
        val phone = maxWidth < 470.dp
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Metric("Net P&L", signed(net), pct(net / m.initial * 100), Modifier.weight(1.05f),
                pnlColor(net), pnlColor(net), dense)
            if (d.complete) {
                Metric(if (phone) "Drawdown" else "Max drawdown", "${fmt(m.drawdown)}%", "From peak", Modifier.weight(1.1f), compact = dense)
                Metric("Win rate", m.hitRate?.let { "${fmt(it, 1)}%" } ?: "—", "${count(m.wins)} / ${count(m.closed)} closed",
                    Modifier.weight(1.03f), compact = dense)
                if (!phone) Metric("Profit factor", fmt(m.profitFactor), "${count(known)} entries", Modifier.weight(1f), compact = dense)
                if (wide) Metric("Fees", fmt(m.fees), "${compact(r.costs.feeBps)} bp per fill", Modifier.weight(0.94f),
                    compact = dense)
            } else {
                Metric("Equity", fmt(equity), r.market.quote, Modifier.weight(1f), compact = dense)
                Metric("Entries", count(known), "Through replay", Modifier.weight(1f), compact = dense)
                if (!phone) Metric("Progress", "${fmt(100.0 * d.revealed / r.until, 1)}%", "${count(d.revealed)} bars",
                    Modifier.weight(1f), compact = dense)
            }
            if (!small) {
                VRule(60)
                H(18)
                Column(Modifier.weight(1.7f).heightIn(max = 94.dp).tap { d.shelf = Shelf.EQUITY },
                    verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T("Equity", Modifier.weight(1f), subtle, 12, medium)
                        T("${fmt(equity)} ${r.market.quote}", color = subtle, size = 11, code = true)
                    }
                    V(8)
                    EquityPlot(d, Modifier.fillMaxWidth().height(if (dense) 40.dp else 53.dp))
                }
            }
        }
    }
}

/** Pixel-bounded extrema preserve narrow drawdowns over multi-year equity curves. */
@Composable
private fun EquityPlot(d: Desk, modifier: Modifier, jump: Boolean = false) {
    val ui = d.run ?: return
    val r = ui.result
    val n = d.revealed
    val action = if (!jump) Modifier else Modifier.pointerHoverIcon(PointerIcon.Crosshair).pointerInput(n) {
        detectTapGestures { point ->
            val idx = (point.x / size.width * n).toInt().coerceIn(0, n - 1)
            d.state.focus(idx)
            d.chart.pin(null)
        }
    }
    Canvas(modifier.then(action)) {
        val view = Viewport(0.0, n.toDouble(), size.width, n)
        val range = ui.equity.range(view) ?: return@Canvas
        val lo = range.start
        val hi = range.endInclusive
        val color = pnlColor(r.equity[n - 1] - r.metrics.initial)
        val pad = 3.dp.toPx()
        fun y(price: Double) = if (lo == hi) size.height / 2 else
            pad + ((hi - price) / (hi - lo) * (size.height - pad * 2)).toFloat()
        val path = Path()
        path.moveTo(0f, y(r.equity[0]))
        ui.equity.visit(view) { a, b, tile ->
            if (tile.lowIndex in a until b && tile.highIndex in a until b) {
                if (tile.lowIndex < tile.highIndex) {
                    path.lineTo(view.x(tile.lowIndex), y(tile.low))
                    path.lineTo(view.x(tile.highIndex), y(tile.high))
                } else {
                    path.lineTo(view.x(tile.highIndex), y(tile.high))
                    path.lineTo(view.x(tile.lowIndex), y(tile.low))
                }
            }
        }
        path.lineTo(size.width, y(r.equity[n - 1]))
        drawPath(path, color, style = Stroke(if (jump) 1.65.dp.toPx() else 1.35.dp.toPx(), join = StrokeJoin.Round))
        path.lineTo(size.width, size.height)
        path.lineTo(0f, size.height)
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = 0.26f), color.copy(alpha = 0.01f))))
        if (jump && r.metrics.initial in range) {
            drawLine(dim.copy(alpha = 0.48f), Offset(0f, y(r.metrics.initial)), Offset(size.width, y(r.metrics.initial)),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
        }
    }
}

@Composable
private fun Equity(d: Desk) {
    val r = d.result ?: return
    Row(Modifier.fillMaxSize().padding(horizontal = 19.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val equity = r.equity[d.revealed - 1]
        Metric("Equity · ${r.market.quote}", fmt(equity), "Start  ${fmt(r.metrics.initial)}", Modifier.width(157.dp))
        EquityPlot(d, Modifier.weight(1f).fillMaxHeight().testTag("equity-plot"), jump = true)
    }
}

@Composable
private fun TradeList(d: Desk, known: Int) {
    val r = d.result ?: return
    var reversed by remember { mutableStateOf(true) }
    if (known == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            T("No entries through the current bar", color = dim)
        }
        return
    }
    val lastMark = r.market.bars.close(d.revealed - 1)
    val precision = max(2, decimals(r.costs.tickSize))
    if (d.small) {
        LazyColumn(Modifier.fillMaxSize().testTag("trade-table")) {
            items(known) { index ->
                val row = r.deals[known - index - 1]
                val t = row.trade.asOf(d.revealed) ?: return@items
                val net = t.net(lastMark)
                Row(Modifier.fillMaxWidth().height(51.dp).background(if (d.selected == t.id) tealSurface else panel)
                    .tap("Inspect trade ${t.id}") { d.select(t, focus = true); d.explore(t) }
                    .testTag("deal-${t.id}").padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(t.side.name, Modifier.width(55.dp), if (t.side == Side.LONG) mint else red, 11, strong)
                    Column(Modifier.weight(1f)) {
                        T(r.market.bars.time(t.entry.bar).utc(), color = subtle, size = 11, code = true)
                        V(3)
                        T("${fmt(t.entry.price, precision)}  →  ${fmt(t.exit?.price, precision)}", color = dim, size = 11)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        T(signed(net), color = pnlColor(net), size = 12, code = true, weight = strong)
                        T(t.exitReason ?: "Open", color = dim, size = 11)
                    }
                    H(8)
                    Glyph(Lucide.ChevronRight, dim, 14)
                }
                Rule()
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth().height(29.dp).background(rail).padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        T(if (reversed) "#  ↓" else "#  ↑", Modifier.width(65.dp).tap { reversed = !reversed }, subtle, 11, medium)
        T("Entry (UTC)", Modifier.width(148.dp), dim, 11, medium)
        T("Side", Modifier.width(65.dp), dim, 11, medium)
        for (h in listOf("Open", "Close", "Fees", "Net P&L")) T(h, Modifier.weight(1f), dim, 11, medium, align = TextAlign.End)
        H(16)
        T("Status", Modifier.width(88.dp), dim, 11, medium)
        H(22)
    }
    LazyColumn(Modifier.fillMaxSize().testTag("trade-table")) {
        items(known, key = { if (reversed) known - it else it + 1 }) { index ->
            val raw = r.deals[if (reversed) known - index - 1 else index]
            val t = raw.trade.asOf(d.revealed) ?: return@items
            val net = t.net(lastMark)
            Row(Modifier.fillMaxWidth().height(32.dp)
                .background(if (d.selected == t.id) tealSurface else if (index % 2 == 0) panel else rail)
                .tap { d.select(t, focus = true) }.testTag("deal-${t.id}").padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically) {
                T(t.id, Modifier.width(65.dp), dim, 11, code = true)
                T(r.market.bars.time(t.entry.bar).utc(), Modifier.width(148.dp), subtle, 11, code = true)
                T(t.side.name, Modifier.width(65.dp), if (t.side == Side.LONG) mint else red, 11, strong)
                T(fmt(t.entry.price, precision), Modifier.weight(1f), ink, 11, code = true, align = TextAlign.End)
                T(fmt(t.exit?.price, precision), Modifier.weight(1f), subtle, 11, code = true, align = TextAlign.End)
                T(fmt(t.fees, 3), Modifier.weight(1f), dim, 11, code = true, align = TextAlign.End)
                T(signed(net), Modifier.weight(1f), pnlColor(net), 11, medium, true, align = TextAlign.End)
                H(16)
                T(t.exitReason ?: "Open", Modifier.width(88.dp), if (t.exit != null && raw.ambiguous) gold else subtle, 12)
                ToolButton(Lucide.ChevronRight, "Inspect trade ${t.id}", n = 22, glyph = 15) { d.explore(t) }
            }
        }
    }
}

@Composable
private fun Audit(d: Desk) {
    val r = d.result ?: return
    val events = remember(r) { r.deals.flatMap { deal -> deal.evidence.map { deal to it } } }
    if (events.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(Lucide.ShieldCheck, mint, 18)
                H(10)
                T("No conflicting stop and target touches detected", color = subtle)
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(events.size) { i ->
            val (deal, item) = events[i]
            if (d.small) {
                Row(Modifier.fillMaxWidth().tap { d.explore(deal.trade) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T("#${deal.trade.id}  ·  ${item.at.utc()}", color = subtle, size = 11, code = true)
                        T(item.resolution.caption, color = if (item.unresolved) gold else mint, size = 12)
                    }
                    if (item.unresolved) Action("Check prints", Lucide.Search, height = 30, size = 11) { d.resolve(deal) }
                    else T(item.chosen?.title ?: "Held", color = subtle, size = 12)
                    Glyph(Lucide.ChevronRight, dim)
                }
                Rule()
                return@items
            }
            Row(Modifier.fillMaxWidth().height(37.dp).tap { d.select(deal.trade, true) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                T("#${deal.trade.id}", Modifier.width(68.dp), subtle, 12, medium)
                T(item.at.utc(), Modifier.width(150.dp), dim, 11, code = true)
                T(item.resolution.caption, Modifier.weight(1f), if (item.unresolved) gold else mint, 12, medium)
                if (item.unresolved) T("${signed(item.worstNet, 4)}  /  ${signed(item.bestNet, 4)}",
                    Modifier.weight(1.2f), color = subtle, size = 11, code = true)
                T(item.chosen?.title ?: "Held", Modifier.width(82.dp), color = subtle, size = 12)
                if (item.unresolved) Action("Check prints", Lucide.Search, height = 28, size = 12) { d.resolve(deal) }
                ToolButton(Lucide.ChevronRight, "Fill details", n = 25) { d.explore(deal.trade) }
            }
        }
    }
}
