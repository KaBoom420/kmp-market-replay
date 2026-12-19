package io.github.kaboom420.replay.script

import io.github.kaboom420.replay.DAY
import kotlin.math.E
import kotlin.math.PI

internal class Args(val at: Token, names: List<String>, raw: List<Argument>, compiler: Compiler) {
    private val values = mutableMapOf<String, Cell>()
    init {
        var named = false
        for ((i, part) in raw.withIndex()) {
            val name = if (part.name == null) {
                if (named) part.expr.at.fail("Use a named argument after a named argument")
                names.getOrNull(i) ?: part.expr.at.fail("Too many arguments for ${at.text}")
            } else {
                named = true
                if (part.name.text !in names) part.name.fail("Unsupported ${at.text} option '${part.name.text}'")
                part.name.text
            }
            if (name in values) part.expr.at.fail("Duplicate option '$name'")
            values[name] = compiler.one(part.expr)
        }
    }
    fun has(key: String) = key in values
    fun get(key: String) = values[key] ?: at.fail("Missing argument '$key' in ${at.text}")
    fun numeric(key: String): Cell = get(key).checkNumber(at)
    fun opt(key: String): Cell? = values[key]?.checkNumber(at)
    fun bool(key: String): Cell = get(key).checkBool(at)
    fun fixed(key: String): Double {
        val x = numeric(key)
        if (!x.fixed || !x.value.isFinite()) at.fail("'$key' must be a finite number or an input")
        return x.value
    }
    fun number(key: String, default: Double) = if (has(key)) fixed(key) else default
    fun integer(key: String, range: IntRange = 1..8192): Int {
        val n = fixed(key)
        if (n.toInt().toDouble() != n || n.toInt() !in range) at.fail("'$key' must be an integer in $range")
        return n.toInt()
    }
    fun int(key: String, default: Int, range: IntRange = 1..8192) = if (has(key)) integer(key, range) else default
    fun flag(key: String, default: Boolean): Boolean {
        if (!has(key)) return default
        val b = bool(key)
        if (!b.fixed) at.fail("'$key' must be a constant true or false")
        return b.value.yes()
    }
    fun text(key: String, default: String? = null, kind: Kind = Kind.TEXT): String {
        if (!has(key) && default != null) return default
        val x = get(key)
        if (x.kind != kind || x.label == null) at.fail("Expected ${kind.name.lowercase()} for '$key'")
        return x.label
    }
    fun option(key: String, default: String? = null) = text(key, default, Kind.CONSTANT)
}

internal fun Cell.checkNumber(at: Token): Cell {
    if (kind != Kind.NUMBER) at.fail("Expected a numeric value")
    return this
}
internal fun Cell.checkBool(at: Token): Cell {
    if (kind != Kind.BOOL) at.fail("Expected a boolean condition. Compare the numeric value explicitly.")
    return this
}

internal data class Guard(val condition: Cell, val line: Int, val description: String)

internal class Compiler(val version: Int, val overrides: Map<String, Double>, val tick: Double) {
    val steps = mutableListOf<Step>()
    val fields = mutableListOf<InputField>()
    val outputs = mutableListOf<Cell>()
    val plots = mutableListOf<PlotSpec>()
    val variables = linkedMapOf<String, Cell>()
    private val sources = linkedMapOf<String, Cell>()
    private val records = linkedSetOf<Cell>()
    private var memory = 0
    var inputKey: String? = null
    lateinit var settings: ScriptSettings
    var hasEntry = false
    private var nesting = 0

    fun args(call: Expr.Call, vararg names: String) = Args(call.at, names.toList(), call.args, this)
    fun consume(at: Token, units: Int) {
        memory += units
        if (memory > 180_000) at.fail("This study requests too much history. Shorten the periods.")
    }
    fun track(x: Cell, count: Int = 1) {
        records.add(x)
        x.remember(count)
    }
    fun calc(kind: Kind = Kind.NUMBER, compute: Compute): Cell {
        val result = Cell(kind)
        steps += Step { context ->
            val x = compute.get(context)
            result.value = if (x.isFinite()) x else Double.NaN
        }
        return result
    }
    fun unary(x: Cell, kind: Kind = Kind.NUMBER, op: UnaryOp): Cell {
        if (x.fixed) return Cell.number(op.apply(x.value), kind)
        return calc(kind) { op.apply(x.value) }
    }
    fun pair(a: Cell, b: Cell, kind: Kind = Kind.NUMBER, op: PairOp): Cell {
        if (a.fixed && b.fixed) return Cell.number(op.apply(a.value, b.value), kind)
        return calc(kind) { op.apply(a.value, b.value) }
    }

