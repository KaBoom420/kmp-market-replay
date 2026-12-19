package io.github.kaboom420.replay.ui

import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kaboom420.chart.*
import io.github.kaboom420.chart.binance.*
import io.github.kaboom420.indicators.Studies
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.suggestedTick
import io.github.kaboom420.replay.paper.Instrument
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Path

internal val Instrument.key get() = "$symbol-$minutes"

private val starters = listOf(
    Instrument("BTCUSDT", 15), Instrument("ETHUSDT", 15),
    Instrument("SOLUSDT", 15), Instrument("XRPUSDT", 5),
)

/** Preferences contain only instrument identifiers, timeframes and the rail mode. */
@Serializable
internal data class PairLayout(
    val rows: List<Instrument> = starters,
    val active: Instrument = starters.first(),
    val compact: Boolean = false,
) {
    init {
        require(rows.isNotEmpty() && active in rows && rows.distinct().size == rows.size)
    }
}

internal class ChartPage(small: Boolean, symbol: String = "") {
    val state = ChartState(initialBars = if (small) 52.0 else 106.0)
    val controls = ChartControls(Studies, ChartOptions(
        symbol = symbol, colors = chartColors, priceFont = FontFamily.Monospace,
        priceWidth = if (small) 80.dp else 97.dp,
        quote = symbol.takeLast(4).ifEmpty { "USDT" },
        decimals = if (symbol.isEmpty()) 2 else maxOf(2, decimals(suggestedTick(symbol))),
    ))

    fun resize(small: Boolean) {
        val width = if (small) 80.dp else 97.dp
        if (controls.options.priceWidth != width) controls.options = controls.options.copy(priceWidth = width)
    }
}

/** Only the visible instrument collects candle updates. Previously viewed tabs keep a warm buffer. */
internal class LivePage(val instrument: Instrument, small: Boolean) {
    val chart = ChartPage(small, instrument.symbol)
    private val candles = LiveHistory(capacity = 2048)
    var history by mutableStateOf(candles.history)
        private set
    var status by mutableStateOf("Connecting")
        private set
    var fresh by mutableStateOf(false)
        private set
    var reconnect by mutableIntStateOf(0)
        private set

    fun retry() { reconnect++ }

    suspend fun collect(feed: MarketFeed) {
        status = if (history.size == 0) "Connecting" else "Refreshing"
        fresh = false
        try {
            feed.observe(instrument.request()).collect { update ->
                when (update) {
                    is QuoteUpdate.Snapshot -> { fresh = false; status = "Snapshot" }
                    is QuoteUpdate.Tick -> { fresh = true; status = if (update.closed) "Closed bar" else "Live" }
                    is QuoteUpdate.Retrying -> { fresh = false; status = "Retry in ${update.seconds}s" }
                }
                val prior = history
                history = candles.accept(update)
                if (prior !== history && prior.size > 0) chart.state.rebase(prior, history)
            }
            status = "Feed ended"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status = "Unavailable"
        } finally {
            fresh = false
        }
    }
}

/**
 * A tab is keyed by both symbol and interval. The Compose chart itself is shared.
 * The layout survives restart. Drawings, zoom and indicator history are session-local.
 */
