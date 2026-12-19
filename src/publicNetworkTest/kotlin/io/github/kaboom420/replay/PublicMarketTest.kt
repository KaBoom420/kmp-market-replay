package io.github.kaboom420.replay

import io.github.kaboom420.replay.engine.Engine
import io.github.kaboom420.replay.engine.Request
import io.github.kaboom420.replay.paper.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.uuid.Uuid
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

/** Manual opt-in only. Exercise the public network, local storage and ZIP decompression. */
class PublicMarketTest {
    @Test fun livePairCardsShareOneMarketSubscription() = runTest(timeout = 48.seconds) {
        withContext(Dispatchers.Default) {
            withTimeout(41_000) {
                val keys = setOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT")
                val contracts = BinancePairs.contracts()
                assertTrue(contracts.map { it.symbol }.containsAll(keys))
                assertTrue(contracts.any { it.symbol == "BTCUSDC" })
                val latest = mutableMapOf<String, PairQuote>()
                BinancePairs.observe(keys).first { batch ->
                    for ((symbol, update) in batch) {
                        assertTrue(symbol in keys)
                        latest[symbol] = latest[symbol]?.merge(update) ?: update
                    }
                    keys.all { key ->
                        val q = latest[key]
                        q?.mark != null && q.trade != null && q.change != null && q.rate != null
                    }
                }
                println("Pair picker · ${contracts.size} live USD-M perpetuals · ${latest.size} complete cards")
            }
        }
    }

    @Test fun onlineThenOffline() = runTest(timeout = 95.seconds) {
        withContext(Dispatchers.Default) {
            withTimeout(85_000) {
                val dir = fixtureHome() / "archive"
                val period = PeriodSpec.months(n = 1, end = YearMonth(2025, 2))
                val archive = Archive(dir)
                val data = archive.open(period, 15, online = true)
                assertEquals(44_640, data.source.size)
                assertEquals(2976, data.bars.size)
                assertEquals(93548.8, data.bars.open(0))
                assertEquals(102379.7, data.bars.close(data.bars.size - 1))
                assertTrue(archive.cached(period))
                val second = Archive(dir) { _, _ -> error("Unexpected network access") }.open(period, 15)
                assertEquals(data.hashes, second.hashes)
                val request = Request(Examples.average.code)
                val first = Engine.run(data, request)
                val offline = Engine.run(second, request)
                assertEquals(first.metrics, offline.metrics)
                assertEquals(first.id, offline.id)
                println("January 2025 BTCUSDT ${data.source.size} minutes, ${first.deals.size} entries, ${first.metrics.equity}")
                assertTrue(archive.snapshot("BTCUSDT", 15, 40).bars.size > 30)
            }
        }
    }

    @Test fun liveThroughNextOpen() = runTest(timeout = 104.seconds) {
        withContext(Dispatchers.Default) {
            val root = fixtureHome() / Uuid.random().toString()
            val code = """strategy("Network exercise")
if strategy.position_size == 0
    strategy.entry("Test", strategy.long)
"""
            val file = Library.save("Local test", code, root)
            val revision = Revision.read(file, root)
            val station = Station(this, root = root)
            try {
                val slots = listOf("BTCUSDT", "BTCUSDT", "ETHUSDT").map { label ->
                    station.add(revision.account(Instrument(label, 1), 1000.0))
                }
                withTimeout(95_000) {
                    for (slot in slots) slot.state.first { status ->
                        check(status.phase != Phase.ERROR) { status.notice ?: "Execution error" }
                        status.phase == Phase.LIVE && status.account?.open != null
                    }
                }
                assertEquals(2, station.connections.value)
                station.shutdown()
                for (slot in slots) {
                    val snapshot = Journal.open(slot.plan, root).paper.view()
                    val trade = assertNotNull(snapshot.open)
                    assertTrue(snapshot.warmup >= 490 && snapshot.liveCloses >= 1)
                    assertTrue(trade.trade.entry.fee > 0)
                    assertEquals(trade.signal.signal + 1, trade.trade.entry.bar)
                    assertEquals(Phase.PAUSED, slot.state.value.phase)
                    println("$platformName ${slot.plan.instrument.label} · ${snapshot.warmup} warmup · " +
                        "${trade.enteredAt.utc()} · ${trade.trade.entry.price} · ${snapshot.fees}")
                }
            } finally { station.shutdown() }
        }
    }
}
