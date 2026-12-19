package io.github.kaboom420.replay.engine

import org.kotlincrypto.hash.sha2.SHA256
import io.github.kaboom420.chart.Trade
import io.github.kaboom420.chart.TradeBook
import io.github.kaboom420.replay.DAY
import io.github.kaboom420.replay.Market
import io.github.kaboom420.replay.Origin
import io.github.kaboom420.replay.script.*
import io.github.kaboom420.replay.sha256
import kotlin.math.*

/**
 * Editable assumptions. Market orders and triggered stops pay adverse slippage.
 * A limit needs [limitTicks] ticks of favorable penetration. It fills at the limit intrabar
 * or at a better opening price when the open itself qualifies.
 * Zero fills on a touch, which is optimistic for strategies that rely on limit orders.
 */
@kotlinx.serialization.Serializable
data class Costs(
    val capital: Double = 1000.0, val feeBps: Double = 5.0, val slippageBps: Double = 1.0,
    val slippageTicks: Int? = null, val tickSize: Double = 0.01,
    val allocation: Double = 100.0, val sizeMode: SizeMode = SizeMode.PERCENT,
    val lot: Double = 0.0, val funding: Boolean = false, val limits: Limits? = null,
    val limitTicks: Int = 0,
) {
    init {
        require(capital in 0.01..1e12) { "Capital must be positive" }
        require(feeBps in 0.0..1000.0 && slippageBps in 0.0..1000.0) { "Enter costs in basis points from 0 to 1,000" }
        require(slippageTicks == null || slippageTicks in 0..100_000)
        require(limitTicks in 0..100_000)
        require(tickSize in 1.0e-12..1_000_000.0 && lot in 0.0..1.0e12)
        require(allocation > 0.0 && allocation <= 1e12 && (sizeMode != SizeMode.PERCENT || allocation <= 100)) {
            "Unlevered size must be positive and at most 100% of equity"
        }
    }

    fun apply(script: ScriptSettings) = copy(
        capital = script.capital ?: capital, feeBps = script.feeBps ?: feeBps,
        slippageTicks = script.slippageTicks ?: slippageTicks,
        limitTicks = script.limitTicks ?: limitTicks,
        allocation = script.size ?: allocation, sizeMode = script.sizeMode ?: sizeMode,
    )
    fun fee(price: Double, units: Double) = price * units * feeBps / 10_000.0

    /** True when a limit at distance [beyond] past its level (positive is through it) would fill. */
    fun limitFills(beyond: Double): Boolean =
        if (limitTicks == 0) beyond >= 0.0 else beyond >= (limitTicks - 1e-6) * tickSize
    fun market(price: Double, side: Int): Double {
        val adverse = slippageTicks?.times(tickSize) ?: (price * slippageBps / 10_000.0)
        return (price + side * adverse).also { require(it.isFinite() && it > 0.0) { "Slippage exceeds the fill price" } }
    }
    fun rounded(price: Double): Double {
        val x = price / tickSize
        // Tick ties go upward. Remove the few ULPs introduced by adding a tick
        // distance to a fill, without moving a genuine price beyond a threshold.
        val ticks = floor(x + 0.5 + 3 * x.ulp)
        val scale = round(1.0 / tickSize)
        return if (scale > 0.0 && abs(scale * tickSize - 1) < 1e-12) ticks / scale
            else tickProduct(tickSize, ticks)
    }

    /** Oversized cash or fixed-unit orders are rejected. Fractional quantity is permitted when lot = 0. */
    fun size(equity: Double, price: Double, units: Double? = null, limit: Boolean = false): Double {
        if (equity <= 0.0) return 0.0
        val raw = units ?: when (sizeMode) {
            SizeMode.PERCENT -> equity * (allocation / 100) / price
            SizeMode.CASH -> allocation / price
            SizeMode.UNITS -> allocation
        }
        val filter = if (limit) limits?.limit else limits?.market
        val step = filter?.step ?: lot
        val q = if (step > 0.0) floor(raw / step + 1e-10) * step else raw
        if (filter != null && (q < filter.min || q > filter.max || q * price < checkNotNull(limits).minimum)) return 0.0
        return if (!q.isFinite() || q <= 0.0 || q * price > equity * (1 + 1e-10)) 0.0 else q
    }
}

enum class Tie { ADVERSE, FAVORABLE }
enum class ExitReason(val title: String) {
    STOP("Stop"), TARGET("Target"), CLOSE("Close"), REVERSE("Reversal"), END("End of test")
}
enum class Resolution(val caption: String) {
    OPEN("Opening gap"), MINUTE("Minute order"), TICKS("Trade sequence"),
    UNKNOWN("Same candle"), CONDITIONAL("Entry within candle")
}

/**
 * One reported ambiguity or lower-timeframe resolution. Alternative P/L is the change
 * to this isolated execution including exit fees. A new run is required for portfolio effects.
 */
data class Collision(
    val bar: Int, val at: Long, val resolution: Resolution,
    val worstNet: Double, val bestNet: Double, val chosen: ExitReason?,
) {
    val unresolved get() = resolution == Resolution.UNKNOWN || resolution == Resolution.CONDITIONAL
    val spread get() = bestNet - worstNet
}

/** Entry identity is independent of the order in which the surrounding trades closed. */
data class Key(val signal: Int, val tag: String, val direction: Int)
data class MoveStop(val key: Key, val price: Double) {
    init { require(price > 0.0 && price.isFinite()) }
}

