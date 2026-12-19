package io.github.kaboom420.replay.script

internal fun Compiler.properties(call: Expr.Call): ScriptSettings {
    val t = call.at
    if (call.args.drop(3).any { it.name == null }) t.fail("Use named strategy properties after 'overlay'")
    val a = args(call, "title", "shorttitle", "overlay", "initial_capital", "commission_type",
        "commission_value", "slippage", "default_qty_type", "default_qty_value", "pyramiding",
        "calc_on_every_tick", "calc_on_order_fills", "process_orders_on_close", "currency",
        "use_bar_magnifier", "margin_long", "margin_short", "backtest_fill_limits_assumption")
    val title = a.text("title")
    if (title.isBlank()) t.fail("Give the strategy a title")
    if (a.has("shorttitle")) a.text("shorttitle")
    if (a.option("currency", "currency.NONE") !in setOf("currency.NONE", "currency.USD")) t.fail("Use quote units")
    if (a.option("commission_type", "strategy.commission.percent") != "strategy.commission.percent") {
        t.fail("Only percentage fees are supported")
    }
    if (a.int("pyramiding", 0, 0..1000) > 1) t.fail("This model holds only one position")
    for (flag in listOf("calc_on_every_tick", "calc_on_order_fills", "process_orders_on_close")) {
        if (a.flag(flag, false)) t.fail("$flag is unsupported. Decisions use completed candles and next-open fills.")
    }
    for (key in listOf("margin_long", "margin_short")) {
        if (a.number(key, 100.0) != 100.0) t.fail("Margin and liquidation rules are not simulated")
    }
    if (!a.flag("use_bar_magnifier", true)) t.fail("Disable this argument to retain intrabar checks")
    val capital = if (a.has("initial_capital")) a.fixed("initial_capital") else null
    if (capital != null && capital !in 0.01..1e12) t.fail("Invalid initial capital")
    val commission = if (a.has("commission_value")) a.fixed("commission_value") * 100 else null
    if (commission != null && commission !in 0.0..1000.0) t.fail("commission_value is in percent, between 0 and 10")
    val slippage = if (a.has("slippage")) a.integer("slippage", 0..100_000) else null
    val limitTicks = if (a.has("backtest_fill_limits_assumption")) {
        a.integer("backtest_fill_limits_assumption", 0..100_000)
    } else null
    val mode = if (a.has("default_qty_type")) when (a.option("default_qty_type")) {
        "strategy.cash" -> SizeMode.CASH
        "strategy.fixed" -> SizeMode.UNITS
        "strategy.percent_of_equity" -> SizeMode.PERCENT
        else -> t.fail("Unsupported default_qty_type")
    } else null
    val size = if (a.has("default_qty_value")) a.fixed("default_qty_value") else null
    if (size != null && (size <= 0.0 || size > 1e12 || mode == SizeMode.PERCENT && size > 100)) {
        t.fail("Size must be positive and limited to available equity")
    }
    if ((mode == null) != (size == null)) t.fail("Set default_qty_type and default_qty_value together")
    return ScriptSettings(title, capital, commission, slippage, size, mode, a.flag("overlay", true), limitTicks)
}

private fun Compiler.guard(a: Args, parent: Guard?, fn: Expr.Call): Guard? {
    if (!a.has("when")) return parent
    if (version != 5) a.at.fail("Use an if block instead of 'when' in version 6")
    val whenTest = fn.args.first { it.name?.text == "when" }
    return combine(parent, a.bool("when"), whenTest.expr.at.line, whenTest.expr.display())
}

private fun price(x: Cell?, t: Token, key: String, allowZero: Boolean = false): Double? {
    val n = x?.value?.known() ?: return null
    if (n < 0.0 || !allowZero && n == 0.0) t.fail("Invalid $key $n")
    return n
}

