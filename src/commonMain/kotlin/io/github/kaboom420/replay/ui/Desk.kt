package io.github.kaboom420.replay.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.kaboom420.chart.*
import io.github.kaboom420.chart.binance.BinancePublicFeed
import io.github.kaboom420.chart.binance.MarketFeed
import io.github.kaboom420.indicators.Studies
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.engine.Result
import io.github.kaboom420.replay.script.*
import kotlinx.coroutines.*
import io.github.kaboom420.replay.paper.Station
import io.github.kaboom420.replay.paper.Instrument
import kotlinx.datetime.YearMonth
import kotlin.math.max
import kotlin.math.min

internal enum class Workspace { LIVE, REPLAY, FORWARD, CHALLENGE }
internal enum class Drawer { STRATEGY, TRADE, ASSISTANT, COMPARE, VALIDATE, MATCHES }
internal enum class Editor { CODE, INPUTS, EXECUTION }
internal enum class Shelf { OVERVIEW, TRADES, EQUITY, AUDIT }
internal enum class Modal { ADD_PAIR, SYMBOL, HISTORY, EXAMPLES, TIMEFRAME, METHODS, DATA, SAVE, OPEN, EXPORT, INTEGRATIONS, START, ACCOUNT, ACTIONS }

/** Build all heavy indices off the Compose UI thread. */
internal class DisplayRun(val result: Result) {
    val history = result.market.bars.chart
    val book = result.book
    val equity = Samples(result.equity)
    val identity = result.id
    private val display = CurveDisplay(result.curves)
    val plots get() = display.plots
    val panes get() = display.panes
}

internal class CurveDisplay(curves: List<Curve>) {
    val plots: List<Plot>
    val panes: List<Pane>
    init {
        val mapped = curves.filter { it.spec.visible }.map { c ->
            val p = c.spec
            p to Plot(p.title, Samples(c.values), Color(p.color), when (p.mark) {
                Mark.LINE -> PlotType.LINE
                Mark.STEP -> PlotType.STEP
                Mark.DOTS -> PlotType.DOTS
                Mark.BARS -> PlotType.HISTOGRAM
                Mark.AREA -> PlotType.AREA
            }, if (p.thickness == 1) 1.15.dp else (p.thickness * 0.9f).dp)
        }
        plots = mapped.filter { it.first.overlay }.map { it.second }
        panes = mapped.filterNot { it.first.overlay }.groupBy { it.first.pane ?: "Study" }
            .map { (title, items) -> Pane(title, items.map { it.second }) }
    }
}

internal data class Message(val text: String, val warning: Boolean = false)
internal data class Work(val label: String, val progress: Double? = null)
internal data class ValidationState(val fields: List<InputField>, val name: String, val error: ScriptError? = null)

internal fun validate(text: String, tick: Double): ValidationState = try {
    val plan = Pine.compile(text, tickSize = tick)
    ValidationState(plan.inputs, plan.settings.title)
} catch (e: ScriptError) {
    ValidationState(emptyList(), "Draft", e)
} catch (e: IllegalArgumentException) {
    ValidationState(emptyList(), "Draft", ScriptError(1, 1, e.message ?: "Invalid strategy"))
}

