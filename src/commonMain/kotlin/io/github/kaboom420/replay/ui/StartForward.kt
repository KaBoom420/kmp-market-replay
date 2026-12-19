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
import io.github.kaboom420.replay.engine.Limits
import io.github.kaboom420.replay.paper.*
import io.github.kaboom420.replay.script.Pine
import kotlinx.coroutines.withContext

private fun pairs(raw: String) = raw.uppercase().split(Regex("[,;\\s]+")).filter(String::isNotBlank).distinct()
private fun String.amount() = replace(',', '.').toDoubleOrNull()?.takeIf(Double::isFinite)

@Composable
internal fun StartForward(d: Desk, close: () -> Unit) {
    val files = remember { Library.list() }
    var selected by remember { mutableStateOf(files.firstOrNull { it.name == d.recentScript } ?: files.firstOrNull()) }
    var choose by remember { mutableStateOf(false) }
    val version = remember(selected) { selected?.let { runCatching { Revision.read(it) } } }
    val saved = version?.getOrNull()
    val parsed = remember(saved) {
        saved?.let {
            runCatching { Pine.compile(it.code, it.preset.overrides, it.preset.costs.tickSize) }
        }
    }
    val prefs = saved?.preset?.costs
    val settings = parsed?.getOrNull()?.settings
    var names by remember {
        mutableStateOf(d.market?.symbol?.takeIf { symbolPattern.matches(it) } ?: d.liveSymbol)
    }
    var periods by remember { mutableStateOf(setOf(if (d.market?.origin == Origin.SAMPLE) d.liveFrame else d.market?.bars?.minutes ?: d.liveFrame)) }
    val symbols = remember(names) { pairs(names) }
    val invalid = symbols.firstOrNull { !symbolPattern.matches(it) }
    var capital by remember(selected) { mutableStateOf((settings?.capital ?: prefs?.capital ?: 1000.0).toString().removeSuffix(".0")) }
    var fee by remember(selected) { mutableStateOf((settings?.feeBps ?: prefs?.feeBps ?: 5.0).toString().removeSuffix(".0")) }
    var slip by remember(selected) { mutableStateOf((prefs?.slippageBps ?: 1.0).toString().removeSuffix(".0")) }
    var filters by remember { mutableStateOf(true) }
    val total = periods.size * symbols.size

    fun saveCurrent() {
        d.afterSave = true
        d.modal = Modal.SAVE
    }

    Sheet("New forward test", close, 562) {
        Subtitle("Saved strategy")
        V(7)
        if (files.isEmpty()) {
            T("Save a Pine strategy in the backtest editor first. Each account keeps an independent copy of the exact source and its inputs.",
                color = subtle, lines = 6)
        } else {
            Row(Modifier.fillMaxWidth().clip(corner()).background(canvas).border(1.dp, outline, corner())
                .tap("Select saved strategy") { choose = !choose }.testTag("choose-saved").padding(11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Lucide.FileCode2, mint)
                H(9)
                T(selected?.name.orEmpty(), Modifier.weight(1f), weight = medium)
                Glyph(if (choose) Lucide.ChevronUp else Lucide.ChevronDown)
            }
            if (choose) {
                V(4)
                Column(Modifier.fillMaxWidth().heightIn(max = 166.dp).background(canvas, corner())
                    .verticalScroll(rememberScrollState()).padding(6.dp)) {
                    for (file in files) Action(file.name, modifier = Modifier.fillMaxWidth(), active = file == selected) {
                        selected = file
                        choose = false
                    }
                }
            }
        }
        V(8)
        val problem = (version?.exceptionOrNull() ?: parsed?.exceptionOrNull())?.message
        if (problem != null) T(problem, color = red, lines = 5, size = 12)
        val hasCurrent = saved?.code == d.source.text.toString() && saved.preset.overrides == d.overrides
        if (!hasCurrent && d.assessment.error == null) {
            Action("Save editor as a revision", Lucide.Save, color = mint, height = 32, tag = "forward-save") { saveCurrent() }
            V(5)
        }
        if (saved == null || prefs == null || settings == null) {
            Action("Open strategy editor", Lucide.CodeXml, border = outline) {
                close()
                d.workspace = Workspace.REPLAY
                d.drawer = Drawer.STRATEGY
            }
            return@Sheet
        }
        T("${saved.preset.sha.take(10)}   ·   ${parsed.getOrThrow().inputs.size} inputs   ·   immutable copy",
            color = dim, size = 11, code = true)
        V(16)
        Input("Pairs · separate with commas", names, placeholder = "BTCUSDT, ETHUSDT", tag = "paper-symbols") {
            names = it.take(500)
        }
        V(7)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (s in (d.pairs.rows.map { it.symbol } + watchlist).distinct()) {
                Action(s, active = s in symbols, fill = elevated, height = 28, size = 11, tag = "add-$s") {
                    names = (if (s in symbols) symbols - s else symbols + s).joinToString(", ")
                }
            }
        }
        if (invalid != null) T("Check $invalid. Use a USD-M pair ending in USDT or USDC.", color = gold, lines = 3, size = 12)
        V(15)
        Subtitle("Intervals")
        V(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (frame in intervals) {
                Action(intervalName(frame), active = frame in periods, height = 30, size = 12,
                    fill = elevated, tag = "forward-$frame") {
                    periods = if (frame in periods) periods - frame else periods + frame
                }
            }
        }
        V(15)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Input("Capital", capital, Modifier.weight(1.18f), tag = "paper-capital", enabled = settings.capital == null) { capital = it }
            Input("Fee · bp", fee, Modifier.weight(1f), enabled = settings.feeBps == null) { fee = it }
            val ticks = settings.slippageTicks ?: prefs.slippageTicks
            Input(if (ticks == null) "Slip · bp" else "Slip · ticks", ticks?.toString() ?: slip,
                Modifier.weight(1f), enabled = ticks == null) { slip = it }
        }
        V(6)
        Toggle("Apply public Binance contract rules", filters) { filters = it }
        if (!filters) T("Estimated tick size and fractional quantities. Orders ignore exchange minimums.",
            color = gold, size = 12, lines = 4)
        V(6)
        T("Each account starts flat in its quote currency. Pine settings override disabled fields. Fees apply per fill. No leverage, liquidation or funding.",
            color = dim, size = 12, lines = 5)
        V(5)
        T("Only public data is used. Keep the app open. After a pause, past candles warm the strategy and the first fresh quote rechecks stops.",
            color = dim, size = 12, lines = 5)
        V(16)
        val inputsValid = capital.amount()?.let { it in 0.01..1e12 } == true && fee.amount()?.let { it in 0.0..1000.0 } == true &&
            slip.amount()?.let { it in 0.0..1000.0 } == true
        if (total > 48) T("Start up to 48 accounts in one batch.", color = gold, lines = 2)
        Button(if (total == 1) "Start virtual account" else "Start $total virtual accounts", Lucide.Play,
            Modifier.fillMaxWidth(), enabled = d.busy == null && inputsValid && total in 1..48 && invalid == null,
            tag = "start-forward", height = 42) {
            val keys = symbols.flatMap { s -> periods.sorted().map { Instrument(s, it) } }
            val cash = checkNotNull(capital.amount())
            val charge = checkNotNull(fee.amount())
            val friction = checkNotNull(slip.amount())
            close()
            d.perform("Preparing $total virtual accounts") {
                val plans = withContext(fileDispatcher) {
                    val rules = if (filters) Limits.refreshAll(symbols) else emptyMap()
                    keys.map { key -> saved.account(key, cash, rules[key.symbol], charge, friction) }
                }
                var first = true
                for (plan in plans) {
                    val account = station.add(plan)
                    if (first) {
                        selectAccount(account)
                        first = false
                    }
                }
                message(if (total == 1) "Virtual account started" else "$total virtual accounts started")
            }
        }
    }
}

