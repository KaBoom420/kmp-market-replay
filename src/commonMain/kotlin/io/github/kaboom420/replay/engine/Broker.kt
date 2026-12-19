package io.github.kaboom420.replay.engine

import io.github.kaboom420.chart.Fill
import io.github.kaboom420.replay.PriceSeries
import io.github.kaboom420.replay.memoryBudget
import io.github.kaboom420.replay.script.*
import kotlin.math.abs

/**
 * The only implementation of position sizing, fills and fee accounting. A historical
 * run supplies independent candles. A forward test supplies new price observations.
 * Each instance belongs to exactly one virtual account.
 */
internal open class Broker(
    val costs: Costs, private val adjustment: MoveStop? = null,
) {
    val state = Account().apply { capital = costs.capital; equity = capital }
    protected var cash = costs.capital
    protected val stats = Statistics(cash)
    protected val trades = mutableListOf<Deal>()
    protected var pending: Pending? = null
    protected var position: Position? = null
    protected var bookedFees = 0.0
    protected var bookedSlippage = 0.0
    protected var bookedFunding = 0.0
    protected var totalWins = 0.0
    protected var totalLosses = 0.0
    protected var rejected = 0
    protected var invested = false
    protected var conflicts = 0
    protected var unresolved = 0
    protected var spread = 0.0
    protected var moved = false

    var version = 0L
        private set
    val closed get(): List<Deal> = trades
    val fees get() = bookedFees
    val slippage get() = bookedSlippage + (position?.entrySlippage ?: 0.0)
    val rejections get() = rejected
    val awaiting get() = pending != null
    val active get() = position != null
    fun openDeal(bar: Int): Deal? = position?.finish(bar, null)
    fun freeze() { pending = null }

    fun mark(price: Double) {
        val live = position
        state.position = live?.signed ?: 0.0
        state.average = live?.entry?.price ?: Double.NaN
        state.openProfit = live?.net(price) ?: 0.0
        state.equity = cash + (live?.gross(price) ?: 0.0)
    }

    protected fun snapshotOpen(bar: Int) {
        openDeal(bar)?.let(::store)
    }

    /** Apply one observed price interval. Multiple hits within an interval use the selected tie rule. */
    fun observe(
        bar: Int, parent: PriceSeries, fine: PriceSeries, sample: Int,
        prints: PrintSequence? = null, tie: Tie = Tie.ADVERSE,
    ) {
        val intent = pending
        val touch = intent?.touched(fine, sample, prints, costs)
        if (touch != null) executeEntry(bar, intent, touch)
        val held = position ?: return
        if (held.stop == null && held.target == null) return
        val hit = held.resolve(parent, bar, fine, sample, touch, intent?.direction ?: 0, prints, tie)
        if (hit != null) close(bar, hit)
    }

    private fun store(deal: Deal) {
        if (trades.size % 1024 == 0) require(trades.size.toLong() * 1536L < memoryBudget() / 4) {
            "This trade journal exceeds the available heap. Increase -Xmx or shorten the range."
        }
        trades += deal
        bookedSlippage += deal.friction
        for (event in deal.evidence) {
            conflicts++
            if (event.unresolved) {
                unresolved++
                spread += event.spread
            }
        }
    }

    protected fun close(bar: Int, hit: Hit) {
        val active = position ?: return
        val deal = active.finish(bar, hit)
        val fill = checkNotNull(deal.trade.exit)
        cash += active.gross(fill.price) - fill.fee
        bookedFees += fill.fee
        val net = deal.net(fill.price)
        if (net > 0) {
            state.winning++
            totalWins += net
        }
        if (net < 0) {
            state.losing++
            totalLosses += net
        }
        state.netProfit += net
        state.trades++
        store(deal)
        position = null
        version++
    }

    /** Apply the preceding close's orders. No branch reads a future closing price. */
    fun commands(bar: Int, batch: Batch, open: Double, at: Long) {
        var flatten = false
        for (event in batch.events) {
            when (event) {
                is Close -> if (event.from == null || position?.order?.id == event.from) flatten = true
                is Entry -> {
                    if (position?.order?.side == event.side) continue
                    val prev = pending
                    if (prev != null && prev.order.id != event.id) throw ScriptError(event.trace.orderLine, 1,
                        "Two simultaneous entry orders require an explicit strategy.cancel")
                    if (position != null && (event.stopOrder != null || event.limitOrder != null)) {
                        throw ScriptError(event.trace.orderLine, 1, "Use a market order to reverse an open position")
                    }
                    pending = Pending(event, prev?.guard)
                }
                is Exit -> {
                    val scheduled = pending
                    if (scheduled != null && (event.from == null || event.from == scheduled.order.id)) {
                        val previous = scheduled.guard
                        if (previous != null && previous.id != event.id) throw ScriptError(event.line, 1,
                            "One entry accepts a single bracket. Combine stop and target in one strategy.exit.")
                        scheduled.guard = event
                    }
                    position?.adjust(bar, event)
                }
                is Cancel -> {
                    if (event.id == null || pending?.order?.id == event.id) pending = null
                    if (pending?.guard?.id == event.id) pending?.guard = null
                    position?.cancel(bar, event.id)
                    if (event.id == null) flatten = false
                }
                else -> error("Unrecognized internal instruction")
            }
        }
        if (flatten) close(bar, Hit(open, ExitReason.CLOSE, at))
    }

    private fun executeEntry(bar: Int, intent: Pending, touch: Triggered) {
        pending = null
        version++
        val order = intent.order
        if (position?.order?.side == order.side) return
        if (position != null) close(bar, Hit(touch.raw, ExitReason.REVERSE, touch.at))
        val price = if (order.limitOrder != null) touch.raw else costs.market(touch.raw, order.side)
        val units = costs.size(cash, price, order.units, order.limitOrder != null)
        if (units <= 0.0) {
            rejected++
            return
        }
        val fee = costs.fee(price, units)
        val open = Fill(bar, price, fee)
        val active = Position(trades.size + 1, order, open, touch.at, units,
            abs(price - touch.raw) * units, costs, adjustment)
        intent.guard?.let { active.adjust(bar, it) }
        if (active.key == adjustment?.key) moved = true
        bookedFees += fee
        cash -= fee
        position = active
        invested = true
    }

    fun nextSide(batch: Batch?): Int {
        val held = position?.order
        var enter: Entry? = null
        var close = false
        if (batch != null) for (event in batch.events) {
            when (event) {
                is Entry -> if (event.stopOrder == null && event.limitOrder == null && held?.side != event.side) enter = event
                is Close -> if (event.from == null || held?.id == event.from) close = true
                is Cancel -> {
                    if (event.id == null || event.id == enter?.id) enter = null
                    if (event.id == null) close = false
                }
            }
        }
        return enter?.side ?: if (close) 0 else held?.side ?: 0
    }
}
