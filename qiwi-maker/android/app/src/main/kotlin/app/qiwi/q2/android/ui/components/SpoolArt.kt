package app.qiwi.q2.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp

/** Cores e proporções do carretel (puro, testado). */
object SpoolArtMath {
    /** Cor do filamento desconhecida → cinza neutro "sem informação". */
    const val UNKNOWN_FILAMENT: Long = 0xFF8A9096

    /** Escurece/clareia [argb] (fator −1..1), mantendo o alfa. */
    fun shade(argb: Long, factor: Float): Long {
        val f = factor.coerceIn(-1f, 1f)
        fun ch(shift: Int): Long {
            val v = ((argb shr shift) and 0xFF).toFloat()
            val out = if (f < 0) v * (1 + f) else v + (255 - v) * f
            return out.toInt().coerceIn(0, 255).toLong()
        }
        return (argb and 0xFF000000) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Luminância relativa aproximada (0..1), para escolher o contraste do brilho. */
    fun luminance(argb: Long): Float {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}

/**
 * Carretel de filamento em perspectiva 3/4: flange traseira, rolo de filamento com voltas e
 * sombreamento cilíndrico, flange dianteira translúcida mostrando o anel de filamento, e o cubo
 * central vazado. [filamentArgb] null = cor desconhecida (cinza, sem brilho colorido).
 * [fill] 0..1 = quanto de filamento resta (1 = cheio); o rolo encolhe em direção ao cubo.
 */
@Composable
fun SpoolArt(filamentArgb: Long?, modifier: Modifier = Modifier, fill: Float = 1f) {
    Canvas(modifier) { drawSpool(filamentArgb, fill.coerceIn(0.15f, 1f)) }
}

private fun DrawScope.drawSpool(filamentArgb: Long?, fill: Float) {
    val base = filamentArgb ?: SpoolArtMath.UNKNOWN_FILAMENT
    val filament = Color(base)
    val dark = Color(SpoolArtMath.shade(base, -0.45f))
    val light = Color(SpoolArtMath.shade(base, if (SpoolArtMath.luminance(base) > 0.75f) -0.08f else 0.35f))

    val w = size.width
    val h = size.height
    // Flange: elipse alta (vista de lado com leve giro). Profundidade = distância entre as flanges.
    val flangeRy = h * 0.47f
    val flangeRx = flangeRy * 0.42f
    val depth = w * 0.40f
    val cy = h / 2f
    val frontCx = w / 2f + depth / 2f
    val backCx = w / 2f - depth / 2f
    val hubRy = flangeRy * 0.36f
    val coreRy = hubRy * 1.12f
    val rollRy = coreRy + (flangeRy * 0.90f - coreRy) * fill
    val ratio = flangeRx / flangeRy

    fun oval(cx: Float, ry: Float) = Rect(Offset(cx - ry * ratio, cy - ry), Size(ry * ratio * 2, ry * 2))

    val flangeBase = Color(0xFF5E656C)
    val flangeLight = Color(0xFFA9B0B6)
    val flangeDark = Color(0xFF3C4247)

    // Sombra no chão
    drawOval(Color(0x33000000), topLeft = Offset(backCx - flangeRx, cy + flangeRy * 0.88f), size = Size(depth + flangeRx * 2, flangeRy * 0.16f))

    // 1) Flange traseira
    drawOval(Brush.horizontalGradient(listOf(flangeDark, flangeBase), oval(backCx, flangeRy).left, oval(backCx, flangeRy).right),
        topLeft = oval(backCx, flangeRy).topLeft, size = oval(backCx, flangeRy).size)

    // 2) Rolo de filamento (cilindro entre as flanges)
    val body = Path().apply {
        moveTo(backCx, cy - rollRy)
        lineTo(frontCx, cy - rollRy)
        lineTo(frontCx, cy + rollRy)
        lineTo(backCx, cy + rollRy)
        close()
    }
    drawPath(body, Brush.verticalGradient(
        0f to dark, 0.22f to filament, 0.42f to light, 0.6f to filament, 1f to dark,
        startY = cy - rollRy, endY = cy + rollRy,
    ))
    // Voltas do filamento: linhas finas horizontais, mais densas nas bordas (efeito cilíndrico).
    clipPath(body) {
        val turns = 22
        for (i in 1 until turns) {
            val t = i / turns.toFloat()
            val y = cy - rollRy * kotlin.math.cos(Math.PI * t).toFloat()
            drawLine(Color(0x26000000), Offset(backCx, y), Offset(frontCx, y), strokeWidth = (h * 0.006f).coerceAtLeast(0.8f))
        }
        // Brilho especular suave
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x33FFFFFF), Color.Transparent),
            startY = cy - rollRy * 0.55f, endY = cy - rollRy * 0.05f), topLeft = Offset(backCx, cy - rollRy), size = Size(depth, rollRy * 2))
    }

    // 3) Flange dianteira: disco translúcido que deixa ver o anel de filamento.
    val front = oval(frontCx, flangeRy)
    drawOval(Brush.horizontalGradient(listOf(flangeBase, flangeLight, flangeBase), front.left, front.right),
        topLeft = front.topLeft, size = front.size)
    val ring = oval(frontCx, rollRy)
    drawOval(Brush.radialGradient(listOf(light, filament, dark), center = Offset(frontCx - ring.width * 0.15f, cy - rollRy * 0.2f), radius = rollRy * 1.1f),
        topLeft = ring.topLeft, size = ring.size)
    // Voltas vistas de frente: anéis concêntricos
    for (i in 1..4) {
        val r = coreRy + (rollRy - coreRy) * i / 5f
        val o = oval(frontCx, r)
        drawOval(Color(0x22000000), topLeft = o.topLeft, size = o.size, style = Stroke(width = (h * 0.005f).coerceAtLeast(0.8f)))
    }
    // Véu da flange por cima do filamento (plástico translúcido) + aro
    drawOval(Color(0x2EFFFFFF), topLeft = front.topLeft, size = front.size)
    drawOval(Color(0xFF2E3338), topLeft = front.topLeft, size = front.size, style = Stroke(width = h * 0.018f))
    drawOval(Color(0x55FFFFFF), topLeft = Offset(front.left + h * 0.012f, front.top + h * 0.012f),
        size = Size(front.width - h * 0.024f, front.height - h * 0.024f), style = Stroke(width = h * 0.006f))

    // 4) Núcleo (onde o filamento acaba) e cubo vazado
    val core = oval(frontCx, coreRy)
    drawOval(flangeLight, topLeft = core.topLeft, size = core.size)
    val hub = oval(frontCx, hubRy)
    drawOval(Brush.horizontalGradient(listOf(Color(0xFF15181B), Color(0xFF2B3035)), hub.left, hub.right),
        topLeft = hub.topLeft, size = hub.size)
    // Parede interna do furo (dá profundidade)
    drawArc(lerp(flangeBase, Color.Black, 0.3f), startAngle = 90f, sweepAngle = 180f, useCenter = false,
        topLeft = hub.topLeft, size = hub.size, style = Stroke(width = hub.width * 0.22f))
}
