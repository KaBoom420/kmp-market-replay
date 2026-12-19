package io.github.kaboom420.replay

import io.github.kaboom420.binance.BinanceClient
import io.github.kaboom420.binance.Interval
import io.github.kaboom420.binance.Symbol
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Path
import okio.IOException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

private const val ZIP_CAP = 10 * 1024 * 1024
private const val CSV_CAP = 18 * 1024 * 1024
private val digestRegex = Regex("[0-9a-f]{64}")

/** One checksum-verified transfer unit from the [public archive](https://github.com/binance/binance-public-data). */
internal data class Chunk(val symbol: String, val date: String, val mark: Boolean = false) {
    private val frequency = if (date.length == 7) "monthly" else "daily"
    private val step = if (mark) "1h" else "1m"
    private val kind = if (mark) "markPriceKlines" else "klines"
    val name = "$symbol-$step-$date"
    val remote = "$frequency/$kind/$symbol/$step/$name.zip"
    fun local(root: Path): Path = root.resolve("$frequency/$symbol/$step/$name.zip")
    fun present(root: Path): Boolean = Storage.exists(local(root)) && Storage.exists(checksum(local(root)))
    fun checksum(zip: Path): Path = requireNotNull(zip.parent) / "${zip.name}.CHECKSUM"

    fun digest(text: String): String {
        val expected = text.trim().split(Regex("\\s+"))
        require(expected.size == 2 && expected[0].matches(digestRegex) && expected[1] == "$name.zip") {
            "Invalid checksum manifest for $name"
        }
        return expected[0]
    }

    /** Parse the verified bytes themselves. No ZIP member is ever extracted as a file. */
    suspend fun append(
        raw: ByteArray, start: Long, until: Long, out: Bars.Builder, check: () -> Unit,
    ) {
        val csv = readMember(raw, "$name.csv", CSV_CAP)
        var prev = Long.MIN_VALUE
        val lines = csv.decodeToString(throwOnInvalidSequence = true).trimEnd('\r', '\n').lineSequence()
        lines.forEachIndexed { index, row ->
            if (index % 2048 == 0) check()
            if (index == 0 && row.startsWith("open_time,")) return@forEachIndexed
            require(row.length in 18..512) { "Invalid row in $name" }
            val v = row.split(',', limit = 13)
            require(v.size == 12) { "Expected 12 columns in $name" }
            val at = v[0].toLong()
            require(at > prev && at % MINUTE == 0L && v[6].toLong() == at + MINUTE - 1) {
                "Invalid minute in $name at line ${index + 1}"
            }
            prev = at
            if (at in start until until) {
                val turnover = v[7].toDouble()
                val bought = v[9].toDouble()
                require(turnover.isFinite() && bought.isFinite()) { "Invalid volume in $name" }
                out.append(at, v[1].toDouble(), v[2].toDouble(), v[3].toDouble(), v[4].toDouble(),
                    v[5].toDouble(), turnover, bought)
            }
        }
    }
}

