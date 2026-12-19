package io.github.kaboom420.replay

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.kaboom420.chart.Anchor
import io.github.kaboom420.chart.Drawing
import io.github.kaboom420.chart.Tool
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.ui.*
import kotlinx.coroutines.*
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import okio.Path.Companion.toPath
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalComposeUiApi::class)
class ScreenTest {
    @Test fun desktop() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val cache = System.getenv("REPLAY_CHECK_ARCHIVE")
        val market = if (cache == null) Market.sample() else
            Archive(cache.toPath()).open(PeriodSpec.months(n = 1, end = YearMonth(2026, 12)), 15, includeFunding = true)
        val r = Engine.run(market, Request(Examples.average.code, Costs(tickSize = if (cache != null) 0.1 else 0.01,
            funding = cache != null)))
        val d = Desk(scope)
        d.costs = r.costs
        d.publish(DisplayRun(r), true)
        try {
            for ((width, height) in listOf(1500 to 900, 1280 to 760, 1024 to 710, 390 to 844, 320 to 675, 800 to 392)) {
                val scene = ImageComposeScene(width, height, density = Density(1f), coroutineContext = scope.coroutineContext) {
                    AppContent(d)
                }
                try {
                    fun save(name: String) {
                        val target = File("build/screens/$name.png")
                        target.parentFile.mkdirs()
                        scene.render().use { image ->
                            image.encodeToData(EncodedImageFormat.PNG)?.use { data -> target.writeBytes(data.bytes) }
                        }
                        assertTrue(target.length() > 5_000)
                    }
                    scene.render().close()
                    delay(30.milliseconds)
                    save("desktop-$width")
                    if (width in listOf(1500, 390, 320)) {
                        val left = r.until - if (width == 1500) 58 else 35
                        val right = r.until - if (width == 1500) 18 else 13
                        d.chart.add(Drawing(Tool.MEASURE, Anchor(left, market.bars.close(left)),
                            Anchor(right, market.bars.close(right))))
                        d.chart.selectDrawing(0)
                        scene.render().close()
                        save("measure-$width")
                        d.chart.replaceDrawings(emptyList())
                        d.chart.clearHistory()
                    }
                    if (width == 1280 || width == 390) {
                        d.drawer = Drawer.ASSISTANT
                        scene.render().close()
                        save("assistant-$width")
                        d.drawer = if (width == 390) null else Drawer.STRATEGY
                        val round = BlindRound.create(r, seed = width)
                        d.round = round
                        d.workspace = Workspace.CHALLENGE
                        d.roundSide = Pick.LONG
                        scene.render().close()
                        save("game-$width")
                        d.lock = round.commit(Pick.LONG, null)
                        d.outcome = round.reveal()
                        d.roundState.fit(requireNotNull(d.outcome).path.size)
                        scene.render().close()
                        save("reveal-$width")
                        d.workspace = Workspace.REPLAY
                        d.round = null
                        d.lock = null
                        d.outcome = null
                        d.roundSide = null
                    }
                    if (width == 390) {
                        d.drawer = Drawer.STRATEGY
                        scene.render().close()
                        save("mobile-editor")
                        d.drawer = null
                        d.modal = Modal.HISTORY
                        scene.render().close()
                        save("mobile-history")
                        d.modal = null
                    }
                    if (width == 1500) {
                        d.editor = Editor.INPUTS
                        d.shelf = Shelf.TRADES
                        scene.render().close()
                        save("inputs")
                        val item = r.deals.lastOrNull { it.closed && it.reason == ExitReason.STOP && it.trade.stop != null }
                        if (item != null) {
                            val position = item.trade
                            d.select(position, focus = true)
                            d.chart.focus(position.entry.bar, 78.0)
                            scene.render().close()
                            save("decision-popup")
                            d.explore(position)
                            scene.render().close()
                            save("explain")
                            val loss = requireNotNull(position.stop)
                            d.move(position, position.entry.price + 2.0 * (loss - position.entry.price))
                            withTimeout(10_000) {
                                while (d.busy != null) delay(10.milliseconds)
                            }
                            assertTrue(d.branch != null)
                            scene.render().close()
                            save("stop-comparison")
                            d.resetBranch()
                            d.drawer = Drawer.STRATEGY
                            d.chart.follow()
                            d.selected = null
                        }
                        d.editor = Editor.CODE
                        d.shelf = Shelf.OVERVIEW
                    }
                } finally {
                    scene.close()
                }
            }
        } finally {
            scope.cancel()
        }
    }
}