    private fun source(at: Token): Cell = sources.getOrPut(at.text) {
        when (val name = at.text) {
            "open" -> calc { it.prices.open(it.index) }
            "high" -> calc { it.prices.high(it.index) }
            "low" -> calc { it.prices.low(it.index) }
            "close" -> calc { it.prices.close(it.index) }
            "volume" -> calc { it.prices.volume(it.index) }
            "time" -> calc { it.prices.time(it.index).toDouble() }
            "time_close" -> calc { it.prices.time(it.index + 1).toDouble() }
            "hour" -> calc { (it.prices.time(it.index) % DAY / 3_600_000L).toDouble() }
            "minute" -> calc { (it.prices.time(it.index) / 60_000L % 60).toDouble() }
            "dayofweek" -> calc { ((it.prices.time(it.index) / DAY + 4) % 7 + 1).toDouble() }
            "hl2" -> calc { it.bar().hl2 }
            "hlc3" -> calc { it.bar().hlc3 }
            "ohlc4" -> calc { it.bar().ohlc4 }
            "bar_index" -> calc { it.index.toDouble() }
            "barstate.isfirst" -> calc(Kind.BOOL) { yesNo(it.index == 0) }
            "barstate.isconfirmed", "barstate.ishistory", "true" -> Cell.number(1.0, Kind.BOOL)
            "barstate.isrealtime", "false" -> Cell.number(0.0, Kind.BOOL)
            "timeframe.multiplier" -> calc { if (it.prices.minutes == 1440) 1.0 else it.prices.minutes.toDouble() }
            "syminfo.mintick" -> Cell.number(tick)
            "strategy.position_size" -> calc { it.account.position }
            "strategy.position_avg_price" -> calc { it.account.average }
            "strategy.equity" -> calc { it.account.equity }
            "strategy.initial_capital" -> calc { it.account.capital }
            "strategy.openprofit" -> calc { it.account.openProfit }
            "strategy.netprofit" -> calc { it.account.netProfit }
            "strategy.closedtrades" -> calc { it.account.trades.toDouble() }
            "strategy.opentrades" -> calc { yesNo(it.account.position != 0.0) }
            "strategy.wintrades" -> calc { it.account.winning.toDouble() }
            "strategy.losstrades" -> calc { it.account.losing.toDouble() }
            "strategy.long", "strategy.short", "strategy.cash", "strategy.fixed", "strategy.percent_of_equity",
            "strategy.commission.percent", "plot.style_line", "plot.style_linebr", "plot.style_stepline",
            "plot.style_area", "plot.style_circles", "plot.style_histogram", "plot.style_columns",
            "display.none", "display.all", "currency.USD", "currency.NONE" -> Cell.text(name, Kind.CONSTANT)
            "math.pi" -> Cell.number(PI)
            "math.e" -> Cell.number(E)
            "na" -> Cell.number(Double.NaN)
            "ta.tr" -> candle(io.github.kaboom420.indicators.trueRange(false))
            "ta.obv" -> candle(io.github.kaboom420.indicators.obv())
            "ta.vwap" -> candle(io.github.kaboom420.indicators.vwap())
            else -> if (name.startsWith("color.") || name.startsWith('#')) color(at)
                else at.fail("Unknown variable or unsupported built-in '$name'")
        }
    }

    private fun atom(token: Token): Cell {
        if (token.string) return Cell.text(token.text)
        token.text.toDoubleOrNull()?.let { return Cell.number(it) }
        return variables[token.text] ?: source(token)
    }

