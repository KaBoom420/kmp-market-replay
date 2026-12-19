package io.github.kaboom420.replay

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import kotlin.uuid.Uuid

internal actual val fileDispatcher: CoroutineDispatcher get() = Dispatchers.IO
internal actual fun hostFiles(): Store = DiskFiles

/** Atomic replace is confined to one directory. Never follow a final symlink on an import. */
private object DiskFiles : Store {
    private val fs get() = FileSystem.SYSTEM
    override fun exists(path: Path): Boolean = fs.metadataOrNull(path)?.isRegularFile == true

    override fun list(directory: Path): List<Path> =
        fs.listOrNull(directory).orEmpty().filter(::exists)
            .sortedByDescending { fs.metadataOrNull(it)?.lastModifiedAtMillis ?: 0L }

    override fun read(file: Path, limit: Int): ByteArray {
        val info = fs.metadataOrNull(file)
        require(info?.isRegularFile == true && info.symlinkTarget == null) { "Missing file ${file.name}" }
        val size = requireNotNull(info.size)
        require(size in 0..limit.toLong()) { "Oversized ${file.name}" }
        return fs.source(file).buffer().use {
            val result = it.readByteArray(size)
            require(it.exhausted()) { "File changed while reading ${file.name}" }
            result
        }
    }

    private fun parent(file: Path): Path = requireNotNull(file.parent).also { fs.createDirectories(it) }

    override fun write(file: Path, bytes: ByteArray) {
        val part = parent(file) / ".replay-${Uuid.random()}.part"
        try {
            fs.write(part, mustCreate = true) { write(bytes) }
            fs.atomicMove(part, file)
        } finally {
            fs.delete(part, mustExist = false)
        }
    }

    override fun create(file: Path, bytes: ByteArray): Boolean {
        parent(file)
        if (fs.exists(file)) return false
        val sink = try {
            fs.sink(file, mustCreate = true)
        } catch (e: Exception) {
            if (fs.exists(file)) return false else throw e
        }
        try {
            sink.buffer().use { it.write(bytes) }
        } catch (e: Exception) {
            fs.delete(file, mustExist = false)
            throw e
        }
        return true
    }

    override fun delete(file: Path) = fs.delete(file, mustExist = false)
}
