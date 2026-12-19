package io.github.kaboom420.replay

import kotlinx.cinterop.ExperimentalForeignApi
import okio.Buffer
import okio.Inflater
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.inflate
import okio.use
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDomainMask

internal actual suspend fun copyText(value: String) {
    platform.UIKit.UIPasteboard.generalPasteboard.string = value
}

internal actual val platformName: String get() = "iOS"

@OptIn(ExperimentalForeignApi::class)
private fun directory(kind: ULong): Path {
    val url = NSFileManager.defaultManager.URLForDirectory(kind, NSUserDomainMask, null, true, null)
    return requireNotNull(url?.path).toPath()
}

internal actual fun hostRoot(): Path = directory(NSApplicationSupportDirectory) / "MarketReplay"

internal actual fun memoryBudget(): Long =
    (NSProcessInfo.processInfo.physicalMemory.toLong() / 6).coerceIn(192L shl 20, 850L shl 20)

internal actual suspend fun saveReport(file: Path, bytes: ByteArray) {
    Storage.save(directory(NSDocumentDirectory) / file.name, bytes)
}

internal actual suspend fun inflateRaw(input: ByteArray, size: Int): ByteArray =
    Buffer().write(input).inflate(Inflater(true)).buffer().use {
        val data = it.readByteArray(size.toLong())
        require(it.exhausted()) { "Oversized compressed CSV" }
        data
    }