    fun one(expr: Expr): Cell {
        if (++nesting > 80) expr.at.fail("Expression is too complex")
        val value = when (expr) {
            is Expr.Atom -> atom(expr.at)
            is Expr.History -> {
                val x = one(expr.value)
                if (x.kind != Kind.NUMBER && x.kind != Kind.BOOL) expr.at.fail("Only numeric and boolean series have history")
                val n = one(expr.bars).checkNumber(expr.at)
                if (!n.fixed || n.value !in 0.0..8192.0 || n.value % 1.0 != 0.0) {
                    expr.at.fail("History offsets must be fixed whole numbers from 0 to 8192")
                }
                val offset = n.value.toInt()
                consume(expr.at, offset)
                track(x, offset)
                calc(x.kind) {
                    val y = x.past(offset)
                    if (x.kind == Kind.BOOL && y.isNaN()) 0.0 else y
                }
            }
            is Expr.Binary -> binary(expr)
            is Expr.Unary -> {
                val x = one(expr.value)
                when (expr.at.text) {
                    "not" -> unary(x.checkBool(expr.at), Kind.BOOL) { yesNo(!it.yes()) }
                    "-" -> unary(x.checkNumber(expr.at)) { -it }
                    else -> x.checkNumber(expr.at)
                }
            }
            is Expr.Choice -> {
                val test = one(expr.test).checkBool(expr.at)
                val a = one(expr.yes)
                val b = one(expr.no)
                if (a.kind != b.kind) expr.at.fail("Both choices must have the same type")
                if (test.fixed) {
                    if (test.value.yes()) a else b
                } else {
                    if (a.kind != Kind.NUMBER && a.kind != Kind.BOOL) expr.at.fail("Dynamic labels and colors are unsupported")
                    calc(a.kind) { if (test.value.yes()) a.value else b.value }
                }
            }
            is Expr.Call -> call(expr).singleOrNull() ?: expr.at.fail("Use a tuple assignment such as [a, b, c] = ...")
        }
        nesting--
        return value
    }

    private fun binary(expr: Expr.Binary): Cell {
        val a = one(expr.left)
        val b = one(expr.right)
        val t = expr.at
        val symbol = t.text
        if (symbol == "and" || symbol == "or") {
            a.checkBool(t)
            b.checkBool(t)
            return if (symbol == "and") pair(a, b, Kind.BOOL) { x, y -> yesNo(x.yes() && y.yes()) }
            else pair(a, b, Kind.BOOL) { x, y -> yesNo(x.yes() || y.yes()) }
        }
        if (symbol == "==" || symbol == "!=") {
            if (a.kind != b.kind) t.fail("Compare operands of the same type")
            if (a.label != null) return Cell.number(yesNo((a.label == b.label) == (symbol == "==")), Kind.BOOL)
            return pair(a, b, Kind.BOOL) { x, y -> yesNo(x.isFinite() && y.isFinite() && ((x == y) == (symbol == "=="))) }
        }
        a.checkNumber(t)
        b.checkNumber(t)
        return when (symbol) {
            "+" -> pair(a, b) { x, y -> x + y }
            "-" -> pair(a, b) { x, y -> x - y }
            "*" -> pair(a, b) { x, y -> x * y }
            "/" -> pair(a, b) { x, y -> if (y != 0.0) x / y else Double.NaN }
            "%" -> pair(a, b) { x, y -> x % y }
            ">" -> pair(a, b, Kind.BOOL) { x, y -> yesNo(x > y) }
            "<" -> pair(a, b, Kind.BOOL) { x, y -> yesNo(x < y) }
            ">=" -> pair(a, b, Kind.BOOL) { x, y -> yesNo(x >= y) }
            "<=" -> pair(a, b, Kind.BOOL) { x, y -> yesNo(x <= y) }
            else -> t.fail("Unknown operator")
        }
    }

    fun capture(token: Token, guard: Guard?): (Clock) -> Trigger {
        val watched = linkedMapOf<String, Cell>()
        for (name in listOf("close", "volume")) watched[name] = source(token.copy(text = name))
        val refs = variables.filterValues { it.kind in setOf(Kind.NUMBER, Kind.BOOL) && !it.fixed }
        if (guard != null) {
            for ((name, value) in refs) if (name in guard.description) watched[name] = value
        }
        for ((name, value) in refs.entries.toList().takeLast(20)) {
            if (watched.size < 24) watched[name] = value
        }
        val names = watched.keys.take(24)
        val cells = names.map(watched::getValue)
        cells.forEach { track(it) }
        if (guard != null) track(guard.condition)
        return { c ->
            Trigger(c.index, token.line, guard?.line ?: token.line, guard?.description ?: "Unconditional",
                names, DoubleArray(cells.size) { cells[it].prior }, DoubleArray(cells.size) { cells[it].value },
                if (c.index > 0) guard?.condition?.prior?.yes() ?: true else null,
                guard?.condition?.value?.yes() ?: true)
        }
    }

