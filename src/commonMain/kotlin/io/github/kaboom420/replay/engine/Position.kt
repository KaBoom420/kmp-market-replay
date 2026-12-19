package io.github.kaboom420.replay.engine

import io.github.kaboom420.chart.CashFlow
import io.github.kaboom420.chart.Fill
import io.github.kaboom420.chart.Protection
import io.github.kaboom420.chart.Side
import io.github.kaboom420.chart.Trade
import io.github.kaboom420.replay.PriceSeries
import io.github.kaboom420.replay.script.Entry
import io.github.kaboom420.replay.script.Exit
import io.github.kaboom420.replay.script.ScriptError
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class Triggered(val raw: Double, val midBar: Boolean, val at: Long, val ordinal: Int = 0)
internal data class Hit(val raw: Double, val reason: ExitReason, val at: Long)

internal class Pending(val order: Entry, var guard: Exit? = null) {
    private val level = order.stopOrder ?: order.limitOrder
    val direction = if (order.limitOrder != null) -order.side else order.side
    val market get() = level == null

    /**
     * Stop orders cross in the trade direction. Limit orders cross against it and, with
     * [Costs.limitTicks], must trade that far through the level. A qualifying open fills at
     * the opening price. An intrabar limit crossing fills at the original level.
     */
    fun touched(bars: PriceSeries, i: Int, prints: PrintSequence?, costs: Costs): Triggered? {
        val open = bars.open(i)
        if (level == null) return Triggered(open, false, bars.time(i))
        val limit = order.limitOrder != null
        fun crosses(price: Double) = if (limit) costs.limitFills(direction * (price - level)) else direction * (price - level) >= 0.0
        if (crosses(open)) return Triggered(open, false, bars.time(i))
        if (!crosses(if (direction > 0) bars.high(i) else bars.low(i))) return null
        if (prints != null) {
            val j = prints.rows.indexOfFirst { crosses(it.price) }
            check(j >= 0)
            val row = prints.rows[j]
            return Triggered(if (limit) level else row.price, true, row.at, j)
        }
        return Triggered(level, true, bars.time(i))
    }
}

