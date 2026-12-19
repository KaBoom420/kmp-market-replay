package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.MarketChart
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.paper.Instrument

/** Only Live chart consumes real-time quotes. Historical and blind views cannot see those prices. */
@Composable
internal fun ObservePairs(d: Desk) {
    val tabs = d.pairs
    if (d.live || d.modal == Modal.ADD_PAIR) {
        LaunchedEffect(tabs) { if (tabs.contracts.isEmpty()) tabs.loadContracts() }
    }
    if (d.live) {
        val symbols = tabs.rows.map { it.symbol }.toSet()
        LaunchedEffect(tabs, symbols) { tabs.stream(symbols) }
        val page = tabs.page
        val precision = tabs.contracts[page.instrument.symbol]?.precision
        LaunchedEffect(page, precision) {
            if (precision != null) {
                val controls = page.chart.controls
                controls.options = controls.options.copy(decimals = precision)
            }
        }
    }
}

@Composable
internal fun LivePriceChart(d: Desk, modifier: Modifier) {
    val page = d.pairs.page
    LaunchedEffect(page, page.reconnect, d.liveFeed) { page.collect(d.liveFeed) }
    Column(modifier.background(canvas)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(30.dp),
            verticalAlignment = Alignment.CenterVertically) {
            T(page.instrument.label, weight = strong, size = 12)
            H(12)
            Dot(if (page.fresh) mint else gold, 5)
            H(6)
            T(page.status, Modifier.weight(1f), color = if (page.fresh) mint else gold, size = 11)
            if (!page.fresh) ToolButton(Lucide.RefreshCw, "Reconnect", n = 27, glyph = 14, tag = "retry-live") {
                page.retry()
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            MarketChart(page.history, Modifier.fillMaxSize().testTag("live-price-chart"),
                page.chart.state, controls = page.chart.controls, toolbar = false)
            if (page.history.size == 0) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AssetBadge(d.liveSymbol, 36)
                V(9)
                T(page.status, color = subtle, weight = medium)
                if (page.status != "Connecting") {
                    V(5)
                    Action("Open offline backtest", Lucide.ChartCandlestick, color = mint) { d.workspace = Workspace.REPLAY }
                }
            }
        }
    }
}

private fun Desk.selectedPair(): Instrument? {
    if (live) return pairs.active
    val current = market ?: return null
    if (!symbolPattern.matches(current.symbol)) return null
    return Instrument(current.symbol, current.bars.minutes)
}

private fun Desk.pairRows(selected: Instrument?): List<Instrument> =
    if (selected == null || selected in pairs.rows) pairs.rows else listOf(selected) + pairs.rows

@Composable
private fun BringIntoView(rows: List<Instrument>, selected: Instrument?, list: LazyListState) {
    LaunchedEffect(selected, rows) {
        val index = rows.indexOf(selected)
        if (index >= 0) {
            val info = list.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.index == index }
            if (row == null || row.offset < 0 || row.offset + row.size > info.viewportEndOffset) list.scrollToItem(index)
        }
    }
}

@Composable
internal fun PairRail(d: Desk, width: Dp) {
    val tabs = d.pairs
    val tight = !d.live && width < 1280.dp && d.drawer != null
    val slim = tabs.compact || tight
    val chosen = d.selectedPair()
    val rows = d.pairRows(chosen)
    val list = rememberLazyListState()
    BringIntoView(rows, chosen, list)
    Column(Modifier.width(if (slim) 84.dp else 223.dp).fillMaxHeight().background(rail)
        .testTag("pair-rail")) {
        Row(Modifier.height(51.dp).fillMaxWidth().padding(horizontal = if (slim) 6.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (!slim) {
                T("Pairs", size = 15, weight = strong)
                H(8)
                T(count(rows.size), Modifier.clip(corner(5)).background(elevated).padding(horizontal = 6.dp, vertical = 2.dp),
                    color = subtle, size = 11, weight = medium)
                Spacer(Modifier.weight(1f))
            }
            if (!tight) ToolButton(if (slim) Lucide.PanelLeftOpen else Lucide.PanelLeftClose,
                if (slim) "Expand pairs" else "Collapse pairs", n = 32, tag = "pair-collapse") { tabs.toggle() }
            else T("Pairs", weight = medium, size = 11, color = subtle)
            ToolButton(Lucide.Plus, "Add pair", n = 32, glyph = 19, color = mint, tag = "add-pair") {
                d.modal = Modal.ADD_PAIR
            }
        }
        Rule()
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("pair-list"), state = list,
            contentPadding = PaddingValues(horizontal = if (slim) 6.dp else 9.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(rows, key = { it.key }) { item ->
                PairCard(d, item, item == chosen, slim)
            }
        }
        if (!slim) {
            Rule()
            Column(Modifier.fillMaxWidth().padding(11.dp)) {
                if (d.live) T("24h change   ·   Funding rate", color = dim, size = 11)
                else T(if (d.market?.origin == Origin.ARCHIVE) "Same dates for every pair" else "Recent closed candles",
                    color = dim, size = 11)
                V(10)
                Button("Add pair", Lucide.Plus, Modifier.fillMaxWidth(), tag = "add-pair-wide") { d.modal = Modal.ADD_PAIR }
            }
        }
        if (!tabs.saved) T(if (slim) "Unsaved" else "Pair list could not be saved", Modifier.padding(7.dp),
            color = gold, size = 11, lines = 2)
        ReopenPair(d, slim)
    }
}

@Composable
private fun PairCard(d: Desk, item: Instrument, current: Boolean, slim: Boolean) {
    val actions = remember { MutableInteractionSource() }
    val hot by actions.collectIsHoveredAsState()
    val tabs = d.pairs
    val enabled = d.live || d.busy == null
    val canClose = tabs.rows.size > 1 && item in tabs.rows && (!current || d.live)
    val background = when { current -> Color(0xFF112B2E); hot -> hover; else -> Color(0xFF151E2A) }
    val border = when { current -> Color(0xFF258878); hot -> outline; else -> divider }
    val shape = corner(10)
    Box(Modifier.fillMaxWidth().clip(shape).background(background).border(1.dp, border, shape)
        .hoverable(actions).semantics { selected = current }.testTag("pair-${item.key}")
        .tap(item.label) { if (enabled && !current) d.openPair(item) }) {
        if (slim) {
            Column(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AssetBadge(item.symbol, 22)
                V(4)
                T(item.symbol, color = if (current) mint else ink, size = 10, weight = strong)
                V(2)
                T(intervalName(item.minutes), color = subtle, size = 10)
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    AssetBadge(item.symbol, 24)
                    H(8)
                    T(item.symbol, Modifier.weight(1f), color = if (current) mint else ink, size = 13, weight = strong)
                    T(intervalName(item.minutes), Modifier.clip(corner(5)).background(if (current) mint.copy(alpha = 0.1f)
                        else outline.copy(alpha = 0.54f)).padding(horizontal = 5.dp, vertical = 2.dp),
                        color = if (current) mint else subtle, size = 11, weight = medium)
                    if (canClose && hot) H(22)
                }
                if (d.live) LiveQuote(tabs, item)
            }
        }
        if (canClose && hot) Box(Modifier.align(Alignment.TopEnd).padding(top = if (slim) 0.dp else 10.dp, end = if (slim) 0.dp else 6.dp)) {
            ToolButton(Lucide.X, "Remove ${item.label}", n = 24, glyph = 14,
                tag = "remove-${item.key}") { tabs.close(item, d.small) }
        }
        if (slim) Hint(item.label, hot)
    }
}

