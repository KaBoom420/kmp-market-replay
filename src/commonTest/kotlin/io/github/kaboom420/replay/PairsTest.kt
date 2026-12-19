package io.github.kaboom420.replay

import io.github.kaboom420.chart.Anchor
import io.github.kaboom420.chart.Drawing
import io.github.kaboom420.chart.Tool
import io.github.kaboom420.replay.paper.Instrument
import io.github.kaboom420.replay.ui.*
import kotlinx.serialization.json.Json
import kotlin.test.*

class PairsTest {
    @Test fun smallWatchlistsRequestSymbolTopicsAndLargeOnesFilterTwoGlobalStreams() {
        val pair = BinancePairs.topics(setOf("ETHUSDT", "BTCUSDC"))
        assertEquals(
            listOf("btcusdc@ticker", "btcusdc@markPrice", "ethusdt@ticker", "ethusdt@markPrice"),
            pair.map { it.publicName },
        )
        fun symbols(n: Int) = (1..n).map { "ASSET${it}USDT" }.toSet()
        assertEquals(64, BinancePairs.topics(symbols(32)).size)
        for (n in listOf(33, 50, 100)) {
            assertEquals(listOf("!ticker@arr", "!markPrice@arr"), BinancePairs.topics(symbols(n)).map { it.publicName })
        }
        assertFailsWith<IllegalArgumentException> { BinancePairs.topics(emptySet()) }
        assertFailsWith<IllegalArgumentException> { BinancePairs.topics(setOf("BTCUSDT/ETHUSDT")) }
    }

    @Test fun markAndTickerCannotRollEachOtherBack() {
        val wanted = setOf("BTCUSDT")
        val box = Json.parseToJsonElement("""[
            {"e":"markPriceUpdate","s":"BTCUSDT","E":3,"p":"102.5","r":"-0.00015"},
            {"e":"24hrTicker","s":"BTCUSDT","E":5,"c":"101.5","P":"0.86"},
            {"e":"markPriceUpdate","s":"BTCUSDT","E":2,"p":"103.5","r":"1"},
            {"e":"24hrTicker","s":"BTCUSDT","E":6,"c":"NaN","P":"99"},
            {"e":"24hrTicker","s":"SOLUSDT","E":9,"c":"10","P":"1"}
        ]""")
        val quotes = BinancePairs.parse(box, wanted)
        assertEquals(wanted, quotes.keys)
        val q = quotes.getValue("BTCUSDT")
        assertEquals(102.5, q.mark)
        assertEquals(101.5, q.trade)
        assertEquals(0.86, q.change)
        assertEquals(-0.015, assertNotNull(q.rate), 1e-10)
        assertEquals(q, q.merge(PairQuote(trade = 70.0, tickerAt = 4)))
        val newer = BinancePairs.parse(Json.parseToJsonElement(
            """{"e":"markPriceUpdate","s":"BTCUSDT","E":8,"p":"97","r":""}"""), wanted)
        val merged = q.merge(newer.getValue("BTCUSDT"))
        assertNull(merged.rate)
        assertEquals(q.trade, merged.trade)
        assertEquals(97.0, merged.mark)
    }

    @Test fun symbolAndTimeframeAreBothRequiredForAnExactMatch() {
        val tabs = PairTabs()
        val initial = tabs.page
        val alternate = Instrument("BTCUSDT", 5)
        val count = tabs.rows.size
        initial.chart.state.add(Drawing(Tool.HORIZONTAL, Anchor(0, 100.0)))
        initial.chart.state.editStudies(initial.chart.controls) { add("RSI") }
        tabs.pin(alternate, false)
        val other = tabs.page
        assertNotSame(initial, other)
        assertTrue(other.chart.controls.studies.isEmpty())
        assertFalse(other.chart.state.canUndo)
        tabs.pin(alternate, false)
        assertEquals(count + 1, tabs.rows.size)
        tabs.frame(15, false)
        assertSame(initial, tabs.page)
        assertEquals(1, tabs.page.chart.state.drawings.size)
        assertEquals("RSI", tabs.page.chart.controls.studies.single().id)
        tabs.close(initial.instrument, false)
        assertNotEquals(initial.instrument, tabs.active)
        tabs.reopen(false)
        assertSame(initial, tabs.page)
        tabs.page.chart.state.undo()
        assertTrue(tabs.page.chart.controls.studies.isEmpty())
        for (row in tabs.rows.toList()) tabs.close(row, true)
        assertEquals(1, tabs.rows.size)
        assertEquals(tabs.active, tabs.rows.single())
    }

    @Test fun fiftyTabsShareAListAndUseIndependentHistories() {
        val tabs = PairTabs()
        for (i in 1..50) {
            tabs.pin(Instrument("TOKEN${i}USDC", 15), false)
            tabs.page.chart.state.add(Drawing(Tool.VERTICAL, Anchor(i, 1.0)))
        }
        assertEquals(54, tabs.rows.size)
        for (i in 50 downTo 1) {
            tabs.pin(Instrument("TOKEN${i}USDC", 15), false)
            assertEquals(i, tabs.page.chart.state.drawings.single().start.bar)
            assertEquals("USDC", tabs.page.chart.controls.options.quote)
        }
    }

    @Test fun searchValidatesTheCatalogueAndSupportsManualFallback() {
        val market = setOf("BNBUSDT", "BTCUSDT", "BTCUSDC", "WBTCUSDC")
        assertEquals("BTCUSDT", matchingPairs("btc", "", market, emptyList()).first())
        assertEquals(listOf("BTCUSDC", "WBTCUSDC"), matchingPairs("btc", "USDC", market, emptyList()))
        assertTrue(matchingPairs("NEWUSDT", "", market, emptyList()).isEmpty())
        assertEquals(listOf("NEWUSDT"), matchingPairs("NEWUSDT", "", emptySet(), emptyList()))
        assertFalse("NEW" in matchingPairs("NEW", "", emptySet(), emptyList()))
        assertFails { PairLayout(listOf(Instrument("ETHUSDC", 5))) }
        assertFails { Instrument("USD", 4) }
    }
}
