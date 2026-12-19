package io.github.kaboom420.replay

import io.github.kaboom420.chart.Trade
import io.github.kaboom420.chart.TradeField
import io.github.kaboom420.chart.TradeTab
import io.github.kaboom420.replay.engine.Result
import kotlin.math.abs

fun fmt(x: Double?, decimals: Int = 2): String {
    if (x == null || !x.isFinite()) return "—"
    return number(x, decimals)
}
fun count(n: Int): String = fmt(n.toDouble(), 0)
fun signed(x: Double?, decimals: Int = 2) = if (x != null && x > 0) "+${fmt(x, decimals)}" else fmt(x, decimals)
fun pct(x: Double?, decimals: Int = 2) = if (x != null && x.isFinite()) "${signed(x, decimals)}%" else "—"
fun decimals(step: Double): Int {
    var scale = 1.0
    for (n in 0..10) {
        if (kotlin.math.round(step * scale) / scale == step) return n
        scale *= 10
    }
    return 10
}
fun compact(x: Double): String = when {
    x.isNaN() -> "—"
    abs(x) >= 1e6 -> "${fmt(x / 1e6, 2)}M"
    abs(x) >= 1e4 -> fmt(x, 2)
    x % 1.0 == 0.0 -> fmt(x, 0)
    abs(x) >= 1.0 -> fmt(x, 3)
    else -> fmt(x, 6)
}

/** A lazy inspector reads the redacted trade. Exit evidence is emitted only after closing. */
fun Result.explain(t: Trade): List<TradeTab> {
    val d = deal(t.id) ?: return emptyList()
    val info = d.signal
    val bars = market.bars
    val now = bars.time(info.signal)
    val fields = mutableListOf(
        TradeField("Signal bar", "${now.utc()} UTC"),
        TradeField("Entry order", "Line ${info.orderLine} · ${d.key.tag}"),
        TradeField("Condition", "${info.previous?.toString() ?: "—"} → ${info.passed}", 1),
    )
    for ((i, key) in info.names.withIndex()) {
        val x = info.before[i]
        val y = info.now[i]
        fields += TradeField(key, "${compact(x)} → ${compact(y)}", when {
            y > x -> 1
            y < x -> -1
            else -> 0
        })
    }
    val signal = bars[info.signal]
    val decision = TradeTab("Why here?", "Line ${info.guardLine}   ${info.guard}\nPrevious bar → signal bar",
        fields, t.entry.bar)
    val snapshot = TradeTab("Market", "${market.label} · ${market.origin.caption}", listOf(
        TradeField("Signal open", now.utc()),
        TradeField("Signal close", bars.time(info.signal + 1).utc()),
        TradeField("Execution window", d.enteredAt.utc()),
        TradeField("O / C", "${compact(signal.open)} / ${compact(signal.close)}"),
        TradeField("H / L", "${compact(signal.high)} / ${compact(signal.low)}"),
        TradeField("Volume", compact(signal.volume)),
        TradeField("Taker buys", signal.buyVolume?.takeIf { signal.volume > 0 }?.let {
            "${fmt(it / signal.volume * 100, 1)}%"
        } ?: "—"),
        TradeField("Fee / fill", "${compact(costs.feeBps)} bp"),
    ), t.entry.bar)
    if (t.exit == null) return listOf(decision, snapshot)
    val details = mutableListOf(
        TradeField("Fees paid", fmt(t.fees, 5)),
        TradeField("Slippage", fmt(d.friction, 5)),
        TradeField("Funding", if (costs.funding) signed(d.funding, 5) else "Off"),
    )
    if (d.estimatedFunding > 0) details += TradeField("Estimated marks", d.estimatedFunding.toString())
    for (proof in d.evidence) {
        details += TradeField(proof.resolution.caption, proof.at.utc(), if (proof.unresolved) -1 else 0)
        if (proof.unresolved) details += TradeField("Alternatives",
            "${signed(proof.worstNet, 4)} / ${signed(proof.bestNet, 4)}")
    }
    val note = when {
        d.ambiguous -> "Sequence unknown. The selected fill rule changes this result."
        d.evidence.isNotEmpty() -> "The open or a finer sequence determined the order of the fills."
        else -> "No conflicting boundaries detected."
    }
    return listOf(decision, snapshot, TradeTab("Fills", note, details))
}
