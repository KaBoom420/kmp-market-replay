package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.Library
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.script.InputKind
import kotlin.math.*

@Composable
private fun StudyBody(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
internal fun Inspect(d: Desk, ask: (Deal) -> Unit) {
    val r = d.result ?: return
    val current = d.current
    PaneTitle("Trade ${current?.trade?.id ?: ""}", Lucide.ScanLine, mint, { d.drawer = Drawer.STRATEGY }) {
        ToolButton(Lucide.ChevronLeft, "Previous trade", n = 30) { d.historyStep(-1); d.chart.dismiss() }
        ToolButton(Lucide.ChevronRight, "Next trade", n = 30) { d.historyStep(1); d.chart.dismiss() }
    }
    if (current == null) {
        T("Select a trade to see its decision.", Modifier.padding(16.dp), color = dim, lines = 3)
        return
    }
    val t = current.trade.asOf(d.revealed) ?: return
    val trade = t.copy(tabs = r.explain(t))
    key(trade.id) {
        StudyBody {
            val value = t.net(r.market.bars.close(d.revealed - 1))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val side = if (trade.side == Side.LONG) mint else red
                T(trade.side.name, Modifier.background(side.copy(alpha = 0.1f), corner(5))
                    .padding(horizontal = 9.dp, vertical = 4.dp), side, 12, strong)
                H(9)
                T(trade.exitReason ?: "Open", Modifier.weight(1f), subtle, 13)
                T("${signed(value, 3)} ${r.market.quote}", color = pnlColor(value), size = 14, weight = strong)
            }
            ValueRow("Entry → exit", "${compact(t.entry.price)} → ${t.exit?.price?.let(::compact) ?: "Open"}")
            ValueRow("Stop / target", "${t.stop?.let(::compact) ?: "—"} / ${t.target?.let(::compact) ?: "—"}")
            Rule()
            val why = trade.tabs.first()
            T("Why this candle?", size = 16, weight = strong)
            T(why.note, Modifier.fillMaxWidth().background(canvas, corner()).padding(11.dp),
                blue, 12, code = true, lines = 16)
            for (field in why.fields) ValueRow(field.label, field.value,
                if (field.emphasis == 0) ink else if (field.emphasis > 0) mint else red, n = 12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Source line", Lucide.Code, height = 32, size = 12, border = outline,
                    enabled = !d.dirty, tag = "source-line") {
                    d.drawer = Drawer.STRATEGY
                    d.editor = Editor.CODE
                    d.goTo(current.signal.guardLine)
                }
                Action("Focus", Lucide.Scan, height = 32, size = 12, border = outline) {
                    d.chart.focus(t.entry.bar, 68.0)
                }
            }
            if (t.exit != null) {
                Rule()
                val flow = trade.tabs.last()
                Subtitle("Fills")
                T(flow.note, color = if (current.ambiguous) gold else subtle, lines = 5, size = 12)
                for (field in flow.fields) ValueRow(field.label, field.value, n = 12)
                if (d.complete && current.ambiguous) {
                    if (r.request.refine) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Action("Check prints", Lucide.Search, height = 30, size = 12, border = outline) { d.resolve(current) }
                            if (desktop) Action("Import CSV", Lucide.FileUp, height = 30, size = 12, border = outline) {
                                Library.choose("Import one candle · id,time_ms,price,quantity")?.let { d.resolve(current, it) }
                            }
                        }
                    }
                    Action("Run opposite fill rule", Lucide.GitCompareArrows, size = 12, color = gold) { d.alternative() }
                }
            }
            Rule()
            Subtitle("Research")
            if (d.complete && d.branch == null) {
                if (t.stop != null) {
                    var stop by remember { mutableStateOf(fmt(t.stop, decimals(r.costs.tickSize)).replace(",", "")) }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Input("Alternative stop", stop, Modifier.weight(1f), tag = "alternative-stop") { stop = it }
                        Action("Compare", Lucide.GitCompareArrows, border = outline, height = 36, size = 12,
                            enabled = stop.toDoubleOrNull()?.isFinite() == true, tag = "compare-stop") {
                            stop.toDoubleOrNull()?.let { d.move(t, it) }
                        }
                    }
                    T("Or drag the stop edge of the selected position on the chart.", color = dim, size = 12, lines = 3)
                }
                Button("Find similar entries", Lucide.ScanLine, Modifier.fillMaxWidth(), tag = "find-similar") { d.find(current) }
            }
            if (d.branch != null) Action("Back to comparison", Lucide.GitCompareArrows) { d.drawer = Drawer.COMPARE }
            Action("Ask about this decision", Lucide.Sparkles, color = violet, border = outline,
                modifier = Modifier.fillMaxWidth()) { ask(current) }
        }
    }
}

