package io.github.kaboom420.replay

import io.github.kaboom420.replay.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import okio.Path.Companion.toPath
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Optional acceptance run. The data must already have been verified and cached. */
class BenchmarkTest {
    @Test fun millionsOfBars() = runBlocking {
        val dir = System.getenv("REPLAY_CHECK_ARCHIVE")
        assumeTrue(dir != null)
        val spec = PeriodSpec.months(end = YearMonth(2026, 12))
        val archive = Archive(dir.toPath())
        val output = File("build/reports/benchmark.txt")
        output.parentFile.mkdirs()
        val market = archive.open(spec, 1, includeFunding = true)
        val limits = if (System.getenv("REPLAY_CHECK_NETWORK") == "1") {
            Limits.refresh(market.symbol, archive.root)
        } else Limits.read(market.symbol, archive.root)
        val request = Request(Examples.average.code, Costs(tickSize = 0.1, funding = true))
        output.writeText("EMA 9/21 · ATR 14 · loss 1 ATR · profit 3 ATR\n")
        for (frame in listOf(15, 1)) {
            val m = market.frame(frame)
            val index = measureTime { m.bars.chart }
            val run = Engine.run(m, request)
            assertEquals(2_103_840 / frame, run.equity.size)
            assertTrue(run.deals.isNotEmpty())
            assertEquals(run.deals.sumOf { it.trade.net(run.mark) }, run.metrics.net, 1e-6)
            assertEquals(run.deals.sumOf { it.trade.fees }, run.metrics.fees, 1e-7)
            assertEquals(run.deals.sumOf { it.funding }, run.metrics.funding, 1e-7)
            val positions = measureTime { run.book }
            output.appendText("frame=$frame count=${run.equity.size} chart=$index sim=${run.elapsedMs}ms " +
                "book=$positions id=${run.id}\n${run.metrics}\n")
            if (limits != null) {
                val strict = Engine.run(m, request.copy(costs = request.costs.copy(limits = limits, tickSize = limits.tick)))
                output.appendText("filters=${limits.encode()}\n${strict.metrics}\n")
                assertTrue(strict.deals.all { it.trade.size >= limits.market.min })
                assertTrue(strict.deals.all { it.trade.entry.price * it.trade.size >= limits.minimum })
            }
            val sample = File("build/reports/benchmark-$frame.csv")
            sample.bufferedWriter().use { out ->
                out.appendLine("signal,direction,open,price,size,exit,exitPrice,reason,fees,funding,net")
                for (d in run.deals) {
                    val t = d.trade
                    out.appendLine("${d.key.signal},${d.key.direction},${t.entry.bar},${t.entry.price},${t.size}," +
                        "${t.exit?.bar},${t.exit?.price},${d.reason},${t.fees},${d.funding},${d.net(run.mark)}")
                }
            }
        }
    }
}
