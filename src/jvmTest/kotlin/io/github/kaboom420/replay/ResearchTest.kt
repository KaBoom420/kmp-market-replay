package io.github.kaboom420.replay

import io.github.kaboom420.chart.Trade
import io.github.kaboom420.replay.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import okio.Path.Companion.toPath
import kotlinx.datetime.YearMonth
import kotlin.math.abs
import kotlin.test.*

class ResearchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun draggingChangesTheSelectedTradeAndCanDisplaceALaterEntry() {
        val bars = Bars.Builder(0L, 1, 5).apply {
            append(next, 100.0, 100.0, 100.0, 100.0, 1.0)
            append(next, 100.0, 101.0, 94.0, 100.0, 1.0)
            append(next, 100.0, 102.0, 99.0, 101.0, 1.0)
            append(next, 101.0, 111.0, 100.0, 110.0, 1.0)
            append(next, 110.0, 112.0, 100.0, 105.0, 1.0)
        }.finish()
        val code = """
            strategy("Fork")
            if strategy.position_size == 0 and bar_index <= 1
                strategy.entry("A", strategy.long)
                strategy.exit("A stop", "A", stop=95, limit=110)
        """.trimIndent()
        val baseline = Engine.run(Market("DEMO", bars, origin = Origin.SAMPLE), Request(code,
            Costs(feeBps = 0.0, slippageBps = 0.0)))
        val old = baseline.equity.copyOf()
        val b = Branch.move(baseline, "1", 90.0)
        assertEquals(2, baseline.deals.size)
        assertEquals(1, b.revised.deals.size)
        assertEquals(1, b.missed.size)
        assertEquals(1, b.missed.first().signal.signal)
        assertEquals(150.0, b.isolated)
        assertEquals(55.0, b.portfolio)
        assertEquals(-95.0, b.later)
        assertContentEquals(old, baseline.equity)
        assertEquals(95.0, baseline.deals.first().trade.stop)
        assertEquals(90.0, b.after.trade.stop)
        assertNotEquals(b.base.id, b.revised.id)
        assertFailsWith<IllegalArgumentException> { Branch.move(baseline, "1", 102.0) }
    }

    private fun example(): Result = Engine.run(Market.sample(12), Request(Examples.average.code))

    @Test fun inspectorSeesOnlyRevealedInformation() {
        val r = example()
        val d = r.deals.first { it.closed && it.trade.exit!!.bar > it.trade.entry.bar }
        val visible: Trade = requireNotNull(d.trade.asOf(d.trade.entry.bar + 1))
        val early = r.explain(visible)
        assertEquals(listOf("Why here?", "Market"), early.map { it.title })
        assertTrue(early.first().fields.any { it.label == "Condition" && "true" in it.value })
        assertTrue(early.first().note.contains("Line ${d.signal.guardLine}"))
        assertTrue(r.explain(d.trade).any { it.title == "Fills" })
        assertEquals(d.trade.entry.bar - 1, d.signal.signal)
    }

    @Test fun previousWindowsAndControlsCannotOverlapEvenAcrossAssets() {
        val run = example()
        val others = listOf(Market.sample(days = 11, seed = 49).copy(symbol = "ONE"),
            Market.sample(days = 11, seed = 9).copy(symbol = "TWO"))
        val chosen = run.deals.last()
        val a = Analogues.search(run, chosen, others, 12, 4, limit = 5)
        val all = a.matched.flatMap { listOf(it.example, it.control) }
        assertEquals(10, all.size)
        assertTrue(all.all { it.index + 4 < chosen.key.signal - 12 })
        assertTrue(a.matched.all { it.example.symbol == it.control.symbol })
        assertTrue(all.map { it.index }.sorted().zipWithNext().all { it.second - it.first >= 17 })
        assertEquals(5, a.reveal().values.size)
        assertEquals(a.reveal(), a.reveal())
        val prefix = others.map { it.copy(bars = it.bars.window(0, minOf(chosen.key.signal - 12, it.bars.size))) }
        assertEquals(a.matched, Analogues.search(run, chosen, prefix, 12, 4, limit = 5).matched)
    }

    @Test fun blindHistoryIsDetachedAndLocksBeforeReveal() {
        val run = example()
        val a = BlindRound.create(run, lookback = 96, horizon = 12, seed = 41, fixedNext = 500)
        val sample = run.market.bars
        assertEquals(96, a.view.bars.size)
        assertEquals(sample[499], a.view.bars[95])
        assertEquals(sample.time(500), a.view.bars.until)
        assertTrue(sample.time(500).toString() !in a.view.prompt)
        assertTrue(run.market.symbol !in a.view.prompt)
        assertTrue(run.settings.title !in a.view.prompt)
        assertFailsWith<IndexOutOfBoundsException> { a.view.bars[96] }
        assertFailsWith<IllegalStateException> { a.reveal() }
        val verdict = a.commit(Pick.LONG, Pick.LONG, "Fixture", folder.root.path.toPath())
        assertEquals(64, verdict.digest.length)
        assertTrue(File(folder.root, "${a.id}.lock").readText().contains(verdict.digest))
        assertFailsWith<IllegalStateException> { a.commit(Pick.SHORT, Pick.FLAT, root = folder.root.path.toPath()) }
        val result = a.reveal()
        assertEquals(result.model, result.human)
        assertEquals(sample[511], result.path[107])
        val b = BlindRound.create(run, fixedNext = 500)
        b.commit(Pick.FLAT, null, root = folder.root.path.toPath())
        assertNull(b.reveal().model)
        assertEquals(0.0, b.reveal().human.pnl)
    }

    @Test fun walkForwardBoundariesAreChronological() {
        val run = example()
        val check = walkForward(run.market, run.request, "fastLength", listOf(7.0, 13.0), 3)
        assertEquals(3, check.folds.size)
        assertEquals(run.until, check.folds.last().end)
        assertTrue(check.folds.zipWithNext().all { (x, y) -> x.end == y.split })
        for (f in check.folds) {
            assertTrue(f.start < f.split && f.split < f.end)
            val prefix = run.market.copy(bars = run.market.bars.window(0, f.split))
            val earlier = Engine.run(prefix, run.request.copy(from = f.start, settle = true,
                inputs = mapOf("fastLength" to f.picked)))
            assertEquals(earlier.metrics, f.train)
        }
    }

    @Test fun crossAssetStudyOnVerifiedArchive() = runBlocking {
        val dir = System.getenv("REPLAY_CHECK_ARCHIVE")
        assumeTrue(dir != null)
        val history = Archive(dir.toPath())
        val assets = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT").map { symbol ->
            history.open(PeriodSpec.months(symbol, end = YearMonth(2026, 12)), 15, includeFunding = true)
        }
        val run = Engine.run(assets.first(), Request(Examples.rsi.code, Costs(tickSize = 0.1, funding = true)))
        val deal = run.deals.last { it.closed && !it.ambiguous }
        val search = Analogues.search(run, deal, assets.drop(1))
        assertTrue(search.matched.size >= 5)
        assertTrue(search.matched.all { it.example.symbol != run.market.symbol })
        val result = search.reveal()
        assertTrue(result.mean.isFinite() && result.controlMean.isFinite())
        val stop = requireNotNull(deal.trade.stop)
        val fork = Branch.move(run, deal.trade.id, stop + (deal.trade.entry.price - stop) * 0.4)
        assertTrue(abs(fork.isolated + fork.later - fork.portfolio) < 1e-8)
        val blind = BlindRound.create(run, seed = 12)
        blind.commit(Pick.FLAT, Pick.LONG, "Fixture", folder.root.path.toPath())
        assertEquals(108, blind.reveal().path.size)
        val report = File("build/reports/analogue-acceptance.txt")
        report.parentFile.mkdirs()
        report.writeText("trade=${deal.trade.id}, candidates=${search.eligible}, pairs=${search.matched.size}, " +
            "symbols=${search.matched.map { it.example.symbol }.distinct()}\n" +
            "mean=${result.mean}, control=${result.controlMean}, medianDelta=${result.medianGap}\n" +
            "isolated=${fork.isolated}, portfolio=${fork.portfolio}, hidden=${blind.view.bars.size}")
    }
}