internal fun Compiler.invoke(fn: Expr.Call, parent: Guard?) {
    val t = fn.at
    fun namedAfter(count: Int) {
        if (fn.args.drop(count).any { it.name == null }) t.fail("Name optional arguments after position $count")
    }
    fun Args.orderId(key: String) = text(key).also {
        if (it.isBlank() || it.length > 64) t.fail("Use a nonempty order ID of at most 64 characters")
    }
    when (t.text) {
        "plot", "hline", "replay.pane" -> {
            if (parent != null) t.fail("Plots must be defined at global scope")
            plot(fn)
        }
        "strategy.entry" -> {
            namedAfter(5)
            val a = args(fn, "id", "direction", "qty", "limit", "stop", "when", "comment")
            val id = a.orderId("id")
            val side = when (a.option("direction")) {
                "strategy.long" -> 1
                "strategy.short" -> -1
                else -> t.fail("Choose strategy.long or strategy.short")
            }
            if (a.has("comment")) a.text("comment")
            val units = a.opt("qty")
            val stop = a.opt("stop")
            val limit = a.opt("limit")
            if (stop != null && limit != null) t.fail("Stop-limit entries are not supported")
            val guard = guard(a, parent, fn)
            val snapshot = capture(t, guard)
            hasEntry = true
            steps += Step { context ->
                if (guard == null || guard.condition.value.yes()) {
                    val trigger = price(stop, t, "stop")
                    val cap = price(limit, t, "limit")
                    if (trigger == null && stop != null || limit != null && cap == null) return@Step
                    context.batch.events += Entry(id, side, price(units, t, "quantity"), snapshot(context), trigger, cap)
                }
            }
        }
        "strategy.exit" -> {
            namedAfter(2)
            val a = args(fn, "id", "from_entry", "stop", "limit", "profit", "loss", "when", "comment", "qty_percent")
            val id = a.orderId("id")
            val from = a.text("from_entry", "").takeIf { it.isNotBlank() }
            val stop = a.opt("stop")
            val limit = a.opt("limit")
            val loss = a.opt("loss")
            val profit = a.opt("profit")
            if (a.has("comment")) a.text("comment")
            if (a.number("qty_percent", 100.0) != 100.0) t.fail("Only full position exits are supported")
            if (stop == null && limit == null && profit == null && loss == null) t.fail("Specify a stop or target")
            if (stop != null && loss != null || limit != null && profit != null) {
                t.fail("Choose absolute prices or tick distances for each boundary")
            }
            val guard = guard(a, parent, fn)
            steps += Step { context ->
                if (guard == null || guard.condition.value.yes()) {
                    val s = price(stop, t, "stop")
                    val l = price(limit, t, "limit")
                    val r = price(loss, t, "loss", true)
                    val p = price(profit, t, "profit", true)
                    if (s != null || l != null || r != null || p != null) {
                        context.batch.events += Exit(id, from, s, l, r, p, t.line)
                    }
                }
            }
        }
        "strategy.close", "strategy.close_all" -> {
            val all = t.text.endsWith("_all")
            namedAfter(if (all) 0 else 1)
            val a = if (all) args(fn, "comment", "when", "immediately")
                else args(fn, "id", "when", "comment", "immediately", "qty_percent")
            if (a.has("comment")) a.text("comment")
            if (a.flag("immediately", false)) t.fail("Same-close fills are unavailable")
            if (a.number("qty_percent", 100.0) != 100.0) t.fail("Only full position exits are supported")
            val order = Close(if (all) null else a.orderId("id"), t.line)
            val guard = guard(a, parent, fn)
            steps += Step { if (guard == null || guard.condition.value.yes()) it.batch.events += order }
        }
        "strategy.cancel", "strategy.cancel_all" -> {
            val all = t.text.endsWith("_all")
            val a = if (all) args(fn) else args(fn, "id")
            val order = Cancel(if (all) null else a.orderId("id"))
            steps += Step { if (parent == null || parent.condition.value.yes()) it.batch.events += order }
        }
        else -> t.fail("Unsupported statement '${t.text}'")
    }
}

private val palette = mapOf(
    "blue" to 0xFF589CFF, "aqua" to 0xFF49D6F1, "teal" to 0xFF18CFAB, "green" to 0xFF37BD76,
    "lime" to 0xFFA3E969, "fuchsia" to 0xFFEA82EC, "red" to 0xFFFF647C, "orange" to 0xFFF9B453,
    "yellow" to 0xFFFFDB67, "purple" to 0xFFA18AFF, "white" to 0xFFFFFFFF, "black" to 0xFF000000,
    "gray" to 0xFF8594A9, "silver" to 0xFFB4C0D4, "maroon" to 0xFFAA3952, "navy" to 0xFF455689,
    "olive" to 0xFF8A9729,
)

internal fun color(t: Token): Cell {
    val word = t.text
    val value = if (word.startsWith('#')) {
        val rrggbb = word.substring(1, 7).toLong(16)
        val alpha = word.substring(7).ifEmpty { "ff" }.toLong(16)
        rrggbb or (alpha shl 24)
    } else palette[word.removePrefix("color.")] ?: t.fail("Unknown color '$word'")
    return Cell.number(value.toDouble(), Kind.COLOR)
}

private fun Compiler.plot(fn: Expr.Call) {
    val t = fn.at
    if (plots.size >= 24) t.fail("Use at most 24 plots in one script")
    val hline = t.text == "hline"
    val separate = t.text == "replay.pane"
    if (fn.args.drop(if (hline) 3 else 5).any { it.name == null }) t.fail("Use named plot options")
    val a = when {
        hline -> args(fn, "price", "title", "color", "linewidth", "display")
        separate -> args(fn, "series", "title", "color", "linewidth", "style", "pane", "display")
        else -> args(fn, "series", "title", "color", "linewidth", "style", "display", "force_overlay", "offset")
    }
    val series = a.numeric(if (hline) "price" else "series")
    if (hline && !series.fixed) t.fail("hline takes a fixed price")
    if (a.int("offset", 0, -8192..8192) != 0) t.fail("Shifted plots are disabled to preserve replay chronology")
    val title = a.text("title", "Series ${plots.size + 1}")
    val overlay = !separate && (settings.overlay || a.flag("force_overlay", false))
    val lineColor = if (a.has("color")) a.get("color").also {
        if (it.kind != Kind.COLOR || !it.fixed) t.fail("Use a constant color")
    }.value.toLong() else palette.values.elementAt(plots.size % palette.size)
    val mark = when (a.option("style", "plot.style_line")) {
        "plot.style_line", "plot.style_linebr" -> Mark.LINE
        "plot.style_stepline" -> Mark.STEP
        "plot.style_circles" -> Mark.DOTS
        "plot.style_area" -> Mark.AREA
        "plot.style_histogram", "plot.style_columns" -> Mark.BARS
        else -> t.fail("Unsupported plot style")
    }
    val show = when (a.option("display", "display.all")) {
        "display.none" -> false
        "display.all" -> true
        else -> t.fail("Choose display.all or display.none")
    }
    plots += PlotSpec(title, lineColor, a.int("linewidth", 1, 1..8), mark, overlay, show,
        if (overlay) null else a.text("pane", if (separate) title else settings.title))
    outputs += series
}
