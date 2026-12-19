package io.github.kaboom420.replay.script

import kotlin.math.*

internal fun Compiler.call(fn: Expr.Call): List<Cell> {
    val t = fn.at
    val name = t.text
    return try {
        when {
            name.startsWith("ta.") || name == "math.sum" || name == "replay.study" -> indicators(fn)
            name.startsWith("input.") || name == "input" -> listOf(input(fn))
            name.startsWith("math.") -> listOf(math(fn))
            name == "na" -> {
                val x = args(fn, "x").numeric("x")
                listOf(unary(x, Kind.BOOL) { yesNo(it.isNaN()) })
            }
            name == "nz" -> {
                val a = args(fn, "source", "replacement")
                val r = a.opt("replacement") ?: Cell.number(0.0)
                listOf(pair(a.numeric("source"), r) { x, y -> if (x.isFinite()) x else y })
            }
            name == "float" || name == "int" -> {
                val x = args(fn, "x").numeric("x")
                listOf(if (name == "float") x else unary(x, op = ::truncate))
            }
            name == "bool" -> listOf(unary(args(fn, "x").numeric("x"), Kind.BOOL) { yesNo(it.yes()) })
            name == "color.new" -> {
                val a = args(fn, "color", "transp")
                val c = a.get("color")
                if (c.kind != Kind.COLOR || !c.fixed) t.fail("Use a constant color")
                val transparency = a.fixed("transp")
                if (transparency !in 0.0..100.0) t.fail("Transparency must be from 0 to 100")
                val alpha = ((100 - transparency) * 2.55).roundToLong()
                listOf(Cell.number(((alpha shl 24) or (c.value.toLong() and 0xffffffL)).toDouble(), Kind.COLOR))
            }
            name == "timeframe.change" -> {
                val key = args(fn, "timeframe").text("timeframe")
                if (key !in setOf("1D", "D", "1W", "W")) t.fail("Use D or W for UTC session changes")
                val days = if (key.endsWith("W")) 7 else 1
                val offset = if (days == 7) 3 else 0
                var last = Long.MIN_VALUE
                listOf(calc(Kind.BOOL) { c ->
                    val n = (c.prices.time(c.index) / 86_400_000L + offset) / days
                    yesNo(n != last).also { last = n }
                })
            }
            name == "timeframe.in_seconds" -> {
                args(fn)
                listOf(calc { it.prices.step / 1000.0 })
            }
            else -> t.fail("Unsupported function '$name'")
        }
    } catch (e: ScriptError) {
        throw e
    } catch (e: IllegalArgumentException) {
        t.fail("Invalid $name arguments. ${e.message.orEmpty().take(100)}")
    }
}

private fun Compiler.input(fn: Expr.Call): Cell {
    val key = inputKey ?: fn.at.fail("Assign the input to a named variable")
    if (fields.any { it.key == key }) fn.at.fail("Use one input per variable")
    val a = args(fn, "defval", "title", "minval", "maxval", "step", "tooltip", "group", "inline")
    for (extra in listOf("tooltip", "group", "inline")) if (a.has(extra)) a.text(extra)
    val kind = when (fn.at.text) {
        "input.int" -> InputKind.INTEGER
        "input.bool" -> InputKind.TOGGLE
        "input.float" -> InputKind.NUMBER
        "input" -> if (a.get("defval").kind == Kind.BOOL) InputKind.TOGGLE else InputKind.NUMBER
        else -> fn.at.fail("Use input.int, input.float or input.bool")
    }
    val toggle = kind == InputKind.TOGGLE
    val initial = if (toggle) {
        a.get("defval")
        yesNo(a.flag("defval", false))
    } else a.fixed("defval")
    val min = if (a.has("minval")) a.fixed("minval") else null
    val max = if (a.has("maxval")) a.fixed("maxval") else null
    val step = if (a.has("step")) a.fixed("step") else null
    if (step != null && step <= 0.0) fn.at.fail("Input step must be positive")
    val value = overrides[key] ?: initial
    for (x in listOf(initial, value)) {
        if (!x.isFinite() || min != null && x < min || max != null && x > max) fn.at.fail("Input '$key' is outside its bounds")
        if (kind == InputKind.INTEGER && x != x.toInt().toDouble()) fn.at.fail("Input '$key' must be an integer")
        if (toggle && x != 0.0 && x != 1.0) fn.at.fail("Input '$key' must be true or false")
    }
    fields += InputField(key, a.text("title", key), kind, initial, value, min, max, step)
    return Cell.number(value, if (toggle) Kind.BOOL else Kind.NUMBER)
}

private fun Compiler.math(fn: Expr.Call): Cell {
    val t = fn.at
    val key = t.text.removePrefix("math.")
    if (key == "min" || key == "max" || key == "avg") {
        if (fn.args.isEmpty() || fn.args.any { it.name != null }) t.fail("Provide positional numeric arguments")
        val numbers = fn.args.map { one(it.expr).checkNumber(t) }
        val reduced = numbers.reduce { a, b ->
            when (key) {
                "min" -> pair(a, b, op = ::min)
                "max" -> pair(a, b, op = ::max)
                else -> pair(a, b) { x, y -> x + y }
            }
        }
        return if (key == "avg") unary(reduced) { it / numbers.size } else reduced
    }
    if (key == "pow") {
        val a = args(fn, "base", "exponent")
        return pair(a.numeric("base"), a.numeric("exponent")) { x, y -> x.pow(y) }
    }
    if (key == "round") {
        val a = args(fn, "number", "precision")
        val scale = 10.0.pow(a.int("precision", 0, -10..10))
        return unary(a.numeric("number")) { floor(it * scale + 0.5) / scale }
    }
    val a = args(fn, "number").numeric("number")
    return when (key) {
        "abs" -> unary(a, op = ::abs)
        "floor" -> unary(a, op = ::floor)
        "ceil" -> unary(a, op = ::ceil)
        "exp" -> unary(a, op = ::exp)
        "log" -> unary(a, op = ::ln)
        "log10" -> unary(a, op = ::log10)
        "sign" -> unary(a, op = ::sign)
        "sqrt" -> unary(a, op = ::sqrt)
        "sin" -> unary(a, op = ::sin)
        "cos" -> unary(a, op = ::cos)
        "tan" -> unary(a, op = ::tan)
        "round_to_mintick" -> unary(a) { floor(it / tick + 0.5) * tick }
        else -> t.fail("Unsupported math function '${t.text}'")
    }
}
