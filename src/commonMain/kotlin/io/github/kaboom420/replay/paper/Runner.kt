package io.github.kaboom420.replay.paper

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.chart.binance.QuoteUpdate
import io.github.kaboom420.replay.nowMs
import kotlinx.coroutines.*

internal enum class Phase(val caption: String) {
    LOADING("Loading"), PAUSED("Paused"), CONNECTING("Connecting"), READY("Waiting for tick"),
    LIVE("Live"), RECOVERING("Reconnecting"), STOPPING("Pausing"), ERROR("Stopped"),
}

internal data class Snapshot(
    val phase: Phase, val account: AccountView? = null, val notice: String? = null, val received: Long? = null,
)

/**
 * One subscription consumer. Publication to the UI happens after the corresponding order
 * or close is on disk. A stopped clock never creates a trade at a past price.
 */
internal class Runner(
    private val journal: Journal, private val backfill: Backfill? = null,
    private val clock: () -> Long = ::nowMs,
) {
    private val account = journal.paper
    private val key = account.plan.instrument
    private var ready = false

    suspend fun freeze() {
        ready = false
        withContext(NonCancellable) { account.freeze()?.let { journal.commit(it) } }
    }

    private suspend fun add(rows: List<Candle>, initial: Boolean) {
        if (rows.isEmpty()) return
        val changes = rows.map { account.history(it, initial) }
        withContext(NonCancellable) { journal.commit(changes) }
    }

    private suspend fun catchUp(until: Long) {
        var from = account.expected ?: return
        if (from >= until) return
        val count = (until - from) / key.step
        require(count <= 550_000) { "Gap exceeds 550,000 candles. Prior positions remain saved." }
        Backfill.withSource(backfill) { source ->
            while (from < until) {
                currentCoroutineContext().ensureActive()
                val end = minOf(until, from + 499L * key.step)
                val rows = source.page(key, from, end)
                require(rows.isNotEmpty() && rows.first().time == from && rows.last().time < end) {
                    "Public history is incomplete. Resume to retry."
                }
                add(rows, false)
                from = checkNotNull(account.expected)
                if (from < until) delay(150)
            }
        }
    }

    private suspend fun seed(rows: List<Candle>, through: Long) {
        freeze()
        check(rows.isNotEmpty())
        require(rows.zipWithNext().all { (earlier, later) -> later.time == earlier.time + key.step }) {
            "Snapshot has missing candles"
        }
        require(through == rows.last().time || through == rows.last().time + key.step)
        val initial = account.empty
        catchUp(rows.first().time)
        val first = account.expected ?: rows.first().time
        add(rows.filter { it.time in first until through }, initial)
        ready = true
    }

    suspend fun handle(event: Delivery): Snapshot {
        val at = event.received
        return when (val message = event.message) {
            is QuoteUpdate.Retrying -> {
                freeze()
                Snapshot(Phase.RECOVERING, account.view(), "${message.reason} · retry in ${message.seconds}s", at)
            }
            is QuoteUpdate.Snapshot -> {
                seed(message.bars, event.through ?: message.bars.last().time)
                Snapshot(Phase.READY, account.view(), received = at)
            }
            is QuoteUpdate.Tick -> {
                check(ready) { "Waiting for a fresh snapshot" }
                val time = message.bar.time
                val late = clock() - at > 30_000 || at >= time + key.step + 30_000
                val expected = account.expected
                if (late || expected != null && time > expected) {
                    freeze()
                    catchUp(time)
                    ready = true
                }
                if (late) {
                    if (message.closed && (account.expected ?: time) == time) add(listOf(message.bar), false)
                    Snapshot(Phase.RECOVERING, account.view(), "Ignoring stale quotes", at)
                } else {
                    val change = account.tick(message.bar, message.closed, at)
                    if (change != null) withContext(NonCancellable) { journal.commit(change) }
                    Snapshot(Phase.LIVE, account.view(), received = at)
                }
            }
        }
    }
}