/** The workspace keeps editable drafts separate from the last successful run. */
internal class Desk(
    val scope: CoroutineScope, val archive: Archive = Archive(), val station: Station = Station(scope),
    val liveFeed: MarketFeed = BinancePublicFeed(), val pairs: PairTabs = PairTabs(),
) {
    var selectedAccount by mutableStateOf<String?>(null)
    var paperAccounts by mutableStateOf(false)
    var recentScript by mutableStateOf<String?>(null)
    var afterSave by mutableStateOf(false)
    private class PaperView(small: Boolean) {
        val chart = ChartState(initialBars = if (small) 50.0 else 112.0)
        val controls = ChartControls(Studies, ChartOptions(colors = chartColors, priceWidth = if (small) 80.dp else 97.dp))
    }
    private val savedViews = mutableMapOf<String, PaperView>()
    var paperState by mutableStateOf(ChartState(initialBars = 112.0))
        private set
    var paperControls by mutableStateOf(ChartControls(Studies, ChartOptions(colors = chartColors, priceWidth = 94.dp)))
        private set
    val forward get() = workspace == Workspace.FORWARD
    var small by mutableStateOf(false)

    fun openStation() {
        workspace = Workspace.FORWARD
        playing = false
        maximized = false
    }

    fun selectAccount(item: Station.Slot) {
        if (selectedAccount != item.plan.id) {
            val view = savedViews.getOrPut(item.plan.id) { PaperView(small) }
            paperState = view.chart
            paperControls = view.controls
            paperControls.options = paperControls.options.copy(priceWidth = if (small) 80.dp else 97.dp)
            selectedAccount = item.plan.id
        }
        paperAccounts = false
    }
    val assistant = Assistant(this)
    val source = TextFieldState(Examples.average.code)
    private val savedReplays = mutableMapOf<String, ChartPage>()
    private var replayPage by mutableStateOf(ChartPage(false))
    val chart get() = replayPage.state
    val controls get() = replayPage.controls
    val liveState get() = pairs.page.chart.state
    val liveControls get() = pairs.page.chart.controls
    val liveSymbol get() = pairs.active.symbol
    val liveFrame get() = pairs.active.minutes
    var workspace by mutableStateOf(Workspace.LIVE)
    var modal by mutableStateOf<Modal?>(null)
    var drawer by mutableStateOf<Drawer?>(Drawer.STRATEGY)
    var editor by mutableStateOf(Editor.CODE)
    var shelf by mutableStateOf(Shelf.OVERVIEW)
    var wideEditor by mutableStateOf(false)
    var maximized by mutableStateOf(false)
    var minimized by mutableStateOf(false)
    var run by mutableStateOf<DisplayRun?>(null)
        private set
    val result get() = run?.result
    val market get() = result?.market
    val live get() = workspace == Workspace.LIVE
    val toolbar get() = if (forward) paperControls else if (live) liveControls else controls
    val state get() = if (forward) paperState else if (live) liveState else chart
    var costs by mutableStateOf(Costs(tickSize = 0.1))
    var jumpLine by mutableStateOf<Int?>(null)
    var overrides by mutableStateOf<Map<String, Double>>(emptyMap())
    var settled by mutableStateOf(false)
    var tie by mutableStateOf(Tie.ADVERSE)
    var refine by mutableStateOf(true)
    var assessment by mutableStateOf(validate(Examples.average.code, 0.1))
    var notice by mutableStateOf<Message?>(null)
    var busy by mutableStateOf<Work?>(null)
        private set
    private var job: Job? = null
    var revealed by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
    var speed by mutableIntStateOf(4)
    var selected by mutableStateOf<String?>(null)
    val current get() = selected?.let { result?.deal(it) }?.takeIf { it.trade.entry.bar < revealed }
    val complete get() = result?.until == revealed
    var branch by mutableStateOf<Branch?>(null)
        private set
    private var baseline: DisplayRun? = null
    private var updated: DisplayRun? = null
    var matches by mutableStateOf<Analogues?>(null)
    var comparisons by mutableStateOf<ComparisonSummary?>(null)
    var validation by mutableStateOf<Validation?>(null)
    var round by mutableStateOf<BlindRound?>(null)
    var lock by mutableStateOf<Verdict?>(null)
    var outcome by mutableStateOf<Outcome?>(null)
    var roundSide by mutableStateOf<Pick?>(null)
    var roundState by mutableStateOf(ChartState(102.0))
    val dirty get() = result?.let { it.request.code != source.text.toString() || it.request.inputs != overrides ||
        it.request.costs != costs || it.request.settle != settled || it.request.tie != tie || it.request.refine != refine } ?: false

    fun message(text: String, warning: Boolean = false) { notice = Message(text, warning) }
    fun dismiss() {
        when {
            toolbar.menu != null -> toolbar.menu = null
            modal != null -> { modal = null; afterSave = false }
            state.selectionName != null -> state.clearSelection()
            state.pinnedTrade != null -> state.dismiss()
            forward && paperAccounts -> paperAccounts = false
            state.tool != Tool.CURSOR -> state.tool = Tool.CURSOR
            maximized -> maximized = false
            drawer != null -> drawer = null
            else -> notice = null
        }
    }

    fun perform(label: String, action: suspend Desk.() -> Unit) {
        if (job?.isActive == true) return
        playing = false
        busy = Work(label)
        notice = null
        job = scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                if (scope.isActive) message("Stopped · previous results retained")
                throw e
            } catch (e: ScriptError) {
                message(e.message ?: "Invalid script", true)
                drawer = Drawer.STRATEGY
                editor = Editor.CODE
            } catch (e: Exception) {
                message(e.message?.take(210) ?: "Could not complete the request", true)
            } finally {
                busy = null
            }
        }
    }

    fun cancel() { job?.cancel() }
    private fun report(label: String, fraction: Double? = null) { busy = Work(label, fraction) }
    fun start() {
        if (run != null || busy != null) return
        val latest = currentMonth().minusMonths(1)
        val available = archive.months("BTCUSDT").filter { it <= latest }.lastOrNull()
        if (available == null) demo(activate = false) else {
            val spec = PeriodSpec("BTCUSDT", available.firstDay, available.plusMonths(1).firstDay)
            open(spec, 15, online = false, funding = archive.hasFunding(spec), activate = false)
        }
    }

    fun demo(activate: Boolean = true) = perform("Preparing generated sample") {
        val m = withContext(Dispatchers.Default) { Market.sample() }
        load(m, Costs(tickSize = 0.01), activate)
    }

    fun open(
        spec: PeriodSpec, minutes: Int, online: Boolean, funding: Boolean,
        filters: Boolean = false, activate: Boolean = true,
    ) {
        modal = null
        perform(if (online) "Downloading market history" else "Opening local history") {
            val m = archive.open(spec, minutes, online, funding) { report(it) }
            val limits = if (filters) {
                if (online) Limits.refresh(spec.symbol, archive.root)
                else requireNotNull(Limits.read(spec.symbol, archive.root)) { "Contract rules have not been cached" }
            } else null
            val changeSymbol = spec.symbol != market?.symbol
            val tick = limits?.tick ?: if (changeSymbol) suggestedTick(spec.symbol) else costs.tickSize
            load(m, costs.copy(tickSize = tick, funding = funding, limits = limits, lot = if (changeSymbol) 0.0 else costs.lot), activate)
        }
    }

    fun snapshot(symbol: String, minutes: Int) {
        modal = null
        perform("Loading completed Binance candles") {
            load(archive.snapshot(symbol, minutes), costs.copy(funding = false, tickSize = suggestedTick(symbol),
                limits = null, lot = 0.0))
        }
    }

    fun openLive() {
        workspace = Workspace.LIVE
        playing = false
    }

    fun symbol(name: String) {
        openPair(Instrument(name, if (live) liveFrame else market?.bars?.minutes ?: 15), pin = live)
    }

    /** A history switch preserves the selected dates and never opens a virtual trading account. */
    fun openPair(item: Instrument, pin: Boolean = true) {
        modal = null
        if (live) {
            pairs.pin(item, small)
            return
        }
        if (busy != null) return
        if (pin) pairs.pin(item, small, select = false)
        val current = market
        if (current?.symbol == item.symbol) {
            frame(item.minutes)
        } else if (current?.origin == Origin.ARCHIVE) {
            val spec = PeriodSpec(item.symbol, current.source.start.utcDay(), current.source.until.utcDay())
            val limits = costs.limits != null
            val online = !archive.cached(spec) || costs.funding && !archive.hasFunding(spec) ||
                limits && runCatching { Limits.read(item.symbol, archive.root) }.getOrNull() == null
            open(spec, item.minutes, online = online, funding = costs.funding, filters = limits)
        } else snapshot(item.symbol, item.minutes)
    }

    fun frame(minutes: Int) {
        modal = null
        if (live) {
            pairs.frame(minutes, small)
            return
        }
        val m = market ?: return
        if (minutes == m.bars.minutes) return
        if (m.origin == Origin.REST) snapshot(m.symbol, minutes)
        else perform("Building ${intervalName(minutes)} bars") {
            val next = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                m.frame(minutes) { ctx.ensureActive() }
            }
            load(next, costs)
        }
    }

    fun loadFilters() {
        val m = market ?: return
        perform("Reading public contract filters") {
            val rules = Limits.refresh(m.symbol, archive.root)
            costs = costs.copy(limits = rules, tickSize = rules.tick)
            message("Current rules loaded · run again to apply")
        }
    }

    private fun request(c: Costs): Request = Request(source.text.toString(), c, overrides, tie, refine, settled)

    private suspend fun calculate(m: Market, spec: Request): DisplayRun = withContext(Dispatchers.Default) {
        val ctx = currentCoroutineContext()
        val r = Engine.run(m, spec, progress = { report("Running strategy", it) }, check = { ctx.ensureActive() })
        report("Indexing positions")
        ctx.ensureActive()
        DisplayRun(r)
    }

    private suspend fun load(m: Market, assumptions: Costs, activate: Boolean = true) {
        val next = calculate(m, request(assumptions))
        costs = assumptions
        publish(next, reset = true, activate = activate)
    }

    fun backtest() {
        val m = market ?: return
        val spec = request(costs).copy(tapes = result?.request?.tapes.orEmpty())
        perform("Compiling strategy") {
            publish(calculate(m, spec), reset = false)
            message("Backtest finished · ${count(m.bars.size)} bars · ${result?.elapsedMs} ms")
        }
    }

    private fun clearResearch() {
        branch = null
        baseline = null
        updated = null
        matches = null
        comparisons = null
        validation = null
    }

    fun publish(next: DisplayRun, reset: Boolean, activate: Boolean = true) {
        clearResearch()
        round = null
        lock = null
        outcome = null
        roundSide = null
        selected = null
        chart.dismiss()
        if (drawer !in setOf(Drawer.STRATEGY, Drawer.ASSISTANT)) drawer = if (small) null else Drawer.STRATEGY
        run = next
        val m = next.result.market
        revealed = next.result.until
        if (reset) {
            // Keep view state only. The previous run and its potentially multi-year arrays can be reclaimed.
            val key = "${m.origin}/${m.label}/${m.bars.start}/${m.bars.until}"
            replayPage = savedReplays.getOrPut(key) { ChartPage(small, m.symbol) }
            replayPage.resize(small)
            chart.clearSelection()
            chart.tool = Tool.CURSOR
        }
        controls.options = controls.options.copy(symbol = m.symbol, quote = m.quote, priceRange = null,
            decimals = max(2, decimals(next.result.costs.tickSize)))
        if (activate) workspace = Workspace.REPLAY
    }

    fun example(item: Example) {
        editCode(item.code)
        modal = null
    }

    fun editCode(text: String) {
        source.setTextAndPlaceCursorAtEnd(text)
        overrides = emptyMap()
        editor = Editor.CODE
        drawer = Drawer.STRATEGY
        assessment = validate(text, costs.tickSize)
    }

    fun seek(amount: Int, follow: Boolean = true) {
        val r = result ?: return
        revealed = amount.coerceIn(1, r.until)
        if (follow) chart.follow()
        if (complete) playing = false
        if (current == null) {
            selected = null
            if (drawer == Drawer.TRADE) drawer = Drawer.STRATEGY
        }
        if (!complete) {
            if (drawer in setOf(Drawer.COMPARE, Drawer.VALIDATE, Drawer.MATCHES)) drawer = Drawer.STRATEGY
            if (shelf == Shelf.AUDIT) shelf = Shelf.TRADES
        }
    }

    fun togglePlayback() {
        if (complete) seek(min(40, max(1, revealed / 10)))
        playing = !playing
        chart.follow()
        chart.dismiss()
    }

    fun select(t: Trade, focus: Boolean = false) {
        if (run == null || t.entry.bar >= revealed) return
        playing = false
        selected = t.id
        if (focus) {
            chart.focus(t.entry.bar, max(48.0, min(160.0, chart.bars)))
            chart.pin(t.id)
        }
    }

    fun explore(t: Trade) {
        select(t)
        drawer = Drawer.TRADE
        chart.dismiss()
        maximized = false
    }

    fun historyStep(direction: Int) {
        val r = result ?: return
        val i = current?.let { it.trade.id.toInt() - 1 } ?: r.countAt(revealed)
        val target = r.deals.getOrNull((i + direction).coerceIn(0, max(0, r.countAt(revealed) - 1))) ?: return
        select(target.trade, focus = true)
    }

    fun move(t: Trade, price: Double) {
        if (!complete) return message("Finish replay before comparing the full path", true)
        val base = baseline ?: run ?: return
        perform("Replaying with the new stop") {
            val (b, next) = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                val b = Branch.move(base.result, t.id, price) { ctx.ensureActive() }
                b to DisplayRun(b.revised)
            }
            baseline = base
            updated = next
            branch = b
            scenario(true)
        }
    }

    fun scenario(after: Boolean) {
        val b = branch ?: return
        run = if (after) updated else baseline
        selected = (if (after) b.after else b.before).trade.id
        chart.dismiss()
        drawer = Drawer.COMPARE
        maximized = false
    }

    fun resetBranch() {
        if (branch == null) return
        scenario(false)
        clearResearch()
        drawer = Drawer.TRADE
    }

    fun resolve(d: Deal, csv: okio.Path? = null) {
        val original = run ?: return
        val conflict = d.evidence.firstOrNull { it.unresolved } ?: return
        perform("Checking the trade sequence") {
            val prior = original.result
            val tape = if (csv == null) PrintSequence.fetch(prior.market, conflict.at, archive.root)
            else withContext(fileDispatcher) {
                val bars = prior.market.source
                val i = ((conflict.at - bars.start) / bars.step).toInt()
                PrintSequence.parse(prior.market.symbol, bars[i], bars.step, Storage.readText(csv, 12_000_000))
            }
            val r = calculate(prior.market, prior.request.copy(tapes = prior.request.tapes + (conflict.at to tape)))
            publish(r, false)
            r.result.deals.firstOrNull { it.key == d.key }?.let { explore(it.trade) }
        }
    }

    fun alternative() {
        val old = result ?: return
        val next = if (old.request.tie == Tie.ADVERSE) Tie.FAVORABLE else Tie.ADVERSE
        perform("Checking the opposite tie assumption") {
            val revised = calculate(old.market, old.request.copy(tie = next, changed = null))
            tie = next
            publish(revised, false)
            message("$next first · change in final equity ${signed(revised.result.metrics.equity - old.metrics.equity,4)}")
        }
    }

    fun validateInput(key: String, candidates: List<Double>) {
        val r = result ?: return
        perform("Running walk-forward validation") {
            validation = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                walkForward(r.market, r.request, key, candidates, progress = { report("Validating", it) }) { ctx.ensureActive() }
            }
        }
    }

    fun find(d: Deal) {
        val r = result ?: return
        drawer = Drawer.MATCHES
        matches = null
        comparisons = null
        perform("Looking for earlier windows") {
            val instruments = mutableListOf<Market>()
            val m = r.market
            if (m.origin == Origin.ARCHIVE) {
                // Reserve room for the open chart and simulation while loading comparable windows.
                val bytesPerMarket = 56L * (m.source.size + if (m.bars === m.source) 0 else m.bars.size)
                val maxMarkets = (memoryBudget() / 3 / bytesPerMarket).coerceAtLeast(1)
                for (symbol in watchlist.filter { it != m.symbol }) {
                    if (instruments.size + 1 >= maxMarkets) break
                    val spec = PeriodSpec(symbol, m.source.start.utcDay(), m.source.until.utcDay())
                    if (!archive.cached(spec) || r.costs.funding && !archive.hasFunding(spec)) continue
                    instruments += archive.open(spec, m.bars.minutes, includeFunding = r.costs.funding) { report(it) }
                    if (instruments.sumOf { it.source.size.toLong() } >= 6_000_000L) break
                }
            }
            if (instruments.isEmpty()) instruments += m
            report("Ranking prior windows")
            matches = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                Analogues.search(r, d, instruments) { ctx.ensureActive() }
            }
        }
    }

    fun newRound() {
        val r = result ?: return
        perform("Preparing a hidden window") {
            round = withContext(Dispatchers.Default) { BlindRound.create(r) }
            lock = null
            outcome = null
            roundSide = null
            roundState = ChartState(102.0)
            workspace = Workspace.CHALLENGE
            maximized = false
        }
    }
}
