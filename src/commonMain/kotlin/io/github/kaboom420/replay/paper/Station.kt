package io.github.kaboom420.replay.paper

import io.github.kaboom420.chart.binance.BinancePublicFeed
import io.github.kaboom420.chart.binance.MarketFeed
import io.github.kaboom420.replay.fileDispatcher
import io.github.kaboom420.replay.nowMs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path

internal fun interface Lease { fun release() }
internal expect suspend fun claim(folder: Path): Lease

/** Keep only snapshots in the app. A paused or crashed account never leaves a hidden feed running. */
internal class Station(
    private val scope: CoroutineScope,
    source: MarketFeed = BinancePublicFeed(),
    private val root: Path = Journal.home,
    private val backfill: Backfill = Backfill.public,
    private val clock: () -> Long = ::nowMs,
) {
    private val feeds = Feeds(scope, source, clock)
    private val lock = Mutex()
    private val slots = MutableStateFlow<List<Slot>>(emptyList())
    private var loaded = false
    val accounts: StateFlow<List<Slot>> = slots.asStateFlow()
    val connections: StateFlow<Int> get() = feeds.connections
    private val damaged = MutableStateFlow<List<String>>(emptyList())
    val issues: StateFlow<List<String>> = damaged.asStateFlow()

    /** Local load only. Even accounts active at an unclean shutdown stay paused. */
    suspend fun load() = lock.withLock {
        if (loaded) return@withLock
        val files = withContext(fileDispatcher) { Journal.list(root) }
        damaged.value = files.mapNotNull { it.error }
        val list = files.mapNotNull { saved -> saved.plan?.let { Slot(it) } }
        slots.value = list
        for (slot in list) slot.loadPaused()
        loaded = true
    }

    /** The caller explicitly chooses whether to start a new, independent virtual account. */
    suspend fun add(plan: Plan, run: Boolean = true): Slot {
        load()
        val slot = lock.withLock {
            val current = withContext(fileDispatcher) { Journal.create(plan, root).paper.view() }
            Slot(plan, Snapshot(Phase.PAUSED, current)).also { slots.value = listOf(it) + slots.value }
        }
        if (run) slot.start()
        return slot
    }

    fun pauseAll() { slots.value.forEach { it.pause() } }
    suspend fun shutdown() {
        pauseAll()
        slots.value.forEach { it.awaitPause() }
    }

    /** Controls are called from the window dispatcher. Work and file I/O run off that dispatcher. */
    inner class Slot internal constructor(val plan: Plan, initial: Snapshot = Snapshot(Phase.LOADING)) {
        private val status = MutableStateFlow(initial)
        val state = status.asStateFlow()
        private var task: Job? = null

        internal suspend fun loadPaused() {
            try {
                val current = withContext(fileDispatcher) { Journal.open(plan, root).paper.view() }
                status.value = Snapshot(Phase.PAUSED, current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.value = Snapshot(Phase.ERROR, notice = e.message ?: "Cannot verify the journal")
            }
        }

        fun start() {
            if (task?.isCompleted == false || status.value.phase !in setOf(Phase.PAUSED, Phase.ERROR)) return
            status.value = status.value.copy(phase = Phase.CONNECTING, notice = null)
            val job = scope.launch(fileDispatcher, start = CoroutineStart.LAZY) { follow() }
            task = job
            job.invokeOnCompletion {
                status.update { current ->
                    if (task === job && current.phase !in setOf(Phase.PAUSED, Phase.ERROR)) current.copy(phase = Phase.PAUSED)
                    else current
                }
            }
            job.start()
        }

        fun pause() {
            val current = task ?: return
            if (current.isCompleted) return
            status.update { it.copy(phase = Phase.STOPPING, notice = null) }
            current.cancel()
        }

        suspend fun awaitPause() { task?.join() }

        private suspend fun follow() {
            var owner: Lease? = null
            try {
                withContext(NonCancellable) { owner = claim(root / plan.id) }
                val log = Journal.open(plan, root)
                val run = Runner(log, backfill, clock)
                try {
                    feeds.watch(plan.instrument).collect { event ->
                        val frame = run.handle(event)
                        currentCoroutineContext().ensureActive()
                        status.value = frame
                    }
                    error("Public feed stopped")
                } catch (e: CancellationException) {
                    run.freeze()
                    status.value = Snapshot(Phase.PAUSED, log.paper.view())
                    throw e
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Reload from the last verified head. Do not publish a fill if its write failed.
                withContext(NonCancellable) {
                    val saved = runCatching { Journal.open(plan, root).paper.view() }.getOrNull()
                    status.value = Snapshot(Phase.ERROR, saved ?: status.value.account,
                        e.message?.take(220) ?: "Stopped at the most recent checkpoint")
                }
            } finally {
                owner?.release()
            }
        }
    }
}
