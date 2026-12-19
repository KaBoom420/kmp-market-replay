package io.github.kaboom420.replay

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.script.ScriptError
import kotlinx.coroutines.CancellationException
import kotlin.test.*

class EngineTest {
    private val free = Costs(feeBps = 0.0, slippageBps = 0.0, tickSize = 1.0)
    private val plain = "strategy(\"Example\")\n"
    private val first = plain + "if bar_index == 0\n    strategy.entry('A', strategy.long)\n"
    private val bracket = first + "    strategy.exit('B', 'A', loss=5, profit=10)\n"
    private fun c(open: Int = 100, hi: Int = open, lo: Int = open, close: Int = open) =
        Candle(0, open.toDouble(), hi.toDouble(), lo.toDouble(), close.toDouble(), 4.0)
    private fun data(vararg rows: Candle): Market {
        val b = Bars.Builder(0L, 1, rows.size)
        for (r in rows) b.append(b.next, r.open, r.high, r.low, r.close, r.volume)
        return Market("BTCUSDT", b.finish(), origin = Origin.IMPORT)
    }
    private fun run(m: Market, src: String, costs: Costs = free) = Engine.run(m, Request(src, costs))
    private fun assertNear(want: Double, got: Double) = assertEquals(want, got, 1e-8)

    @Test fun halfTicksAndBinaryDecimalBoundaries() {
        val c = free.copy(tickSize = 0.1)
        assertEquals(0.3, c.rounded(0.1 + 0.2))
        assertEquals(69500.7, c.rounded(69493.05 + 76 * 0.1))
        assertEquals(69500.7, c.rounded(69500.65))
        assertEquals(69500.6, c.rounded(69500.649999))
        assertEquals(0.05, free.copy(tickSize = 0.05).rounded(0.025))
    }

    @Test fun noSameCloseAndNoPretendExitFee() {
        val source = data(c(94), c(100, 115, 91, 101), c(105))
        val fees = free.copy(feeBps = 10.0, slippageTicks = 1)
        val r = run(source, first, fees)
        val t = r.deals.single().trade
        assertEquals(1, t.entry.bar)
        assertEquals(101.0, t.entry.price)
        assertNull(t.exit)
        assertEquals(0, r.metrics.closed)
        assertNear(1.0, t.entry.fee)
        assertNear(4 * 1000.0 / 101 - 1, r.metrics.net)
        assertNear(r.metrics.net, r.metrics.openNet)
        val flat = Engine.run(source, Request(first, fees, settle = true))
        val price = 104.0
        assertNear((price - 101 - price * 0.001) * (1000.0 / 101) - 1, flat.metrics.net)
        assertNear(flat.metrics.percent, flat.metrics.benchmark)
        assertEquals(ExitReason.END, flat.deals.single().reason)
        assertEquals(0, run(data(c()), first).deals.size)
    }

    @Test fun stopsAndPriceImprovementRespectTheOpen() {
        val low = run(data(c(), c(), c(90, 115, 87)), bracket)
        assertEquals(90.0, low.deals.single().trade.exit?.price)
        assertEquals(Resolution.OPEN, low.deals.single().evidence.single().resolution)
        assertEquals(0, low.metrics.unresolved)
        assertNear(-100.0, low.metrics.net)
        val up = run(data(c(), c(), c(115, 119, 90)), bracket)
        assertEquals(115.0, up.deals.single().trade.exit?.price)
        val short = run(data(c(), c(), c(112)), bracket.replace("strategy.long", "strategy.short"))
        assertEquals(ExitReason.STOP, short.deals.single().reason)
        assertNear(-120.0, short.metrics.net)
    }

    @Test fun sameMinuteHasTwoOutcomesAndOrderedTradesCanSettleIt() {
        val m = data(c(), c(100, 112, 90, 100))
        val base = run(m, bracket)
        assertNear(-50.0, base.metrics.net)
        assertEquals(1, base.metrics.unresolved)
        val case = base.deals.single().evidence.single()
        assertNear(100.0, case.bestNet)
        assertNear(-50.0, case.worstNet)
        val other = Engine.run(m, base.request.copy(tie = Tie.FAVORABLE))
        assertNear(100.0, other.metrics.net)
        val rows = listOf(100.0, 112.0, 90.0, 100.0).mapIndexed { i, x -> Print(i.toLong(), MINUTE + i, x, 1.0) }
        val real = PrintSequence.verified(m.symbol, m.source[1], MINUTE, rows)
        val resolved = Engine.run(m, base.request.copy(tapes = mapOf(MINUTE to real)))
        assertNear(100.0, resolved.metrics.net)
        assertEquals(Resolution.TICKS, resolved.deals.single().evidence.single().resolution)
        assertEquals(0, resolved.metrics.unresolved)
        assertNotEquals(base.id, resolved.id)
        assertFailsWith<IllegalArgumentException> { PrintSequence.verified(m.symbol, m.source[1], MINUTE, rows.drop(1)) }
        assertFailsWith<IllegalArgumentException> {
            PrintSequence.verified(m.symbol, m.source[1], MINUTE, rows.dropLast(1) + rows.last().copy(id = 9))
        }
        assertFailsWith<IllegalArgumentException> { Engine.run(m.copy(symbol = "ETHUSDT"), resolved.request) }
    }

