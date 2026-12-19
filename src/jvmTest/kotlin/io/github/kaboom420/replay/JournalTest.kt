package io.github.kaboom420.replay

import io.github.kaboom420.chart.Candle
import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.paper.*
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class JournalTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root.path.toPath()
    private val text = """strategy("Initial revision")
if strategy.position_size == 0
    strategy.entry("L", strategy.long)
    strategy.exit("P", "L", loss=50, profit=125)
"""
    private fun saved(): Plan {
        val path = Library.save("../../One", text, dir, costs = Costs(feeBps = 3.25))
        return Revision.read(path, dir).account(Instrument("BTCUSDC", 1), capital = 1300.0)
    }
    private fun at(i: Int, price: Double = 100.0): Candle =
        Candle(i * MINUTE, 100.0, maxOf(100.0, price), minOf(100.0, price), price, volume = 54.0)

    @Test fun revisionsKeepTheirSettingsAndDoNotTrustEditedFiles() {
        val v1 = saved()
        val v2 = saved()
        assertEquals("One.pine", v1.name)
        assertEquals("One (1).pine", v2.name)
        assertEquals(2, Library.list(dir).size)
        assertEquals(3.25, v1.terms.feeBps)
        assertEquals(1300.0, v2.terms.capital)
        assertNotEquals(v1.id, v2.id)
        Storage.save(dir / v1.name, text.replace("long", "short"))
        assertFails { Revision.read(dir / v1.name, dir) }
        assertEquals(text, v1.code)
        assertFails { Revision.read(dir / "other" / v1.name, dir) }
    }

    @Test fun coldRestartNeedsNeitherExchangeNorOriginalFile() = runTest {
        val plan = saved()
        val j = Journal.create(plan, dir)
        val p = j.paper
        assertEquals(plan, Journal.list(dir).single().plan)
        j.commit(List(731) { p.history(at(it), true) })
        j.commit(assertNotNull(p.tick(at(731), true, 732 * MINUTE - 1)))
        j.commit(assertNotNull(p.tick(at(732), false, 732 * MINUTE)))
        assertNull(p.tick(at(732, 102.0), false, 732 * MINUTE + 200))
        j.commit(assertNotNull(p.freeze()))
        Storage.delete(dir / plan.name)
        val fresh = Journal.open(plan, dir)
        val before = p.view()
        val resumed = fresh.paper.view()
        assertEquals(before.equity, resumed.equity)
        assertEquals(before.open!!.trade, resumed.open!!.trade)
        assertEquals(1, resumed.interruptions)
        assertEquals(731, resumed.warmup)
        assertEquals(102.0, resumed.last!!.close)
        fresh.commit(fresh.paper.tick(at(732, 114.0), true, 733 * MINUTE - 1)!!)
        fresh.commit(fresh.paper.tick(at(733), false, 733 * MINUTE)!!)
        val again = Journal.open(plan, dir).paper
        assertEquals(1, again.view().closed.size)
        assertNotNull(again.view().open)
        assertEquals(fresh.paper.receipt(), again.receipt())
        assertEquals(fresh.paper.view().equity, again.view().equity)
    }

    @Test fun detectDamageAndOldWritersBeforeTheyOverwriteTheLatestHead() = runTest {
        val first = saved()
        val j = Journal.create(first, dir)
        val stale = Journal.open(first, dir)
        j.commit(List(500) { j.paper.history(at(it), true) })
        assertFails { stale.commit(stale.paper.history(at(0), true)) }
        assertEquals(500, Journal.open(first, dir).paper.view().warmup)
        val page = dir / first.id / "0.json"
        val raw = Storage.readText(page, 500_000)
        val changed = raw.replaceFirst("\"v\":54.0", "\"v\":53.0")
        assertNotEquals(raw, changed)
        Storage.save(page, changed)
        assertFails { Journal.open(first, dir) }
        assertEquals(changed, Storage.readText(page, 500_000))
        val second = saved()
        Journal.create(second, dir)
        Storage.save(dir / (first.id + ".plan.json"), "corrupt")
        val results = Journal.list(dir)
        assertEquals(2, results.size)
        assertEquals(second, results.single { it.error == null }.plan)
        assertNotNull(results.single { it.plan == null }.error)
    }
}
