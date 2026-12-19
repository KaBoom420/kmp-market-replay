package io.github.kaboom420.replay.paper

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.indicators.Bar
import io.github.kaboom420.replay.MINUTE
import io.github.kaboom420.replay.PriceSeries
import io.github.kaboom420.replay.engine.Broker
import io.github.kaboom420.replay.engine.Deal
import io.github.kaboom420.replay.engine.Curve
import io.github.kaboom420.replay.memoryBudget
import io.github.kaboom420.replay.script.Batch
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/** Only public price observations and user-selected paper settings can enter the ledger. */
@Serializable
internal data class Row(
    val t: Long, val o: Double, val h: Double, val l: Double, val c: Double,
    val v: Double, val q: Double? = null, val b: Double? = null,
) {
    constructor(c: Candle) : this(c.time, c.open, c.high, c.low, c.close, c.volume, c.turnover, c.buyVolume)
    fun candle() = Candle(t, o, h, l, c, v, q, b).also { require(l > 0.0 && t >= 0L) }
}

/**
 * The new price interval since the last observation. Klines report cumulative extrema.
 * A high or low from before an entry must not hit a newly attached protective order.
 */
@Serializable
internal data class Slice(val observed: Long, val first: Double, val high: Double, val low: Double) {
    fun price(last: Double) = Candle(observed, first, high, low, last)
    companion object {
        fun next(current: Candle, prior: Candle?, reconnect: Boolean, received: Long, step: Long): Slice {
            val at = received.coerceIn(current.time, current.time + step - 1)
            if (reconnect) return Slice(at, current.close, current.close, current.close)
            if (prior == null) return Slice(current.time, current.open, current.high, current.low)
            require(prior.time == current.time)
            val h = if (current.high > prior.high) current.high else max(prior.close, current.close)
            val l = if (current.low < prior.low) current.low else min(prior.close, current.close)
            return Slice(at, prior.close, h, l)
        }
    }
}

/**
 * A missing row is a pause boundary. A completed row without a slice warms indicators
 * only. A slice is the price path actually considered by the simulator on a live update.
 */
@Serializable
internal data class Step(
    val row: Row? = null, val slice: Slice? = null, val final: Boolean = false,
    val warm: Boolean = false, val pauseMark: Row? = null, val pauseTime: Long? = null,
)

private class Cursor(override val minutes: Int) : PriceSeries {
    private lateinit var latest: Candle
    override val step = minutes * MINUTE
    override var size: Int = 0
        private set
    fun set(index: Int, c: Candle) {
        size = index + 1
        latest = c
    }
    private fun get(index: Int): Candle {
        check(index == size - 1) { "A streaming script may only read its current price" }
        return latest
    }
    override fun time(i: Int) = latest.time + (i - size + 1) * step
    override fun open(i: Int) = get(i).open
    override fun high(i: Int) = get(i).high
    override fun low(i: Int) = get(i).low
    override fun close(i: Int) = get(i).close
    override fun volume(i: Int) = get(i).volume
    override fun bar(i: Int) = with(get(i)) { Bar(time, open, high, low, close, volume, turnover, buyVolume) }
}

internal data class AccountView(
    val bars: List<Candle>, val studies: List<Curve>, val forming: Candle?, val closed: List<Deal>, val open: Deal?,
    val capital: Double, val equity: Double, val realized: Double, val unrealized: Double,
    val wins: Int, val fees: Double, val slippage: Double, val rejected: Int, val waiting: Boolean,
    val warmup: Int, val skipped: Int, val interruptions: Int, val liveCloses: Int,
    val lastSeen: Long?, val nextSide: Int, val revision: Long,
) {
    val last get() = forming ?: bars.lastOrNull()
    val size get() = bars.size + if (forming == null) 0 else 1
    val change get() = equity - capital
    val percent get() = change / capital * 100
    val deals: List<Deal> get() = if (open == null) closed else closed + open
}

/**
 * One sequential consumer per paper account. A fresh compiled program receives each
 * final close once. The broker consumes price updates between closes, with no second
 * signal evaluation and no historical entries on startup or recovery.
 */
internal class Paper(val plan: Plan) {
    private val broker = Broker(plan.terms)
    private val script = plan.program()
    private val key = plan.instrument
    private val closePrices = Cursor(key.minutes)
    private val observedPrices = Cursor(key.minutes)
    private var orders: Batch? = null
    private val finished = ArrayList<Candle>()
    private var readonlyBars: List<Candle>? = null
    private val visible = script.plots.indices.filter { script.plots[it].visible }
    private val series = Array(visible.size) { DoubleArray(512) }
    private var tracked: List<Curve>? = null
    private fun record(index: Int) {
        for (i in visible.indices) {
            if (series[i].size == index) series[i] = series[i].copyOf(index * 2)
            series[i][index] = script.plot(visible[i])
        }
        tracked = null
    }

    private fun tracks(): List<Curve> = tracked ?: visible.indices.map { i ->
        Curve(script.plots[visible[i]], series[i].copyOf(finished.size))
    }.also { tracked = it }

