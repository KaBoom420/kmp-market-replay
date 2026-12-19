package io.github.kaboom420.replay

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.kaboom420.replay.paper.Instrument
import io.github.kaboom420.replay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.*

/** Render public quotes and candles only on an explicit network test run. */
@OptIn(ExperimentalComposeUiApi::class)
class PairScreenTest {
    @Test fun allMarketStreamSupportsFiftySymbols() = runBlocking {
        if (System.getenv("REPLAY_CHECK_NETWORK") != "1") return@runBlocking
        val keys = (watchlist + BinancePairs.contracts().map { it.symbol }).distinct().take(50).toSet()
        val latest = mutableMapOf<String, PairQuote>()
        withTimeout(42_000) {
            BinancePairs.observe(keys).first { batch ->
                assertTrue(keys.containsAll(batch.keys))
                for ((symbol, update) in batch) latest[symbol] = latest[symbol]?.merge(update) ?: update
                listOf("BTCUSDT", "ETHUSDT").all { latest[it]?.let { q -> q.trade != null && q.rate != null } == true }
            }
        }
        println("Received ${latest.size} of ${keys.size} card updates before both tickers were complete")
        assertTrue(latest.size >= 2)
    }

    @Test fun liveFeedAndCards() = runBlocking {
        if (System.getenv("REPLAY_CHECK_NETWORK") != "1") return@runBlocking
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val tabs = PairTabs(source = BinancePairs)
        val d = Desk(scope, pairs = tabs)
        try {
            for ((width, height) in listOf(1500 to 900, 390 to 844)) {
                val scene = ImageComposeScene(width, height, density = Density(1f), coroutineContext = scope.coroutineContext) {
                    AppContent(d)
                }
                try {
                    fun render(name: String) {
                        scene.render().close()
                        val target = File("build/screens/$name.png")
                        target.parentFile.mkdirs()
                        scene.render().use { image ->
                            image.encodeToData(EncodedImageFormat.PNG)?.use { data -> target.writeBytes(data.bytes) }
                        }
                    }
                    suspend fun ready() {
                        scene.render().close()
                        withTimeout(37_000) {
                            while (!tabs.page.fresh || tabs.contracts.isEmpty() || tabs.rows.any {
                                val q = tabs.quotes[it.symbol]
                                q?.mark == null || q.trade == null || q.rate == null || q.change == null
                            }) {
                                delay(180)
                                scene.render().close()
                            }
                        }
                    }
                    ready()
                    println("${tabs.contracts.size} perpetuals · ${tabs.quotes.size} complete cards")
                    assertTrue("BTCUSDC" in tabs.contracts)
                    assertTrue(tabs.page.history.size >= 499)
                    render("pairs-$width")
                    d.modal = Modal.ADD_PAIR
                    render("add-pair-$width")
                    d.modal = null
                    d.openPair(Instrument("ETHUSDT", 5))
                    ready()
                    assertEquals(5, tabs.rows.size)
                    assertEquals(4, tabs.quotes.size)
                    val history = tabs.page.history
                    assertEquals(5 * MINUTE, history[1].time - history[0].time)
                    render("pairs-eth-$width")
                    d.openPair(Instrument("BTCUSDT", 15))
                    assertTrue(tabs.page.history.size > 0)
                    assertNotSame(history, tabs.page.history)
                } finally {
                    scene.close()
                }
            }
        } finally {
            scope.cancel()
        }
    }
}
