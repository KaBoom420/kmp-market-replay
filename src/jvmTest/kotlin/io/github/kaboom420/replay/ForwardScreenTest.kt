package io.github.kaboom420.replay

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.engine.Engine
import io.github.kaboom420.replay.engine.Request
import io.github.kaboom420.replay.paper.*
import io.github.kaboom420.replay.ui.*
import kotlinx.coroutines.*
import kotlinx.datetime.YearMonth
import okio.Path.Companion.toPath
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class ForwardScreenTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun forward() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val cache = System.getenv("REPLAY_CHECK_ARCHIVE")
        val dir = folder.root.path.toPath()
        val station = Station(scope, root = dir)
        val empty = Desk(scope, station = Station(scope, root = dir / "empty"))
        val d = Desk(scope, station = station)
        val script = Examples.average.code
        val path = Library.save("EMA cross · ATR exits", script, costs = Costs(tickSize = 0.1))
        val revision = Revision.read(path)
        d.recentScript = path.name
        try {
            for ((symbol, timeframe) in listOf("BTCUSDT" to 15, "ETHUSDT" to 5, "SOLUSDT" to 15, "BTCUSDT" to 30)) {
                val m = if (cache == null) Market.sample(minutes = timeframe) else
                    Archive(cache.toPath()).open(PeriodSpec.months(symbol, 1, YearMonth(2026, 12)), timeframe)
                if (d.result == null) {
                    val display = DisplayRun(Engine.run(m, Request(script, revision.preset.costs)))
                    d.publish(display, true)
                    empty.publish(display, true)
                }
                val plan = revision.account(Instrument(symbol, timeframe), 1000.0)
                val j = Journal.create(plan, dir)
                val events = buildList {
                    val start = m.bars.size - 912
                    for (i in start until m.bars.size) {
                        val row = m.bars[i]
                        if (i - start < 300) add(j.paper.history(row, true))
                        else add(j.paper.tick(row, true, row.time + m.bars.step - 1)!!)
                    }
                    add(j.paper.freeze()!!)
                }
                j.commit(events)
                if (d.selectedAccount == null) d.selectedAccount = plan.id
            }
            station.load()
            empty.openStation()
            d.openStation()
            for ((w, h) in listOf(1280 to 760, 390 to 844, 330 to 705, 812 to 376)) {
                suspend fun capture(ui: Desk, suffix: String) {
                    val scene = ImageComposeScene(w, h, density = Density(1f), coroutineContext = scope.coroutineContext) {
                        AppContent(ui)
                    }
                    try {
                        repeat(3) { scene.render().close(); delay(16) }
                        val target = File("build/screens/forward-$suffix-$w.png")
                        target.parentFile.mkdirs()
                        scene.render().use { image ->
                            image.encodeToData(EncodedImageFormat.PNG)?.use { data -> target.writeBytes(data.bytes) }
                        }
                        assertTrue(target.length() > 5_000)
                    } finally { scene.close() }
                }
                d.paperAccounts = false
                capture(d, "paused")
                if (w == 390) {
                    d.paperAccounts = true
                    capture(d, "all")
                    d.paperAccounts = false
                }
                if (w == 1280 || w == 390) {
                    capture(empty, "welcome")
                    d.modal = Modal.START
                    capture(d, "setup")
                    d.modal = Modal.ACCOUNT
                    capture(d, "info")
                    d.modal = null
                }
            }
        } finally {
            scope.cancel()
            Storage.delete(path)
            Storage.delete(Revision.parameters(path))
        }
    }
}
