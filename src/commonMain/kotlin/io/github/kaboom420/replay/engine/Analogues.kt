package io.github.kaboom420.replay.engine

import io.github.kaboom420.replay.Bars
import io.github.kaboom420.replay.DAY
import io.github.kaboom420.replay.Market
import kotlin.math.*

/** A search result contains no outcomes. Index is the last fully observed bar. */
data class Match(val symbol: String, val index: Int, val at: Long, val distance: Double, val volatility: Double)
data class Matched(val example: Match, val control: Match)
data class Comparison(val match: Matched, val examplePercent: Double, val controlPercent: Double) {
    val difference get() = examplePercent - controlPercent
}
data class ComparisonSummary(val values: List<Comparison>) {
    init { require(values.isNotEmpty()) }
    val mean = values.map { it.examplePercent }.average()
    val controlMean = values.map { it.controlPercent }.average()
    val medianGap = values.map { it.difference }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
}

/**
 * A rank-then-reveal experiment. Matching never reads the return of a subsequent bar.
 * The display layer does not hold a future return until the user explicitly reveals.
 */
class Analogues private constructor(
    val matched: List<Matched>, val reference: Match, val length: Int, val horizon: Int,
    val direction: Int, val eligible: Int, private val markets: Map<String, Market>, private val costs: Costs,
) {
    fun reveal(): ComparisonSummary {
        fun performance(match: Match): Double {
            val m = markets.getValue(match.symbol)
            val actual = costs.copy(limits = null, lot = 0.0, allocation = 100.0,
                sizeMode = io.github.kaboom420.replay.script.SizeMode.PERCENT,
                tickSize = if (costs.slippageTicks == null) costs.tickSize else suggestedTick(m.symbol))
            return horizonResult(m, match.index + 1, horizon, direction, actual) / actual.capital * 100
        }
        return ComparisonSummary(matched.map { Comparison(it, performance(it.example), performance(it.control)) })
    }

    companion object {
        /**
         * Match shape, per-bar return, range, activity and local volatility. All normalization
         * is window-local. Avoid shared dates across examples AND controls, even across assets.
         */
        fun search(
            run: Result, selected: Deal, instruments: List<Market>, length: Int = 24,
            horizon: Int = 12, limit: Int = 8, check: () -> Unit = {},
        ): Analogues {
            require(length in 6..120 && horizon in 1..240 && limit in 1..24)
            val bars = run.market.bars
            val end = selected.signal.signal
            require(end >= length) { "Select a trade with at least $length prior bars" }
            require(run.deal(selected.trade.id) === selected) { "The trade belongs to a different run" }
            val needle = Shape(length)
            needle.read(bars, end)
            // Exclude the entire reference input and leave one more bar as an embargo.
            val cutoff = bars.time(end - length)
            val span = (length + horizon + 1) * bars.step
            val pool = instruments.associateBy { it.symbol }
            require(pool.isNotEmpty() && pool.size == instruments.size) { "Select distinct histories" }
            val maxRanked = limit * 48
            val top = RankHeap(compareByDescending<Match> { it.distance }.thenByDescending { it.at })
            val stride = max(1, length / 4)
            val features = Shape(length)
            val bounds = mutableMapOf<String, Int>()
            var scanned = 0
            for ((symbol, m) in pool.toList().sortedBy { it.first }) {
                require(m.bars.step == bars.step) { "Align history to ${bars.minutes} minute bars" }
                require(!run.costs.funding || m.funding.isNotEmpty()) { "Load funding for $symbol" }
                val last = min(m.bars.size.toLong(), (cutoff - m.bars.start).floorDiv(bars.step)) - horizon - 1
                val upper = last.coerceIn(-1L, m.bars.size.toLong()).toInt()
                bounds[symbol] = upper
                for (i in length..upper step stride) {
                    if (scanned++ % 2048 == 0) check()
                    features.read(m.bars, i)
                    val d = features.gap(needle)
                    if (top.size < maxRanked || d < top.peek().distance) {
                        if (top.size == maxRanked) top.remove()
                        top.add(Match(symbol, i, m.bars.time(i), d, features.sigma))
                    }
                }
            }
            val chosen = mutableListOf<Match>()
            for (hit in top.sortedWith(compareBy<Match> { it.distance }.thenBy { it.at }.thenBy { it.symbol })) {
                if (chosen.all { abs(it.at - hit.at) >= span }) chosen += hit
                if (chosen.size >= limit) break
            }
            val blocked = chosen.mapTo(mutableListOf()) { it.at }
            val result = mutableListOf<Matched>()
            // Choose controls on the same instrument and UTC session using pre-signal volatility.
            // Never select on realized return, subsequent volume, or the exit path.
            for (hit in chosen) {
                val m = pool.getValue(hit.symbol)
                var best: Match? = null
                var score = Double.POSITIVE_INFINITY
                var n = 0
                val session = hit.at % DAY / (DAY / 4)
                for (i in length..bounds.getValue(hit.symbol) step stride) {
                    if (n++ % 4096 == 0) check()
                    val at = m.bars.time(i)
                    if (at % DAY / (DAY / 4) != session || blocked.any { abs(it - at) < span }) continue
                    val sigma = volatility(m.bars, i, length)
                    val difference = abs(ln(sigma / hit.volatility))
                    if (difference < score) {
                        score = difference
                        best = Match(hit.symbol, i, at, difference, sigma)
                    }
                }
                if (best != null) {
                    blocked += best.at
                    result += Matched(hit, best)
                }
            }
            require(result.isNotEmpty()) { "No separated control windows before this entry. Load earlier history." }
            return Analogues(result, Match(run.market.symbol, end, bars.time(end), 0.0, needle.sigma),
                length, horizon, selected.key.direction, scanned, pool, run.costs)
        }
    }
}

