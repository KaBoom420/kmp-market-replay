package io.github.kaboom420.replay.paper

import io.github.kaboom420.binance.BinanceClient
import io.github.kaboom420.binance.Symbol
import io.github.kaboom420.chart.Candle
import io.github.kaboom420.chart.binance.*
import io.github.kaboom420.replay.nowMs
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [through] is exclusive. A snapshot can end with an open candle. A late subscriber
 * needs to know whether a stream final has already sealed that candle.
 */
internal data class Delivery(val message: QuoteUpdate, val received: Long, val through: Long? = null)

/**
 * Share one REST snapshot and WebSocket subscription per instrument and interval.
 * A late subscriber receives the current snapshot before its first price delta.
 * Price updates are never conflated. An overloaded account stops at its last durable
 * checkpoint rather than dropping an intermediate stop or target.
 */
internal class Feeds(
    private val scope: CoroutineScope,
    private val market: MarketFeed = BinancePublicFeed(),
    private val clock: () -> Long = ::nowMs,
) {
    private class Pipe {
        val listeners = mutableSetOf<Channel<Delivery>>()
        val rows = ArrayDeque<Candle>()
        var through = 0L
        var waiting: QuoteUpdate.Retrying? = null
        lateinit var job: Job
    }

    private val active = mutableMapOf<Instrument, Pipe>()
    private val guard = Mutex()
    private val size = MutableStateFlow(0)
    val connections: StateFlow<Int> get() = size

    fun watch(instrument: Instrument): Flow<Delivery> = flow {
        val sink = Channel<Delivery>(256)
        val pipe = guard.withLock {
            val p = active.getOrPut(instrument) {
                val fresh = Pipe()
                fresh.job = scope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                    read(instrument, fresh)
                }
                fresh
            }
            size.value = active.size
            p.listeners.add(sink)
            val state = p.waiting
            if (state != null) sink.trySend(Delivery(state, clock()))
            else if (p.rows.isNotEmpty()) {
                sink.trySend(Delivery(QuoteUpdate.Snapshot(p.rows.toList()), clock(), p.through))
            }
            p
        }
        try {
            pipe.job.start()
            for (event in sink) emit(event)
        } finally {
            withContext(NonCancellable) {
                guard.withLock {
                    pipe.listeners.remove(sink)
                    if (pipe.listeners.isEmpty() && active[instrument] === pipe) {
                        active.remove(instrument)
                        size.value = active.size
                        pipe.job.cancel()
                    }
                }
                sink.cancel()
            }
        }
    }

    private suspend fun read(key: Instrument, p: Pipe) {
        var problem: Throwable? = null
        try {
            val request = key.request()
            market.observe(request).collect { incoming ->
                guard.withLock {
                    if (active[key] !== p) return@withLock
                    val at = clock()
                    when (incoming) {
                        is QuoteUpdate.Snapshot -> {
                            p.waiting = null
                            p.rows.clear()
                            p.rows.addAll(incoming.bars)
                            val last = p.rows.last()
                            p.through = last.time + if (last.time + key.step + 2_000 <= at) key.step else 0L
                        }
                        is QuoteUpdate.Tick -> {
                            require(p.rows.isNotEmpty()) { "Received a price without a snapshot" }
                            val candle = incoming.bar
                            if (candle.time < p.through) return@withLock
                            if (p.rows.last().time == candle.time) p.rows.removeLast()
                            p.rows.addLast(candle)
                            while (p.rows.size > request.limit) p.rows.removeFirst()
                            p.through = candle.time + if (incoming.closed) key.step else 0L
                        }
                        is QuoteUpdate.Retrying -> {
                            p.waiting = incoming
                            p.rows.clear()
                        }
                    }
                    val event = Delivery(incoming, at, p.through)
                    for (sink in p.listeners) {
                        if (sink.trySend(event).isFailure) {
                            sink.close(IllegalStateException("Data queue full. Resume from the saved checkpoint."))
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e
        } finally {
            withContext(NonCancellable) {
                guard.withLock {
                    if (active[key] === p) {
                        active.remove(key)
                        size.value = active.size
                    }
                    p.listeners.forEach { it.close(problem) }
                }
            }
        }
    }
}

/** Public historical candles fill indicator gaps. They can never initiate paper orders. */
internal fun interface Backfill {
    suspend fun page(key: Instrument, from: Long, until: Long): List<Candle>

    companion object {
        /** One public client per catch-up, reused across pages and closed on success or cancellation. */
        suspend fun withSource(provided: Backfill?, read: suspend (Backfill) -> Unit) {
            if (provided != null) return read(provided)
            BinanceClient().use { client ->
                val market = client.usdFutures.market
                read(Backfill { key, from, until ->
                    market.candles(Symbol(key.symbol), key.request().interval,
                        limit = 499, startTime = from, endTime = until - 1).data.map { it.toChartCandle() }
                })
            }
        }
    }
}