@Composable
internal fun AccountDetails(d: Desk, close: () -> Unit) {
    val all by d.station.accounts.collectAsState()
    val slot = all.firstOrNull { it.plan.id == d.selectedAccount } ?: all.firstOrNull() ?: return
    val plan = slot.plan
    val view by slot.state.collectAsState()
    val state = view.account
    val settings = remember(plan) { plan.program() }
    val terms = plan.terms
    Sheet("${plan.instrument.label} · Virtual", close, 590) {
        Subtitle("Pinned strategy")
        V(5)
        SelectionContainer { T(plan.name, size = 15, weight = strong, lines = 2) }
        V(4)
        SelectionContainer { T(plan.sha, color = dim, size = 11, lines = 3, code = true) }
        V(10)
        ValueRow("Created · UTC", plan.created.utc())
        ValueRow("Capital", "${fmt(terms.capital)} ${plan.instrument.quote}")
        ValueRow("Fee per fill", "${compact(terms.feeBps)} bp")
        ValueRow("Slippage", terms.slippageTicks?.let { "$it ticks" } ?: "${compact(terms.slippageBps)} bp")
        ValueRow("Limit fills", if (terms.limitTicks == 0) "On touch" else "${terms.limitTicks} ticks through")
        ValueRow("Price step", compact(terms.tickSize))
        ValueRow("Contract rules", terms.limits?.observed?.utc() ?: "Estimated")
        ValueRow("Position size", "${compact(terms.allocation)} ${terms.sizeMode.name.lowercase()}")
        if (state != null) {
            V(13)
            Subtitle("Activity")
            ValueRow("Warmup bars", count(state.warmup))
            ValueRow("Live closes", count(state.liveCloses))
            ValueRow("Skipped bars", count(state.skipped))
            ValueRow("Interruptions", count(state.interruptions))
            ValueRow("Rejected sizes", count(state.rejected))
            ValueRow("Fees paid", fmt(state.fees, 4))
            ValueRow("Simulated slippage", fmt(state.slippage, 4))
        }
        V(13)
        T("Pause freezes fills and cancels pending entries. A resumed position keeps its bracket. If one price update touches both exits, the adverse outcome is used. Kline updates are not individual trades.",
            color = dim, lines = 8, size = 12)
        V(12)
        Subtitle("Inputs")
        for (input in settings.inputs) ValueRow(input.title, compact(input.value), n = 12)
        V(12)
        Subtitle("Exact source")
        V(8)
        SelectionContainer {
            T(plan.code, Modifier.fillMaxWidth().background(canvas, corner()).padding(12.dp),
                color = subtle, size = 12, code = true, lines = Int.MAX_VALUE)
        }
    }
}
