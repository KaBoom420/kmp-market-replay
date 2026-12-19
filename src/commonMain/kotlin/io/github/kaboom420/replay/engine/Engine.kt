package io.github.kaboom420.replay.engine

import io.github.kaboom420.chart.Fill
import io.github.kaboom420.replay.Market
import io.github.kaboom420.replay.script.*
import io.github.kaboom420.replay.memoryBudget
import kotlin.time.TimeSource

/** All execution happens in memory. There is deliberately no account or order API. */
object Engine {
    /**
     * [from] in [Request] is the first eligible decision close. Earlier bars warm up
     * the studies. The caller can stop a run by throwing from [check].
     */
    fun run(
        market: Market, request: Request, includeCurves: Boolean = true,
        progress: (Double) -> Unit = {}, check: () -> Unit = {},
    ): Result {
        val frozen = request.copy(inputs = request.inputs.toMap(), tapes = request.tapes.toMap())
        val script = Pine.compile(frozen.code, frozen.inputs, frozen.costs.tickSize)
        return Run(market, frozen, script, includeCurves).execute(progress, check)
    }
}

private class Run(
    private val market: Market, private val spec: Request, private val script: Program, includeCurves: Boolean,
) : Broker(spec.costs.apply(script.settings), spec.changed) {
    private val bars = market.bars
    private val fine = if (spec.refine) market.source else bars
    private val offset = ((bars.start - fine.start) / fine.step).toInt()
    private val ratio = (bars.step / fine.step).toInt()
    private val until = spec.until ?: bars.size
    private val curves: List<Curve>
    private val balance: DoubleArray
    private val funding = if (costs.funding) market.funding else emptyList()
    private val tape = if (spec.refine) spec.tapes else emptyMap()
    private var nextFunding = 0
    init {
        require(spec.from in 0 until until && until <= bars.size) { "Invalid replay boundary" }
        require(costs.limits == null || costs.limits.symbol == market.symbol && costs.limits.tick == costs.tickSize) {
            "The contract filters do not match this instrument and tick size"
        }
        require(!costs.funding || funding.isNotEmpty()) { "Load historical funding before enabling it" }
        if (costs.funding && !spec.refine) require(funding.all { it.boundary % bars.step == 0L }) {
            "Use intrabar resolution for funding inside chart bars"
        }
        for ((key, sequence) in tape) {
            require(sequence.instrument == market.symbol && key == sequence.bar.time && sequence.period == fine.step &&
                key in fine.start until fine.until && fine[((key - fine.start) / fine.step).toInt()] == sequence.bar) {
                "Trade sequence belongs to another candle"
            }
        }
        val count = if (includeCurves) script.plots.size else 0
        require(until.toLong() * (count + 1) * 8 <= memoryBudget() / 4) {
            "Insufficient heap for these plots. Increase -Xmx or remove a few plots."
        }
        balance = DoubleArray(until) { costs.capital }
        curves = if (includeCurves) script.plots.map { Curve(it, DoubleArray(until)) } else emptyList()
        while (nextFunding < funding.size && funding[nextFunding].boundary < bars.time(spec.from)) nextFunding++
    }

    private fun bookFunding(bar: Int, at: Long) {
        while (nextFunding < funding.size && funding[nextFunding].boundary <= at) {
            val f = funding[nextFunding++]
            val active = position ?: continue
            val approximate = f.mark == null || f.boundary != at || f.estimated
            val price = f.mark ?: market.source.open(((f.boundary - market.source.start) / market.source.step).toInt())
            val flow = active.carry(bar, f.rate, price, approximate)
            bookedFunding += flow
            cash += flow
        }
    }

    private fun process(bar: Int, batch: Batch?) {
        val first = offset + ratio * bar
        invested = position != null
        bookFunding(bar, bars.time(bar))
        if (batch != null) commands(bar, batch, bars.open(bar), bars.time(bar))
        for (j in first until first + ratio) {
            if (j != first) bookFunding(bar, fine.time(j))
            if (position == null && pending == null) break
            val prints = if (tape.isEmpty()) null else tape[fine.time(j)]
            observe(bar, bars, fine, j, prints, spec.tie)
        }
        if (spec.settle && bar == until - 1 && position != null) {
            close(bar, Hit(bars.close(bar), ExitReason.END, bars.time(bar + 1) - 1))
        }
        mark(bars.close(bar))
        balance[bar] = state.equity
        stats.bar(state.equity, bars.time(bar + 1), invested)
    }

    /** Buy and hold starts at the same first tradable open and includes the same costs. */
    private fun benchmark(): Double {
        val start = spec.from + 1
        if (start >= until) return 0.0
        val entry = costs.market(bars.open(start), 1)
        val units = costs.size(costs.capital, entry)
        val mark = bars.close(until - 1)
        val exit = if (spec.settle) costs.market(mark, -1) else mark
        var gain = (exit - entry) * units - costs.fee(entry, units)
        if (spec.settle) gain -= costs.fee(exit, units)
        for (event in funding) {
            if (event.boundary <= bars.time(start) || event.boundary >= bars.time(until)) continue
            val price = event.mark ?: market.source.open(((event.boundary - market.source.start) / market.source.step).toInt())
            gain -= units * price * event.rate
        }
        return gain / costs.capital * 100
    }

    fun execute(progress: (Double) -> Unit, check: () -> Unit): Result {
        val start = TimeSource.Monotonic.markNow()
        var batch: Batch? = null
        for (i in 0 until until) {
            if (i % 2048 == 0) {
                check()
                progress(i.toDouble() / until)
            }
            if (i >= spec.from) process(i, batch)
            val commands = script.next(bars, state)
            batch = commands.takeIf { i >= spec.from }
            for (p in curves.indices) curves[p].values[i] = script.plot(p)
        }
        check()
        snapshotOpen(until - 1)
        require(spec.changed == null || moved) { "The selected signal is absent from this run" }
        val metrics = Metrics(costs.capital, state.equity, state.trades, state.winning, state.losing,
            totalWins, totalLosses, bookedFees, bookedSlippage, bookedFunding, stats.drawdown,
            100.0 * stats.invested / (until - spec.from), benchmark(), stats.sharpe(), conflicts, unresolved, spread,
            rejected, state.openProfit)
        progress(1.0)
        return Result(market, spec, script.settings, costs, script.inputs, curves, balance, trades.toList(),
            metrics, start.elapsedNow().inWholeMilliseconds, nextSide(batch))
    }
}
