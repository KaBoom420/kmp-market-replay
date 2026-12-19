package io.github.kaboom420.replay

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.chart.binance.*
import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.paper.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.*

class StationTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root.path.toPath()
    private val clock = AtomicLong(2 * MINUTE + 200)
    private fun c(i: Int, price: Double = 100.0): Candle =
        Candle(i * MINUTE, 100.0, maxOf(101.0, price), minOf(99.0, price), price, 90.0)
    private val source = """strategy("One")
if strategy.position_size == 0
    strategy.entry("L", strategy.long)
    strategy.exit("Lx", "L", loss=100, profit=200)
"""
    private fun plan(symbol: String = "BTCUSDT", frame: Int = 1, code: String = source) =
        Plan(Instrument(symbol, frame), "Entry.pine", sha256(code), code, emptyMap(), Costs(tickSize = 0.1))

    private suspend fun Station.Slot.waitUntil(predicate: (Snapshot) -> Boolean): Snapshot =
        withTimeout(8_000) {
            state.first { check(it.phase != Phase.ERROR) { it.notice.orEmpty() }; predicate(it) }
        }

    private inner class Fixture : MarketFeed {
        val starts = AtomicInteger()
        val stops = AtomicInteger()
        private val flows = ConcurrentHashMap<String, MutableSharedFlow<QuoteUpdate>>()
        override fun observe(request: MarketRequest) = flow {
            starts.incrementAndGet()
            val f = flows.computeIfAbsent(request.symbol) { MutableSharedFlow() }
            try {
                emit(QuoteUpdate.Snapshot(List(3) { c(it) }))
                emitAll(f)
            } finally { stops.incrementAndGet() }
        }
        suspend fun emit(symbol: String, update: QuoteUpdate) {
            withTimeout(5_000) {
                val f = flows.computeIfAbsent(symbol) { MutableSharedFlow() }
                f.subscriptionCount.first { it > 0 }
                f.emit(update)
            }
        }
    }

    @Test fun oneSubscriptionManyAccountsIndependentPausesAndPrices() = runBlocking {
        val exchange = Fixture()
        val station = Station(this, exchange, dir, Backfill { _, _, _ -> error("No gap") }, clock::get)
        try {
            val a = station.add(plan())
            a.waitUntil { it.phase == Phase.READY }
            val others = List(12) {
                val second = source.replace("strategy.long", "strategy.short")
                station.add(plan(code = second))
            }
            val b = station.add(plan("XRPUSDT"))
            b.waitUntil { it.phase == Phase.READY }
            for (slot in others) slot.waitUntil { it.phase == Phase.READY }
            assertEquals(2, station.connections.value)
            assertEquals(2, exchange.starts.get())
            val old = station.add(plan(), run = false)
            assertEquals(Phase.PAUSED, old.state.value.phase)
            clock.set(3 * MINUTE - 1)
            exchange.emit("BTCUSDT", QuoteUpdate.Tick(c(2), true))
            clock.set(3 * MINUTE + 70)
            exchange.emit("BTCUSDT", QuoteUpdate.Tick(c(3), false))
            a.waitUntil { it.account?.open != null }
            for (s in others) s.waitUntil { it.account?.open != null }
            assertEquals(1, a.state.value.account!!.open!!.trade.side.sign)
            assertEquals(-1, others.first().state.value.account!!.open!!.trade.side.sign)
            a.pause()
            a.awaitPause()
            val frozen = a.state.value.account!!
            assertNotNull(frozen.open)
            assertEquals(2, station.connections.value)
            exchange.emit("BTCUSDT", QuoteUpdate.Tick(c(3, 113.0), false))
            for (s in others) s.waitUntil { it.account?.closed?.size == 1 }
            assertEquals(frozen.equity, a.state.value.account!!.equity)
            assertTrue(b.state.value.account!!.deals.isEmpty())
            a.start()
            a.waitUntil { it.phase == Phase.READY }
            exchange.emit("BTCUSDT", QuoteUpdate.Tick(c(3, 131.0), false))
            val resumed = a.waitUntil { it.account?.closed?.size == 1 }
            assertEquals(131.0, resumed.account!!.closed.single().trade.exit!!.price)
            assertEquals(2, exchange.starts.get())
            assertEquals(15, station.accounts.value.size)
            station.shutdown()
            withTimeout(3_000) { while (exchange.stops.get() < 2) delay(5) }
            assertEquals(0, station.connections.value)
            val second = Station(this, exchange, dir)
            second.load()
            assertTrue(second.accounts.value.all { it.state.value.phase == Phase.PAUSED })
            assertEquals(15, second.accounts.value.size)
            assertEquals(2, exchange.starts.get())
        } finally { station.shutdown() }
    }

    @Test fun recoveryWarmsWithoutTradingAndRefusesAnIncompletePage() = runBlocking {
        val journal = Journal.create(plan(), dir)
        val a = journal.paper
        val pages = mutableListOf<LongRange>()
        val run = Runner(journal, Backfill { _, from, until ->
            pages += from until until
            (from until until step MINUTE).map { c((it / MINUTE).toInt(), 152.0) }
        }, clock::get)
        run.handle(Delivery(QuoteUpdate.Snapshot(List(3) { c(it) }), clock.get()))
        run.handle(Delivery(QuoteUpdate.Tick(c(2), true), 3 * MINUTE - 1))
        run.handle(Delivery(QuoteUpdate.Retrying(1, "Disconnected"), 3 * MINUTE))
        val now = 15 * MINUTE
        clock.set(now)
        run.handle(Delivery(QuoteUpdate.Snapshot(List(3) { c(it + 13, 64.0) }), now))
        assertEquals(listOf(3 * MINUTE until 13 * MINUTE), pages)
        assertEquals(12, a.view().skipped)
        assertTrue(a.view().deals.isEmpty())
        run.handle(Delivery(QuoteUpdate.Tick(c(15), false), now))
        assertTrue(a.view().deals.isEmpty())
        val broken = Runner(journal, Backfill { _, _, _ -> emptyList() }, clock::get)
        assertFails { broken.handle(Delivery(QuoteUpdate.Snapshot(listOf(c(19), c(20))), 20 * MINUTE)) }
        assertEquals(15 * MINUTE, Journal.open(journal.paper.plan, dir).paper.expected)
    }

    @Test fun secondWindowCannotOwnTheSameWriter() = runBlocking {
        val p = plan()
        Journal.create(p, dir)
        val writer = claim(dir / p.id)
        try { assertFails { claim(dir / p.id) } } finally { writer.release() }
        claim(dir / p.id).release()
    }
}
