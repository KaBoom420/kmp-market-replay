package io.github.kaboom420.replay

import okio.Path.Companion.toPath
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories

internal actual fun hostRoot(): okio.Path = JvmStorage.root.toString().toPath()
internal actual val platformName: String get() = "Desktop"

/** A separate app directory keeps caches, strategies and preferences out of source control. */
internal object JvmStorage {
    private val home = Path.of(System.getProperty("user.home"))
    val root: Path = System.getenv("MARKET_REPLAY_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
        ?: when {
            System.getProperty("os.name").startsWith("Mac") -> home.resolve("Library/Application Support/MarketReplay")
            System.getProperty("os.name").startsWith("Windows") ->
                (System.getenv("LOCALAPPDATA")?.let(Path::of) ?: home.resolve("AppData/Local")).resolve("MarketReplay")
            else -> (System.getenv("XDG_DATA_HOME")?.let(Path::of) ?: home.resolve(".local/share")).resolve("market-replay")
        }
    val cache: Path = root.resolve("cache")

    fun directory(path: Path): Path {
        val create = !Files.exists(path, NOFOLLOW_LINKS)
        path.createDirectories()
        require(Files.isDirectory(path, NOFOLLOW_LINKS)) { "Expected a directory" }
        if (create && path.fileSystem.supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"))
        }
        return path
    }

    /** Replace a file only after validation. A failed transfer leaves the prior version intact. */
    fun save(file: Path, bytes: ByteArray) {
        val parent = directory(file.toAbsolutePath().parent)
        val part = Files.createTempFile(parent, ".replay-", ".part")
        try {
            Files.write(part, bytes)
            try {
                Files.move(part, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part, file, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(part)
        }
    }
    fun save(file: Path, text: String) = save(file, text.encodeToByteArray())

    fun read(file: Path, limit: Int): ByteArray {
        require(Files.isRegularFile(file, NOFOLLOW_LINKS)) { "Missing file ${file.fileName}" }
        val bytes = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(limit + 1) }
        require(bytes.size <= limit) { "Oversized ${file.fileName}" }
        return bytes
    }
    fun readText(file: Path, limit: Int) = read(file, limit).decodeToString(throwOnInvalidSequence = true)
}
