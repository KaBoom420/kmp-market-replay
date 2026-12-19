package io.github.kaboom420.replay

/** Read a bounded single CSV. Do not follow paths or materialize arbitrary archive members. */
internal actual suspend fun readMember(zip: ByteArray, name: String, limit: Int): ByteArray {
    fun u16(p: Int): Int {
        require(p >= 0 && p <= zip.size - 2) { "Short ZIP metadata" }
        return (zip[p].toInt() and 255) or ((zip[p + 1].toInt() and 255) shl 8)
    }
    fun u32(p: Int) = u16(p) or (u16(p + 2) shl 16)
    val end = (zip.size - 22 downTo maxOf(0, zip.size - 65557)).firstOrNull {
        u32(it) == 0x06054b50 && it + 22 + u16(it + 20) == zip.size
    } ?: error("No ZIP directory in $name")
    require(u32(end + 4) == 0 && u16(end + 8) == 1 && u16(end + 10) == 1) { "Expected one ZIP member" }
    val off = u32(end + 16)
    require(off in 30..end - 46 && u32(off) == 0x02014b50 && u32(end + 12) == end - off)
    require(u32(off + 42) == 0 && u32(0) == 0x04034b50 && u16(6) and 1 == 0 && u16(6) == u16(off + 8))
    val method = u16(off + 10)
    require(u16(8) == method && method in listOf(0, 8))
    val uncompressed = u32(off + 24)
    val compressed = u32(off + 20)
    val start = 30 + u16(26) + u16(28)
    require(uncompressed in 1..limit && compressed in 1..off - start)
    require(46 + u16(off + 28) + u16(off + 30) + u16(off + 32) == end - off)
    require(zip.decodeToString(30, 30 + u16(26), true) == name &&
        zip.decodeToString(off + 46, off + 46 + u16(off + 28), true) == name) { "Wrong CSV in $name" }
    val payload = zip.copyOfRange(start, start + compressed)
    val result = if (method == 0) payload else inflateRaw(payload, uncompressed)
    require(result.size == uncompressed && crc32(result) == u32(off + 16)) { "Damaged CSV in $name" }
    return result
}
internal expect suspend fun inflateRaw(input: ByteArray, size: Int): ByteArray