@Composable
internal fun ComparePanel(d: Desk) {
    val b = d.branch ?: return
    val changed = d.result === b.revised
    PaneTitle("Stop comparison", Lucide.GitCompareArrows, mint, { d.drawer = Drawer.STRATEGY })
    StudyBody {
        T("Trade #${b.before.trade.id} · ${b.before.trade.side.name}", weight = strong, size = 16)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Action("Original", active = !changed, modifier = Modifier.weight(1f), border = outline, tag = "original") {
                d.scenario(false)
            }
            Action("Edited stop", active = changed, modifier = Modifier.weight(1f), border = outline, tag = "changed") {
                d.scenario(true)
            }
        }
        ValueRow("Original stop", fmt(b.before.trade.stop, decimals(b.base.costs.tickSize)))
        ValueRow("Edited stop", fmt(b.after.trade.stop, decimals(b.base.costs.tickSize)))
        Rule()
        Subtitle("Selected trade")
        ValueRow("Before", signed(b.before.net(b.base.mark), 4))
        ValueRow("After", signed(b.after.net(b.revised.mark), 4))
        ValueRow("Trade difference", signed(b.isolated, 4), pnlColor(b.isolated))
        Rule()
        Subtitle("Entire replay")
        ValueRow("Original equity", fmt(b.base.metrics.equity, 4))
        ValueRow("Edited equity", fmt(b.revised.metrics.equity, 4))
        ValueRow("Portfolio difference", signed(b.portfolio, 4), pnlColor(b.portfolio))
        ValueRow("Later effects", signed(b.later, 4), pnlColor(b.later))
        T("The position keeps this stop. Later entries, quantities and exits were recomputed from the original source.",
            color = dim, size = 12, lines = 5)
        Rule()
        ValueRow("Missed entries", count(b.missed.size))
        ValueRow("New entries", count(b.extra.size))
        ValueRow("Other exits changed", count(b.differentExits))
        for ((title, list, after) in listOf(Triple("Missed", b.missed, false), Triple("New", b.extra, true))) {
            for (row in list.take(5)) {
                val label = "$title  #${row.trade.id}   ${b.base.market.bars.time(row.trade.entry.bar).utc()}"
                Action(label, Lucide.ArrowRight, color = blue, height = 29, size = 12) {
                    d.scenario(after)
                    d.select(row.trade, true)
                }
            }
        }
        Button("Return to original", Lucide.RotateCcw, Modifier.fillMaxWidth(), tag = "restore") { d.resetBranch() }
    }
}

