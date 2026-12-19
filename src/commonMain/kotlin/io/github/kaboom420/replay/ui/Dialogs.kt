package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.Library
import io.github.kaboom420.replay.paper.Revision
import io.github.kaboom420.replay.engine.*
import kotlinx.coroutines.*
import okio.Path
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth

@Composable
internal fun Dialogs(d: Desk, item: Modal, mcp: @Composable () -> Unit) {
    val close = { d.modal = null; d.afterSave = false }
    when (item) {
        Modal.ADD_PAIR -> AddPair(d, close)
        Modal.SYMBOL -> if (d.live) AddPair(d, close) else Symbols(d, close)
        Modal.HISTORY -> History(d, close)
        Modal.TIMEFRAME -> Sheet("Chart interval", close, 415) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val current = if (d.live) d.liveFrame else d.market?.bars?.minutes
                for (n in intervals) Action(intervalName(n), active = n == current, height = 37,
                    modifier = Modifier.width(72.dp), border = outline) { d.frame(n) }
            }
            V(15)
            T("Buckets align to UTC. Incomplete edge candles are excluded.", color = dim, size = 12, lines = 3)
        }
        Modal.EXAMPLES -> Sheet("Strategy examples", close) {
            T("Choose an editable template. Save the current draft first if you want to keep it.",
                color = dim, size = 13, lines = 3)
            V(12)
            for (ex in Examples.all) {
                val active = ex.code == d.source.text.toString()
                Row(Modifier.fillMaxWidth().clip(corner()).background(if (active) tealSurface else clear)
                    .tap { d.example(ex) }.testTag("example-${ex.name}").padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Glyph(Lucide.FileCode2, if (active) mint else dim, 19)
                    H(12)
                    Column(Modifier.weight(1f)) {
                        T(ex.name, weight = strong, color = if (active) mint else ink)
                        V(4)
                        T(ex.description, color = subtle, size = 12, lines = 3)
                    }
                    H(10)
                    Glyph(if (active) Lucide.Check else Lucide.ChevronRight)
                }
            }
        }
        Modal.METHODS, Modal.DATA -> Methods(d, close)
        Modal.SAVE -> Save(d, close)
        Modal.OPEN -> Open(d, close)
        Modal.EXPORT -> Export(d, close)
        Modal.ACTIONS -> Sheet("Backtest tools", close) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("Validate", Lucide.FlaskConical) { close(); d.drawer = Drawer.VALIDATE }
                Action("Export", Lucide.Download, border = outline) { d.modal = Modal.EXPORT }
                Action("Methods", Lucide.Info, border = outline) { d.modal = Modal.METHODS }
                if (d.branch != null) Action("Compare", Lucide.GitCompareArrows, border = outline) {
                    close()
                    d.drawer = Drawer.COMPARE
                }
            }
        }
        Modal.START -> StartForward(d, close)
        Modal.ACCOUNT -> AccountDetails(d, close)
        Modal.INTEGRATIONS -> mcp()
    }
}

@Composable
private fun Symbols(d: Desk, close: () -> Unit) {
    Sheet("Choose a perpetual contract", close, 440) {
        var filter by remember { mutableStateOf("") }
        val market = d.market
        val archive = market?.origin == Origin.ARCHIVE && !d.live
        val live = d.live
        Input("Binance USD-M", filter, placeholder = "Search or enter a symbol", tag = "symbol-search") {
            filter = it.uppercase().filter(Char::isLetterOrDigit).take(22)
        }
        V(10)
        val rows = (watchlist + listOfNotNull(filter.takeIf { symbolPattern.matches(it) }))
            .filter { it.contains(filter) }.distinct()
        val active = if (live) d.liveSymbol else market?.symbol
        for (symbol in rows) {
            val cached = remember(symbol, market) {
                archive && d.archive.cached(PeriodSpec(symbol, market.source.start.utcDay(), market.source.until.utcDay()))
            }
            Row(Modifier.fillMaxWidth().clip(corner()).background(if (symbol == active) tealSurface else clear)
                .tap { if (symbol == active) close() else d.symbol(symbol) }.testTag("symbol-$symbol")
                .padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                AssetBadge(symbol, 22)
                H(10)
                T(symbol, Modifier.weight(1f), color = if (symbol == active) mint else ink, weight = medium)
                T(when {
                    live -> "Live"
                    !archive -> "Recent candles"
                    cached -> "Cached"
                    else -> "Download"
                }, color = if (cached) mint else dim, size = 12)
                H(9)
                Glyph(if (symbol == active) Lucide.Check else if (archive && !cached) Lucide.Download
                    else Lucide.ChevronRight, dim, 15)
            }
        }
        if (rows.isEmpty()) T("Enter a USD-M pair ending in USDT or USDC.", color = dim)
        V(12)
        T(if (archive) "The same period will be used. Missing public data will be downloaded."
            else "Public Binance data only. No account or API key is required.", color = dim, size = 12, lines = 3)
    }
}

