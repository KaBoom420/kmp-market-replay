package io.github.kaboom420.replay

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

/** Presentation only. The engine never parses a formatted price. */
internal actual fun number(x: Double, decimals: Int): String {
    val digits = decimals.coerceIn(0, 10)
    val raw = abs(x)
    val sign = if (x < 0) "-" else ""
    if (raw != 0.0 && (raw < 1e-8 && digits > 0 || raw > 1e17)) {
        val exponent = floor(log10(raw)).toInt().coerceIn(-308, 308)
        return sign + number(raw / 10.0.pow(exponent), 2) + "e" + exponent
    }
    val base = 10.0.pow(digits)
    val whole = floor(raw)
    val fraction = round((raw - whole) * base).toLong()
    val integer = whole.toLong() + if (fraction == base.toLong()) 1L else 0L
    val text = integer.toString()
    return buildString {
        append(sign)
        text.forEachIndexed { index, c ->
            if (index > 0 && (text.length - index) % 3 == 0) append(',')
            append(c)
        }
        if (digits > 0) {
            append('.')
            append((fraction % base.toLong()).toString().padStart(digits, '0'))
        }
    }
}
