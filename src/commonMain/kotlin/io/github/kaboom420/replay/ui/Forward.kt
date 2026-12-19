package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.Deal
import io.github.kaboom420.replay.paper.*

private val Phase.tint: Color get() = when (this) {
    Phase.ERROR -> red
    Phase.LIVE -> mint
    Phase.READY, Phase.CONNECTING, Phase.LOADING -> blue
    Phase.PAUSED -> dim
    else -> gold
}

@Composable
internal fun StationActions(d: Desk, short: Boolean) {
    val feeds by d.station.connections.collectAsState()
    val slots by d.station.accounts.collectAsState()
    if (feeds > 0) {
        if (!short) {
            Dot(mint)
            H(8)
            T("$feeds ${if (feeds == 1) "feed" else "feeds"}", color = subtle, size = 12)
            H(12)
        }
        Action(if (short) "" else "Pause all", Lucide.Pause, label = "Pause all", height = 33,
            border = outline, tag = "pause-all") { d.station.pauseAll() }
        H(8)
    } else if (slots.isNotEmpty()) {
        Action(if (short) "" else "Resume all", Lucide.Play, label = "Resume all", height = 33,
            border = outline, tag = "resume-all") { slots.forEach { it.start() } }
        H(8)
    }
    Button(if (short) "New test" else "New forward test", Lucide.Plus, tag = "forward-setup",
        enabled = d.busy == null) { d.modal = Modal.START }
}

@Composable
internal fun Forward(d: Desk) {
    val list by d.station.accounts.collectAsState()
    val issues by d.station.issues.collectAsState()
    val current = list.firstOrNull { it.plan.id == d.selectedAccount } ?: list.firstOrNull()
    LaunchedEffect(current) {
        if (current != null) {
            if (d.selectedAccount != current.plan.id) d.selectAccount(current)
            d.paperControls.options = d.paperControls.options.copy(symbol = current.plan.instrument.label,
                decimals = decimals(current.plan.terms.tickSize), quote = current.plan.instrument.quote)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("forward")) {
        val narrow = maxWidth < 815.dp
        val landscape = maxHeight < 405.dp
        if (current == null) {
            ForwardWelcome(d, issues)
        } else {
            Row(Modifier.fillMaxSize()) {
                if (!narrow && !d.maximized) {
                    AccountList(d, list, issues, current, Modifier.width(if (this@BoxWithConstraints.maxWidth > 1200.dp) 325.dp else 266.dp))
                    Box(Modifier.fillMaxHeight().width(1.dp).background(divider))
                }
                if (!narrow || !d.paperAccounts || d.maximized) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        AccountScreen(d, current, narrow, landscape)
                    }
                } else {
                    AccountList(d, list, issues, current, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ForwardWelcome(d: Desk, issues: List<String>) {
    Box(Modifier.fillMaxSize().background(canvas).verticalScroll(rememberScrollState()).padding(20.dp),
        contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 546.dp).fillMaxWidth().padding(vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).background(tealSurface, corner(13)), contentAlignment = Alignment.Center) {
                    Glyph(Lucide.Radio, mint, 23)
                }
                H(14)
                Column {
                    Subtitle("Forward testing")
                    V(4)
                    T("Virtual capital  /  Binance USD-M", color = subtle, size = 12, weight = medium)
                }
            }
            V(22)
            T("Run your strategy on live prices", size = 26, weight = bold, lines = 2, spacing = -0.75f)
            V(11)
            T("Choose a saved Pine revision, add pairs and intervals, then follow each account independently. No exchange keys are needed.",
                size = 14, color = subtle, lines = 6)
            V(23)
            Column(Modifier.fillMaxWidth().background(panel, corner(12)).border(1.dp, divider, corner(12)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for ((icon, title, note) in listOf(
                    Triple(Lucide.FileCode2, "Pinned code", "An edit in the backtester leaves earlier accounts unchanged."),
                    Triple(Lucide.ChartCandlestick, "One feed per pair and interval", "Strategies can share quotes while keeping separate balances."),
                    Triple(Lucide.HardDrive, "Local journal", "Pause and resume with the same positions and trade history."),
                )) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(icon, mint, 18)
                    H(16)
                    Column {
                        T(title, weight = strong, lines = 2)
                        V(3)
                        T(note, size = 12, color = dim, lines = 3)
                    }
                }
            }
            V(22)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button("New forward test", Lucide.Plus, height = 40, tag = "new-forward") { d.modal = Modal.START }
                Action("Backtest editor", Lucide.CodeXml, border = outline, height = 40) {
                    d.workspace = Workspace.REPLAY
                    d.drawer = Drawer.STRATEGY
                }
            }
            if (issues.isNotEmpty()) {
                V(16)
                T("${issues.size} saved accounts failed verification. Their files were left untouched.",
                    color = red, lines = 4)
            }
        }
    }
}