    @Test fun oneMinuteEvidenceOverridesAdverseAssumptionOnBiggerBar() {
        val m = data(c(), c(), c(), c(), c(100, 111, 99), c(100, 101, 90)).frame(3)
        val r = run(m, bracket)
        assertNear(100.0, r.metrics.net)
        assertEquals(Resolution.MINUTE, r.deals.single().evidence.single().resolution)
        assertEquals(4 * MINUTE, r.deals.single().exitedAt)
        val coarse = Engine.run(m, r.request.copy(refine = false))
        assertEquals(1, coarse.metrics.unresolved)
        assertNear(-50.0, coarse.metrics.net)
    }

    @Test fun limitFillsCanRequirePricesThroughTheLevel() {
        val entry = first.replace("strategy.long)", "strategy.long, limit=95)")
        val touch = data(c(), c(), c(100, 101, 95, 99))
        assertEquals(95.0, run(touch, entry).deals.single().trade.entry.price)
        assertTrue(run(touch, entry, free.copy(limitTicks = 1)).deals.isEmpty())
        val through = data(c(), c(), c(100, 101, 94, 99))
        assertEquals(95.0, run(through, entry, free.copy(limitTicks = 1)).deals.single().trade.entry.price)
        // The script property overrides the app setting, as in TradingView.
        val declared = entry.replace("strategy(\"Example\")", "strategy(\"Example\", backtest_fill_limits_assumption=1)")
        assertTrue(run(touch, declared).deals.isEmpty())

        val target = data(c(), c(100), c(100, 110, 99, 105))
        assertEquals(ExitReason.TARGET, run(target, bracket).deals.single().reason)
        assertNull(run(target, bracket, free.copy(limitTicks = 1)).deals.single().trade.exit)
    }

    @Test fun qualifyingGapsKeepPriceImprovementWithConservativeLimits() {
        val costs = free.copy(limitTicks = 2)
        val buy = first.replace("strategy.long)", "strategy.long, limit=95)")
        val sell = first.replace("strategy.long)", "strategy.short, limit=105)")
        for ((entry, direction) in listOf(buy to 1, sell to -1)) {
            assertTrue(run(data(c(), c(100 - direction * 6)), entry, costs).deals.isEmpty())
            val better = 100 - direction * 8
            val order = run(data(c(), c(better)), entry, costs).deals.single()
            assertEquals(better.toDouble(), order.trade.entry.price)
            val guard = if (direction > 0) bracket else bracket.replace("strategy.long", "strategy.short")
            val tooClose = run(data(c(), c(), c(100 + direction * 11)), guard, costs)
            assertNull(tooClose.deals.single().trade.exit)
            val open = 100 + direction * 12
            val fill = run(data(c(), c(), c(open)), guard, costs).deals.single()
            assertEquals(ExitReason.TARGET, fill.reason)
            assertEquals(open.toDouble(), fill.trade.exit?.price)
        }
    }

    @Test fun pendingEntryCannotCaptureAHighFromBeforeTheFill() {
        val text = bracket.replace("strategy.long)", "strategy.long, limit=95)")
        val m = data(c(), c(), c(102, 110, 93, 98))
        val r = run(m, text)
        assertEquals(2, r.deals.single().trade.entry.bar)
        assertNull(r.deals.single().trade.exit)
        assertEquals(Resolution.CONDITIONAL, r.deals.single().evidence.single().resolution)
        assertNear(3.0 * 1000 / 95, r.metrics.net)
        val optimistic = Engine.run(m, r.request.copy(tie = Tie.FAVORABLE))
        assertNear(10.0 * 1000 / 95, optimistic.metrics.net)
        val rows = listOf(102.0, 110.0, 93.0, 98.0).mapIndexed { i, x -> Print(i.toLong(), MINUTE * 2 + i, x, 1.0) }
        val tape = PrintSequence.verified(m.symbol, m.source[2], MINUTE, rows)
        val resolved = Engine.run(m, optimistic.request.copy(tapes = mapOf(2 * MINUTE to tape)))
        assertEquals(0, resolved.metrics.unresolved)
        assertNull(resolved.deals.single().trade.exit)
        assertNear(r.metrics.net, resolved.metrics.net)
        val cancelled = run(m, text + "if bar_index == 1\n    strategy.cancel('A')", free)
        assertTrue(cancelled.deals.isEmpty())
    }