@Composable
private fun History(d: Desk, close: () -> Unit) {
    val month = remember { currentMonth().firstDay }
    val m = d.market
    val hasArchive = m != null && m.origin == Origin.ARCHIVE
    var symbol by remember { mutableStateOf(m?.symbol?.takeIf { symbolPattern.matches(it) } ?: "BTCUSDT") }
    var start by remember {
        mutableStateOf((if (hasArchive) m.source.start.utcDay() else month.minusMonths(1)).toString())
    }
    var untilDay by remember {
        mutableStateOf((if (hasArchive) m.source.until.utcDay() else month).minusDays(1).toString())
    }
    var funding by remember { mutableStateOf(if (hasArchive) d.costs.funding else true) }
    var filters by remember { mutableStateOf(d.costs.limits != null) }
    var offline by remember { mutableStateOf(false) }
    var minutes by remember { mutableIntStateOf(m?.bars?.minutes ?: 15) }
    val spec = remember(start, untilDay, symbol) {
        runCatching {
            val exclusive = LocalDate.parse(untilDay).plusDays(1)
            require(exclusive <= todayUtc()) { "Select completed UTC days" }
            PeriodSpec(symbol, LocalDate.parse(start), exclusive)
        }
    }
    val s = spec.getOrNull()
    val ready = remember(s, d.archive, filters, funding) {
        s != null && d.archive.cached(s) && (!funding || d.archive.hasFunding(s)) &&
            (!filters || runCatching { Limits.read(s.symbol, d.archive.root) }.getOrNull() != null)
    }
    Sheet("Market history", close, 555) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            AssetBadge(symbol, 28)
            Input("USD-M pair", symbol, Modifier.weight(1f), tag = "history-symbol") {
                symbol = it.uppercase().filter(Char::isLetterOrDigit).take(22)
            }
            for (ticker in if (d.small) listOf("BTC", "ETH") else listOf("BTC", "ETH", "SOL")) {
                Action(ticker, height = 30, size = 12, active = symbol == ticker + "USDT") { symbol = ticker + "USDT" }
            }
        }
        V(17)
        Subtitle("Completed months")
        V(9)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((n, title) in listOf(1 to "1M", 3 to "3M", 6 to "6M", 12 to "1Y", 24 to "2Y", 48 to "4Y")) {
                val a = month.minusMonths(n).toString()
                val b = month.minusDays(1).toString()
                Action(title, active = start == a && untilDay == b, border = outline, height = 32, tag = "months-$n") {
                    start = a; untilDay = b
                }
            }
        }
        V(14)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Input("From · UTC", start, Modifier.weight(1f), tag = "history-start") { start = it }
            Input(if (d.small) "Through · UTC" else "Through · UTC inclusive", untilDay, Modifier.weight(1f), tag = "history-end") { untilDay = it }
        }
        V(15)
        Subtitle("Chart interval")
        V(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (n in intervals) Action(intervalName(n), active = n == minutes, size = 12, height = 29,
                tag = "history-frame-$n") { minutes = n }
        }
        V(10)
        Rule()
        V(7)
        Toggle("Include historical funding", funding) { funding = it }
        Toggle("Apply today's contract filters to the full period", filters) { filters = it }
        Toggle("Offline · only open cached data", offline) { offline = it }
        V(9)
        if (s != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (ready) mint else gold)
                H(8)
                T(if (ready) "Cached" else if (offline) "Incomplete local history" else "Download required",
                    color = if (ready) mint else gold, size = 12, weight = medium)
                Spacer(Modifier.weight(1f))
                T("${count(s.minutes)} min  /  ${count(s.minutes / minutes)} bars", color = subtle, size = 11, code = true)
            }
        } else T("Use a valid pair and completed UTC dates in YYYY-MM-DD format.", color = gold, lines = 2)
        V(10)
        T("Downloads are public and checksum-verified. A missing minute stops the import. The most recent dates may not be published yet.",
            color = dim, size = 12, lines = 4)
        V(16)
        @Composable fun open(modifier: Modifier) {
            Button(if (ready) "Open history" else "Download & run", if (ready) Lucide.Play else Lucide.Download,
                modifier, enabled = d.busy == null && s != null && (!offline || ready), tag = "load-history") {
                if (s != null) d.open(s, minutes, online = !offline && !ready, funding = funding, filters = filters)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val width = if (d.small) Modifier.weight(1f) else Modifier
            Action("Sample", Lucide.ChartLine, width, size = 12, border = outline) { close(); d.demo() }
            H(7)
            Action("Latest 499", Lucide.Activity, width, size = 12, border = outline,
                enabled = !offline && symbolPattern.matches(symbol)) { d.snapshot(symbol, minutes) }
            if (!d.small) {
                Spacer(Modifier.weight(1f))
                open(Modifier)
            }
        }
        if (d.small) {
            V(9)
            open(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Methods(d: Desk, close: () -> Unit) {
    val r = d.result ?: return
    val m = r.metrics
    val c = r.costs
    Sheet("How this run was calculated", close, 550) {
        ValueRow("Instrument", r.market.label)
        ValueRow("Source", r.market.origin.caption)
        ValueRow("Range · UTC", r.market.period)
        ValueRow("Raw interval", intervalName(r.market.source.minutes))
        ValueRow("Starting capital", "${fmt(c.capital)} ${r.market.quote}")
        ValueRow("Allocation", "${compact(c.allocation)} ${c.sizeMode}")
        ValueRow("Fee per fill", "${compact(c.feeBps)} bp")
        ValueRow("Adverse slippage", c.slippageTicks?.let { "$it ticks" } ?: "${compact(c.slippageBps)} bp")
        ValueRow("Limit fills", if (c.limitTicks == 0) "On touch" else "${c.limitTicks} ticks through")
        ValueRow("Price tick", compact(c.tickSize))
        if (c.limits != null) ValueRow("Filter snapshot", c.limits.observed.utc())
        else ValueRow("Lot step", if (c.lot == 0.0) "Fractional" else compact(c.lot))
        ValueRow("Funding", if (c.funding) "On" else "Off")
        if (c.funding) ValueRow("Estimated mark prices", count(r.market.funding.count { it.estimated }))
        V(12)
        Rule()
        V(12)
        ValueRow("Filled trade pairs", count(m.closed))
        ValueRow("Rejected by sizing", count(m.rejected))
        ValueRow("Net open P&L", signed(m.openNet))
        ValueRow("Fees paid", fmt(m.fees))
        ValueRow("Slippage in fills", fmt(m.slippage))
        ValueRow("Funding cash flow", signed(m.funding, 5))
        ValueRow("Expectancy per close", fmt(m.expectancy, 4))
        ValueRow("Exposure", "${fmt(m.exposure)}%")
        ValueRow("Buy & hold", pct(m.benchmark))
        ValueRow("Daily Sharpe", fmt(m.sharpe))
        ValueRow("Unresolved / reviewed", "${count(m.unresolved)} / ${count(m.conflicts)}")
        V(12)
        T("Market orders fill at the next open. Stops pay slippage. Targets use limit prices with opening improvement. " +
            "Drawdown uses closing equity. Daily Sharpe uses UTC closes, zero risk-free rate and 365 days. " +
            "Open positions are marked without a hypothetical exit fee unless final settlement is enabled.",
            lines = 10, color = subtle)
        V(10)
        T("Volume priority, queue position, leverage, liquidation, borrowing and market impact are outside this model. " +
            "A simulation cannot guarantee future returns.", color = dim, size = 12, lines = 6)
        V(13)
        SelectionContainer { T("ID  ${r.id}", color = dim, size = 11, code = true, lines = 2) }
    }
}

@Composable
private fun Save(d: Desk, close: () -> Unit) {
    var name by remember { mutableStateOf(d.assessment.name) }
    Sheet("Save strategy", close) {
        Input("Name", name, tag = "save-name") { name = it }
        V(14)
        T("Save a new .pine file with its own inputs and execution settings. Existing revisions and forward accounts stay unchanged.",
            lines = 4, color = subtle)
        V(13)
        if (browser) {
            T("This site saves scripts in the browser. Other pages on the same origin can access site storage. " +
                "Keep secrets out of the editor. Export important work before clearing site data.",
                color = gold, size = 12, lines = 8)
        } else SelectionContainer { T(Library.scripts.toString(), color = dim, code = true, size = 11, lines = 5) }
        V(20)
        Button("Save new revision", Lucide.Save, enabled = name.isNotBlank(), tag = "save-new") {
            val code = d.source.text.toString()
            val forward = d.afterSave
            d.afterSave = false
            close()
            d.perform("Saving strategy") {
                val values = d.overrides.toMap()
                val terms = d.costs
                val f = withContext(fileDispatcher) { Library.save(name, code, overrides = values, costs = terms) }
                recentScript = f.name
                if (forward) modal = Modal.START else message("Saved ${f.name}")
            }
        }
    }
}

@Composable
private fun Open(d: Desk, close: () -> Unit) {
    val files = remember { Library.list() }
    fun read(file: Path?) {
        if (file == null) return
        close()
        d.perform("Reading strategy") {
            if (file.parent == Library.scripts && file.name.endsWith(".pine")) {
                val revision = withContext(fileDispatcher) { Revision.read(file) }
                editCode(revision.code)
                overrides = revision.preset.overrides
                val terms = revision.preset.costs
                val matching = terms.limits == null || terms.limits.symbol == market?.symbol
                costs = terms.copy(limits = terms.limits?.takeIf { matching },
                    tickSize = if (matching) terms.tickSize else costs.tickSize,
                    funding = terms.funding && !market?.funding.isNullOrEmpty())
                recentScript = file.name
            } else editCode(withContext(fileDispatcher) { Library.source(file) })
            message("Opened ${file.name} · review before running")
        }
    }
    Sheet("Open strategy", close) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (desktop) Button("Choose file", Lucide.FolderOpen) { read(Library.choose("Open strategy source")) }
            Action("Examples", Lucide.BookOpen, border = outline) { d.modal = Modal.EXAMPLES }
        }
        V(18)
        Subtitle("Saved revisions")
        V(9)
        if (files.isEmpty()) T("Saved strategies will appear here.", color = dim, size = 13)
        for (file in files) {
            Row(Modifier.fillMaxWidth().clip(corner()).tap { read(file) }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Lucide.FileCode2, dim)
                H(10)
                T(file.name, Modifier.weight(1f))
                Glyph(Lucide.ChevronRight)
            }
        }
    }
}

@Composable
private fun Export(d: Desk, close: () -> Unit) {
    val r = d.result ?: return
    var include by remember { mutableStateOf(true) }
    Sheet("Export research bundle", close) {
        T(r.settings.title, size = 16, weight = strong)
        V(10)
        T("A ZIP with strategy source, settings, trade history, decision values, ambiguous fills and dataset checksums. " +
            "Market archives and credentials are excluded.", lines = 6, color = subtle)
        V(12)
        Toggle("Include bar-by-bar equity CSV", include) { include = it }
        V(15)
        SelectionContainer { T(Library.reports.toString(), color = dim, code = true, size = 11, lines = 5) }
        V(16)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Export ZIP", Lucide.Download, tag = "do-export") {
                close()
                d.perform("Writing research bundle") {
                    val file = withContext(fileDispatcher) {
                        val ctx = currentCoroutineContext()
                        Library.report(r, includeEquity = include) { ctx.ensureActive() }
                    }
                    message("Exported ${file.name}")
                }
            }
            if (desktop) Action("Open folder", Lucide.FolderOpen, border = outline) {
                runCatching { Library.openFolder(Library.reports) }.onFailure { d.message(it.message ?: "Folder unavailable", true) }
            }
        }
    }
}
