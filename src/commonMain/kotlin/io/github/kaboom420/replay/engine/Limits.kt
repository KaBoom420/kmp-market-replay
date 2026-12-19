package io.github.kaboom420.replay.engine

import io.github.kaboom420.binance.BinanceClient
import io.github.kaboom420.binance.Symbol
import io.github.kaboom420.replay.Storage
import io.github.kaboom420.replay.symbolPattern
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import io.github.kaboom420.replay.fileDispatcher
import io.github.kaboom420.replay.nowMs
import okio.Path

/** Snapshot of public contract filters, explicitly dated. No claim about historical rules. */
@kotlinx.serialization.Serializable
data class Limits(
    val symbol: String, val observed: Long, val tick: Double, val limit: Lot, val market: Lot, val minimum: Double,
) {
    @kotlinx.serialization.Serializable
    data class Lot(val step: Double, val min: Double, val max: Double) {
        init {
            require(step.isFinite() && step > 0.0 && min >= 0.0 && max.isFinite() && max >= min && max > 0)
        }

        fun encode() = "$step,$min,$max"
    }

    init {
        require(symbolPattern.matches(symbol) && observed > 0 && tick > 0.0 && tick.isFinite())
        require(minimum.isFinite() && minimum >= 0.0)
    }
    fun encode(): String = "$symbol,$observed,$tick,${limit.encode()},${market.encode()},$minimum"

    companion object {
        fun parse(source: String): Limits {
            val x = source.trim().split(',')
            require(x.size == 10)
            return Limits(x[0], x[1].toLong(), x[2].toDouble(), Lot(x[3].toDouble(), x[4].toDouble(), x[5].toDouble()),
                Lot(x[6].toDouble(), x[7].toDouble(), x[8].toDouble()), x[9].toDouble())
        }

        fun read(symbol: String, root: Path = Storage.cache): Limits? {
            if (!symbolPattern.matches(symbol)) return null
            val file = root.resolve("filters/$symbol.csv")
            return if (Storage.exists(file)) parse(Storage.readText(file, 1024)).also {
                require(it.symbol == symbol)
            } else null
        }

        /** [Binance USD-M contract metadata](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data#exchange-information). */
        suspend fun refresh(symbol: String, root: Path = Storage.cache): Limits =
            refreshAll(listOf(symbol), root).getValue(symbol)

        /** One public exchange-info request for a whole list of start candidates. */
        suspend fun refreshAll(symbols: List<String>, root: Path = Storage.cache): Map<String, Limits> = withContext(fileDispatcher) {
            require(symbols.isNotEmpty() && symbols.all(symbolPattern::matches))
            val data = BinanceClient().use { it.usdFutures.market.exchangeInfo().data }
            symbols.distinct().associateWith { symbol ->
                val row = data.symbols.firstOrNull { it.symbol == Symbol(symbol) } ?: error("No filter data for $symbol")
                val filters = row.filters.associateBy { it.getValue("filterType").jsonPrimitive.content }
                fun JsonObject.n(key: String) = getValue(key).jsonPrimitive.double
                fun lot(filter: JsonObject) = Lot(filter.n("stepSize"), filter.n("minQty"), filter.n("maxQty"))
                val tick = filters.getValue("PRICE_FILTER").n("tickSize")
                val regular = lot(filters.getValue("LOT_SIZE"))
                val market = filters["MARKET_LOT_SIZE"]?.let(::lot) ?: regular
                val notional = filters["MIN_NOTIONAL"]?.n("notional") ?: filters["NOTIONAL"]?.n("minNotional")
                    ?: error("Missing minimum notional for $symbol")
                val result = Limits(symbol, nowMs(), tick, regular, market, notional)
                Storage.save(root.resolve("filters/$symbol.csv"), result.encode())
                result
            }
        }
    }
}

/** Initial chart precision until the user fetches exact contract filters. */
fun suggestedTick(symbol: String): Double = when {
    symbol.startsWith("BTC") -> 0.1
    symbol.startsWith("DOGE") -> 0.00001
    symbol.startsWith("XRP") || symbol.startsWith("ADA") -> 0.0001
    symbol.startsWith("LINK") || symbol.startsWith("AVAX") -> 0.001
    else -> 0.01
}