    @Test fun fundingAtBoundaryPrecedesExitAndDoesNotChargeANewPosition() {
        val m = data(c(), c(), c(), c()).copy(funding = listOf(
            Funding(MINUTE, 0.2, 60.0), Funding(MINUTE * 2, 0.01, 120.0),
            Funding(MINUTE * 3, 0.01, 85.0),
        ))
        val code = first + "if bar_index == 1\n    strategy.close('A')"
        val costs = free.copy(funding = true)
        val r = run(m, code, costs)
        assertNear(-12.0, r.metrics.net)
        assertNear(-12.0, r.metrics.funding)
        assertEquals(1, r.deals.single().trade.cashFlows.size)
        val reverse = run(m, code.replace("strategy.long", "strategy.short"), costs)
        assertNear(12.0, reverse.metrics.net)
        val old = run(m.copy(funding = listOf(Funding(MINUTE * 2, 0.01, null))), code, costs)
        assertNear(-10.0, old.metrics.net)
        assertEquals(1, old.deals.single().estimatedFunding)
        assertFailsWith<IllegalArgumentException> { run(m.copy(funding = emptyList()), code, costs) }
    }

    @Test fun changedStopIsActiveOnlyOnFollowingBar() {
        val code = bracket + "if bar_index == 1\n    strategy.exit('B', 'A', stop=101, limit=115)"
        val r = run(data(c(), c(100, 105, 97, 104), c(104, 108, 99)), code)
        val t = r.deals.single().trade
        assertEquals(2, t.exit?.bar)
        assertNear(10.0, r.metrics.net)
        assertEquals(95.0, t.asOf(2)?.activeStop)
        assertEquals(101.0, t.asOf(3)?.activeStop)
        assertNull(t.asOf(2)?.exit)
    }

    @Test fun reversalReinvestsAndBothDirectionsPayCosts() {
        val code = first + "if bar_index == 1\n    strategy.entry('B', strategy.short)"
        val m = data(c(), c(), c(110), c(99))
        val r = run(m, code)
        assertEquals(ExitReason.REVERSE, r.deals.first().reason)
        assertEquals(10.0, r.deals.last().trade.size)
        assertNear(210.0, r.metrics.net)
        assertNear(110.0, r.metrics.openNet)
        val withFee = run(m, code, free.copy(feeBps = 10.0))
        assertNear(1.0 + 1.1 + (1100 - 2.1) / 1000.0, withFee.metrics.fees)
        assertNear(withFee.metrics.net, withFee.deals.sumOf { it.net(withFee.mark) })
    }

    @Test fun warmupHoldoutLimitsAndCooperativeCancellation() {
        val origin = Market.sample(days = 5)
        val split = Engine.run(origin, Request(first, free, from = 2))
        assertTrue(split.deals.isEmpty())
        val script = first.replace("bar_index == 0", "bar_index == 4 and not na(ta.sma(close, 5))")
        val held = Engine.run(origin, Request(script, free, from = 4, until = 20))
        assertEquals(5, held.deals.single().trade.entry.bar)
        assertEquals(20, held.equity.size)
        assertFailsWith<CancellationException> { Engine.run(origin, Request(first)) { throw CancellationException() } }
        val lot = Limits.Lot(0.1, 0.1, 50.0)
        val terms = Limits("BTCUSDT", 1, 1.0, lot, lot, 10.0)
        val rejected = run(data(c(), c()), first, free.copy(limits = terms, capital = 8.0))
        assertTrue(rejected.deals.isEmpty())
        assertEquals(1, rejected.metrics.rejected)
        assertEquals(terms, Limits.parse(terms.encode()))
        assertFailsWith<ScriptError> {
            run(data(c(), c()), bracket + "    strategy.exit('Other', 'A', stop=92)", free)
        }
    }

    @Test fun changingInvisibleSuffixCannotAlterEarlierEvents() {
        val before = data(c(), c(), c(101), c(102), c(98), c(94))
        val after = data(c(), c(), c(101), c(102), c(108), c(130))
        val a = run(before, bracket)
        val b = run(after, bracket)
        assertContentEquals(a.equity.copyOf(4), b.equity.copyOf(4))
        assertEquals(a.deals.first().trade.asOf(4), b.deals.first().trade.asOf(4))
        assertNotEquals(a.metrics.net, b.metrics.net)
    }
}
