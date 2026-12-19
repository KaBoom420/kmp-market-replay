package io.github.kaboom420.replay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.abs

internal actual fun memoryBudget(): Long = Runtime.getRuntime().maxMemory()

private val formats = object : ThreadLocal<Array<DecimalFormat>>() {
    override fun initialValue(): Array<DecimalFormat> = Array(11) { digits ->
        DecimalFormat("#,##0" + if (digits > 0) "." + "0".repeat(digits) else "",
            DecimalFormatSymbols.getInstance(Locale.US))
    }
}
internal actual fun number(x: Double, decimals: Int): String {
    if (x != 0.0 && abs(x) < 1e-8 && decimals > 0) return "%.2e".format(Locale.ROOT, x)
    return requireNotNull(formats.get())[decimals.coerceIn(0, 10)].format(x)
}

internal actual suspend fun readMember(zip: ByteArray, name: String, limit: Int): ByteArray {
    return ZipInputStream(ByteArrayInputStream(zip)).use { input ->
        require(input.nextEntry?.name == name) { "Wrong CSV in $name" }
        val bytes = ByteArrayOutputStream(minOf(limit, zip.size * 5))
        val buffer = ByteArray(16384)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= limit) { "Unexpected ZIP content in $name" }
            bytes.write(buffer, 0, count)
        }
        require(bytes.size() > 0 && input.nextEntry == null) { "Unexpected ZIP content in $name" }
        bytes.toByteArray()
    }
}