internal class Position(
    val serial: Int, val order: Entry, val entry: Fill, val enteredAt: Long, val units: Double,
    val entrySlippage: Double, private val costs: Costs, adjustment: MoveStop?,
) {
    val signed = units * order.side
    val key = Key(order.trace.signal, order.id, order.side)
    private val lock = adjustment?.takeIf { it.key == key }?.price?.let(costs::rounded)
    private var initialStop: Double? = lock
    private var initialTarget: Double? = null
    var stop: Double? = initialStop
        private set
    var target: Double? = initialTarget
        private set
    private var protectionId: String? = null
    private val changes = mutableListOf<Protection>()
    private val flows = mutableListOf<CashFlow>()
    private val collisions = mutableListOf<Collision>()
    private var funding = 0.0
    private var estimates = 0

    fun adjust(bar: Int, next: Exit) {
        if (next.from != null && next.from != order.id) return
        if (protectionId != null && protectionId != next.id) throw ScriptError(
            next.line, 1, "Only one full-position bracket is supported. Update the existing ID or cancel it first.")
        protectionId = next.id
        val s = lock ?: next.stop ?: next.lossTicks?.let { entry.price - order.side * it * costs.tickSize }
        val t = next.limit ?: next.profitTicks?.let { entry.price + order.side * it * costs.tickSize }
        if (s != null && s <= 0.0 || t != null && t <= 0.0) throw ScriptError(
            next.line, 1, "The stop or target is outside the positive price range.")
        apply(bar, s?.let(costs::rounded), t?.let(costs::rounded))
    }

    private fun apply(bar: Int, s: Double?, t: Double?) {
        require(s?.let { it > 0.0 && it.isFinite() } != false && t?.let { it > 0.0 && it.isFinite() } != false) {
            "The chosen tick size cannot represent a positive price"
        }
        if (s == stop && t == target) return
        stop = s
        target = t
        if (bar == entry.bar) {
            initialStop = stop
            initialTarget = target
        } else {
            if (changes.lastOrNull()?.bar == bar) changes.removeAt(changes.lastIndex)
            changes += Protection(bar, stop, target)
        }
    }

    fun cancel(bar: Int, tag: String?) {
        if (tag == null || tag == protectionId) {
            protectionId = null
            apply(bar, lock, null)
        }
    }

    fun carry(bar: Int, rate: Double, mark: Double, estimated: Boolean): Double {
        val amount = -signed * mark * rate
        flows += CashFlow(bar, amount)
        funding += amount
        if (estimated) estimates++
        return amount
    }

    fun gross(mark: Double) = signed * (mark - entry.price)
    fun net(mark: Double) = gross(mark) + funding - entry.fee

    fun finish(bar: Int, hit: Hit?): Deal {
        val fill = hit?.let {
            val price = execution(it)
            Fill(bar, price, costs.fee(price, units))
        }
        val trade = Trade(serial.toString(), if (order.side > 0) Side.LONG else Side.SHORT,
            entry, fill, units, initialStop, initialTarget,
            changes = changes.toList(), cashFlows = flows.toList(), exitReason = hit?.reason?.title)
        val slip = entrySlippage + if (fill == null) 0.0 else abs(fill.price - hit.raw) * units
        return Deal(key, trade, order.trace, enteredAt, hit?.at, hit?.reason, slip, collisions.toList(), estimates)
    }

    private fun execution(hit: Hit) = if (hit.reason == ExitReason.TARGET) hit.raw else costs.market(hit.raw, -order.side)
    private fun hypothetical(hit: Hit?, mark: Double): Double {
        if (hit == null) return net(mark)
        val at = execution(hit)
        return net(at) - costs.fee(at, units)
    }
    private fun stopAt(price: Double) = stop?.let { (price - it) * order.side <= 0.0 } ?: false
    private fun targetAt(price: Double) = target?.let { costs.limitFills((price - it) * order.side) } ?: false
    private fun touchesStop(bars: PriceSeries, i: Int) = stopAt(if (order.side > 0) bars.low(i) else bars.high(i))
    private fun touchesTarget(bars: PriceSeries, i: Int) = targetAt(if (order.side > 0) bars.high(i) else bars.low(i))

    /**
     * Resolve one source interval. A post-trigger extreme may have occurred before the
     * trigger. Never silently treat such a limit or stop entry as a market-at-open entry.
     */
    fun resolve(
        parent: PriceSeries, bar: Int, data: PriceSeries, i: Int, entered: Triggered?, crossing: Int,
        prints: PrintSequence?, tie: Tie,
    ): Hit? {
        val loss = touchesStop(data, i)
        val win = touchesTarget(data, i)
        if (!loss && !win) return null
        val at = data.time(i)
        val start = entered?.raw ?: data.open(i)
        val mark = data.close(i)
        val parentDual = touchesStop(parent, bar) && touchesTarget(parent, bar)
        val mid = entered?.midBar == true
        val closeTime = entered?.at ?: at
        val bad = if (loss) Hit(checkNotNull(stop), ExitReason.STOP, at) else null
        val good = if (win) Hit(checkNotNull(target), ExitReason.TARGET, at) else null

        fun evidence(why: Resolution, chosen: Hit?, a: Hit? = bad, b: Hit? = good): Hit? {
            val x = hypothetical(a, mark)
            val y = hypothetical(b, mark)
            collisions += Collision(bar, at, why, min(x, y), max(x, y), chosen?.reason)
            return chosen
        }
        val openHit = when {
            stopAt(start) -> Hit(start, ExitReason.STOP, closeTime)
            targetAt(start) -> Hit(start, ExitReason.TARGET, closeTime)
            else -> null
        }
        if (openHit != null) {
            if (!parentDual) return openHit
            val why = if (at == parent.time(bar)) Resolution.OPEN else Resolution.MINUTE
            return evidence(why, openHit, Hit(checkNotNull(stop), ExitReason.STOP, at),
                Hit(checkNotNull(target), ExitReason.TARGET, at))
        }
        if (prints != null) {
            var hit: Hit? = null
            for (p in (entered?.ordinal ?: 0) until prints.rows.size) {
                val row = prints.rows[p]
                if (stopAt(row.price)) {
                    hit = Hit(row.price, ExitReason.STOP, row.at)
                    break
                }
                if (targetAt(row.price)) {
                    hit = Hit(checkNotNull(target), ExitReason.TARGET, row.at)
                    break
                }
            }
            if (parentDual || mid) {
                return evidence(Resolution.TICKS, hit, stop?.let { Hit(it, ExitReason.STOP, at) },
                    target?.let { Hit(it, ExitReason.TARGET, at) })
            }
            return hit
        }
        if (loss && win) {
            val chosen = if (tie == Tie.ADVERSE) bad else good
            return evidence(Resolution.UNKNOWN, chosen)
        }
        val single = bad ?: good
        if (mid) {
            val sameDirection = if (loss) crossing == -order.side else crossing == order.side
            val closeBeyond = if (loss) stopAt(mark) else targetAt(mark)
            if (!sameDirection && !closeBeyond) {
                val preferExit = (hypothetical(single, mark) <= net(mark)) == (tie == Tie.ADVERSE)
                return evidence(Resolution.CONDITIONAL, if (preferExit) single else null, single, null)
            }
        }
        if (parentDual) {
            return evidence(Resolution.MINUTE, single, Hit(checkNotNull(stop), ExitReason.STOP, at),
                Hit(checkNotNull(target), ExitReason.TARGET, at))
        }
        return single
    }
}
