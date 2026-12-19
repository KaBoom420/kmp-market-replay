package io.github.kaboom420.replay

import io.github.kaboom420.binance.BinanceClient
import io.github.kaboom420.binance.Channels
import io.github.kaboom420.binance.StreamTopic
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

/** Tick metadata is used for quote precision only. It never changes strategy settings. */
internal data class Perpetual(val symbol: String, val precision: Int)

/** Public card quotes are informational. No simulated fill reads a value from a card. */
internal data class PairQuote(
    val trade: Double? = null,
    val change: Double? = null,
    val mark: Double? = null,
    val rate: Double? = null,
    val tickerAt: Long = 0,
    val markAt: Long = 0,
) {
    fun merge(next: PairQuote): PairQuote {
        val t = next.tickerAt > 0 && next.tickerAt >= tickerAt
        val m = next.markAt > 0 && next.markAt >= markAt
        return copy(
            trade = if (t) next.trade else trade,
            change = if (t) next.change else change,
            mark = if (m) next.mark else mark,
            rate = if (m) next.rate else rate,
            tickerAt = maxOf(tickerAt, next.tickerAt),
            markAt = maxOf(markAt, next.markAt),
        )
    }
}

internal interface PairSource {
    suspend fun contracts(): List<Perpetual>
    fun observe(symbols: Set<String>): Flow<Map<String, PairQuote>>
}

/**
 * Use the connector's public [exchange information](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data#exchange-information)
 * and one combined subscription for the visible instruments. The 24-hour percentage
 * comes from the ticker. Funding is a fraction, so only that field is scaled by 100.
 */
internal object BinancePairs : PairSource {
    override suspend fun contracts(): List<Perpetual> = withContext(fileDispatcher) {
        BinanceClient().use { api ->
            api.usdFutures.market.exchangeInfo().data.symbols.mapNotNull { contract ->
                val symbol = contract.symbol.value
                if (contract.status != "TRADING" || contract.contractType != "PERPETUAL" ||
                    !symbolPattern.matches(symbol) || contract.quoteAsset != symbol.takeLast(4)) return@mapNotNull null
                val filter = contract.filters.firstOrNull { it["filterType"]?.jsonPrimitive?.content == "PRICE_FILTER" }
                val tick = filter?.get("tickSize")?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                if (tick.isFinite() && tick > 0) Perpetual(symbol, decimals(tick)) else null
            }.distinctBy { it.symbol }.sortedBy { it.symbol }.also { require(it.isNotEmpty()) }
        }
    }

    /** Bound the number of subscribed streams even when the sidebar holds many instruments. */
    internal fun topics(symbols: Set<String>): List<StreamTopic> {
        require(symbols.isNotEmpty() && symbols.all(symbolPattern::matches))
        val feed = Channels.usdFutures
        return if (symbols.size <= 32) symbols.sorted().flatMap {
            listOf(feed.individualSymbolTickerStreams(it), feed.markPriceStream(it))
        } else listOf(feed.allMarketTickersStreams(), feed.markPriceStreamForAllMarket())
    }

    override fun observe(symbols: Set<String>): Flow<Map<String, PairQuote>> = flow {
        val wanted = symbols.toSet()
        val channels = topics(wanted)
        BinanceClient().use { api ->
            api.stream(channels.first(), *channels.drop(1).toTypedArray()).collect { event ->
                val updates = parse(event.data, wanted)
                if (updates.isNotEmpty()) emit(updates)
            }
        }
    }.flowOn(Dispatchers.Default)

    internal fun parse(data: JsonElement, symbols: Set<String>): Map<String, PairQuote> {
        val out = mutableMapOf<String, PairQuote>()
        for (row in if (data is JsonArray) data else listOf(data)) {
            val obj = row as? JsonObject ?: continue
            fun text(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
            fun value(key: String) = text(key)?.toDoubleOrNull()?.takeIf(Double::isFinite)
            val symbol = text("s")?.takeIf { it in symbols } ?: continue
            val at = text("E")?.toLongOrNull()?.takeIf { it > 0 } ?: continue
            val quote = when (text("e")) {
                "24hrTicker" -> PairQuote(trade = value("c")?.takeIf { it > 0 } ?: continue,
                    change = value("P"), tickerAt = at)
                "markPriceUpdate" -> PairQuote(mark = value("p")?.takeIf { it > 0 } ?: continue,
                    rate = value("r")?.times(100.0)?.takeIf(Double::isFinite), markAt = at)
                else -> continue
            }
            out[symbol] = out[symbol]?.merge(quote) ?: quote
        }
        return out
    }
}
