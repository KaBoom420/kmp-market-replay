package io.github.kaboom420.replay.engine

import io.github.kaboom420.binance.BinanceClient
import io.github.kaboom420.chart.Candle
import io.github.kaboom420.replay.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.math.abs
import kotlin.math.max

/** One exchange execution, or a run of executions aggregated at a single price. */
data class Print(val id: Long, val at: Long, val price: Double, val size: Double)

/**
 * Reject a sequence unless its time, IDs, OHLC and total base volume agree with the
 * source candle. No interpolation or arbitrary replay of the four candle corners.
 */
class PrintSequence private constructor(
    val instrument: String, val bar: Candle, val period: Long, val rows: List<Print>, val hash: String,
) {
    companion object {
        const val LIMIT = 80_000

        fun verified(symbol: String, bar: Candle, duration: Long, prints: List<Print>): PrintSequence {
            require(prints.size in 1..LIMIT && duration in 1..DAY) { "Expected a bounded, nonempty sequence" }
            val rows = prints.toList()
            var sum = 0.0
            for ((i, x) in rows.withIndex()) {
                require(x.id >= 0L && x.at in bar.time until bar.time + duration &&
                    x.price in bar.low..bar.high && x.size.isFinite() && x.size > 0) { "Invalid print $i" }
                if (i > 0) require(x.id == rows[i - 1].id + 1 && x.at >= rows[i - 1].at) {
                    "Trade IDs or times are discontinuous"
                }
                sum += x.size
            }
            require(rows.first().price == bar.open && rows.last().price == bar.close &&
                rows.maxOf { it.price } == bar.high && rows.minOf { it.price } == bar.low &&
                abs(sum - bar.volume) <= max(1e-10, bar.volume * 1e-8)) {
                "Trade sequence does not reproduce this candle's OHLCV. Outcome remains unconfirmed."
            }
            return PrintSequence(symbol, bar, duration, rows, sha256(encode(rows)))
        }

        fun encode(rows: List<Print>) = rows.joinToString("\n") { "${it.id},${it.at},${it.price},${it.size}" }

        /** Import UTF-8 id,time_ms,price,quantity CSV for one source interval. */
        fun parse(symbol: String, bar: Candle, duration: Long, csv: String): PrintSequence {
            val rows = csv.lineSequence().filter { it.isNotBlank() }.take(LIMIT + 2).mapIndexedNotNull { i, line ->
                if (i == 0 && line.trim() == "id,time_ms,price,quantity") return@mapIndexedNotNull null
                val v = line.split(',', limit = 5)
                require(v.size == 4) { "Expected id,time_ms,price,quantity" }
                Print(v[0].toLong(), v[1].toLong(), v[2].toDouble(), v[3].toDouble())
            }.toList()
            return verified(symbol, bar, duration, rows)
        }

        /** Explicit public fetch only. Older windows may be unavailable from Binance REST. */
        suspend fun fetch(market: Market, at: Long, cache: okio.Path = Storage.cache): PrintSequence {
            require(symbolPattern.matches(market.symbol) && market.origin in setOf(Origin.ARCHIVE, Origin.REST))
            val source = market.source
            require(at in source.start until source.until && at % source.step == 0L && source.step <= 3_600_000L)
            val bar = source[((at - source.start) / source.step).toInt()]
            val file = cache.resolve("prints/${market.symbol}/$at-${source.minutes}.csv")
            if (Storage.exists(file)) {
                return parse(market.symbol, bar, source.step, Storage.binary(file, 12_000_000).decodeToString(throwOnInvalidSequence = true))
            }
            val until = at + source.step
            val rows = mutableListOf<Print>()
            BinanceClient().use { client ->
                while (rows.size < LIMIT) {
                    val cursor = rows.lastOrNull()?.id?.plus(1)
                    val page = client.usdFutures.compressedAggregateTradesList(market.symbol, fromId = cursor,
                        startTime = at.takeIf { cursor == null }, endTime = (until - 1).takeIf { cursor == null },
                        limit = 1000).data.jsonArray
                    var complete = false
                    for (element in page) {
                        val row = element.jsonObject
                        val timestamp = row.getValue("T").jsonPrimitive.long
                        if (timestamp >= until) { complete = true; break }
                        require(timestamp >= at) { "Requested prints unavailable" }
                        rows += Print(row.getValue("a").jsonPrimitive.long, timestamp,
                            row.getValue("p").jsonPrimitive.double, row.getValue("q").jsonPrimitive.double)
                    }
                    if (complete || page.size < 1000) break
                    delay(550)
                }
            }
            require(rows.isNotEmpty()) { "Binance has no prints for this interval. Import a verified CSV instead." }
            return verified(market.symbol, bar, source.step, rows).also { Storage.saveBinary(file, encode(it.rows).encodeToByteArray()) }
        }
    }
}
