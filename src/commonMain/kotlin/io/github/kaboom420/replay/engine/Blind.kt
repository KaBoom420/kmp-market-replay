package io.github.kaboom420.replay.engine

import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.script.*
import okio.Path
import kotlin.uuid.Uuid
import kotlin.concurrent.Volatile
import kotlin.random.Random

enum class Pick(val direction: Int) { LONG(1), FLAT(0), SHORT(-1) }

/**
 * Both players get exactly this detached price prefix. No original dataset, order log,
 * strategy vote, name, future prices or human decision enters the model prompt.
 */
class BlindView internal constructor(val bars: Bars, val horizon: Int, val costs: Costs) {
    val prompt: String by lazy {
        buildString {
            appendLine("A hypothetical exercise. Choose LONG, SHORT, or FLAT for the next $horizon bars.")
            appendLine("Assume entry at next open, exit at last close. No additional decisions.")
            appendLine("Respond with only one word. Do not fetch any external data.")
            appendLine("Length ${bars.minutes} minutes. Fee/side ${costs.feeBps} bp. Slippage/side " +
                (costs.slippageTicks?.let { "$it ticks of ${costs.tickSize}" } ?: "${costs.slippageBps} bp"))
            appendLine("time_utc_ms,open,high,low,close,volume,turnover,taker_buy_volume")
            for (i in 0 until bars.size) with(bars) {
                appendLine("${time(i)},${open(i)},${high(i)},${low(i)},${close(i)},${volume(i)}," +
                    "${turnover(i) ?: ""},${buys(i) ?: ""}")
            }
        }
    }
}

data class Verdict(val human: Pick, val model: Pick?, val reference: Pick, val provider: String, val digest: String)
data class Score(val pick: Pick, val pnl: Double)
data class Outcome(
    val human: Score, val model: Score?, val reference: Score, val path: Bars,
    val symbol: String, val open: Double, val close: Double,
)

/**
 * Decisions are recorded with CREATE_NEW before reveal. This is a local audit trail,
 * not a tamper-proof remote contest. The app never sends the answer key to a provider.
 */
class BlindRound private constructor(
    val view: BlindView, val id: String, val seed: Int, private val reference: Pick,
    private val source: Market, private val next: Int, private val costs: Costs,
    private val sourceId: String,
) {
    @Volatile private var locked: Verdict? = null
    val isLocked get() = locked != null

    fun commit(
        human: Pick, model: Pick?, provider: String = "Offline", root: Path = Storage.root.resolve("rounds"),
    ): Verdict {
        check(locked == null) { "Decisions are already locked" }
        require(provider.matches(Regex("[A-Za-z0-9 ._/-]{1,60}")))
        val stamp = nowMs()
        val document = listOf("version=1", "round=$id", "seed=$seed", "time=$stamp", "prefix=${sha256(view.prompt)}",
            "source=$sourceId", "next=$next", "bars=${view.bars.size}", "horizon=${view.horizon}",
            "human=$human", "model=${model ?: "unavailable"}", "baseline=$reference",
            "provider=$provider", "costs=${sha256(costs.toString())}").joinToString("\n")
        val digest = sha256(document)
        check(Storage.create(root / "$id.lock", "$document\ndigest=$digest\n")) { "Decisions are already locked" }
        return Verdict(human, model, reference, provider, digest).also { locked = it }
    }

    fun reveal(): Outcome {
        val vote = checkNotNull(locked) { "Commit the decisions first" }
        fun score(pick: Pick) = Score(pick, horizonResult(source, next, view.horizon, pick.direction, costs))
        val window = source.bars.window(next - view.bars.size, next + view.horizon)
        return Outcome(score(vote.human), vote.model?.let(::score), score(reference), window, source.symbol,
            source.bars.open(next), source.bars.close(next + view.horizon - 1))
    }

    companion object {
        /**
         * Recompute the reference vote on the same limited prefix. Existing position direction
         * stands unless the last close issued a market entry/close. Pending price orders
         * cannot use the hidden next open to change the vote.
         */
        fun create(
            run: Result, lookback: Int = 96, horizon: Int = 12, seed: Int = Random.nextInt(),
            fixedNext: Int? = null,
        ): BlindRound {
            require(lookback in 8..256 && horizon in 1..96)
            val lo = maxOf(lookback, run.request.from + lookback)
            val hi = run.until - horizon
            require(hi >= lo) { "The blind challenge needs ${lookback + horizon} bars" }
            val next = fixedNext ?: Random(seed).nextInt(lo, hi + 1)
            require(next in lo..hi)
            val source = run.market
            val window = source.bars.window(next - lookback, next)
            val start = window.start
            val end = window.until
            val cutStart = ((start - source.source.start) / source.source.step).toInt()
            val cutEnd = ((end - source.source.start) / source.source.step).toInt()
            val fine = if (source.source === source.bars) window else source.source.window(cutStart, cutEnd)
            val hidden = Market("HIDDEN", fine, window, origin = Origin.IMPORT,
                funding = source.funding.filter { it.boundary in start until end })
            val costs = run.costs
            val public = costs.copy(limits = null)
            val req = run.request.copy(from = 0, until = null, settle = false, tapes = emptyMap(), changed = null,
                costs = public.copy(funding = costs.funding && hidden.funding.isNotEmpty()))
            val signal = Engine.run(hidden, req, includeCurves = false).nextSide
            val baseline = Pick.entries.first { it.direction == signal }
            return BlindRound(BlindView(window, horizon, public), Uuid.random().toString(), seed,
                baseline, source, next, costs, run.id)
        }
    }
}