@Composable
private fun AccountList(
    d: Desk, slots: List<Station.Slot>, issues: List<String>, current: Station.Slot, modifier: Modifier,
) {
    var filter by remember { mutableStateOf("") }
    val rows = remember(slots, filter) { slots.filter {
        it.plan.instrument.label.contains(filter.trim(), true) || it.plan.name.contains(filter.trim(), true)
    } }
    Column(modifier.fillMaxHeight().background(rail)) {
        Row(Modifier.height(52.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            T("Accounts", Modifier.weight(1f), weight = strong, size = 15)
            T(count(rows.size), color = dim, size = 12, code = true)
            H(8)
            ToolButton(Lucide.Plus, "New forward test", n = 30) { d.modal = Modal.START }
        }
        if (slots.size >= 5) {
            Input("Filter by pair or script", filter, Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                tag = "filter-accounts") { filter = it }
            V(12)
        }
        if (issues.isNotEmpty()) {
            T("${issues.size} journals could not be verified.", Modifier.padding(12.dp), color = red, lines = 2)
        }
        Rule()
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.plan.id }) { slot ->
                val selected = slot == current
                val s by slot.state.collectAsState()
                val a = s.account
                val name = slot.plan.instrument
                Row(Modifier.fillMaxWidth().background(if (selected) Color(0xFF10292A) else rail)
                    .tap("View ${name.label}") { d.selectAccount(slot) }.testTag("account-${slot.plan.id}")) {
                    Box(Modifier.height(100.dp).width(3.dp).background(if (selected) mint else clear))
                    Column(Modifier.weight(1f).padding(horizontal = 13.dp, vertical = 13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AssetBadge(name.symbol, 20)
                            H(8)
                            T(name.symbol, weight = strong)
                            H(7)
                            T(intervalName(name.minutes), color = dim, size = 11)
                            Spacer(Modifier.weight(1f))
                            T(pct(a?.percent), color = pnlColor(a?.percent ?: 0.0), code = true, size = 12, weight = medium)
                        }
                        V(9)
                        T(slot.plan.name.removeSuffix(".pine"), Modifier.fillMaxWidth(), color = subtle, size = 12)
                        V(9)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(s.phase.tint)
                            H(7)
                            T(s.phase.caption, Modifier.weight(1f), color = s.phase.tint, size = 11, weight = medium)
                            T(a?.open?.trade?.side?.name ?: "FLAT", color = dim, size = 11, code = true)
                            H(10)
                            T("${a?.closed?.size ?: 0} closed", color = dim, size = 11)
                        }
                    }
                }
                Rule()
            }
        }
        V(6)
        TextNote("Independent virtual balances. Orders stop when this app is closed.")
        V(8)
    }
}

@Composable
private fun TextNote(text: String) = T(text, Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
    color = dim, size = 12, lines = 5)

/** A single chart receives a different observed prefix when the selected account changes. */
private class ChartSource(var current: AccountView) : CandleSource {
    override val size get() = current.size
    override fun get(index: Int): Candle = if (index < current.bars.size) current.bars[index] else checkNotNull(current.forming)
    val prices = PriceHistory(this)

    fun update(next: AccountView) {
        if (current === next) return
        val affected = (minOf(current.bars.size, next.bars.size) - 1).coerceAtLeast(0)
        current = next
        prices.refreshTail(affected)
    }
}

private fun explanation(plan: Plan, deal: Deal): List<TradeTab> {
    val signal = deal.signal
    val why = TradeTab("Why here?", "Line ${signal.guardLine}   ${signal.guard}\nPrevious close → signal close",
        buildList {
            add(TradeField("Order", "${deal.key.tag} · line ${signal.orderLine}"))
            for (i in signal.names.indices) {
                add(TradeField(signal.names[i], "${compact(signal.before[i])} → ${compact(signal.now[i])}"))
            }
        }, deal.trade.entry.bar)
    val source = TradeTab("Account", "${plan.name} · ${plan.sha.take(10)}", listOf(
        TradeField("Fill", "${deal.enteredAt.utc()} UTC"),
        TradeField("Interval", intervalName(plan.instrument.minutes)),
        TradeField("Fee / fill", "${compact(plan.terms.feeBps)} bp"),
        TradeField("Mode", "Paper"),
    ), deal.trade.entry.bar)
    return listOf(why, source)
}