@Composable
private fun LiveQuote(tabs: PairTabs, item: Instrument) {
    val quote = tabs.quotes[item.symbol]
    val tick = tabs.contracts[item.symbol]?.precision
    val recentTicker = quote != null && tabs.clock - quote.tickerAt in -30_000L..20_000L
    val recentMark = quote != null && tabs.clock - quote.markAt in -30_000L..20_000L
    val stale = tabs.reconnecting || (quote != null && !recentTicker && !recentMark)
    val last = quote?.trade?.takeIf { recentTicker || stale }
    val change = quote?.change?.takeIf { recentTicker }
    val shade = when {
        stale || change == null || change == 0.0 -> dim
        change > 0.0 -> mint
        else -> red
    }
    V(7)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val price = last ?: quote?.mark
        T(if (price == null) "—" else fmt(price, tick ?: 4), Modifier.weight(1f),
            if (stale) dim else ink, size = 14, weight = medium, code = true)
        H(3)
        T(if (stale) "Stale" else if (last == null && quote?.mark != null) "Mark" else pct(change),
            Modifier.clip(corner(4)).background(shade.copy(alpha = 0.09f)).padding(horizontal = 5.dp, vertical = 2.dp),
            color = shade, size = 11, weight = medium)
    }
    V(4)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T("Funding", Modifier.weight(1f), color = dim, size = 11)
        T(if (stale || quote == null || !recentMark) "—" else pct(quote.rate, 4),
            color = if (stale) dim else subtle, size = 11, code = true)
    }
}

@Composable
private fun ReopenPair(d: Desk, short: Boolean) {
    val closed = d.pairs.recentlyClosed ?: return
    Action(if (short) "" else "Reopen ${closed.label}", Lucide.Undo2,
        label = "Reopen ${closed.label}", modifier = if (d.small) Modifier else Modifier.fillMaxWidth(),
        size = 11, tag = "reopen-pair", color = mint) { d.pairs.reopen(d.small) }
}

@Composable
internal fun PairStrip(d: Desk, short: Boolean) {
    val chosen = d.selectedPair()
    val rows = d.pairRows(chosen)
    val list = rememberLazyListState()
    BringIntoView(rows, chosen, list)
    Row(Modifier.fillMaxWidth().height(if (short) 37.dp else 46.dp).background(rail).padding(horizontal = 5.dp)
        .testTag("pair-strip"), verticalAlignment = Alignment.CenterVertically) {
        Action("", Lucide.Plus, label = "Add pair", height = 32, glyph = 19, color = mint, fill = tealSurface,
            tag = "add-pair") { d.modal = Modal.ADD_PAIR }
        H(5)
        LazyRow(Modifier.weight(1f), state = list, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            items(rows, key = { it.key }) { item ->
                val active = item == chosen
                Row(Modifier.clip(corner()).background(if (active) tealSurface else elevated)
                    .semantics { this.selected = active }.tap(item.label) { if (!active) d.openPair(item) }
                    .testTag("pair-${item.key}").padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AssetBadge(item.symbol, 19)
                    H(5)
                    T(item.symbol, weight = medium, size = 11, color = if (active) mint else ink)
                    H(6)
                    T(intervalName(item.minutes), size = 10, color = if (active) mint else subtle)
                }
            }
        }
        ReopenPair(d, true)
    }
    Rule()
}
