package io.github.kaboom420.replay.paper

import okio.Path
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/** An operating-system lock disappears automatically after an unclean process exit. */
internal actual suspend fun claim(folder: Path): Lease {
    val channel = FileChannel.open((folder / "writer.lock").toFile().toPath(), CREATE, WRITE)
    try {
        val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
        requireNotNull(lock) { "Already running in another window" }
        return Lease { channel.close() }
    } catch (e: Exception) {
        channel.close()
        throw e
    }
}
