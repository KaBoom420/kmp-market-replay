package io.github.kaboom420.replay.engine

import io.github.kaboom420.replay.Market
import io.github.kaboom420.replay.script.Pine
import kotlin.math.abs

/**
 * One immutable counterfactual. The chosen stop is fixed for the selected position.
 * All other decisions are recomputed by the script from unchanged inputs.
 */
data class Branch(
    val base: Result, val revised: Result, val before: Deal, val after: Deal,
    val missed: List<Deal>, val extra: List<Deal>, val differentExits: Int,
) {
    val isolated: Double get() = after.net(revised.mark) - before.net(base.mark)
    val portfolio: Double get() = revised.metrics.net - base.metrics.net
    val later: Double get() = portfolio - isolated

    companion object {
        fun move(base: Result, id: String, price: Double, check: () -> Unit = {}): Branch {
            val deal = requireNotNull(base.deal(id)) { "Select an existing trade" }
            val level = base.costs.rounded(price)
            require(level > 0.0 && level.isFinite()) { "Choose a positive stop" }
            val t = deal.trade
            require((t.entry.price - level) * t.side.sign > 0.0) { "Place the initial stop on the loss side of entry" }
            require(t.stop != level) { "Choose a different price after tick rounding" }
            val replacement = base.request.copy(changed = MoveStop(deal.key, level))
            return compare(base, deal.key, replacement, check)
        }

        fun compare(base: Result, selected: Key, scenario: Request, check: () -> Unit = {}): Branch {
            val before = base.deals.first { it.key == selected }
            val r = Engine.run(base.market, scenario, check = check)
            val index = r.deals.associateBy { it.key }
            val origin = base.deals.associateBy { it.key }
            val after = requireNotNull(index[selected]) { "The selected signal is no longer present" }
            val missing = base.deals.filter { it.key.signal > selected.signal && it.key !in index }
            val added = r.deals.filter { it.key.signal > selected.signal && it.key !in origin }
            val changed = base.deals.count { old ->
                val new = index[old.key] ?: return@count false
                old.key.signal > selected.signal && (old.trade.exit?.bar != new.trade.exit?.bar ||
                    old.trade.exit?.price != new.trade.exit?.price || old.reason != new.reason)
            }
            return Branch(base, r, before, after, missing, added, changed)
        }
    }
}

/** Fold boundaries are half-open. A fresh run warms up on the prefix and enters flat. */
data class Fold(
    val start: Int, val split: Int, val end: Int, val picked: Double, val train: Metrics, val test: Metrics,
    val control: Metrics,
)
data class Validation(val key: String, val values: List<Double>, val folds: List<Fold>) {
    val outOfSample get() = folds.fold(1.0) { eq, x -> eq * (x.test.equity / x.test.initial) } * 100 - 100
    val unchanged get() = folds.fold(1.0) { eq, x -> eq * (x.control.equity / x.control.initial) } * 100 - 100
}

/**
 * Select one input using only earlier returns. The non-overlapping validation slice is
 * hidden during selection. Each slice starts flat. The unchanged script gets identical
 * warm-up, sample boundaries and forced exit costs. This is exploratory validation.
 */
fun walkForward(
    m: Market, request: Request, key: String, candidates: List<Double>,
    folds: Int = 3, initialFraction: Double = 0.5,
    progress: (Double) -> Unit = {}, check: () -> Unit = {},
): Validation {
    require(request.changed == null) { "Return to the baseline before starting validation" }
    val fields = Pine.compile(request.code, request.inputs, request.costs.tickSize).inputs
    val original = fields.firstOrNull { it.key == key }?.value ?: error("No such strategy input")
    val values = (candidates + original).distinct()
    require(folds in 1..12 && values.size in 2..16 && initialFraction in 0.2..0.9)
    val end = request.until ?: m.bars.size
    val trainLength = ((end - request.from) * initialFraction).toInt()
    val remaining = end - request.from - trainLength
    require(trainLength >= 20 && remaining >= 5 * folds) { "Choose a longer history" }
    val jobs = (values.size + 2) * folds
    var completed = 0
    fun run(v: Double, first: Int, until: Int): Metrics {
        check()
        val r = request.copy(from = first, until = until, settle = true, inputs = request.inputs + (key to v))
        val s = Engine.run(m, r, false, check = check).metrics
        progress((++completed).toDouble() / jobs)
        return s
    }
    val results = List(folds) { i ->
        val split = request.from + trainLength + i * remaining / folds
        val testEnd = request.from + trainLength + (i + 1) * remaining / folds
        val start = split - trainLength
        val scored = values.map { v -> v to run(v, start, split) }
        val pick = scored.maxWith(compareBy<Pair<Double, Metrics>> { it.second.net }
            .thenBy { -it.second.drawdown }.thenBy { -abs(it.first - original) })
        Fold(start, split, testEnd, pick.first, pick.second, run(pick.first, split, testEnd),
            run(original, split, testEnd))
    }
    return Validation(key, values, results)
}
