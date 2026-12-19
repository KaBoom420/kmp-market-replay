package io.github.kaboom420.replay

import io.github.kaboom420.replay.paper.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

/** Optional and isolated. The only exchange dependency is the keyless public price feed. */
class PublicForwardTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun waitsForAnActualMinuteBoundary() = runBlocking {
        if (System.getenv("REPLAY_CHECK_NETWORK") != "1") return@runBlocking
        val root = folder.root.path.toPath()
        val code = """strategy("One paper order per account")
if strategy.position_size == 0
    strategy.entry("Check", strategy.long)
"""
        val saved = Library.save("Fixture", code, root)
        val revision = Revision.read(saved, root)
        val service = Station(this, root = root)
        try {
            val slots = listOf("BTCUSDT", "BTCUSDT", "ETHUSDT").map { label ->
                service.add(revision.account(Instrument(label, 1), 1000.0))
            }
            withTimeout(94_000) {
                for (slot in slots) slot.state.first { status ->
                    check(status.phase != Phase.ERROR) { status.notice ?: "Execution error" }
                    status.phase == Phase.LIVE && status.account?.open != null
                }
            }
            assertEquals(2, service.connections.value)
            service.shutdown()
            for (slot in slots) {
                val run = Journal.open(slot.plan, root).paper.view()
                assertEquals(Phase.PAUSED, slot.state.value.phase)
                assertTrue(run.warmup >= 490)
                assertTrue(run.liveCloses >= 1)
                val entry = assertNotNull(run.open)
                assertEquals(entry.signal.signal + 1, entry.trade.entry.bar)
                assertTrue(entry.trade.entry.fee > 0)
                assertTrue(run.closed.isEmpty())
                println("Public paper ${slot.plan.instrument.label} · ${run.warmup} warmup · " +
                    "${entry.enteredAt.utc()} · ${entry.trade.entry.price} · ${run.fees}")
            }
        } finally { service.shutdown() }
    }
}