    fun combine(parent: Guard?, cond: Cell, line: Int, label: String): Guard {
        val active = if (parent == null) calc(Kind.BOOL) { cond.value }
            else pair(parent.condition, cond, Kind.BOOL) { x, y -> yesNo(x.yes() && y.yes()) }
        return Guard(active, line, if (parent == null) label else "${parent.description} and ($label)")
    }

    private fun define(s: Statement.Define, guard: Guard?) {
        if (guard != null && !s.assign) s.at.fail("Declare variables above the condition. Use := to update.")
        if (s.assign && s.type != null) s.at.fail("Remove the type before ':='")
        inputKey = s.bindings.first().text
        val values = if (s.bindings.size == 1) listOf(one(s.expression)) else {
            val call = s.expression as? Expr.Call ?: s.at.fail("Tuple assignments require a multi-output function")
            call(call)
        }
        inputKey = null
        if (values.size != s.bindings.size) s.at.fail("Expected ${values.size} names, use _ for discarded outputs")
        for ((i, name) in s.bindings.withIndex()) {
            if (name.text == "_") continue
            if (name.text in setOf("if", "else", "for", "while", "var", "true", "false", "na", "not",
                    "and", "or", "open", "high", "low", "close", "volume", "time", "bar_index", "hl2", "hlc3", "ohlc4")) {
                name.fail("Reserved name '${name.text}'")
            }
            val rhs = values[i]
            val expected = when (s.type?.text) {
                "int", "float" -> Kind.NUMBER
                "bool" -> Kind.BOOL
                "color" -> Kind.COLOR
                "string" -> Kind.TEXT
                else -> rhs.kind
            }
            if (expected != rhs.kind) name.fail("Declared type differs from expression")
            val old = variables[name.text]
            if (s.assign) {
                if (old == null) name.fail("Declare '${name.text}' with '=' before assigning to it")
                if (old.kind != rhs.kind || old.fixed) name.fail("Use a mutable series or 'var' for reassignment")
                steps += Step { if (guard == null || guard.condition.value.yes()) old.value = rhs.value }
            } else {
                if (old != null) name.fail("Duplicate variable '${name.text}'. Use := to update.")
                val dst = if (!s.persistent && rhs.fixed) rhs else {
                    if (rhs.kind != Kind.NUMBER && rhs.kind != Kind.BOOL) name.fail("Only numbers and booleans can change")
                    val local = Cell(rhs.kind)
                    steps += Step { if (!s.persistent || it.index == 0) local.value = rhs.value }
                    local
                }
                variables[name.text] = dst
            }
        }
    }

    private fun statements(code: List<Statement>, parent: Guard?) {
        for (statement in code) {
            when (statement) {
                is Statement.Define -> define(statement, parent)
                is Statement.Branch -> {
                    val c = one(statement.test).checkBool(statement.at)
                    val label = statement.test.display()
                    val frozen = calc(Kind.BOOL) { c.value }
                    statements(statement.yes, combine(parent, frozen, statement.at.line, label))
                    if (statement.no.isNotEmpty()) {
                        val inverse = unary(frozen, Kind.BOOL) { yesNo(!it.yes()) }
                        statements(statement.no, combine(parent, inverse, statement.at.line, "not ($label)"))
                    }
                }
                is Statement.Invoke -> invoke(statement.function, parent)
            }
            if (steps.size > 768) statement.at.fail("A strategy may contain at most 768 operations per bar")
        }
    }

    fun build(code: List<Statement>): Program {
        val declaration = (code.first() as? Statement.Invoke)?.function
        if (declaration == null || declaration.at.text != "strategy") code.first().at.fail("Start with strategy(\"Name\")")
        settings = properties(declaration)
        statements(code.drop(1), null)
        if (!hasEntry && plots.isEmpty()) declaration.at.fail("Add a strategy.entry or a plot")
        val unknown = overrides.keys - fields.map { it.key }.toSet()
        if (unknown.isNotEmpty()) declaration.at.fail("Unknown input '${unknown.first()}'")
        return Program(version, settings, fields.toList(), plots.toList(), tick, steps.toTypedArray(),
            records.toTypedArray(), outputs.toTypedArray())
    }
}