private fun volatility(series: Bars, last: Int, length: Int): Double {
    var sum = 0.0
    for (i in last - length + 1..last) {
        val x = series.close(i) / series.close(i - 1) - 1.0
        sum += x * x
    }
    return max(1e-10, sqrt(sum / length))
}

private class Shape(private val length: Int) {
    private val returns = DoubleArray(length)
    private val paths = DoubleArray(length)
    private val ranges = DoubleArray(length)
    private val volumes = DoubleArray(length)
    var sigma: Double = 0.0
        private set

    fun read(series: Bars, last: Int) {
        sigma = volatility(series, last, length)
        var volume = 0.0
        val base = series.close(last - length)
        val root = sqrt(length.toDouble())
        for (j in 0 until length) {
            val i = last - length + 1 + j
            val preceding = series.close(i - 1)
            returns[j] = (series.close(i) / preceding - 1.0) / sigma
            paths[j] = (series.close(i) / base - 1.0) / (sigma * root)
            ranges[j] = (series.high(i) - series.low(i)) / (preceding * sigma)
            volume += series.volume(i)
            volumes[j] = series.volume(i)
        }
        val avg = max(1e-12, volume / length)
        for (j in volumes.indices) volumes[j] = ln1p(volumes[j] / avg)
    }

    fun gap(needle: Shape): Double {
        fun sq(x: Double) = x * x
        var distance = 0.0
        for (i in 0 until length) {
            distance += 0.36 * sq(returns[i] - needle.returns[i]) + 0.36 * sq(paths[i] - needle.paths[i]) +
                0.13 * sq(ranges[i] - needle.ranges[i]) + 0.1 * sq(volumes[i] - needle.volumes[i])
        }
        return sqrt(distance / length + 0.05 * sq(ln(sigma / needle.sigma)))
    }
}

/** Fixed-horizon score common to matched controls and the blind game. */
internal fun horizonResult(m: Market, start: Int, horizon: Int, side: Int, costs: Costs): Double {
    require(start >= 0 && horizon > 0 && start + horizon <= m.bars.size && side in -1..1)
    if (side == 0) return 0.0
    val entry = costs.market(m.bars.open(start), side)
    val exit = costs.market(m.bars.close(start + horizon - 1), -side)
    val units = costs.size(costs.capital, entry)
    var net = (exit - entry) * side * units - costs.fee(entry, units) - costs.fee(exit, units)
    if (costs.funding) {
        require(m.funding.isNotEmpty())
        val lo = m.bars.time(start)
        val hi = m.bars.time(start + horizon)
        for (e in m.funding) {
            if (e.boundary <= lo || e.boundary >= hi) continue
            val mark = e.mark ?: m.source.open(((e.boundary - m.source.start) / m.source.step).toInt())
            net -= units * side * e.rate * mark
        }
    }
    return net
}

/** A small bounded heap avoids sorting the full search corpus. */
private class RankHeap(private val order: Comparator<Match>) : Iterable<Match> {
    private val values = ArrayList<Match>()
    val size get() = values.size
    fun peek(): Match = values.first()
    override fun iterator() = values.iterator()
    fun add(item: Match) {
        var i = values.size
        values.add(item)
        while (i > 0) {
            val parent = (i - 1) ushr 1
            if (order.compare(item, values[parent]) >= 0) break
            values[i] = values[parent]
            i = parent
        }
        values[i] = item
    }
    fun remove() {
        val last = values.removeAt(values.lastIndex)
        if (values.isEmpty()) return
        var position = 0
        while (position * 2 + 1 < values.size) {
            var next = position * 2 + 1
            if (next < values.lastIndex && order.compare(values[next + 1], values[next]) < 0) next++
            if (order.compare(last, values[next]) <= 0) break
            values[position] = values[next]
            position = next
        }
        values[position] = last
    }
}
