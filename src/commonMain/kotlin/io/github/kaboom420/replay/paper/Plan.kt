package io.github.kaboom420.replay.paper

import io.github.kaboom420.binance.Interval
import io.github.kaboom420.chart.binance.MarketRequest
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.engine.Limits
import io.github.kaboom420.replay.engine.suggestedTick
import io.github.kaboom420.replay.script.Pine
import io.github.kaboom420.replay.script.Program
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Path
import kotlin.uuid.Uuid

/** Freeze even effective settings that happen to equal this version's defaults. */
internal val planJson = Json { encodeDefaults = true }

/** The public feed is shared by this key, never by account ID or strategy. */
@Serializable
internal data class Instrument(val symbol: String, val minutes: Int) {
    init { require(symbolPattern.matches(symbol) && minutes in intervals) { "Select a USD-M pair and interval" } }
    val step get() = minutes * MINUTE
    val quote get() = symbol.takeLast(4)
    val label get() = "$symbol · ${intervalName(minutes)}"
    fun request(): MarketRequest {
        val interval = Interval.entries.firstOrNull { it.wire == intervalName(minutes).lowercase() }
            ?: error("No stream interval for $label")
        return MarketRequest(symbol, interval, 499)
    }
}

/** Preferences travel with a saved file, not with whatever is currently open in the editor. */
@Serializable
internal data class Preset(val sha: String, val overrides: Map<String, Double>, val costs: Costs) {
    init {
        require(sha.matches(Regex("[a-f0-9]{64}")))
        require(overrides.size <= 256 && overrides.values.all(Double::isFinite))
    }
}

internal data class Revision(val name: String, val code: String, val preset: Preset) {
    init {
        require(name.endsWith(".pine") && name.length <= 160)
        require(code.isNotBlank() && code.length <= 32768 && sha256(code) == preset.sha) {
            "Saved source changed. Save it as a new revision before starting."
        }
    }

    /** Independent cash and exchange tick size are resolved once when an account is created. */
    fun account(
        key: Instrument, capital: Double, filters: Limits? = null,
        fee: Double = preset.costs.feeBps, slip: Double = preset.costs.slippageBps,
        tick: Double = filters?.tick ?: suggestedTick(key.symbol),
    ): Plan {
        require(filters == null || filters.symbol == key.symbol && filters.tick == tick)
        val chosen = preset.costs.copy(capital = capital, tickSize = tick, funding = false, limits = filters,
            lot = filters?.market?.step ?: 0.0, feeBps = fee, slippageBps = slip)
        val program = Pine.compile(code, preset.overrides, tick)
        val effective = chosen.apply(program.settings)
        return Plan(key, name, preset.sha, code, preset.overrides.toMap(), effective)
    }

    companion object {
        fun read(path: Path, folder: Path = Library.scripts): Revision {
            require(path.parent == folder && path.name.endsWith(".pine")) { "Choose a saved strategy" }
            val code = Library.source(path)
            val state = parameters(path)
            val settings = if (!Storage.exists(state)) Preset(sha256(code), emptyMap(), Costs())
                else planJson.decodeFromString<Preset>(Storage.readText(state, 80_000))
            return Revision(path.name, code, settings)
        }

        fun parameters(file: Path): Path = requireNotNull(file.parent) / "${file.name}.settings.json"
    }
}

@Serializable
internal data class Plan(
    val instrument: Instrument, val name: String, val sha: String, val code: String,
    val inputs: Map<String, Double>, val terms: Costs,
    @kotlinx.serialization.Required val id: String = Uuid.random().toString(),
    @kotlinx.serialization.Required val created: Long = nowMs(),
    val schema: Int = 1,
) {
    init {
        require(schema == 1 && created > 0 && id == Uuid.parse(id).toString())
        require(code.isNotBlank() && code.length <= 32768 && sha == sha256(code))
        require(name.endsWith(".pine") && name.length <= 160)
        require(inputs.size <= 256 && inputs.values.all(Double::isFinite))
        require(!terms.funding) { "Forward accounts do not estimate historical funding" }
        require(terms.limits == null || terms.limits.symbol == instrument.symbol && terms.limits.tick == terms.tickSize)
    }
    fun program(): Program = Pine.compile(code, inputs, terms.tickSize).also {
        require(terms.apply(it.settings) == terms) { "Mismatched execution settings" }
    }
}
