package io.github.kaboom420.replay.script

import io.github.kaboom420.indicators.Bar
import io.github.kaboom420.replay.PriceSeries

/** Execution properties declared by a script. Missing entries inherit the visible app settings. */
data class ScriptSettings(
    val title: String, val capital: Double? = null, val feeBps: Double? = null,
    val slippageTicks: Int? = null, val size: Double? = null, val sizeMode: SizeMode? = null,
    val overlay: Boolean = true, val limitTicks: Int? = null,
)

@kotlinx.serialization.Serializable
enum class SizeMode { PERCENT, CASH, UNITS }
enum class InputKind { INTEGER, NUMBER, TOGGLE }
data class InputField(
    val key: String, val title: String, val kind: InputKind, val initial: Double,
    val value: Double, val minimum: Double?, val maximum: Double?, val step: Double?,
)
enum class Mark { LINE, STEP, DOTS, BARS, AREA }
data class PlotSpec(
    val title: String, val color: Long, val thickness: Int, val mark: Mark,
    val overlay: Boolean, val visible: Boolean = true, val pane: String? = null,
)

/** Only data visible at signal close are captured. Use the same names for both observations. */
data class Trigger(
    val signal: Int, val orderLine: Int, val guardLine: Int, val guard: String,
    val names: List<String>, val before: DoubleArray, val now: DoubleArray,
    val previous: Boolean?, val passed: Boolean,
)

/** The script sees immutable price inputs and a snapshot of the account at bar close. */
class Account {
    var position = 0.0
    var average = Double.NaN
    var capital = 0.0
    var equity = 0.0
    var trades = 0
    var winning = 0
    var losing = 0
    var openProfit = 0.0
    var netProfit = 0.0
}

data class Entry(
    val id: String, val side: Int, val units: Double?, val trace: Trigger,
    val stopOrder: Double? = null, val limitOrder: Double? = null,
)
data class Exit(
    val id: String, val from: String?, val stop: Double?, val limit: Double?,
    val lossTicks: Double?, val profitTicks: Double?, val line: Int,
)
data class Close(val from: String?, val line: Int)
data class Cancel(val id: String?)

/** The same batch is reused, and commands retain their order on the source line axis. */
class Batch {
    val events = ArrayList<Any>(4)
    internal fun reset() = events.clear()
}

internal enum class Kind { NUMBER, BOOL, TEXT, COLOR, CONSTANT }
internal fun interface Step { fun apply(ctx: Clock) }
internal fun interface Compute { fun get(ctx: Clock): Double }
internal fun interface PairOp { fun apply(x: Double, y: Double): Double }
internal fun interface UnaryOp { fun apply(x: Double): Double }
internal fun yesNo(value: Boolean) = if (value) 1.0 else 0.0
internal fun Double.yes() = isFinite() && this != 0.0
internal fun Double.known() = takeIf { it.isFinite() }

/** A scalar register with a private ring allocated only for requested history. */
internal class Cell(
    val kind: Kind, var value: Double = Double.NaN, val label: String? = null,
    val fixed: Boolean = false,
) {
    var prior = Double.NaN
    private var ring: DoubleArray? = null
    private var head = 0
    fun remember(count: Int) {
        if (count > 1 && (ring?.size ?: 0) < count) ring = DoubleArray(count) { Double.NaN }
    }
    fun past(offset: Int): Double = when (offset) {
        0 -> value
        1 -> prior
        else -> {
            val data = checkNotNull(ring)
            val index = head - offset
            data[if (index < 0) index + data.size else index]
        }
    }
    fun commit() {
        prior = value
        val data = ring ?: return
        data[head] = value
        if (++head == data.size) head = 0
    }
    companion object {
        fun number(n: Double, k: Kind = Kind.NUMBER) = Cell(k, n, fixed = true)
        fun text(word: String, k: Kind = Kind.TEXT) = Cell(k, label = word, fixed = true)
    }
}

internal class Clock {
    var index = -1
    lateinit var prices: PriceSeries
    lateinit var account: Account
    val batch = Batch()
    private var current: Bar? = null
    fun bar(): Bar {
        current?.let { return it }
        return prices.bar(index).also { current = it }
    }
    fun next(data: PriceSeries, state: Account) {
        index++
        prices = data
        account = state
        current = null
        batch.reset()
    }
}

/**
 * A compiled plan owns all running filters and history. Advance exactly once at each
 * completed candle. Compile a fresh plan for each run, comparison or independent fold.
 */
class Program internal constructor(
    val version: Int,
    val settings: ScriptSettings,
    val inputs: List<InputField>,
    val plots: List<PlotSpec>,
    val tickSize: Double,
    private val steps: Array<Step>,
    private val tracked: Array<Cell>,
    private val outputs: Array<Cell>,
) {
    private val clock = Clock()
    val index get() = clock.index
    val operations get() = steps.size

    fun next(bars: PriceSeries, account: Account): Batch {
        require(clock.index + 1 < bars.size && (clock.index < 0 || bars === clock.prices)) {
            "Compile a new program for each history"
        }
        clock.next(bars, account)
        for (step in steps) step.apply(clock)
        for (series in tracked) series.commit()
        return clock.batch
    }
    fun plot(index: Int): Double = outputs[index].value
}

/** Public entry point for the editor, CLI and local research tools. */
object Pine {
    fun compile(source: String, overrides: Map<String, Double> = emptyMap(), tickSize: Double = 0.01): Program {
        require(tickSize in 1.0e-12..1_000_000.0) { "Invalid tick size" }
        val parser = Syntax(source)
        val statements = parser.program()
        return Compiler(parser.version, overrides, tickSize).build(statements)
    }
}