@Composable
private fun ColumnScope.AccountScreen(d: Desk, slot: Station.Slot, narrow: Boolean, landscape: Boolean) {
    val plan = slot.plan
    val snapshot by slot.state.collectAsState()
    val account = snapshot.account
    var showTrades by remember(plan.id) { mutableStateOf(false) }
    val phase = snapshot.phase
    val resume = phase == Phase.PAUSED || phase == Phase.ERROR
    BoxWithConstraints(Modifier.fillMaxWidth().height(if (narrow) 58.dp else 65.dp).background(panel)) {
        val short = maxWidth < 650.dp
        Row(Modifier.fillMaxSize().padding(horizontal = if (narrow) 7.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (narrow && !d.maximized) {
                ToolButton(Lucide.List, "Accounts", tag = "list-accounts") { d.paperAccounts = true }
                H(4)
            }
            if (!short) {
                AssetBadge(plan.instrument.symbol, 29)
                H(11)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(plan.instrument.label, weight = strong, size = if (short) 13 else 15)
                    if (!short) {
                        H(15)
                        T(compact(account?.last?.close ?: Double.NaN), color = subtle, code = true, size = 13)
                    }
                }
                V(3)
                T(plan.name, color = dim, size = 11, weight = medium)
            }
            Dot(phase.tint)
            H(6)
            T(phase.caption, color = phase.tint, size = if (short) 11 else 12, weight = medium)
            H(if (short) 3 else 14)
            ToolButton(Lucide.Info, "Account settings and code", tag = "account-info") { d.modal = Modal.ACCOUNT }
            if (!short || d.maximized) ToolButton(if (d.maximized) Lucide.Minimize2 else Lucide.Maximize2,
                "Toggle chart focus") { d.maximized = !d.maximized }
            H(if (short) 3 else 8)
            Action(if (short) "" else if (resume) "Resume" else "Pause",
                if (resume) Lucide.Play else Lucide.Pause, border = if (resume) mint else outline,
                color = if (resume) mint else ink, label = if (resume) "Resume account" else "Pause account",
                enabled = phase !in setOf(Phase.LOADING, Phase.STOPPING), tag = "switch-account") {
                if (resume) slot.start() else slot.pause()
            }
        }
    }
    Rule()
    snapshot.notice?.let { text ->
        T(text, Modifier.fillMaxWidth().background(elevated).padding(10.dp), color = phase.tint, size = 12, lines = 4)
    }
    if (account == null || account.size < 1) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            T(if (phase == Phase.PAUSED) "Resume to load live prices" else if (phase == Phase.ERROR) "Resume to retry"
                else "Waiting for a public price snapshot…", color = dim)
        }
        return
    }

    val chart = remember(plan.id) { ChartSource(account) }
    LaunchedEffect(snapshot) { chart.update(account) }
    val trades = remember(plan.id, account.closed.size, account.open?.trade) { account.deals.map { it.trade } }
    val lookup = remember(plan.id, account.closed.size, account.open?.trade) { account.deals.associateBy { it.trade.id } }
    val tabs = remember(plan.id, lookup) { { t: Trade -> lookup[t.id]?.let { explanation(plan, it) }.orEmpty() } }
    val fields = remember(plan.id, account.studies) { CurveDisplay(account.studies) }
    if (!landscape || d.maximized) {
        PaperTools(d, account.size)
        Rule()
    }
    MarketChart(chart.prices, Modifier.weight(1f).fillMaxWidth().testTag("paper-chart"), d.paperState,
        controls = d.paperControls, trades = trades, tradeTabs = tabs, toolbar = false,
        plots = fields.plots, panes = fields.panes)

    if (!d.maximized && !landscape) {
        Rule()
        Row(Modifier.fillMaxWidth().height(41.dp).background(panel).padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Nav("Balance", !showTrades, tag = "paper-balance") { showTrades = false }
            Nav("Trades", showTrades, count = count(trades.size), tag = "paper-trades") { showTrades = true }
            Spacer(Modifier.weight(1f))
            val position = account.open?.trade
            val color = when (position?.side) { null -> dim; Side.LONG -> mint; Side.SHORT -> red }
            T(position?.side?.name ?: "FLAT", color = color, weight = strong, code = true, size = 12)
            if (!narrow) {
                H(9)
                T(position?.let { "${compact(it.size)} units  ·  ${signed(account.unrealized)}" }
                    ?: if (account.waiting) "Order pending" else "No position", color = dim, size = 12)
            }
            H(12)
        }
        Rule()
        if (showTrades) Ledger(d, account)
        else Balances(account, plan.instrument.quote)
    }
}