internal class PairTabs(
    initial: PairLayout = PairLayout(),
    private val file: Path? = null,
    private val source: PairSource? = null,
) {
    var layout by mutableStateOf(initial)
        private set
    val rows get() = layout.rows
    val active get() = layout.active
    val compact get() = layout.compact
    private val pages = mutableMapOf<Instrument, LivePage>()
    var page by mutableStateOf(view(initial.active, false))
        private set
    private data class Removal(val instrument: Instrument, val index: Int, val page: LivePage?, val selected: Boolean)
    private var removed by mutableStateOf<Removal?>(null)
    val recentlyClosed get() = removed?.instrument
    var saved by mutableStateOf(true)
        private set
    var contracts by mutableStateOf<Map<String, Perpetual>>(emptyMap())
        private set
    val quotes = mutableStateMapOf<String, PairQuote>()
    var reconnecting by mutableStateOf(false)
        private set
    var clock by mutableLongStateOf(nowMs())
        private set

    private fun view(key: Instrument, small: Boolean): LivePage =
        pages.getOrPut(key) { LivePage(key, small) }.also { it.chart.resize(small) }

    private fun commit(next: PairLayout) {
        if (next == layout) return
        layout = next
        file?.let { target ->
            saved = runCatching { Storage.save(target, json.encodeToString(next)) }.isSuccess
        }
    }

    fun toggle() = commit(layout.copy(compact = !compact))

    fun pin(item: Instrument, small: Boolean, select: Boolean = true) {
        val list = if (item in rows) rows else rows + item
        val reopened = removed?.takeIf { it.instrument == item }
        if (reopened != null) {
            reopened.page?.let { pages[item] = it }
            removed = null
        }
        commit(layout.copy(rows = list, active = if (select) item else active))
        if (select) page = view(item, small)
    }

    fun frame(minutes: Int, small: Boolean) {
        val next = active.copy(minutes = minutes)
        if (next == active) return
        if (next in rows) return pin(next, small)
        val old = active
        val list = rows.map { if (it == old) next else it }
        commit(layout.copy(rows = list, active = next))
        val fresh = view(next, small)
        val options = page.chart.controls.options
        fresh.chart.controls.options = options.copy(priceRange = null)
        for (study in page.chart.controls.studies) {
            fresh.chart.controls.put(study)
        }
        page = fresh
        pages.remove(old)
        if (removed?.instrument == next) removed = null
    }

    fun close(item: Instrument, small: Boolean) {
        val index = rows.indexOf(item)
        if (index < 0 || rows.size <= 1) return
        val remaining = rows - item
        removed = Removal(item, index, pages.remove(item), item == active)
        val next = if (active == item) remaining[minOf(index, remaining.lastIndex)] else active
        commit(layout.copy(rows = remaining, active = next))
        page = view(next, small)
    }

    fun reopen(small: Boolean) {
        val last = removed ?: return
        val list = rows.toMutableList()
        if (last.instrument !in list) list.add(minOf(last.index, list.size), last.instrument)
        val next = if (last.selected) last.instrument else active
        last.page?.let { pages[last.instrument] = it }
        removed = null
        commit(layout.copy(rows = list, active = next))
        page = view(next, small)
    }

    suspend fun loadContracts() {
        val remote = source ?: return
        try {
            contracts = remote.contracts().associateBy { it.symbol }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Search still accepts an explicitly typed USD-M instrument when discovery is offline.
        }
    }

    suspend fun stream(symbols: Set<String>) = coroutineScope {
        val remote = source ?: return@coroutineScope
        quotes.keys.toList().filterNot(symbols::contains).forEach { quotes.remove(it) }
        val timer = launch {
            while (isActive) { clock = nowMs(); delay(3000) }
        }
        try {
            var wait = 1000L
            while (isActive) {
                try {
                    remote.observe(symbols).collect { batch ->
                        for ((symbol, update) in batch) {
                            if (symbol in symbols) quotes[symbol] = quotes[symbol]?.merge(update) ?: update
                        }
                        reconnecting = false
                        wait = 1000L
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Show a stale indicator rather than silently presenting the last price as fresh.
                }
                reconnecting = true
                delay(wait)
                wait = minOf(wait * 2, 30_000L)
            }
        } finally {
            timer.cancel()
        }
    }

    companion object {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

        fun restore(file: Path = Storage.root / "pairs.json", source: PairSource? = BinancePairs): PairTabs {
            val current = runCatching {
                if (Storage.exists(file)) json.decodeFromString<PairLayout>(Storage.readText(file, 1024 * 1024))
                else PairLayout()
            }
            return PairTabs(current.getOrDefault(PairLayout()), file, source).apply { saved = current.isSuccess }
        }
    }
}
