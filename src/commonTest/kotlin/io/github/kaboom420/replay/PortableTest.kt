package io.github.kaboom420.replay

import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.engine.Engine
import io.github.kaboom420.replay.engine.Request
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.*

class PortableTest {
    @Test fun validatesOneBoundedArchiveMember() = runTest {
        val zip = Base64.decode("UEsDBBQAAAAIADebk12SUxNHEQAAAA8AAAALAAAAcmVjb3Jkcy5jc3bLL0jN00nOyS9O5TLUMeICAFBLAQIUAxQAAAAIADebk12SUxNHEQAAAA8AAAALAAAAAAAAAAAAAACAAQAAAAByZWNvcmRzLmNzdlBLBQYAAAAAAQABADkAAAA6AAAAAAA=")
        assertEquals("open,close\n1,2\n", readMember(zip, "records.csv", 15).decodeToString())
        assertFails { readMember(zip, "wrong.csv", 15) }
        assertFails { readMember(zip, "records.csv", 14) }
        zip[44] = (zip[44].toInt() xor 2).toByte()
        assertFails { readMember(zip, "records.csv", 15) }
    }

    @Test fun utcExclusiveEndAndLeapDay() {
        val spec = PeriodSpec.months(end = kotlinx.datetime.YearMonth(2026, 12))
        assertEquals(2_103_840, spec.minutes)
        assertEquals("2022-12-01 00:00", spec.start.millis().utc())
        assertEquals("2026-11-30 23:59", (spec.until.millis() - 1).utc())
        val feb = PeriodSpec.months(n = 1, end = kotlinx.datetime.YearMonth(2024, 3))
        assertEquals(29 * 1440, feb.minutes)
        assertEquals("29 Feb 2024", feb.until.minusDays(1).shortDate())
    }

    @Test fun priceDisplayAndExchangeSteps() {
        assertEquals("1,234.50", fmt(1234.5))
        assertEquals("-11.37", fmt(-11.3748))
        assertEquals("0.00000010", fmt(0.0000001, 8))
        assertEquals(8, decimals(1e-8))
        assertEquals(0.15, Costs(tickSize = 0.05).rounded(0.05 + 0.1))
        assertEquals(2.5, Costs(tickSize = 2.5).rounded(1.25))
    }

    @Test fun portableEmaLedger() {
        // Integer prices and a deterministic input series avoid platform-specific random numbers.
        val b = Bars.Builder(1_735_689_600_000, 1, 10080)
        var price = 10000.0
        repeat(10080) { i ->
            val start = price
            price += if (i % 861 < 404) 3 else -2
            val v = (1 + i % 137).toDouble()
            b.append(b.next, start, maxOf(price, start) + 2, minOf(price, start) - 2, price, v, v * start, v / 2)
        }
        val market = Market("BTCUSDT", b.finish(), origin = Origin.IMPORT).frame(15)
        val run = Engine.run(market, Request(Examples.average.code, Costs(tickSize = 0.1)))
        val entries = run.deals.joinToString { "${it.trade.side} ${it.trade.entry.bar} ${it.trade.exit?.bar}" }
        println("Portable ledger ${run.deals.size} ${run.metrics.equity} ${sha256(entries)}")
        assertEquals(22, run.deals.size)
        assertEquals(1214.6805421896663, run.metrics.equity, 1e-8)
        assertEquals("c4da5387b70e2da4e8fa9db29a272d44f738649667fe422a5a04913e629674e3", sha256(entries))
    }
}
