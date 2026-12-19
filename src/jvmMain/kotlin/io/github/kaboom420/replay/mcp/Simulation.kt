package io.github.kaboom420.replay.mcp

import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.engine.Result
import io.github.kaboom420.replay.script.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

private fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.content
private fun JsonObject.integer(key: String, default: Int) = get(key)?.jsonPrimitive?.int ?: default
private fun JsonObject.number(key: String, default: Double) = get(key)?.jsonPrimitive?.double ?: default
private fun JsonObject.flag(key: String) = get(key)?.jsonPrimitive?.boolean ?: false
private fun JsonObject.inputValues() = get("inputs")?.jsonObject?.mapValues { it.value.jsonPrimitive.double }.orEmpty()
private fun JsonObject.code(): String {
    val script = string("code")
    val example = string("example")
    require((script == null) != (example == null)) { "Supply exactly one of code or example." }
    return script ?: requireNotNull(Examples.all.find { it.name == example }) { "Unknown example" }.code
}

private fun List<InputField>.details() = buildJsonArray {
    for (field in this@details) addJsonObject {
        put("key", field.key)
        put("label", field.title)
        put("kind", field.kind.name)
        put("value", field.value)
        put("minimum", field.minimum)
        put("maximum", field.maximum)
        put("step", field.step)
    }
}

private fun Metrics.report() = buildJsonObject {
    put("initial", initial)
    put("equity", equity)
    put("net", net)
    put("returnPct", percent)
    put("maxDrawdownPct", drawdown)
    put("closed", closed)
    put("wins", wins)
    put("losses", losses)
    put("hitRatePct", hitRate)
    put("profitFactor", profitFactor?.takeIf(Double::isFinite))
    put("expectancy", expectancy)
    put("fees", fees)
    put("slippage", slippage)
    put("funding", funding)
    put("openNet", openNet)
    put("collisions", conflicts)
    put("unresolved", unresolved)
    put("ambiguousSpread", ambiguousSpread)
    put("rejectedOrders", rejected)
}

private fun Deal.report(mark: Double, full: Boolean = false) = buildJsonObject {
    val t = trade
    put("trade", t.id.toInt())
    put("side", t.side.name)
    put("quantity", t.size)
    put("entryMs", enteredAt)
    put("entryPrice", t.entry.price)
    put("exitMs", exitedAt)
    put("exitPrice", t.exit?.price)
    put("stop", t.stop)
    put("target", t.target)
    put("reason", reason?.name ?: "OPEN")
    put("net", net(mark))
    put("ambiguous", ambiguous)
    if (full) {
        putJsonObject("signal") {
            put("bar", signal.signal)
            put("orderLine", signal.orderLine)
            put("conditionLine", signal.guardLine)
            put("condition", signal.guard)
            put("wasTrue", signal.previous)
            put("isTrue", signal.passed)
            putJsonArray("values") {
                for ((i, key) in signal.names.withIndex()) addJsonObject {
                    put("name", key)
                    put("previous", signal.before[i].takeIf(Double::isFinite))
                    put("current", signal.now[i].takeIf(Double::isFinite))
                }
            }
        }
        put("funding", funding)
        put("estimatedFundingEvents", estimatedFunding)
        putJsonArray("collisions") {
            for (event in evidence.take(32)) addJsonObject {
                put("bar", event.bar)
                put("resolution", event.resolution.name)
                put("worst", event.worstNet)
                put("best", event.bestNet)
            }
        }
    }
}

/**
 * Stateless tools. A client cannot pass a path or a network location. All archives are
 * opened in offline mode, then verified by the same loader used in the graphical app.
 */
internal class Simulation(private val archive: Archive = Archive(fetch = { _, _ -> error("Offline only") })) {
    private fun catalog(only: String?) = buildJsonObject {
        putJsonArray("intervalsMinutes") { intervals.forEach { add(it) } }
        put("sample", "DEMO · 28 days of generated prices with no funding")
        putJsonObject("fullMonths") {
            val symbols = if (only == null) watchlist else listOf(only)
            for (symbol in symbols.filterNot { it == "DEMO" }) {
                require(symbolPattern.matches(symbol)) { "Invalid USD-M pair" }
                putJsonArray(symbol) { archive.months(symbol).forEach { add(it.toString()) } }
            }
        }
    }

    private fun examples(name: String?) = buildJsonObject {
        val list = Examples.all.filter { name == null || name == it.name }
        require(list.isNotEmpty()) { "Unknown example" }
        putJsonArray("strategies") {
            for (item in list) addJsonObject {
                put("name", item.name)
                put("description", item.description)
                if (name != null) put("code", item.code)
            }
        }
    }

    private suspend fun market(symbol: String, a: JsonObject): Market {
        val frame = a.integer("minutes", 15)
        if (symbol == "DEMO") {
            require(!a.flag("funding") && "from" !in a && "until" !in a) { "DEMO takes no dates or funding." }
            return Market.sample(minutes = frame)
        }
        val spec = PeriodSpec(symbol, LocalDate.parse(requireNotNull(a.string("from")) { "Missing from" }),
            LocalDate.parse(requireNotNull(a.string("until")) { "Missing until" }))
        require(spec.start.plusDays(1462) >= spec.until) { "Select at most 1,462 days." }
        return archive.open(spec, frame, online = false, includeFunding = a.flag("funding"))
    }