    private var readonlyDeals = emptyList<Deal>()
    private var forming: Candle? = null
    private var recovering = true
    private var warmup = 0
    private var skipped = 0
    private var interruptions = 0
    private var liveCloses = 0
    private var seen: Long? = null
    private var revision = 0L
    val expected: Long? get() = forming?.time ?: finished.lastOrNull()?.let { it.time + key.step }
    val empty get() = finished.isEmpty() && forming == null

    /** Frozen accounts keep their position and brackets, but do not queue stale entry orders. */
    fun freeze(): Step? {
        if (recovering) return null
        return Step(pauseMark = forming?.let(::Row), pauseTime = seen).also { advance(it) }
    }

    /** Fill in the strategy inputs only. No trades are fabricated during a break. */
    fun history(c: Candle, warm: Boolean): Step {
        require(recovering) { "Cannot insert historical bars into a live account" }
        return Step(Row(c), final = true, warm = warm).also { advance(it) }
    }

    /** A duplicate final event or an out-of-order earlier bar is harmless. */
    fun tick(c: Candle, final: Boolean, at: Long): Step? {
        val next = expected
        if (next != null && c.time < next) return null
        val prev = forming
        if (!recovering && prev != null) {
            if (c.volume < prev.volume || c.high < prev.high || c.low > prev.low) return null
            require(c.open == prev.open) { "The exchange revised an opening price" }
        }
        val interval = Slice.next(c, prev, recovering, at, key.step)
        val change = Step(Row(c), interval, final)
        return if (advance(change)) change else null
    }

    /** Replay persisted transitions to rebuild the bounded indicator state and account exactly. */
    fun restore(change: Step) {
        require(advance(change)) { "Journal contains a redundant or invalid price event" }
    }

    private fun advance(change: Step): Boolean {
        if (change.row == null) {
            require(!recovering && !change.warm && change.slice == null && !change.final)
            change.pauseMark?.let { row ->
                require(forming?.time == row.t)
                forming = row.candle()
                broker.mark(row.c)
            }
            seen = change.pauseTime
            broker.freeze()
            recovering = true
            orders = null
            interruptions++
            revision++
            return true
        }
        require(change.pauseMark == null && change.pauseTime == null)
        val c = change.row.candle()
        val index = finished.size
        require(c.time % key.step == 0L && (expected == null || c.time == expected)) {
            "Non-contiguous ${key.label} observations"
        }
        val first = forming == null
        val price = change.slice
        val wasPaused = recovering
        val priorVersion = broker.version
        if (price == null) {
            require(change.final && recovering)
            if (change.warm) warmup++ else skipped++
        } else {
            require(!change.warm && price.observed in c.time until c.time + key.step)
            require(price.low >= c.low && price.high <= c.high)
            val partial = price.price(c.close)
            observedPrices.set(index, partial)
            orders?.let { broker.commands(index, it, partial.open, partial.time) }
            orders = null
            broker.observe(index, observedPrices, observedPrices, index)
            recovering = false
            seen = price.observed
        }
        broker.mark(c.close)
        if (change.final) {
            require(index.toLong() * (128L + 24L * series.size) < memoryBudget() / 4) {
                "This device cannot hold more forward history. The last checkpoint is safe."
            }
            closePrices.set(index, c)
            val next = script.next(closePrices, broker.state)
            record(index)
            if (price != null) {
                orders = next
                liveCloses++
            }
            finished.add(c)
            readonlyBars = null
            forming = null
        } else {
            forming = c
        }
        if (first || wasPaused || priorVersion != broker.version || change.final) {
            revision++
            return true
        }
        return false
    }

    /** Accounting checkpoint. It excludes the transient mark updated between persisted fills. */
    fun receipt(): String {
        val last = broker.openDeal(max(0, finished.lastIndex)) ?: broker.closed.lastOrNull()
        return listOf(revision, finished.size, forming?.time, broker.closed.size, broker.state.netProfit.toBits(),
            broker.fees.toBits(), broker.rejections, last?.key, last?.enteredAt, last?.exitedAt,
            last?.trade?.entry?.price?.toBits(), last?.trade?.exit?.price?.toBits(),
            last?.trade?.size?.toBits(), last?.trade?.stop?.toBits(), last?.trade?.target?.toBits(),
            last?.trade?.changes?.lastOrNull()?.stop?.toBits(), last?.trade?.changes?.lastOrNull()?.target?.toBits(),
            broker.awaiting, broker.nextSide(orders), warmup, skipped, interruptions, liveCloses).joinToString("|")
    }

    fun view(): AccountView {
        val bars = readonlyBars ?: finished.toList().also { readonlyBars = it }
        if (readonlyDeals.size != broker.closed.size) readonlyDeals = broker.closed.toList()
        return with(broker.state) {
            AccountView(bars, tracks(), forming, readonlyDeals, broker.openDeal(max(0, bars.size - if (forming == null) 1 else 0)),
                capital, equity, netProfit, openProfit, winning, broker.fees, broker.slippage,
                broker.rejections, broker.awaiting || orders?.events?.isNotEmpty() == true,
                warmup, skipped, interruptions, liveCloses, seen, broker.nextSide(orders), revision)
        }
    }
}
