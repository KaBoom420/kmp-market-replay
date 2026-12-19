package io.github.kaboom420.replay

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.chart.ImmutableCandleSource
import io.github.kaboom420.chart.PriceHistory
import io.github.kaboom420.indicators.Bar
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

const val MINUTE = 60_000L
const val DAY = MINUTE * 1440
val intervals = listOf(1, 3, 5, 15, 30, 60, 120, 240, 360, 480, 720, 1440)
val watchlist = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT", "DOGEUSDT",
    "LINKUSDT", "ADAUSDT", "AVAXUSDT", "LTCUSDT", "BTCUSDC", "ETHUSDC", "SOLUSDC")
val symbolPattern = Regex("[A-Z0-9]{2,18}USD[TC]")
fun intervalName(minutes: Int) = when {
    minutes == 1440 -> "1D"
    minutes % 60 == 0 -> "${minutes / 60}h"
    else -> "${minutes}m"
}
fun Long.utcDay(): LocalDate = LocalDate.fromEpochDays(floorDiv(DAY))
fun LocalDate.millis(): Long = toEpochDays() * DAY
fun LocalDate.shortDate(): String = toString().takeLast(2) + " " +
    month.name.take(3).lowercase().replaceFirstChar { it.uppercase() } + " " + year
fun Long.utc(): String = Instant.fromEpochMilliseconds(this).toString().take(16).replace('T', ' ')

/** The end of every range is exclusive. Orphan minutes are never interpolated. */
data class PeriodSpec(val symbol: String, val start: LocalDate, val until: LocalDate) {
    init {
        require(symbolPattern.matches(symbol)) { "Use a USD-M pair such as BTCUSDT" }
        require(start >= LocalDate(2019, 9, 1) && until > start && until <= LocalDate(2200, 1, 1)) {
            "Choose a non-empty USD-M period after August 2019"
        }
    }

    val minutes: Int get() = ((until.millis() - start.millis()) / MINUTE).toInt()
    val key: String get() = "$symbol-$start-$until"
    companion object {
        fun months(symbol: String = "BTCUSDT", n: Int = 48, end: YearMonth = currentMonth()) =
            PeriodSpec(symbol, end.firstDay.minusMonths(n), end.firstDay)
    }
}

/**
 * A read-only pricing view. The streaming implementation retains only its current candle.
 * Compiled scripts keep bounded history inside their own registers.
 */
interface PriceSeries {
    val size: Int
    val minutes: Int
    val step: Long
    fun time(i: Int): Long
    fun open(i: Int): Double
    fun high(i: Int): Double
    fun low(i: Int): Double
    fun close(i: Int): Double
    fun volume(i: Int): Double
    fun bar(i: Int): Bar
}

/**
 * Contiguous, fixed-interval OHLCV columns. The timestamp is implicit. Seven primitive
 * doubles per row keep the full four-year source in memory even during intrabar tests.
 * [Builder] owns the columns until construction. There is no public mutation of history.
 */
