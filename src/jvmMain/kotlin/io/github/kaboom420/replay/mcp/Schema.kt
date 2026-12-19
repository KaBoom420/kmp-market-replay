package io.github.kaboom420.replay.mcp

import io.github.kaboom420.replay.intervals
import kotlinx.serialization.json.*

internal data class Tool(
    val name: String, val description: String, val fields: Map<String, JsonObject>,
    val required: List<String> = emptyList(),
) {
    fun schema() = buildJsonObject {
        put("name", name)
        put("description", description)
        putJsonObject("inputSchema") {
            put("type", "object")
            put("properties", JsonObject(fields))
            putJsonArray("required") { required.forEach { add(it) } }
            put("additionalProperties", false)
        }
        putJsonObject("annotations") {
            put("readOnlyHint", true)
            put("destructiveHint", false)
            put("idempotentHint", true)
            put("openWorldHint", false)
        }
    }

    /** Reject unknown fields and stringified numbers before invoking a simulation. */
    fun check(arguments: JsonObject) {
        require(arguments.keys.all { it in fields }) { "Unexpected tool argument. Check tools/list." }
        for (key in required) require(key in arguments) { "Missing $key" }
        for ((key, value) in arguments) {
            val shape = fields.getValue(key)
            val correct = when (shape.getValue("type").jsonPrimitive.content) {
                "string" -> value is JsonPrimitive && value.isString
                "number" -> numeric(value)
                "integer" -> numeric(value) && value.jsonPrimitive.intOrNull != null
                "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
                "object" -> value is JsonObject && value.size <= 64 && value.all { numeric(it.value) }
                "array" -> value is JsonArray && value.size in 1..15 && value.all(::numeric)
                else -> false
            }
            require(correct) { "Invalid $key. Check tools/list for the expected type or bounds." }
            shape["enum"]?.let { require(value in it.jsonArray) { "Unsupported $key" } }
        }
    }

    private fun numeric(value: JsonElement) = value is JsonPrimitive && !value.isString &&
        value.doubleOrNull?.isFinite() == true
}

private fun field(type: String, description: String, extra: JsonObjectBuilder.() -> Unit = {}) =
    buildJsonObject { put("type", type); put("description", description); extra() }

private val symbol = field("string", "USD-M symbol such as BTCUSDT or DEMO for generated prices.")
private val strategy = mapOf(
    "code" to field("string", "Complete strategy in the supported Pine subset. Choose either code or example.") {
        put("maxLength", 32768)
    },
    "example" to field("string", "Exact built-in example name. Use examples to discover names."),
    "inputs" to field("object", "Input values by key. Use 1 or 0 for toggles.") {
        put("maxProperties", 64)
        putJsonObject("additionalProperties") { put("type", "number") }
    },
    "tickSize" to field("number", "Minimum price increment. Omit for an indicative default."),
)

private val runFields = strategy + mapOf(
    "symbol" to symbol,
    "from" to field("string", "First included UTC date, YYYY-MM-DD. Required for archives."),
    "until" to field("string", "Exclusive UTC end date, YYYY-MM-DD. At most 1462 days after from."),
    "minutes" to field("integer", "Bar interval, default 15 minutes.") {
        putJsonArray("enum") { intervals.forEach { add(it) } }
    },
    "funding" to field("boolean", "Include cached funding. Default false. Unavailable for DEMO."),
    "filters" to field("boolean", "Apply the cached contract filter snapshot to every date, default false. Mutually exclusive with tickSize."),
    "capital" to field("number", "Initial quote units, default 1000. Script settings have priority."),
    "feeBps" to field("number", "Fee per fill in basis points. Default 5."),
    "slippageBps" to field("number", "Adverse slippage per market fill in basis points. Default 1."),
    "allocationPct" to field("number", "Percentage of equity to commit, up to 100. No leverage."),
    "settle" to field("boolean", "Close on the last bar and charge exit costs. Default false, mark to market."),
)

private val runRequired = listOf("symbol")
private val tradeField = mapOf("trade" to field("integer", "Entry number starting at 1."))
internal val toolsByName = listOf(
    Tool("market_catalog", "List cached full months for a pair or the watchlist. No downloads. " +
        "Use DEMO without dates to try a deterministic 28-day sample.", mapOf("symbol" to symbol)),
    Tool("examples", "List bundled strategy examples or read one complete script by name.",
        mapOf("name" to field("string", "Exact name from the list."))),
    Tool("strategy_check", "Compile a strategy locally. Get effective inputs or a positioned diagnostic.", strategy),
    Tool("backtest", "Run a simulation on local data. Return net results and a page of entries. " +
        "Unknown intrabar order uses the adverse fill.", runFields + mapOf(
            "offset" to field("integer", "Entries to skip. Default 0."),
            "limit" to field("integer", "Maximum entries, 0 to 50. Default 5."),
        ), runRequired),
    Tool("inspect_trade", "Reproduce an entry with identical arguments, show prior and signal values and inspect exits.",
        runFields + tradeField, runRequired + "trade"),
    Tool("compare_stop", "Change one initial stop and rerun. Separate the chosen trade from later portfolio effects.",
        runFields + tradeField + mapOf("stop" to field("number", "New stop on the loss side of the entry.")),
        runRequired + listOf("trade", "stop")),
    Tool("walk_forward", "Choose an input on rolling past windows. Evaluate later slices against unchanged settings.",
        runFields + mapOf(
            "key" to field("string", "Numeric input key from strategy_check."),
            "values" to field("array", "One to 15 candidate values. The baseline is always included.") {
                putJsonObject("items") { put("type", "number") }
                put("minItems", 1)
                put("maxItems", 15)
            },
            "folds" to field("integer", "Non-overlapping test slices, 1 to 12. Default 3."),
        ), runRequired + listOf("key", "values")),
).associateBy { it.name }