/** Cache-only opens never perform network I/O, including on a failed checksum. */
class Archive(
    val root: Path = Storage.cache,
    private val fetch: suspend (String, Int) -> ByteArray = ::download,
) {
    private val connections = Semaphore(3)
    private val readers = Semaphore(if (browser) 1 else 3)

    internal fun plan(spec: PeriodSpec): List<Chunk> = buildList {
        val current = currentMonth()
        var day = spec.start
        while (day < spec.until) {
            val month = day.yearMonth
            val chunk = Chunk(spec.symbol, month.toString())
            val end = minOf(month.plusMonths(1).firstDay, spec.until)
            val dailyReady = generateSequence(day) { it.plusDays(1) }.takeWhile { it < end }
                .all { Chunk(spec.symbol, it.toString()).present(root) }
            if (chunk.present(root) || month < current && !dailyReady) {
                add(chunk)
                day = end
            } else {
                while (day < end) {
                    add(Chunk(spec.symbol, day.toString()))
                    day = day.plusDays(1)
                }
            }
        }
    }

    fun cached(spec: PeriodSpec): Boolean = plan(spec).all { it.present(root) }
    fun months(symbol: String): List<YearMonth> {
        require(symbolPattern.matches(symbol))
        val dir = root.resolve("monthly/$symbol/1m")
        return Storage.list(dir).map { it.name }.filter { it.startsWith("$symbol-1m-") && it.endsWith(".zip") }
                .map { it.removePrefix("$symbol-1m-").removeSuffix(".zip") }
                .filter { runCatching { YearMonth.parse(it) }.isSuccess && Chunk(symbol, it).present(root) }
                .map { YearMonth.parse(it) }.sorted()
    }

    private suspend fun acquire(chunk: Chunk, online: Boolean): String {
        val zip = chunk.local(root)
        val check = chunk.checksum(zip)
        if (chunk.present(root)) {
            val usable = try {
                readers.withPermit {
                    chunk.digest(Storage.readText(check, 512)).takeIf { it == sha256(Storage.binary(zip, ZIP_CAP)) }
                }
            } catch (e: IllegalArgumentException) {
                if (!online) throw e
                null
            }
            if (usable != null) return usable
            require(online) { "Checksum mismatch in ${chunk.name}. Download the month again." }
        }
        require(online) { "${chunk.name} is not cached. Download it from History first." }
        return connections.withPermit {
            for (attempt in 0..2) {
                currentCoroutineContext().ensureActive()
                try {
                    val manifest = fetch(chunk.remote + ".CHECKSUM", 512)
                    val expected = chunk.digest(manifest.decodeToString())
                    val payload = fetch(chunk.remote, ZIP_CAP)
                    require(sha256(payload) == expected) { "Checksum mismatch in ${chunk.name}" }
                    Storage.saveBinary(zip, payload)
                    Storage.save(check, manifest)
                    return@withPermit expected
                } catch (e: IOException) {
                    if (e is NotPublished || attempt >= 2) throw e
                    delay(450L * (attempt + 1))
                }
            }
            error("Download failed")
        }
    }

    /** Prefer verified monthly archives. Recent months can lag behind the daily export. */
    private suspend fun acquireOrDaily(chunk: Chunk, spec: PeriodSpec, online: Boolean): List<Pair<Chunk, String>> {
        try {
            return listOf(chunk to acquire(chunk, online))
        } catch (e: NotPublished) {
            if (chunk.date.length != 7 || YearMonth.parse(chunk.date) != currentMonth().minusMonths(1)) {
                throw e
            }
            val month = YearMonth.parse(chunk.date)
            var day = maxOf(month.firstDay, spec.start)
            return buildList {
                while (day <= month.lastDay && day < spec.until) {
                    val part = Chunk(spec.symbol, day.toString())
                    add(part to acquire(part, online))
                    day = day.plusDays(1)
                }
            }
        }
    }

    suspend fun open(
        spec: PeriodSpec, minutes: Int, online: Boolean = false, includeFunding: Boolean = false,
        progress: (String) -> Unit = {},
    ): Market = withContext(fileDispatcher) {
        require(spec.until <= todayUtc()) { "Archive ranges end at a completed UTC day" }
        require(minutes in intervals)
        val context = currentCoroutineContext()
        val out = Bars.Builder(spec.start.millis(), 1, spec.minutes)
        val plan = plan(spec)
        val lock = Mutex()
        var done = 0
        val chunks = coroutineScope {
            plan.map { chunk ->
                async {
                    acquireOrDaily(chunk, spec, online).also {
                        lock.withLock { progress("Verified ${++done} / ${plan.size} · ${chunk.date}") }
                    }
                }
            }.awaitAll().flatten()
        }
        for ((chunk, sha) in chunks) {
            yield()
            context.ensureActive()
            progress("Reading ${chunk.name}")
            val raw = Storage.binary(chunk.local(root), ZIP_CAP)
            require(sha256(raw) == sha) { "Archive changed while reading ${chunk.name}" }
            chunk.append(raw, spec.start.millis(), spec.until.millis(), out) { context.ensureActive() }
        }
        val funding = if (includeFunding) {
            progress("Checking funding history")
            markEstimates(spec, funding(spec, online), online, progress)
        } else emptyList()
        progress("Aggregating ${intervalName(minutes)} bars")
        val market = Market(spec.symbol, out.finish(), origin = Origin.ARCHIVE,
            funding = funding, hashes = chunks.map { it.second })
        market.frame(minutes) { context.ensureActive() }
    }

    /**
     * Early funding records have no markPrice. Use only the opening observation of the
     * matching UTC hour from the separate mark-price feed, never a future hourly close.
     * Keep an explicit estimate flag even when the exact hour is present.
     */
    private suspend fun markEstimates(
        spec: PeriodSpec, events: List<Funding>, online: Boolean, progress: (String) -> Unit,
    ): List<Funding> {
        val missing = events.filter { it.mark == null && it.boundary % 3_600_000L == 0L }
        if (missing.isEmpty()) return events
        val prices = mutableMapOf<Long, Double>()
        val months = missing.map { it.boundary.utcDay().yearMonth }.distinct()
        suspend fun collect(date: String) {
            currentCoroutineContext().ensureActive()
            progress("Checking mark prices · $date")
            val chunk = Chunk(spec.symbol, date, mark = true)
            if (!online && !chunk.present(root)) return
            val hash = try {
                acquire(chunk, online)
            } catch (_: NotPublished) {
                return
            }
            val raw = Storage.binary(chunk.local(root), ZIP_CAP)
            require(sha256(raw) == hash) { "Mark archive changed while reading" }
            val csv = readMember(raw, "${chunk.name}.csv", 1_000_000)
            val rows = csv.decodeToString(throwOnInvalidSequence = true).trimEnd('\r', '\n').lineSequence()
            rows.forEachIndexed { index, row ->
                if (index == 0 && row.startsWith("open_time,")) return@forEachIndexed
                val v = row.split(',', limit = 13)
                require(v.size == 12)
                val at = v[0].toLong()
                val price = v[1].toDouble()
                require(at % 3_600_000L == 0L && price > 0 && price.isFinite() &&
                    at.utcDay().toString().startsWith(date))
                if (at !in prices) prices[at] = price
            }
        }
        for (month in months) collect(month.toString())
        // A monthly file can pass the exchange checksum yet still miss an entire UTC day.
        val days = missing.filterNot { prices.containsKey(it.boundary) }.map { it.boundary.utcDay() }.distinct()
        for (day in days) collect(day.toString())
        return events.map { if (it.mark == null) it.copy(mark = prices[it.boundary], estimated = true) else it }
    }

    private fun fundingFile(spec: PeriodSpec) = root.resolve("funding/${spec.key}.csv")
    private fun fundingSource(spec: PeriodSpec): Path? {
        val exact = fundingFile(spec)
        if (Storage.exists(exact)) return exact
        val directory = exact.parent ?: return null
        return Storage.list(directory).filter { file ->
                val name = file.name
                val prefix = "${spec.symbol}-"
                if (!name.startsWith(prefix) || !name.endsWith(".csv")) return@filter false
                val range = name.removePrefix(prefix).removeSuffix(".csv")
                if (range.length != 21 || range[10] != '-') return@filter false
                runCatching { LocalDate.parse(range.take(10)) <= spec.start &&
                    LocalDate.parse(range.takeLast(10)) >= spec.until }.getOrDefault(false)
            }.minByOrNull { it.name }
    }

    fun hasFunding(spec: PeriodSpec): Boolean = fundingSource(spec) != null
    private fun validateFunding(spec: PeriodSpec, events: List<Funding>) {
        val start = spec.start.millis()
        val until = spec.until.millis()
        require(events.isNotEmpty() && events.first().at in start until start + DAY &&
            events.last().at in (until - DAY) until until &&
            events.zipWithNext().all { (a, b) -> b.at - a.at in 1L..DAY }) {
            "Funding data does not cover the requested period. Run without funding or shorten the range."
        }
    }

    private suspend fun funding(spec: PeriodSpec, online: Boolean): List<Funding> {
        val file = fundingSource(spec) ?: fundingFile(spec)
        if (Storage.exists(file)) {
            val lines = Storage.binary(file, 8_000_000).decodeToString(throwOnInvalidSequence = true).lineSequence().filter(String::isNotBlank).toList()
            require(lines.size >= 2 && lines.first() == sha256(lines.drop(1).joinToString("\n"))) {
                "Funding file failed its integrity check"
            }
            return lines.drop(1).map { line ->
                val row = line.split(',')
                require(row.size == 3)
                Funding(row[0].toLong(), row[1].toDouble(), row[2].takeIf(String::isNotEmpty)?.toDouble())
            }.filter { it.at in spec.start.millis() until spec.until.millis() }.also { validateFunding(spec, it) }
        }
        require(online) { "Funding for this period is not cached" }
        val client = BinanceClient()
        val events = mutableListOf<Funding>()
        val until = spec.until.millis()
        try {
            var next = spec.start.millis()
            while (next < until) {
                val page = client.usdFutures.market.fundingRates(Symbol(spec.symbol), limit = 1000,
                    startTime = next, endTime = until - 1).data
                if (page.isEmpty()) break
                for (event in page) {
                    require(event.fundingTime in next until until) { "Funding outside requested interval" }
                    val mark = event.markPrice?.takeIf { it.isNotBlank() }?.toDouble()?.takeUnless { it == 0.0 }
                    events += Funding(event.fundingTime, event.fundingRate.text.toDouble(), mark)
                    next = event.fundingTime + 1
                }
                if (page.size < 1000) break
                delay(160)
            }
        } finally {
            client.close()
        }
        validateFunding(spec, events)
        val csv = events.joinToString("\n") { "${it.at},${it.rate},${it.mark ?: ""}" }
        Storage.saveBinary(file, "${sha256(csv)}\n$csv\n".encodeToByteArray())
        return events
    }

    /** Read completed candles only from the public, unauthenticated USD-M endpoint. */
    suspend fun snapshot(symbol: String, minutes: Int, limit: Int = 499): Market {
        require(symbolPattern.matches(symbol) && limit in 2..1499 && minutes in intervals)
        val interval = Interval.entries.firstOrNull { it.wire == intervalName(minutes).lowercase() }
            ?: error("No REST interval for $minutes minutes")
        val client = BinanceClient()
        try {
            val complete = nowMs() / (minutes * MINUTE) * (minutes * MINUTE)
            val data = client.usdFutures.market.candles(Symbol(symbol), interval, limit, endTime = complete - 1).data
                .filter { it.closeTime < complete }
            require(data.isNotEmpty()) { "No candles returned" }
            val builder = Bars.Builder(data.first().openTime, minutes, data.size)
            for (c in data) builder.append(c.openTime, c.open.text.toDouble(), c.high.text.toDouble(),
                c.low.text.toDouble(), c.close.text.toDouble(), c.volume.text.toDouble(),
                c.turnover.text.toDouble(), c.takerBuyVolume.text.toDouble())
            return Market(symbol, builder.finish(), origin = Origin.REST)
        } finally {
            client.close()
        }
    }
}