class Bars private constructor(
    val start: Long, override val minutes: Int, override val size: Int, private val columns: Array<DoubleArray>,
) : ImmutableCandleSource, PriceSeries {
    override val step = minutes * MINUTE
    val until = start + step * size
    val chart by lazy { PriceHistory(this) }

    override fun time(i: Int) = start + i * step
    override fun open(i: Int): Double = columns[0][i]
    override fun high(i: Int): Double = columns[1][i]
    override fun low(i: Int): Double = columns[2][i]
    override fun close(i: Int): Double = columns[3][i]
    override fun volume(i: Int): Double = columns[4][i]
    fun turnover(i: Int): Double? = columns[5][i].takeUnless(Double::isNaN)
    fun buys(i: Int): Double? = columns[6][i].takeUnless(Double::isNaN)
    override fun get(index: Int) = Candle(time(index), open(index), high(index), low(index), close(index),
        volume(index), turnover(index), buys(index))
    override fun bar(i: Int) = Bar(time(i), open(i), high(i), low(i), close(i), volume(i), turnover(i), buys(i))

    /** Keep whole UTC-aligned candles. Never include a partial first or last group. */
    fun aggregate(length: Int, check: () -> Unit = {}): Bars {
        if (length == minutes) return this
        require(length >= minutes && length % minutes == 0 && 1440 % length == 0)
        val factor = length / minutes
        val first = (-start / step).mod(factor)
        val count = (size - first) / factor
        require(count > 0) { "Insufficient complete ${intervalName(length)} bars" }
        val builder = Builder(time(first), length, count)
        var at = first
        repeat(count) { i ->
            if (i % 2048 == 0) check()
            var high = high(at)
            var low = low(at)
            var volume = 0.0
            var turnover = 0.0
            var buy = 0.0
            val end = at + factor
            for (j in at until end) {
                high = max(high, high(j))
                low = min(low, low(j))
                volume += volume(j)
                turnover += columns[5][j]
                buy += columns[6][j]
            }
            builder.append(time(at), open(at), high, low, close(end - 1), volume, turnover, buy)
            at = end
        }
        return builder.finish()
    }

    /**
     * A standalone short window. Copying is deliberate here. Blind decisions must not
     * keep a reference to hidden candles, the full chart or the strategy's future fills.
     */
    fun window(from: Int, until: Int): Bars {
        require(from in 0 until until && until <= size)
        return Bars(time(from), minutes, until - from, Array(7) { columns[it].copyOfRange(from, until) })
    }

    class Builder(private val start: Long, private val minutes: Int, private val size: Int) {
        init {
            require(size > 0 && size.toLong() * 56 <= memoryBudget() / 3) {
                "This range needs more heap. Increase -Xmx or choose a shorter range."
            }
            require(minutes in 1..1440 && start % (minutes * MINUTE) == 0L)
        }
        private val data = Array(7) { DoubleArray(size) }
        var written = 0
            private set
        val next get() = start + written * minutes * MINUTE

        fun append(
            at: Long, open: Double, high: Double, low: Double, close: Double,
            volume: Double, turnover: Double = Double.NaN, buys: Double = Double.NaN,
        ) {
            val i = written
            require(i < size && at == next) { "Gap or duplicate at ${next.utc()} UTC, found $at" }
            require(low > 0.0 && high.isFinite() && open in low..high && close in low..high &&
                volume.isFinite() && volume >= 0.0 &&
                (turnover.isNaN() || turnover.isFinite() && turnover >= 0.0) &&
                (buys.isNaN() || buys in 0.0..volume)) { "Invalid OHLCV record at ${at.utc()} UTC" }
            data[0][i] = open
            data[1][i] = high
            data[2][i] = low
            data[3][i] = close
            data[4][i] = volume
            data[5][i] = turnover
            data[6][i] = buys
            written++
        }
        fun finish(): Bars {
            require(written == size) { "Received $written of $size bars, first missing ${next.utc()} UTC" }
            return Bars(start, minutes, size, data)
        }
    }
}

/** Positive funding is a debit for longs. Some historical events have no mark. */
data class Funding(val at: Long, val rate: Double, val mark: Double?, val estimated: Boolean = mark == null) {
    // The exchange can timestamp the hour boundary a few milliseconds late.
    // Charge positions carried over the boundary before processing new open orders.
    val boundary: Long get() = if (at % 3_600_000L < 1000L) at - at % 3_600_000L else at
    init {
        require(at >= 0L && rate in -1.0..1.0 && (mark == null || mark > 0 && mark.isFinite()))
    }
}

enum class Origin(val caption: String) {
    ARCHIVE("Binance archive"), REST("Binance snapshot"), SAMPLE("Generated sample"), IMPORT("Local CSV")
}

/** The one-minute source is retained to resolve stop/target conflicts on larger candles. */
data class Market(
    val symbol: String, val source: Bars, val bars: Bars = source, val origin: Origin,
    val funding: List<Funding> = emptyList(), val hashes: List<String> = emptyList(),
) {
    init {
        require(bars.start >= source.start && bars.until <= source.until && bars.step % source.step == 0L)
        require(funding.indices.drop(1).all { funding[it].at > funding[it - 1].at })
    }
    fun frame(length: Int, check: () -> Unit = {}) =
        if (length == bars.minutes) this else copy(bars = source.aggregate(length, check))
    fun withChart() = apply { bars.chart }
    val quote: String get() = if (symbol.endsWith("USDC")) "USDC" else "USDT"
    val period: String get() = "${bars.start.utcDay()} → ${(bars.until - 1).utcDay()}"
    val label: String get() = "$symbol · ${intervalName(bars.minutes)}"

    companion object {
        /** A deterministic walk for tutorials. Never represented as exchange history. */
        fun sample(days: Int = 28, seed: Int = 370, minutes: Int = 15): Market {
            val rng = Random(seed)
            val b = Bars.Builder(LocalDate(2025, 1, 1).millis(), 1, days * 1440)
            var last = 100.0
            var drift = 0.0
            repeat(days * 1440) { i ->
                if (i % 412 == 0) drift = rng.nextDouble(-0.00009, 0.00009)
                val close = last * (1 + drift + (rng.nextDouble() - rng.nextDouble()) * 0.00155)
                val high = max(last, close) * (1 + rng.nextDouble() * 0.00095)
                val low = min(last, close) * (1 - rng.nextDouble() * 0.00095)
                val v = rng.nextDouble(2.0, 80.0)
                b.append(b.next, last, high, low, close, v, v * (last + close) / 2, v * rng.nextDouble())
                last = close
            }
            return Market("DEMO", b.finish(), origin = Origin.SAMPLE).frame(minutes)
        }
    }
}
