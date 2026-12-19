package io.github.kaboom420.replay

import okio.Buffer
import okio.Path

internal actual fun selectFile(title: String): Path? = null
internal actual fun showDirectory(directory: Path): Unit = error("Use the saved files list on this device.")

/** Standard ZIP CRC-32. The remote archive also requires a matching SHA-256 manifest. */
internal fun crc32(bytes: ByteArray): Int {
    var crc = -1
    for (byte in bytes) crc = (crc ushr 8) xor crcTable[(crc xor byte.toInt()) and 255]
    return crc.inv()
}

private val crcTable = IntArray(256) {
    var c = it
    repeat(8) { c = (c ushr 1) xor (if (c and 1 == 1) 0xedb88320.toInt() else 0) }
    c
}

/** Stored ZIP members keep exports portable and independent of a native compression library. */
internal fun makeBundle(export: Export, check: () -> Unit): ByteArray {
    val result = Buffer()
    val directory = Buffer()
    val max = minOf(memoryBudget() / 12, 40_000_000L)
    var count = 0
    export { name, emit ->
        check()
        val file = name.encodeToByteArray()
        val text = StringBuilder()
        val out = object : Appendable {
            private fun allow(n: Int) = require(text.length + n + result.size <= max) {
                "This report exceeds the mobile export budget. Shorten the range or omit equity."
            }
            override fun append(value: Char): Appendable = apply { allow(1); text.append(value) }
            override fun append(value: CharSequence?): Appendable = apply { allow(value?.length ?: 4); text.append(value) }
            override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Appendable = apply {
                allow(endIndex - startIndex)
                text.append(value, startIndex, endIndex)
            }
        }
        out.emit()
        val data = text.toString().encodeToByteArray()
        require(data.size + result.size <= max) { "Shorten this export or omit equity." }
        val crc = crc32(data)
        val offset = result.size.toInt()
        fun Buffer.fields() {
            writeShortLe(20)
            writeShortLe(0x800)
            writeShortLe(0)
            writeShortLe(0)
            writeShortLe(33)
            writeIntLe(crc)
            writeIntLe(data.size)
            writeIntLe(data.size)
            writeShortLe(file.size)
            writeShortLe(0)
        }
        result.writeIntLe(0x04034b50)
        result.fields()
        result.write(file)
        result.write(data)
        directory.writeIntLe(0x02014b50)
        directory.writeShortLe(20)
        directory.fields()
        directory.writeShortLe(0)
        directory.writeShortLe(0)
        directory.writeShortLe(0)
        directory.writeIntLe(0)
        directory.writeIntLe(offset)
        directory.write(file)
        count++
    }
    val start = result.size.toInt()
    val length = directory.size.toInt()
    result.writeAll(directory)
    result.writeIntLe(0x06054b50)
    result.writeIntLe(0)
    result.writeShortLe(count)
    result.writeShortLe(count)
    result.writeIntLe(length)
    result.writeIntLe(start)
    result.writeShortLe(0)
    return result.readByteArray()
}
internal actual suspend fun writeBundle(file: Path, export: Export, check: () -> Unit) {
    val bytes = makeBundle(export, check)
    saveReport(file, bytes)
}
internal expect suspend fun saveReport(file: Path, bytes: ByteArray)
