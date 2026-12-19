package io.github.kaboom420.replay.script

import io.github.kaboom420.indicators.*
import io.github.kaboom420.replay.DAY

internal fun Compiler.candle(indicator: Study<Double>): Cell =
    calc { c -> indicator.push(c.bar()) ?: Double.NaN }

private fun Compiler.scalar(x: Cell, op: Scalar): Cell = calc {
    if (x.value.isFinite()) op.push(x.value) ?: Double.NaN else Double.NaN
}

private fun Compiler.tuple(size: Int, update: (Clock, List<Cell>) -> Unit): List<Cell> {
    val result = List(size) { Cell(Kind.NUMBER) }
    steps += Step { context ->
        for (x in result) x.value = Double.NaN
        update(context, result)
    }
    return result
}

/** Shared streaming filters, evaluated once per source line and bar even inside conditions. */
internal fun Compiler.indicators(fn: Expr.Call): List<Cell> {
    val t = fn.at
    val name = t.text.removePrefix("ta.")
    fun Args.length(key: String = "length", default: Int? = null): Int {
        val n = if (default != null && !has(key)) default else integer(key)
        consume(t, n)
        return n
    }
    fun price(key: String): Cell = one(Expr.Atom(t.copy(text = key)))
    when (name) {
        "replay.study" -> {
            val a = args(fn, "id", "column", "p1", "p2", "p3", "p4", "p5", "p6")
            val id = a.text("id")
            val spec = Studies[id] ?: t.fail("Unknown indicator '$id'")
            val output = a.int("column", 0, spec.outputs.indices)
            val chosen = mutableMapOf<String, Double>()
            for (i in 0 until 6) {
                val key = "p${i + 1}"
                if (!a.has(key)) continue
                val p = spec.parameters.getOrNull(i) ?: t.fail("Too many parameters for $id")
                val n = a.fixed(key)
                if (n > 8192) t.fail("A study parameter cannot exceed 8192 here")
                consume(t, n.toInt().coerceIn(0, 8192))
                chosen[p.name] = n
            }
            val model = spec.create(chosen)
            return listOf(calc { model.push(it.bar())?.get(output) ?: Double.NaN })
        }
        "cross", "crossover", "crossunder" -> {
            val a = args(fn, "source1", "source2")
            val x = a.numeric("source1")
            val y = a.numeric("source2")
            track(x)
            track(y)
            return listOf(calc(Kind.BOOL) {
                val up = x.prior <= y.prior && x.value > y.value
                val down = x.prior >= y.prior && x.value < y.value
                yesNo(name != "crossunder" && up || name != "crossover" && down)
            })
        }
        "barssince" -> {
            val condition = args(fn, "condition").bool("condition")
            var n = Double.NaN
            return listOf(calc {
                n = if (condition.value.yes()) 0.0 else n + 1.0
                n
            })
        }
        "valuewhen" -> {
            val a = args(fn, "condition", "source", "occurrence")
            val condition = a.bool("condition")
            val x = a.numeric("source")
            val n = a.integer("occurrence", 0..8192)
            consume(t, n)
            val ring = DoubleArray(n + 1) { Double.NaN }
            var head = 0
            return listOf(calc {
                if (condition.value.yes()) {
                    ring[head] = x.value
                    if (++head == ring.size) head = 0
                }
                ring[head]
            })
        }
        "tr" -> return listOf(candle(trueRange(args(fn, "handle_na").flag("handle_na", false))))
        "atr", "wpr" -> {
            val n = args(fn, "length").length()
            return listOf(candle(if (name == "atr") atr(n) else williamsR(n)))
        }
        "sar" -> {
            val a = args(fn, "start", "inc", "max")
            return listOf(candle(parabolicSar(a.fixed("start"), a.fixed("inc"), a.fixed("max")).map { it.price }))
        }
        "cum" -> return listOf(scalar(args(fn, "source").numeric("source"), cumulative()))
        "vwap" -> {
            val a = args(fn, "source", "anchor")
            val x = a.numeric("source")
            val anchor = if (a.has("anchor")) a.bool("anchor") else null
            var utc = Long.MIN_VALUE
            var started = false
            var value = 0.0
            var volume = 0.0
            return listOf(calc { c ->
                val day = c.prices.time(c.index) / DAY
                if (anchor?.value?.yes() ?: (utc != day)) {
                    value = 0.0
                    volume = 0.0
                    started = true
                }
                utc = day
                if (started && x.value.isFinite()) {
                    val v = c.prices.volume(c.index)
                    value += x.value * v
                    volume += v
                }
                if (volume > 0) value / volume else Double.NaN
            })
        }
        "vwma" -> {
            val a = args(fn, "source", "length")
            val n = a.length()
            val x = a.numeric("source")
            val value = sum(n)
            val volume = sum(n)
            return listOf(calc { c ->
                if (!x.value.isFinite()) return@calc Double.NaN
                val v = c.prices.volume(c.index)
                val cash = value.push(x.value * v)
                val vol = volume.push(v)
                if (cash != null && vol != null && vol > 0) cash / vol else Double.NaN
            })
        }
        "stoch" -> {
            val a = args(fn, "source", "peak", "valley", "period")
            val n = a.length("period")
            val high = scalar(a.numeric("peak"), highest(n))
            val low = scalar(a.numeric("valley"), lowest(n))
            val x = a.numeric("source")
            return listOf(calc { 100.0 * (x.value - low.value) / (high.value - low.value) })
        }
        "correlation" -> {
            val a = args(fn, "source1", "source2", "length")
            val x = a.numeric("source1")
            val y = a.numeric("source2")
            val filter = correlation(a.length())
            return listOf(calc {
                if (x.value.isFinite() && y.value.isFinite()) filter.push(x.value to y.value) ?: Double.NaN
                else Double.NaN
            })
        }
        "macd" -> {
            val a = args(fn, "source", "fastlen", "slowlen", "siglen")
            val x = a.numeric("source")
            val filter = macd(a.length("fastlen"), a.length("slowlen"), a.length("siglen"), Seed.FIRST)
            return tuple(3) { _, output ->
                if (x.value.isFinite()) filter.push(x.value)?.let {
                    output[0].value = it.line
                    output[1].value = it.signal ?: Double.NaN
                    output[2].value = it.histogram ?: Double.NaN
                }
            }
        }
        "dmi" -> {
            val a = args(fn, "diLength", "adxSmoothing")
            val filter = dmi(a.length("diLength"), a.length("adxSmoothing"))
            return tuple(3) { c, output ->
                filter.push(c.bar())?.let {
                    output[0].value = it.plus
                    output[1].value = it.minus
                    output[2].value = it.adx ?: Double.NaN
                }
            }
        }
        "supertrend" -> {
            val a = args(fn, "factor", "atrPeriod")
            val filter = supertrend(a.length("atrPeriod"), a.fixed("factor"))
            return tuple(2) { c, output ->
                filter.push(c.bar())?.let {
                    output[0].value = it.price
                    output[1].value = if (it.rising) -1.0 else 1.0
                }
            }
        }
        "bb", "bbw" -> {
            val a = args(fn, "series", "length", "mult")
            val x = a.numeric("series")
            val n = a.length()
            val mult = a.fixed("mult")
            if (name == "bbw") return listOf(unary(scalar(x, bandwidth(n, mult))) { it / 100.0 })
            val filter = bollinger(n, mult)
            return tuple(3) { _, output ->
                if (x.value.isFinite()) filter.push(x.value)?.let {
                    output[0].value = it.basis
                    output[1].value = it.upper
                    output[2].value = it.lower
                }
            }
        }
        "highest", "lowest", "highestbars", "lowestbars" -> {
            val hi = name.startsWith("high")
            val a = if (fn.args.size == 1) args(fn, "length") else args(fn, "source", "length")
            val x = a.opt("source") ?: price(if (hi) "high" else "low")
            val n = a.length()
            return listOf(when (name) {
                "highest" -> scalar(x, highest(n))
                "lowest" -> scalar(x, lowest(n))
                "highestbars" -> unary(scalar(x, highestBars(n))) { -it }
                else -> unary(scalar(x, lowestBars(n))) { -it }
            })
        }
        "stdev", "variance" -> {
            val a = args(fn, "source", "length", "biased")
            val sample = !a.flag("biased", true)
            val n = a.length()
            return listOf(scalar(a.numeric("source"), if (name == "stdev") stdev(n, sample) else variance(n, sample)))
        }
        "linreg" -> {
            val a = args(fn, "source", "length", "offset")
            return listOf(scalar(a.numeric("source"), linreg(a.length(), a.integer("offset", 0..8192))))
        }
        "alma" -> {
            val a = args(fn, "series", "length", "offset", "sigma")
            return listOf(scalar(a.numeric("series"), alma(a.length(), a.fixed("offset"), a.fixed("sigma"))))
        }
    }
    val a = args(fn, "source", "length")
    val x = a.numeric("source")
    val n = a.length(default = if (name == "change") 1 else null)
    val indicator = when (name) {
        "sma" -> sma(n)
        "ema" -> ema(n, Seed.FIRST)
        "wma" -> wma(n)
        "hma" -> hma(n)
        "rma" -> rma(n)
        "math.sum" -> sum(n)
        "rsi" -> rsi(n)
        "change" -> change(n)
        "roc" -> roc(n)
        "cci" -> cci(n)
        "cmo" -> cmo(n)
        "median" -> median(n)
        "dev" -> meanDeviation(n)
        "percentrank" -> percentileRank(n)
        "rising", "falling" -> {
            val prior = scalar(x, if (name == "rising") highest(n) else lowest(n))
            track(prior)
            return listOf(calc(Kind.BOOL) {
                yesNo(if (name == "rising") x.value > prior.prior else x.value < prior.prior)
            })
        }
        else -> t.fail("Unsupported function '${t.text}'")
    }
    return listOf(scalar(x, indicator))
}