@Composable
private fun Balances(a: AccountView, quote: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(94.dp).background(panel)) {
        val small = maxWidth < 620.dp
        Row(Modifier.fillMaxSize().padding(horizontal = if (small) 12.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            @Composable fun field(label: String, value: String, note: String, color: Color = ink) {
                Column(Modifier.weight(1f)) {
                    T(label, color = dim, size = 12, weight = medium)
                    V(5)
                    T(value, color = color, size = if (small) 16 else 18, weight = strong)
                    V(5)
                    T(note, color = subtle, size = 11)
                }
            }
            field("Equity", fmt(a.equity), quote)
            field("Net P&L", signed(a.change), pct(a.percent), pnlColor(a.change))
            if (!small) field("Realized", signed(a.realized), "${a.closed.size} closed", pnlColor(a.realized))
            field("Fees", fmt(a.fees), "${count(a.rejected)} rejected")
            if (!small) field("Win rate", if (a.closed.isEmpty()) "—" else "${fmt(100.0 * a.wins / a.closed.size, 1)}%",
                "${count(a.wins)} winners")
        }
    }
}

@Composable
private fun Ledger(d: Desk, a: AccountView) {
    val deals = remember(a.bars.size, a.open?.trade, a.closed.size) { a.deals.asReversed() }
    val mark = a.last?.close ?: return
    if (deals.isEmpty()) {
        Box(Modifier.height(95.dp).fillMaxWidth().background(panel), contentAlignment = Alignment.Center) {
            T("Waiting for the first signal", color = dim)
        }
    } else {
        LazyColumn(Modifier.fillMaxWidth().height(138.dp).background(panel)) {
            items(deals, key = { it.trade.id }) { deal ->
                val t = deal.trade
                val result = deal.net(mark)
                Row(Modifier.fillMaxWidth().tap {
                    d.paperState.focus(t.entry.bar, 80.0)
                    d.paperState.pin(t.id)
                }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(t.side.name, Modifier.width(57.dp), if (t.side == Side.LONG) mint else red, 12, strong)
                    T(deal.enteredAt.utc(), Modifier.weight(1f), subtle, 11, code = true)
                    T(if (deal.ambiguous) "Uncertain" else deal.reason?.title ?: "Open", color = dim, size = 12)
                    T(signed(result), Modifier.width(81.dp), pnlColor(result), 12, strong, true,
                        align = androidx.compose.ui.text.style.TextAlign.End)
                }
                Rule()
            }
        }
    }
}

@Composable
private fun PaperTools(d: Desk, size: Int) {
    val controls = d.paperControls
    val state = d.paperState
    BoxWithConstraints(Modifier.fillMaxWidth().height(43.dp).background(rail)) {
        val small = maxWidth < 610.dp
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically) {
                ToolButton(Lucide.ChartCandlestick, "Appearance") { controls.menu = ChartMenu.APPEARANCE }
                Action(if (small) "" else "Indicators", Lucide.ChartSpline, label = "Indicators",
                    color = if (controls.studies.isEmpty()) subtle else mint) {
                    if (controls.studies.isEmpty()) controls.edit() else controls.menu = ChartMenu.STUDIES
                }
                Action(if (small) "" else "Draw", Lucide.Shapes, label = "Drawing tools") { controls.menu = ChartMenu.DRAWINGS }
                H(5)
                VRule()
                H(5)
                val shown = controls.options.showTrades
                Action(if (small) "" else "Trades", Lucide.ArrowLeftRight, label = "Trade rectangles",
                    color = if (shown) mint else dim) { controls.options = controls.options.copy(showTrades = !shown) }
                ToolButton(Lucide.Scan, "Fit") { state.fit(size) }
                ToolButton(Lucide.RotateCcw, "Reset") { state.reset() }
                Action("Follow", if (small) null else Lucide.SkipForward, height = 28, size = 12,
                    color = mint, fill = tealSurface) { state.follow() }
            }
            HistoryActions(d.state, labels = this@BoxWithConstraints.maxWidth >= 830.dp)
        }
    }
}
