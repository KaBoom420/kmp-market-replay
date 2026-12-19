package io.github.kaboom420.replay

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.paper.*
import kotlin.test.*

class PaperTest {
    private val source = """strategy("Long only")
if bar_index >= 2 and strategy.position_size == 0
    strategy.entry("L", strategy.long)
    strategy.exit("X", "L", loss=5, profit=10)
"""
    private val terms = Costs(tickSize = 1.0, feeBps = 0.0, slippageBps = 0.0)
    private fun plan(code: String = source, costs: Costs = terms, m: Int = 1) =
        Plan(Instrument("BTCUSDT", m), "Setup.pine", sha256(code), code, emptyMap(), costs)
    private fun c(i: Int, close: Int = 100, lo: Int = minOf(close, 100), hi: Int = maxOf(close, 100), v: Int = 2) =
        Candle(i * MINUTE, 100.0, hi.toDouble(), lo.toDouble(), close.toDouble(), v.toDouble())
    private fun warm(n: Int = 2) = Paper(plan()).also { p ->
        repeat(n) { p.history(c(it), warm = true) }
    }
    private fun Paper.update(row: Candle, final: Boolean = false) =
        tick(row, final, row.time + if (final) MINUTE - 1 else (row.volume * 100).toLong())

    @Test fun noOrderFromSeedAndNoEntryUntilNextOpen() {
        val p = warm(90)
        p.update(c(90, 100, lo = 70, hi = 140))
        assertTrue(p.view().deals.isEmpty())
        assertFalse(p.view().waiting)
        p.update(c(90, 100, lo = 60, hi = 140), true)
        assertTrue(p.view().waiting)
        assertNull(p.view().open)
        assertNull(p.update(c(90, 99), true))
        p.update(c(91))
        assertEquals(91, p.view().open!!.trade.entry.bar)
        assertEquals(90, p.view().open!!.signal.signal)
        assertEquals(1, p.view().liveCloses)
        assertEquals(90, p.view().warmup)
        assertEquals(95.0, p.view().open!!.trade.stop)
        assertEquals(110.0, p.view().open!!.trade.target)
        assertFailsWith<IllegalArgumentException> { p.update(c(92)) }
    }

    @Test fun firstObservedTouchIsFinalEvenIfCandleLaterCrossesBoth() {
        val p = warm()
        p.update(c(2), true)
        p.update(c(3), false)
        val fill = assertNotNull(p.update(c(3, 112, v = 4)))
        val end = p.view().closed.single()
        assertTrue(fill.slice != null)
        assertEquals(ExitReason.TARGET, end.reason)
        assertEquals(110.0, end.trade.exit!!.price)
        assertEquals(3L * MINUTE + 400, end.exitedAt)
        p.update(c(3, 80, 80, 114, 7), true)
        assertEquals(1100.0, p.view().equity)
        assertEquals(1, p.view().wins)
        assertEquals(1, p.view().closed.size)
        val other = warm()
        other.update(c(2), true)
        other.update(c(3, 100, 92, 113, 9), true)
        val ambiguous = other.view().closed.single()
        assertTrue(ambiguous.ambiguous)
        assertEquals(ExitReason.STOP, ambiguous.reason)
        assertEquals(950.0, other.view().equity)
    }

    @Test fun pauseKeepsPositionSkipsFillsAndRechecksAtFirstLivePrice() {
        val p = warm()
        p.update(c(2), true)
        p.update(c(3, 101))
        assertNotNull(p.freeze())
        assertNull(p.freeze())
        p.history(c(3, 84, 83, 115), false)
        p.history(c(4, 125), false)
        assertNotNull(p.view().open)
        assertEquals(2, p.view().skipped)
        p.update(c(5, 101, 80, 130, 9))
        assertTrue(p.view().closed.isEmpty())
        p.update(c(5, 93, 80, 130, 11))
        assertEquals(ExitReason.STOP, p.view().closed.single().reason)
        assertEquals(950.0, p.view().equity)
        val gap = warm()
        gap.update(c(2), true)
        gap.update(c(3))
        gap.freeze()
        gap.update(c(3, 91))
        assertEquals(910.0, gap.view().equity)
        assertEquals(91.0, gap.view().closed.single().trade.exit!!.price)
    }

    @Test fun cancelAStaleSignalOnPause() {
        val p = warm()
        p.update(c(2), true)
        assertTrue(p.view().waiting)
        p.freeze()
        p.update(c(3), true)
        assertTrue(p.view().deals.isEmpty())
        p.update(c(4))
        assertEquals(4, p.view().open!!.trade.entry.bar)
    }

    @Test fun duplicateUpdatesAndSnapshotsNeverDoubleCharge() {
        val p = Paper(plan(costs = terms.copy(feeBps = 10.0, slippageTicks = 1)))
        repeat(2) { p.history(c(it), true) }
        p.update(c(2), true)
        p.update(c(3))
        repeat(8) { assertNull(p.update(c(3))) }
        assertNull(p.update(c(3, 81, v = 1)))
        assertEquals(1.0, p.view().fees, 1e-8)
        assertEquals(101.0, p.view().open!!.trade.entry.price)
        assertEquals(1000 - 1000 / 101.0 - 1, p.view().equity, 1e-8)
        assertEquals(0.0, p.view().realized)
    }

    @Test fun backtestAndLiveFinalCandlesAgreeExactly() {
        val sample = Market.sample(days = 30)
        for (strategy in listOf(Examples.average.code, source)) {
            val costs = Costs(tickSize = if (strategy == source) 0.5 else 0.01)
            val actual = Paper(plan(strategy, costs, 15))
            val historical = Engine.run(sample, Request(strategy, costs, from = 100, refine = false))
            for (i in 0 until sample.bars.size) {
                val row = sample.bars[i]
                if (i < 100) actual.history(row, warm = true)
                else actual.tick(row, true, row.time + sample.bars.step - 1)
            }
            val live = actual.view()
            assertTrue(live.closed.isNotEmpty())
            assertEquals(historical.deals.map { it.trade }, live.deals.map { it.trade })
            assertEquals(historical.metrics.equity, live.equity, 1e-9)
            assertEquals(historical.metrics.fees, live.fees, 1e-9)
            assertEquals(historical.metrics.slippage, live.slippage, 1e-9)
        }
    }

    @Test fun replayCheckpointsPreserveSignalsAndFees() {
        val spec = plan(costs = terms.copy(feeBps = 3.0))
        val paper = Paper(spec)
        val events = buildList {
            repeat(2) { add(paper.history(c(it), true)) }
            add(paper.update(c(2), true)!!)
            add(paper.update(c(3))!!)
            assertNull(paper.update(c(3, 103, v = 5)))
            add(paper.freeze()!!)
            add(paper.update(c(3, 101, 92, 125, 10))!!)
            assertNull(paper.update(c(3, 105, 92, 125, 11)))
            add(paper.update(c(3, 111, 92, 125, 12))!!)
            add(paper.update(c(3, 93, 89, 127, 13), true)!!)
            add(paper.update(c(4))!!)
        }
        val again = Paper(spec)
        for (event in events) again.restore(event)
        assertEquals(paper.receipt(), again.receipt())
        assertEquals(paper.view().equity, again.view().equity)
        assertEquals(paper.view().deals.map { it.trade }, again.view().deals.map { it.trade })
        assertEquals(1, again.view().closed.size)
        assertNotNull(again.view().open)
    }
}
