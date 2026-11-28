package app.qiwi.q2.android.ui.preview

import app.qiwi.q2.domain.gcode.PathType
import app.qiwi.q2.domain.gcode.ToolpathLayer
import app.qiwi.q2.model.TargetPrinterProfile

/** Transformação mm (mesa, Y para cima) → px (tela, Y para baixo): px = offset + mm × scale. */
data class ViewTransform(val scale: Float, val offsetX: Float, val offsetY: Float)

/** Matemática pura da prévia (testada em PreviewMathTest). */
object PreviewMath {
    val BED_X_MM: Float = TargetPrinterProfile.QIDI_Q2.bedXmm.toFloat()
    val BED_Y_MM: Float = TargetPrinterProfile.QIDI_Q2.bedYmm.toFloat()
    const val MIN_ZOOM = 0.5f
    const val MAX_ZOOM = 25f
    /** Intervalo da animação "play" das camadas. */
    const val PLAY_FRAME_MS = 120L

    /** Encaixa a mesa inteira na área, centralizada, com [paddingPx] de margem. */
    fun fit(viewW: Float, viewH: Float, bedW: Float = BED_X_MM, bedH: Float = BED_Y_MM, paddingPx: Float = 16f): ViewTransform {
        if (viewW <= 0f || viewH <= 0f || bedW <= 0f || bedH <= 0f) return ViewTransform(1f, 0f, 0f)
        val s = minOf((viewW - 2 * paddingPx).coerceAtLeast(1f) / bedW, (viewH - 2 * paddingPx).coerceAtLeast(1f) / bedH)
        return ViewTransform(s, (viewW - bedW * s) / 2f, (viewH - bedH * s) / 2f)
    }

    /** Aplica zoom do usuário em torno do centro da área e o deslocamento (pan) em px. */
    fun withUser(fit: ViewTransform, zoom: Float, panX: Float, panY: Float, viewW: Float, viewH: Float): ViewTransform {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val cx = viewW / 2f
        val cy = viewH / 2f
        return ViewTransform(
            scale = fit.scale * z,
            offsetX = (fit.offsetX - cx) * z + cx + panX,
            offsetY = (fit.offsetY - cy) * z + cy + panY,
        )
    }

    /** X da mesa em px. */
    fun xPx(t: ViewTransform, xMm: Float): Float = t.offsetX + xMm * t.scale

    /** Y da mesa em px (a mesa tem Y para cima; a tela, para baixo). */
    fun yPx(t: ViewTransform, yMm: Float, bedH: Float = BED_Y_MM): Float = t.offsetY + (bedH - yMm) * t.scale

    /** Camadas anteriores desenhadas em cinza (no máximo [count], por desempenho). */
    fun previousLayers(current: Int, count: Int = 3): IntRange = (current - count).coerceAtLeast(0) until current.coerceAtLeast(0)

    fun pathTypeOf(code: Byte): PathType = PathType.entries.getOrElse(code.toInt()) { PathType.OTHER }

    /** Tipos presentes na camada (para a legenda), na ordem do enum. */
    fun typesIn(layer: ToolpathLayer): List<PathType> {
        val seen = BooleanArray(PathType.entries.size)
        for (b in layer.types) {
            val i = b.toInt()
            if (i in seen.indices) seen[i] = true
        }
        return PathType.entries.filter { seen[it.ordinal] }
    }
}

/** Paleta legível em claro/escuro (ARGB). Cor nunca é a única informação: há legenda textual. */
object PathColors {
    fun argb(type: PathType, dark: Boolean): Long = if (dark) DARK.getValue(type) else LIGHT.getValue(type)

    fun previousLayerArgb(dark: Boolean): Long = if (dark) 0xFF3A4038 else 0xFFD0D4CC

    fun bedOutlineArgb(dark: Boolean): Long = if (dark) 0xFF8C9486 else 0xFF79806F

    private val LIGHT: Map<PathType, Long> = mapOf(
        PathType.OUTER_WALL to 0xFFE8590C,
        PathType.INNER_WALL to 0xFFB08800,
        PathType.OVERHANG_WALL to 0xFF1C7ED6,
        PathType.SPARSE_INFILL to 0xFFC92A2A,
        PathType.SOLID_INFILL to 0xFF862E9C,
        PathType.TOP to 0xFFE64980,
        PathType.BOTTOM to 0xFF0B7285,
        PathType.BRIDGE to 0xFF1098AD,
        PathType.GAP_FILL to 0xFF495057,
        PathType.SUPPORT to 0xFF2B8A3E,
        PathType.SUPPORT_INTERFACE to 0xFF5C940D,
        PathType.SKIRT_BRIM to 0xFF5F3DC4,
        PathType.PRIME_TOWER to 0xFF868E96,
        PathType.OTHER to 0xFF343A40,
    )

    private val DARK: Map<PathType, Long> = mapOf(
        PathType.OUTER_WALL to 0xFFFF8A3D,
        PathType.INNER_WALL to 0xFFFFD54F,
        PathType.OVERHANG_WALL to 0xFF74C0FC,
        PathType.SPARSE_INFILL to 0xFFFF8787,
        PathType.SOLID_INFILL to 0xFFDA77F2,
        PathType.TOP to 0xFFF783AC,
        PathType.BOTTOM to 0xFF66D9E8,
        PathType.BRIDGE to 0xFF99E9F2,
        PathType.GAP_FILL to 0xFFDEE2E6,
        PathType.SUPPORT to 0xFF8CE99A,
        PathType.SUPPORT_INTERFACE to 0xFFC0EB75,
        PathType.SKIRT_BRIM to 0xFFB197FC,
        PathType.PRIME_TOWER to 0xFFCED4DA,
        PathType.OTHER to 0xFFADB5BD,
    )
}
