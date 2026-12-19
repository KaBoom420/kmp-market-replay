package io.github.kaboom420.replay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import kotlin.math.*

private val accents = listOf(0xFF6950CA, 0xFF3775BF, 0xFFB75688, 0xFFB4703D, 0xFF16897E, 0xFF526DA0)

/** Tiny, locally drawn asset badges. No network lookups for token art. */
@Composable
internal fun AssetBadge(symbol: String, n: Int = 24) {
    val asset = symbol.removeSuffix("USDT").removeSuffix("USDC")
    val tint = when (asset) {
        "BTC" -> Color(0xFFF7931A)
        "ETH" -> Color(0xFF607BE3)
        "SOL" -> Color(0xFF1F2639)
        "XRP" -> Color(0xFF384860)
        "BNB" -> Color(0xFFF1B624)
        "DOGE" -> Color(0xFFBE963D)
        "ADA" -> Color(0xFF365DC8)
        "LINK" -> Color(0xFF3454E4)
        "AVAX" -> Color(0xFFE54552)
        "LTC" -> Color(0xFF3774C2)
        "DEMO" -> violet
        else -> Color(accents[asset.hashCode().mod(accents.size)])
    }
    Box(Modifier.size(n.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
        when (asset) {
            "BTC" -> Glyph(Lucide.Bitcoin, Color.White, n * 4 / 5)
            "DOGE" -> T("Ð", color = Color.White, size = n * 3 / 5, weight = bold)
            "LTC" -> T("Ł", color = Color.White, size = n * 3 / 5, weight = bold)
            "DEMO" -> Glyph(Lucide.FlaskConical, onMint, n * 2 / 3)
            "ETH", "SOL", "BNB", "XRP", "LINK", "AVAX", "ADA" -> Canvas(Modifier.size(n.dp)) {
                scale(size.width / 32f, pivot = Offset.Zero) {
                    fun polygon(vararg p: Int): Path = Path().apply {
                        moveTo(p[0].toFloat(), p[1].toFloat())
                        for (i in 2 until p.size step 2) lineTo(p[i].toFloat(), p[i + 1].toFloat())
                        close()
                    }
                    val white = Color.White
                    when (asset) {
                        "ETH" -> {
                            drawPath(polygon(16, 3, 8, 16, 16, 20), white)
                            drawPath(polygon(16, 3, 24, 16, 16, 20), Color(0xFFA8BDFF))
                            drawPath(polygon(8, 16, 16, 12, 24, 16, 16, 20), tint.copy(alpha = 0.4f))
                            drawPath(polygon(8, 18, 16, 22, 16, 29), white)
                            drawPath(polygon(24, 18, 16, 22, 16, 29), Color(0xFFA8BDFF))
                        }
                        "SOL" -> {
                            val gradient = Brush.linearGradient(listOf(Color(0xFF15F5C4), Color(0xFF9C5CFD)),
                                start = Offset(17f, 6f), end = Offset(14f, 25f))
                            for (y in listOf(8, 20)) drawPath(polygon(9, y, 26, y, 22, y + 4, 5, y + 4), gradient)
                            drawPath(polygon(5, 14, 22, 14, 26, 18, 9, 18), gradient)
                        }
                        "BNB" -> {
                            drawPath(polygon(9, 12, 16, 5, 23, 12, 20, 15, 16, 11, 12, 15), white)
                            drawPath(polygon(9, 20, 16, 27, 23, 20, 20, 17, 16, 21, 12, 17), white)
                            for (x in listOf(7, 16, 25)) drawPath(polygon(x-3, 16, x, 13, x+3, 16, x, 19), white)
                        }
                        "XRP" -> for (way in listOf(-1f, 1f)) {
                            val y = 16f + way * 8f
                            val mid = 16f + way * 2f
                            val path = Path().apply {
                                moveTo(6f, y)
                                cubicTo(10f, y, 11f, mid, 16f, mid)
                                cubicTo(21f, mid, 22f, y, 26f, y)
                            }
                            drawPath(path, white, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
                        }
                        "LINK" -> drawPath(polygon(16, 6, 25, 11, 25, 21, 16, 26, 7, 21, 7, 11),
                            white, style = Stroke(3f))
                        "AVAX" -> {
                            drawPath(polygon(5, 23, 15, 6, 19, 13, 13, 23), white)
                            drawPath(polygon(16, 23, 21, 15, 26, 23), white)
                        }
                        "ADA" -> {
                            for (i in 0..5) {
                                val angle = i * PI / 3.0
                                for (r in listOf(5f, 10f)) {
                                    val a = angle + if (r > 5) PI / 6 else 0.0
                                    drawCircle(white, if (r > 5) 1.15f else 1.9f,
                                        Offset(16f + cos(a).toFloat() * r, 16f + sin(a).toFloat() * r))
                                }
                            }
                        }
                    }
                }
            }
            else -> T(asset.trimStart('0','1').ifEmpty { asset }.take(2), color = Color.White,
                size = max(8, n * 2 / 5), weight = bold)
        }
    }
}