    suspend fun call(name: String, a: JsonObject): JsonObject {
        val tool = requireNotNull(toolsByName[name]) { "Unknown tool" }
        tool.check(a)
        if (name == "market_catalog") return catalog(a.string("symbol"))
        if (name == "examples") return examples(a.string("name"))
        val pair = a.string("symbol") ?: "DEMO"
        require(pair == "DEMO" || symbolPattern.matches(pair)) { "Invalid USD-M pair" }
        val filters = if (a.flag("filters")) {
            require(pair != "DEMO" && "tickSize" !in a) { "Use filters with an archive and omit tickSize." }
            requireNotNull(Limits.read(pair, archive.root)) { "No cached filter snapshot. Use --prepare with --filters first." }
        } else null
        val tick = filters?.tick ?: a.number("tickSize", if (pair == "DEMO") 0.01 else suggestedTick(pair))
        val terms = Costs(a.number("capital", 1000.0), a.number("feeBps", 5.0),
            a.number("slippageBps", 1.0), tickSize = tick, funding = a.flag("funding"),
            allocation = a.number("allocationPct", 100.0), limits = filters)
        val script = a.code()
        val inputs = a.inputValues()
        val program = Pine.compile(script, inputs, tick)
        if (name == "strategy_check") return buildJsonObject {
            put("valid", true)
            put("title", program.settings.title)
            put("inputs", program.inputs.details())
            put("sha256", sha256(script))
        }
        val request = Request(script, terms, inputs, settle = a.flag("settle"))
        val ctx = currentCoroutineContext()
        val check = { ctx.ensureActive() }
        val data = market(pair, a)
        if (name == "walk_forward") {
            val values = a.getValue("values").jsonArray.map { it.jsonPrimitive.double }
            val key = a.getValue("key").jsonPrimitive.content
            require(program.inputs.any { it.key == key && it.kind != InputKind.TOGGLE }) { "Select a numeric input key." }
            val report = walkForward(data, request, key, values, a.integer("folds", 3), check = check)
            return buildJsonObject {
                put("symbol", data.symbol)
                put("origin", data.origin.name)
                put("key", key)
                put("outOfSamplePct", report.outOfSample)
                put("unchangedPct", report.unchanged)
                putJsonArray("folds") {
                    for (fold in report.folds) addJsonObject {
                        put("firstTestBar", fold.split)
                        put("exclusiveEndBar", fold.end)
                        put("selected", fold.picked)
                        put("trainingPct", fold.train.percent)
                        put("testPct", fold.test.percent)
                        put("baselinePct", fold.control.percent)
                    }
                }
            }
        }
        val result = Engine.run(data, request, includeCurves = false, check = check)
        val t = a.integer("trade", 0).toString()
        return when (name) {
            "backtest" -> overview(result, a.integer("offset", 0), a.integer("limit", 5))
            "inspect_trade" -> buildJsonObject {
                put("run", result.id)
                put("entry", requireNotNull(result.deal(t)) { "Unknown trade number" }.report(result.mark, true))
            }
            "compare_stop" -> {
                val branch = Branch.move(result, t, a.getValue("stop").jsonPrimitive.double, check)
                buildJsonObject {
                    put("base", result.id)
                    put("revised", branch.revised.id)
                    put("before", branch.before.report(result.mark))
                    put("after", branch.after.report(result.mark))
                    put("isolatedNetChange", branch.isolated)
                    put("laterNetChange", branch.later)
                    put("totalNetChange", branch.portfolio)
                    put("missed", branch.missed.size)
                    put("additional", branch.extra.size)
                    put("differentExits", branch.differentExits)
                    put("revisedMetrics", branch.revised.metrics.report())
                }
            }
            else -> error("Unknown operation")
        }
    }

    private fun overview(r: Result, offset: Int, limit: Int) = buildJsonObject {
        require(offset >= 0 && limit in 0..50) { "Use non-negative offset and limit between 0 and 50." }
        put("run", r.id)
        put("title", r.settings.title)
        put("symbol", r.market.symbol)
        put("origin", r.market.origin.name)
        put("fromMs", r.market.bars.start)
        put("untilMs", r.market.bars.until)
        put("minutes", r.market.bars.minutes)
        put("bars", r.market.bars.size)
        put("fundingEvents", if (r.costs.funding) r.market.funding.size else 0)
        put("estimatedFundingEvents", if (r.costs.funding) r.market.funding.count { it.estimated } else 0)
        put("terms", settings.encodeToJsonElement(Costs.serializer(), r.costs))
        put("settled", r.request.settle)
        put("inputs", r.inputs.details())
        put("metrics", r.metrics.report())
        put("entries", r.deals.size)
        put("offset", offset)
        putJsonArray("trades") {
            val end = minOf(r.deals.size.toLong(), offset.toLong() + limit).toInt()
            for (i in offset until end) add(r.deals[i].report(r.mark))
        }
    }

    private companion object {
        val settings = Json { encodeDefaults = true }
    }
}