@Composable
internal fun MatchesPanel(d: Desk) {
    PaneTitle("Similar entries", Lucide.ScanLine, mint, { d.drawer = Drawer.TRADE })
    val a = d.matches
    StudyBody {
        if (a == null) {
            T(if (d.busy == null) "Select a later trade or load more history." else "Matching past windows…",
                color = dim, lines = 3)
            return@StudyBody
        }
        T("${a.reference.symbol}  ·  ${a.reference.at.utc()}", weight = strong, size = 14)
        T("${count(a.eligible)} earlier windows. Matching compares price paths, returns, volume, range and local volatility over ${a.length} bars.",
            color = subtle, size = 12, lines = 5)
        T("One control per match, same instrument and UTC session, nearest volatility. No shared windows. " +
            "Outcome is measured over the next ${a.horizon} bars at full fractional notional including costs.",
            color = dim, size = 12, lines = 6)
        Rule()
        val comparison = d.comparisons
        if (comparison == null) {
            Subtitle("Locked sample · ${a.matched.size} pairs")
            for (pair in a.matched) {
                ValueRow(pair.example.symbol, pair.example.at.utc(), color = ink, n = 12)
                ValueRow("Control", pair.control.at.utc(), color = dim, n = 11)
            }
            Button("Reveal outcomes", Lucide.Eye, Modifier.fillMaxWidth(), tag = "reveal-matches") {
                d.comparisons = a.reveal()
            }
        } else {
            ValueRow("Mean outcome", pct(comparison.mean, 3), pnlColor(comparison.mean))
            ValueRow("Mean control", pct(comparison.controlMean, 3), pnlColor(comparison.controlMean))
            ValueRow("Median difference", signed(comparison.medianGap, 3) + " pp", pnlColor(comparison.medianGap))
            Rule()
            Subtitle("Matched / control")
            for (pair in comparison.values) {
                T("${pair.match.example.symbol} · ${pair.match.example.at.utc()}", color = dim, size = 12, code = true)
                ValueRow("${pct(pair.examplePercent)}   /   ${pct(pair.controlPercent)}",
                    "${signed(pair.difference)} pp", pnlColor(pair.difference), 12)
            }
            T("Exploratory comparison. Similarity does not establish a predictive edge.", color = gold, lines = 3, size = 12)
        }
    }
}

@Composable
internal fun ValidationPanel(d: Desk) {
    val r = d.result ?: return
    PaneTitle("Walk-forward test", Lucide.FlaskConical, mint, { d.drawer = Drawer.STRATEGY })
    val fields = r.inputs.filter { it.kind != InputKind.TOGGLE }
    StudyBody {
        if (fields.isEmpty() || d.branch != null) {
            T("Use a baseline strategy with at least one numeric input.", color = dim, lines = 3)
            return@StudyBody
        }
        T("Choose on earlier data, then measure on three later windows. The comparison keeps the original parameter.",
            color = subtle, lines = 5, size = 13)
        var selected by remember(r) { mutableStateOf(fields.first()) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (field in fields) Action(field.title, active = selected == field, height = 30, border = outline, size = 12) {
                selected = field
                d.validation = null
            }
        }
        var values by remember(selected) {
            val delta = selected.step ?: max(1.0, round(selected.value * 0.2))
            val items = listOf(selected.value - delta, selected.value, selected.value + delta)
                .filter { it >= (selected.minimum ?: -1e9) && it <= (selected.maximum ?: 1e9) }
            mutableStateOf(items.joinToString(", ") { it.toString().removeSuffix(".0") })
        }
        Input("Values, separated by commas", values, tag = "sweep-values") { values = it; d.validation = null }
        val candidates = values.split(',').map { it.trim().toDoubleOrNull() }
        val valid = candidates.all { it?.isFinite() == true } && candidates.distinct().size in 2..16
        Button("Validate out of sample", Lucide.Play, Modifier.fillMaxWidth(), valid && d.complete, "sweep-run") {
            d.validateInput(selected.key, candidates.filterNotNull())
        }
        T("Rolling training window of half the sample. Pick by net P&L. Each held-out window starts flat and closes at its last bar.",
            lines = 5, size = 12, color = dim)
        d.validation?.let { v ->
            Rule()
            ValueRow("Selected values", pct(v.outOfSample), pnlColor(v.outOfSample))
            ValueRow("Unchanged", pct(v.unchanged), pnlColor(v.unchanged))
            for ((i, fold) in v.folds.withIndex()) {
                Rule()
                T("Fold ${i + 1}  ·  ${r.market.bars.time(fold.split).utcDay()}", color = subtle, weight = medium)
                ValueRow(selected.title, compact(fold.picked))
                ValueRow("Training", pct(fold.train.percent))
                ValueRow("Held out", pct(fold.test.percent), pnlColor(fold.test.percent))
                ValueRow("Original control", pct(fold.control.percent))
            }
        }
    }
}
