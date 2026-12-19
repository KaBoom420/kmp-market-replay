package io.github.kaboom420.replay

/** Small editable examples for exercising the engine, never investment recommendations. */
data class Example(val name: String, val description: String, val code: String)

object Examples {
    private const val HEADER = "//@version=6\n"
    private const val PROTECTION = """
atrLength = input.int(14, "ATR length",
    minval=2, maxval=200)
stopATR = input.float(1.0, "Stop in ATR",
    minval=0.1, maxval=20, step=0.1)
targetATR = input.float(3.0, "Target in ATR",
    minval=0.1, maxval=40, step=0.1)

risk = ta.atr(atrLength) / syminfo.mintick
sl = math.max(1, math.round(risk * stopATR))
tp = math.max(1, math.round(risk * targetATR))
flat = strategy.position_size == 0

if flat and not na(risk)
    if longSignal
        strategy.entry("Long", strategy.long)
        strategy.exit("L bracket", "Long",
            loss=sl, profit=tp)
    else if shortSignal
        strategy.entry("Short", strategy.short)
        strategy.exit("S bracket", "Short",
            loss=sl, profit=tp)
"""

    private fun bracket(name: String, description: String, conditions: String) = Example(
        name, description, HEADER + "strategy(\"$name\", overlay=true)\n\n" + conditions.trimIndent() + "\n" + PROTECTION,
    )

    val average = bracket("EMA cross", "9 / 21 crossover with fixed ATR brackets at entry.", """
        fastLength = input.int(9, "Fast EMA",
            minval=2, maxval=250)
        slowLength = input.int(21, "Slow EMA",
            minval=3, maxval=500)

        // Signals on closed bars
        fast = ta.ema(close, fastLength)
        slow = ta.ema(close, slowLength)
        longSignal = ta.crossover(fast, slow)
        shortSignal = ta.crossunder(fast, slow)
        plot(fast, "Fast EMA", color.aqua, 2)
        plot(slow, "Slow EMA", color.orange, 2)
    """)

    val rsi = bracket("RSI + VWAP", "Trade a return from an RSI extreme on the corresponding side of UTC VWAP.", """
        length = input.int(14, "RSI length", minval=2, maxval=200)
        lowBand = input.float(30, "Lower threshold", minval=1, maxval=49)
        highBand = input.float(70, "Upper threshold", minval=51, maxval=99)
        strength = ta.rsi(close, length)
        vwap = ta.vwap(hlc3)
        longSignal = ta.crossover(strength, lowBand) and close < vwap
        shortSignal = ta.crossunder(strength, highBand) and close > vwap
        plot(vwap, "VWAP", color.orange, 2)
        replay.pane(strength, "RSI", color.purple, 2)
        replay.pane(lowBand, "Lower", color.teal, pane="RSI")
        replay.pane(highBand, "Upper", color.red, pane="RSI")
    """)

    val bands = bracket("Band re-entry", "Enter when price returns inside a moving deviation envelope.", """
        length = input.int(20, "Length", minval=3, maxval=250)
        width = input.float(2, "Width", minval=0.1, maxval=10, step=0.1)
        [basis, upper, lower] = ta.bb(close, length, width)
        longSignal = ta.crossover(close, lower)
        shortSignal = ta.crossunder(close, upper)
        plot(basis, "Mean", color.orange)
        plot(upper, "High band", color.blue)
        plot(lower, "Low band", color.blue)
    """)

    val trend = bracket("Trend switch", "Change in Supertrend direction with an ADX filter.", """
        threshold = input.float(18, "Minimum ADX", minval=0, maxval=100)
        [line, direction] = ta.supertrend(3, 10)
        [plus, minus, adx] = ta.dmi(14, 14)
        longSignal = ta.crossunder(direction, 0) and adx > threshold
        shortSignal = ta.crossover(direction, 0) and adx > threshold
        plot(line, "Supertrend", color.aqua, 2)
        replay.pane(adx, "ADX", color.orange)
    """)

    val breakout = bracket("Range breakout", "Break the completed range without using the current high or low.", """
        length = input.int(48, "Lookback", minval=3, maxval=500)
        upper = ta.highest(high, length)[1]
        lower = ta.lowest(low, length)[1]
        longSignal = ta.crossover(close, upper)
        shortSignal = ta.crossunder(close, lower)
        plot(upper, "Previous high", color.teal, 1, plot.style_stepline)
        plot(lower, "Previous low", color.red, 1, plot.style_stepline)
    """)

    val momentum = bracket("MACD turn", "Two moving averages and a signal crossing in a separate pane.", """
        [line, signal, hist] = ta.macd(close, 12, 26, 9)
        longSignal = ta.crossover(line, signal)
        shortSignal = ta.crossunder(line, signal)
        replay.pane(hist, "Histogram", color.gray, 1, plot.style_columns, pane="MACD")
        replay.pane(line, "MACD", color.aqua, 2)
        replay.pane(signal, "Signal", color.orange, 2, pane="MACD")
    """)

    val benchmark = Example("Long baseline", "One signal at the first close. Mark the open position to market.",
        HEADER + """
        strategy("Long baseline", overlay=true)
        if bar_index == 0
            strategy.entry("Hold", strategy.long)
        """.trimIndent() + "\n")

    val all = listOf(average, rsi, bands, breakout, trend, momentum, benchmark)
}
