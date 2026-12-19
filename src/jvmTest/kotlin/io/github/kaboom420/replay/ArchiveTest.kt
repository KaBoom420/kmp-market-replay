package io.github.kaboom420.replay

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import okio.Path.Companion.toPath
import java.nio.file.Path
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.measureTime

class ArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val start = LocalDate(2024, 2, 1)
    private val day = PeriodSpec("BTCUSDT", start, start.plusDays(1))
    private fun zip(skip: Int = -1, duplicate: Int = -1, wrongFile: Boolean = false): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(if (wrongFile) "../x.csv" else "BTCUSDT-1m-2024-02.csv"))
            for (i in 0 until 1440) {
                val at = start.millis() + i * MINUTE
                if (i == skip) continue
                val row = "$at,${10 + i},${15 + i},${7 + i},${9 + i},2,${at + MINUTE - 1},30,80,1.2,12,0\n"
                zip.write(row.toByteArray())
                if (i == duplicate) zip.write(row.toByteArray())
            }
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }
    private fun stub(path: Path, bytes: ByteArray, hash: String = sha256(bytes)) = Archive(path.toString().toPath()) { name, _ ->
        if (name.endsWith(".CHECKSUM")) "$hash  BTCUSDT-1m-2024-02.zip\n".toByteArray() else bytes
    }

    @Test fun historySurvivesIntervalSwitchAndOfflineOpen() = runBlocking {
        val dir = folder.root.toPath()
        val repo = stub(dir, zip())
        val m = repo.open(day, 15, online = true)
        assertEquals(96, m.bars.size)
        assertEquals(10.0, m.bars.open(0))
        assertEquals(29.0, m.bars.high(0))
        assertEquals(7.0, m.bars.low(0))
        assertEquals(23.0, m.bars.close(0))
        assertEquals(30.0, m.bars.volume(0))
        assertEquals(450.0, m.bars.turnover(0))
        assertEquals(18.0, assertNotNull(m.bars.buys(0)), 1e-12)
        assertSame(m.source, m.frame(1).bars)
        val offline = Archive(dir.toString().toPath()) { _, _ -> error("No network permitted") }
        val replay = offline.open(day, 5)
        assertEquals(288, replay.bars.size)
        assertEquals(m.bars[5], replay.frame(15).bars[5])
        assertEquals(m.hashes, replay.hashes)
        assertEquals(listOf(YearMonth(2024, 2)), offline.months(day.symbol))
        val chunk = repo.plan(day).single()
        Files.write(Path.of(chunk.local(dir.toString().toPath()).toString()), zip(skip = 1))
        assertFailsWith<IllegalArgumentException> { offline.open(day, 1) }
        assertEquals(m.hashes, repo.open(day, 1, online = true).hashes)
    }

    @Test fun corruptGapDuplicateOrWrongMemberFailsClosed() = runBlocking {
        val root = folder.root.toPath()
        for (data in listOf(zip(42), zip(duplicate = 24), zip(wrongFile = true))) {
            val a = stub(folder.newFolder().toPath(), data)
            assertFailsWith<IllegalArgumentException> { a.open(day, 1, online = true) }
        }
        val a = stub(root, zip(), hash = "0".repeat(64))
        assertFailsWith<IllegalArgumentException> { a.open(day, 1, online = true) }
        assertTrue(!a.cached(day))
        assertFailsWith<IllegalArgumentException> { a.open(day, 1, online = false) }
        assertFailsWith<IllegalArgumentException> { day.copy(symbol = "../XUSDT") }
        Unit
    }

    @Test fun partialBucketsAreRemoved() {
        val src = Market.sample(days = 1, minutes = 1).source
        val partial = src.window(8, 131)
        val hourly = partial.aggregate(60)
        assertEquals(1, hourly.size)
        assertEquals(src.aggregate(60)[1], hourly[0])
    }

    @Test fun fourYearPublicHistory() = runBlocking {
        val dir = System.getenv("REPLAY_CHECK_ARCHIVE")
        assumeTrue(dir != null)
        val spec = PeriodSpec.months(end = YearMonth(2026, 12))
        val online = System.getenv("REPLAY_CHECK_NETWORK") == "1"
        val archive = Archive(dir.toPath())
        val inspect = File("build/reports/public-history.txt")
        inspect.parentFile.mkdirs()
        val ms = measureTime {
            val market = archive.open(spec, 15, online, includeFunding = online || archive.hasFunding(spec))
            assertEquals(48, market.hashes.size)
            assertEquals(2_103_840, market.source.size)
            assertEquals(140_256, market.bars.size)
            assertEquals(spec.start.millis(), market.bars.start)
            assertEquals(spec.until.millis(), market.bars.until)
            assertEquals(market.bars.size, market.bars.chart.size)
            assertEquals(market.source.size, market.source.chart.size)
            val snapshot = if (online) archive.snapshot("BTCUSDT", 15) else null
            if (online) {
                assertTrue(market.funding.size > 4000)
                assertTrue(market.funding.all { it.mark != null })
                assertEquals(17154.08910083, market.funding.first().mark)
                assertEquals(499, snapshot!!.bars.size)
            }
            inspect.writeText("archives=${market.hashes.size} minutes=${market.source.size} bars=${market.bars.size}" +
                " funding=${market.funding.size} estimates=${market.funding.count { it.estimated }} noMark=${market.funding.count { it.mark == null }}" +
                " first=${market.bars[0]} latest=${market.bars[market.bars.size - 1]}" +
                " snapshot=${snapshot?.bars?.size}\n")
        }
        inspect.appendText("time=$ms\n")
    }
}
