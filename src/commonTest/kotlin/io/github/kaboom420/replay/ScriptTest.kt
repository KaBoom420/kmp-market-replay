package io.github.kaboom420.replay

import io.github.kaboom420.replay.script.*
import kotlin.test.*

class ScriptTest {
    private val tiny = Bars.Builder(0L, 1, 7).apply {
        for (price in listOf(4.0, 3.0, 2.0, 2.0, 4.0, 3.0, 6.0)) {
            append(next, price, price + 0.5, price - 0.5, price, 2.0)
        }
    }.finish()
    private val account = Account()
    private fun compile(body: String) = Pine.compile("strategy(\"Test\", overlay=true)\n" + body.trimIndent())

    @Test fun crossoverWaitsForWarmupAndRemembersBothBars() {
        val plan = compile("""
            n = input.int(2, "Mean length", minval=1)
            mean = ta.sma(close, n)
            go = ta.crossover(close, mean)
            if go
                strategy.entry("Position", strategy.long)
                strategy.exit("Bracket", "Position", loss=5, profit=15)
            plot(mean, "Mean", color.blue)
        """)
        val expected = listOf(Double.NaN, 3.5, 2.5, 2.0, 3.0, 3.5, 4.5)
        for (i in expected.indices) {
            val result = plan.next(tiny, account).events
            assertEquals(expected[i], plan.plot(0))
            if (i == 4 || i == 6) {
                assertEquals(2, result.size)
                val entry = result.first() as Entry
                assertEquals(1, entry.side)
                val trace = entry.trace
                assertEquals(5, trace.guardLine)
                assertEquals(6, trace.orderLine)
                assertEquals(i, trace.signal)
                assertEquals(false, trace.previous)
                assertEquals(true, trace.passed)
                val key = trace.names.indexOf("mean")
                assertEquals(expected[i - 1], trace.before[key])
                assertEquals(expected[i], trace.now[key])
                assertEquals(5.0, (result.last() as Exit).lossTicks)
            } else assertTrue(result.isEmpty(), "Unexpected command at bar $i")
        }
        assertFailsWith<IllegalArgumentException> { plan.next(tiny, account) }
    }

    @Test fun indexingVariablesAndBranching() {
        val p = compile("""
            var float n = 0.0
            if close > 3
                n += 1
            else if close == 3
                n -= 2
            else
                n := 0
            plot(n)
            plot(n[2])
            plot(nz(close[2], 99))
            plot(na(close[1]) ? 0 : close + close[1] * 2)
            plot(ta.valuewhen(close > 3, close, 1))
            plot(ta.barssince(close > 3))
        """)
        val n = doubleArrayOf(1.0, -1.0, 0.0, 0.0, 1.0, -1.0, 0.0)
        val since = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 0.0, 1.0, 0.0)
        for (i in n.indices) {
            p.next(tiny, account)
            assertEquals(n[i], p.plot(0))
            assertEquals(n.getOrNull(i - 2) ?: Double.NaN, p.plot(1))
            assertEquals(if (i >= 2) tiny.close(i - 2) else 99.0, p.plot(2))
            assertEquals(if (i > 0) tiny.close(i) + 2 * tiny.close(i - 1) else 0.0, p.plot(3))
            assertEquals(if (i >= 4) 4.0 else Double.NaN, p.plot(4))
            assertEquals(since[i], p.plot(5))
        }
    }

    @Test fun allExamplesCompileAndGenerateOrdersWithoutInternalStateSharing() {
        val market = Market.sample(days = 30)
        for (example in Examples.all) {
            val p = Pine.compile(example.code)
            val repeat = Pine.compile(example.code)
            assertEquals(example.name, p.settings.title)
            var found = false
            for (i in 0 until market.bars.size) {
                val a = p.next(market.bars, account).events
                val b = repeat.next(market.bars, account).events
                assertEquals(a.size, b.size)
                for (j in p.plots.indices) assertEquals(p.plot(j), repeat.plot(j))
                if (a.any { it is Entry }) found = true
            }
            assertTrue(found, example.name)
        }
    }

    @Test fun versionFivePropertiesAndOverriddenInputs() {
        val code = """
            //@version=5
            strategy('Quoted // title', overlay=true,
                commission_type=strategy.commission.percent, commission_value=0.04, slippage=3,
                default_qty_type=strategy.percent_of_equity, default_qty_value=45)
            enabled = input.bool(true, "Trade")
            n = input.int(12, "Period", minval=1, maxval=20)
            strategy.entry("Long", strategy.long, when=enabled and bar_index == 0)
            plot(ta.ema(close, n), color=#2299FF)
        """.trimIndent()
        val p = Pine.compile(code, mapOf("enabled" to 0.0, "n" to 3.0))
        assertEquals(4.0, p.settings.feeBps)
        assertEquals(3, p.settings.slippageTicks)
        assertEquals(45.0, p.settings.size)
        assertEquals(0xFF2299FF, p.plots.single().color)
        assertTrue(p.next(tiny, account).events.isEmpty())
        assertEquals(4.0, p.plot(0))
        p.next(tiny, account)
        assertEquals(3.5, p.plot(0))
        assertFailsWith<ScriptError> { Pine.compile(code, mapOf("n" to 21.0)) }
        assertFailsWith<ScriptError> { Pine.compile(code, mapOf("mistake" to 1.0)) }
        assertFailsWith<ScriptError> { Pine.compile(code.replace("version=5", "version=6")) }
    }

    @Test fun catalogueAndTupleAreAligned() {
        val p = compile("""
            [base, upper, lower] = ta.bb(close, 3, 2)
            plot(base)
            plot(upper)
            plot(lower)
            plot(replay.study("SMA", 0, 3))
            plot(ta.vwap(close))
        """)
        repeat(3) { p.next(tiny, account) }
        assertEquals(3.0, p.plot(0))
        val deviation = kotlin.math.sqrt(2.0 / 3)
        assertEquals(3 + 2 * deviation, p.plot(1), 1e-10)
        assertEquals(3 - 2 * deviation, p.plot(2), 1e-10)
        assertEquals(p.plot(0), p.plot(3))
        assertEquals(3.0, p.plot(4))
    }

    @Test fun noLookaheadEscapesOrUnsupportedExecutionFlags() {
        val bad = listOf("plot(close[-1])", "plot(close[bar_index])", "plot(close[1000000])",
            "plot(request.security(\"AAA\", \"D\", close))", "plot(close, offset=-1)", "plot(close[0.5])",
            "for i = 0 to 10", "import java.io", "System.exit(1)", "plot(ta.ema(close, 0))",
            "strategy.entry(\"A\", strategy.long, qty_percent=100)", "strategy.exit(\"X\", trail_points=10)",
            "plot(ta.ema(close, 10), color=color.unknown)", "if close\n    strategy.entry('X', strategy.short)",
            "plot(1.0e999)", "plot(" + "(".repeat(1500) + "0" + ")".repeat(1500) + ")")
        for (line in bad) {
            val problem = assertFailsWith<ScriptError>(line) { compile(line) }
            assertTrue(problem.line >= 2 && problem.column >= 1, line)
        }
        for (option in listOf("calc_on_every_tick=true", "pyramiding=3", "process_orders_on_close=true",
            "unknown=true", "commission_value=-2", "default_qty_value=120", "margin_short=5")) {
            assertFailsWith<ScriptError> { Pine.compile("strategy('X', $option)\nplot(close)") }
        }
    }
}