data class Deal(
    val key: Key, val trade: Trade, val signal: Trigger, val enteredAt: Long, val exitedAt: Long?,
    val reason: ExitReason?, val friction: Double, val evidence: List<Collision>, val estimatedFunding: Int,
) {
    val closed get() = trade.exit != null
    val funding get() = trade.cashFlows.sumOf { it.value }
    val ambiguous get() = evidence.any { it.unresolved }
    fun net(mark: Double) = trade.net(mark)
}

data class Request(
    val code: String, val costs: Costs = Costs(), val inputs: Map<String, Double> = emptyMap(),
    val tie: Tie = Tie.ADVERSE, val refine: Boolean = true, val settle: Boolean = false,
    val from: Int = 0, val until: Int? = null, val changed: MoveStop? = null,
    val tapes: Map<Long, PrintSequence> = emptyMap(),
) {
    fun fingerprint(): String = sha256(listOf(code, costs.toString(), inputs.toList().sortedBy { it.first }.toMap(), tie, refine, settle, from,
        until, changed, tapes.toList().sortedBy { it.first }.toMap().mapValues { it.value.hash }).joinToString("\u0000"))
}

data class Metrics(
    val initial: Double, val equity: Double, val closed: Int, val wins: Int, val losses: Int,
    val positive: Double, val negative: Double, val fees: Double, val slippage: Double, val funding: Double,
    val drawdown: Double, val exposure: Double, val benchmark: Double, val sharpe: Double?,
    val conflicts: Int, val unresolved: Int, val ambiguousSpread: Double, val rejected: Int, val openNet: Double,
) {
    val net get() = equity - initial
    val percent get() = net / initial * 100
    val hitRate get() = if (closed != 0) 100.0 * wins / closed else null
    val profitFactor get() = if (negative < 0.0) positive / -negative else null
    val expectancy get() = if (closed != 0) (positive + negative) / closed else null
}

data class Curve(val spec: PlotSpec, val values: DoubleArray)

/** A replay owns its original settings. Branching creates an independent result. */
class Result(
    val market: Market, val request: Request, val settings: ScriptSettings, val costs: Costs,
    val inputs: List<InputField>, val curves: List<Curve>, val equity: DoubleArray,
    val deals: List<Deal>, val metrics: Metrics, val elapsedMs: Long, val nextSide: Int,
) {
    val until = request.until ?: market.bars.size
    val mark get() = market.bars.close(until - 1)
    val book by lazy { TradeBook(deals.map { it.trade }) }
    // The limit rule and updated indicator conventions require a new simulation contract.
    // Keep this version fixed across subsequent UI-only releases.
    val id by lazy {
        val refs = if (market.origin == Origin.ARCHIVE && market.hashes.isNotEmpty()) market.hashes.joinToString("")
        else priceHash(market)
        sha256("0.3.0|${market.label}|${market.bars.start}|${market.bars.until}|$refs|" +
            "${if (costs.funding) market.funding.joinToString() else "off"}|${request.fingerprint()}")
    }
    fun deal(id: String): Deal? = id.toIntOrNull()?.let { deals.getOrNull(it - 1) }

    /** Number of entries strictly before the first hidden bar. */
    fun countAt(revealed: Int): Int {
        var lo = 0
        var hi = deals.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (deals[m].trade.entry.bar < revealed) lo = m + 1 else hi = m
        }
        return lo
    }
}

/** Multiply in integer units for non-reciprocal increments such as 0.05 or 2.5. */
private fun tickProduct(step: Double, ticks: Double): Double {
    var scale = 1.0
    repeat(13) {
        val n = round(step * scale)
        if (n > 0 && n / scale == step && abs(n * ticks) < 9_007_199_254_740_992.0) return (n * ticks) / scale
        scale *= 10
    }
    return step * ticks
}

/** Feed big-endian IEEE-754 columns identically on every target, including canonical NaNs. */
private fun priceHash(market: Market): String {
    val digest = SHA256()
    val bytes = ByteArray(56 * 256)
    var pos = 0
    fun put(value: Double) {
        val raw = value.toBits()
        for (shift in 56 downTo 0 step 8) bytes[pos++] = (raw ushr shift).toByte()
    }
    with(market.source) {
        for (i in 0 until size) {
            put(open(i))
            put(high(i))
            put(low(i))
            put(close(i))
            put(volume(i))
            put(turnover(i) ?: Double.NaN)
            put(buys(i) ?: Double.NaN)
            if (pos == bytes.size) {
                digest.update(bytes)
                pos = 0
            }
        }
    }
    if (pos != 0) digest.update(bytes, 0, pos)
    return digest.digest().toHexString()
}

/** Close-to-close drawdown and calendar-day returns. The mean includes zero-return days. */
internal class Statistics(private val initial: Double) {
    private var peak = initial
    private var prior = initial
    private var n = 0
    private var mean = 0.0
    private var m2 = 0.0
    var invested = 0
    var drawdown = 0.0
        private set
    fun bar(equity: Double, end: Long, active: Boolean) {
        require(equity.isFinite()) { "Non-finite equity. Reduce position size." }
        peak = max(peak, equity)
        drawdown = max(drawdown, (peak - equity) / peak * 100)
        if (active) invested++
        if (end % DAY == 0L && prior > 0.0) {
            val x = equity / prior - 1
            n++
            val d = x - mean
            mean += d / n
            m2 += d * (x - mean)
            prior = equity
        }
    }
    fun sharpe(): Double? = if (n > 1 && m2 > 0.0) mean * sqrt(365.0 * (n - 1) / m2) else null
}
