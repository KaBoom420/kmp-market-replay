package io.github.kaboom420.replay

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import okio.Path
import org.kotlincrypto.hash.sha2.SHA256
import kotlin.time.Clock

/** Version exposed by the UI, downloads, documentation links and MCP handshake. */
internal const val APP_VERSION = "0.3.0"

/** Small platform seams. No pricing, signal or order rule lives in a platform implementation. */
internal expect val fileDispatcher: CoroutineDispatcher
internal expect fun memoryBudget(): Long
internal expect fun hostRoot(): Path
internal expect fun hostFiles(): Store
internal expect val platformName: String
internal expect suspend fun copyText(value: String)
internal expect fun number(x: Double, decimals: Int): String
internal expect suspend fun readMember(zip: ByteArray, name: String, limit: Int): ByteArray

internal val desktop get() = platformName == "Desktop"
internal val browser get() = platformName == "Browser"

fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
fun todayUtc(): LocalDate = nowMs().utcDay()
internal val LocalDate.yearMonth: YearMonth get() = YearMonth(year, month)
fun currentMonth(): YearMonth = todayUtc().yearMonth
fun LocalDate.plusDays(n: Int): LocalDate = plus(n, DateTimeUnit.DAY)
fun LocalDate.minusDays(n: Int): LocalDate = minus(n, DateTimeUnit.DAY)
fun LocalDate.minusMonths(n: Int): LocalDate = minus(n, DateTimeUnit.MONTH)
fun YearMonth.plusMonths(n: Int): YearMonth = plus(n, DateTimeUnit.MONTH)
fun YearMonth.minusMonths(n: Int): YearMonth = minus(n, DateTimeUnit.MONTH)

fun sha256(bytes: ByteArray): String = SHA256().digest(bytes).toHexString()
fun sha256(text: String): String = sha256(text.encodeToByteArray())

/**
 * Cache blobs can be large and are always asynchronous. All text is UTF-8.
 * [create] refuses to overwrite a strategy or a blind decision.
 */
internal interface Store {
    fun exists(path: Path): Boolean
    fun list(directory: Path): List<Path>
    fun read(file: Path, limit: Int): ByteArray
    fun write(file: Path, bytes: ByteArray)
    fun create(file: Path, bytes: ByteArray): Boolean
    fun delete(file: Path)
    suspend fun blob(file: Path, limit: Int): ByteArray = read(file, limit)
    suspend fun putBlob(file: Path, bytes: ByteArray) = write(file, bytes)
}

/** All strategy revisions, paper accounts and cached data belong to this installation. */
object Storage {
    val root: Path by lazy { hostRoot() }
    val cache: Path get() = root / "cache"
    private val files by lazy { hostFiles() }

    fun exists(file: Path) = files.exists(file)
    fun list(directory: Path) = files.list(directory)
    fun read(file: Path, limit: Int) = files.read(file, limit)
    fun readText(file: Path, limit: Int) = read(file, limit).decodeToString(throwOnInvalidSequence = true)
    fun save(file: Path, bytes: ByteArray) = files.write(file, bytes)
    fun save(file: Path, text: String) = save(file, text.encodeToByteArray())
    fun create(file: Path, text: String) = files.create(file, text.encodeToByteArray())
    fun delete(file: Path) = files.delete(file)
    suspend fun binary(file: Path, limit: Int) = files.blob(file, limit)
    suspend fun saveBinary(file: Path, bytes: ByteArray) = files.putBlob(file, bytes)
}
