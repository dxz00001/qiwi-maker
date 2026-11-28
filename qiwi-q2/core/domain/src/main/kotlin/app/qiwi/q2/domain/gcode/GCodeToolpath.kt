package app.qiwi.q2.domain.gcode

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.io.BoundedLineReader
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Tipo de trecho, a partir dos comentários `;TYPE:` do OrcaSlicer/QIDIStudio. */
enum class PathType(private val labelSource: String) {
    OUTER_WALL("Parede externa"), INNER_WALL("Parede interna"), OVERHANG_WALL("Parede em balanço"),
    SPARSE_INFILL("Preenchimento"), SOLID_INFILL("Preenchimento sólido"), TOP("Topo"), BOTTOM("Base"),
    BRIDGE("Ponte"), GAP_FILL("Preenchimento de vãos"), SUPPORT("Suporte"), SUPPORT_INTERFACE("Interface de suporte"),
    SKIRT_BRIM("Saia/borda"), PRIME_TOWER("Torre de purga"), OTHER("Outro");
    val label: String get() = AppText.get(labelSource)


    companion object {
        fun fromComment(raw: String): PathType {
            val t = raw.lowercase()
            return when {
                "outer wall" in t || "external perimeter" in t -> OUTER_WALL
                "overhang" in t -> OVERHANG_WALL
                "inner wall" in t || "perimeter" in t -> INNER_WALL
                "sparse infill" in t || t == "infill" || "internal infill" in t -> SPARSE_INFILL
                "solid infill" in t -> SOLID_INFILL
                "top" in t -> TOP
                "bottom" in t -> BOTTOM
                "bridge" in t -> BRIDGE
                "gap" in t -> GAP_FILL
                "support interface" in t || "support transition" in t -> SUPPORT_INTERFACE
                "support" in t -> SUPPORT
                "skirt" in t || "brim" in t -> SKIRT_BRIM
                "prime tower" in t || "wipe tower" in t -> PRIME_TOWER
                else -> OTHER
            }
        }
    }
}

/**
 * Uma camada para prévia: segmentos de EXTRUSÃO (x1,y1,x2,y2 consecutivos em [segments]) e o tipo
 * de cada segmento em [types] (índice de [PathType]). Deslocamentos sem extrusão não entram.
 */
class ToolpathLayer(val index: Int, val z: Double, val segments: FloatArray, val types: ByteArray) {
    val segmentCount: Int get() = types.size
}

data class Toolpath(
    val layers: List<ToolpathLayer>,
    val minX: Double, val minY: Double, val maxX: Double, val maxY: Double, val maxZ: Double,
    /** true se o limite de segmentos foi atingido e camadas foram simplificadas. */
    val decimated: Boolean,
    val totalExtrusionMm: Double,
)

/**
 * Lê o G-code e monta o percurso por camada para a prévia (Plano §14.3 Etapa 6). Não valida nada:
 * a segurança é do [GCodePreflight]. Memória limitada por [maxSegments].
 */
object GCodeToolpathParser {
    private const val ARC_SEGMENT_MM = 1.0

    fun parse(input: InputStream, maxSegments: Int = 1_500_000, maxLineBytes: Int = 4096): Toolpath {
        val reader = BoundedLineReader(input, maxLineBytes)
        val layers = ArrayList<ToolpathLayer>()
        var segs = FloatArrayBuilder()
        var types = ByteArrayBuilder()
        var total = 0
        var decimated = false
        var absXY = true; var absE = true
        var x = 0.0; var y = 0.0; var z = 0.0; var e = 0.0
        var layerZ = Double.NaN
        var type = PathType.OTHER
        var minX = Double.POSITIVE_INFINITY; var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY; var maxZ = 0.0
        var extruded = 0.0
        var pendingLayerChange = false

        fun closeLayer() {
            if (types.size > 0) {
                layers += ToolpathLayer(layers.size, if (layerZ.isNaN()) z else layerZ, segs.toArray(), types.toArray())
                segs = FloatArrayBuilder(); types = ByteArrayBuilder()
            }
        }
        fun addSeg(x1: Double, y1: Double, x2: Double, y2: Double) {
            if (total >= maxSegments) { decimated = true; return }
            segs.add(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat()); types.add(type.ordinal.toByte()); total++
            if (x1 < minX) minX = x1; if (x2 < minX) minX = x2; if (y1 < minY) minY = y1; if (y2 < minY) minY = y2
            if (x1 > maxX) maxX = x1; if (x2 > maxX) maxX = x2; if (y1 > maxY) maxY = y1; if (y2 > maxY) maxY = y2
        }

        while (true) {
            val line = reader.next() ?: break
            if (line !is BoundedLineReader.Line.Text) continue
            val raw = line.value
            val semi = raw.indexOf(';')
            if (semi >= 0) {
                val c = raw.substring(semi + 1).trim()
                when {
                    c.startsWith("TYPE:") -> type = PathType.fromComment(c.substring(5))
                    c == "LAYER_CHANGE" -> pendingLayerChange = true
                    c.startsWith("Z:") && pendingLayerChange -> {
                        c.substring(2).trim().toDoubleOrNull()?.let { nz -> closeLayer(); layerZ = nz }
                        pendingLayerChange = false
                    }
                }
            }
            val code = (if (semi >= 0) raw.substring(0, semi) else raw).trim()
            if (code.isEmpty()) continue
            val parsed = KlipperLine.parse(code) ?: continue
            val p = parsed.params
            when (parsed.command) {
                "G90" -> absXY = true
                "G91" -> absXY = false
                "M82" -> absE = true
                "M83" -> absE = false
                "G92" -> { p["X"]?.toDoubleOrNull()?.let { x = it }; p["Y"]?.toDoubleOrNull()?.let { y = it }; p["Z"]?.toDoubleOrNull()?.let { z = it }; p["E"]?.toDoubleOrNull()?.let { e = it } }
                "G0", "G1", "G2", "G3" -> {
                    val nx = p["X"]?.toDoubleOrNull()?.let { if (absXY) it else x + it } ?: x
                    val ny = p["Y"]?.toDoubleOrNull()?.let { if (absXY) it else y + it } ?: y
                    val nz = p["Z"]?.toDoubleOrNull()?.let { if (absXY) it else z + it } ?: z
                    val de = p["E"]?.toDoubleOrNull()?.let { if (absE) it - e else it } ?: 0.0
                    p["E"]?.toDoubleOrNull()?.let { e = if (absE) it else e + it }
                    if (nz != z) {
                        // Sem marcadores ;LAYER_CHANGE: nova camada quando o Z sobe e há extrusão depois.
                        if (layerZ.isNaN() || (nz > layerZ + 1e-6 && !pendingLayerChange)) { closeLayer(); layerZ = nz }
                        if (nz > maxZ) maxZ = nz
                    }
                    if (de > 1e-6 && (nx != x || ny != y)) {
                        extruded += de
                        if (parsed.command == "G2" || parsed.command == "G3") {
                            val i = p["I"]?.toDoubleOrNull(); val j = p["J"]?.toDoubleOrNull()
                            if (i != null && j != null) arc(x, y, nx, ny, i, j, parsed.command == "G2", ::addSeg) else addSeg(x, y, nx, ny)
                        } else addSeg(x, y, nx, ny)
                    }
                    x = nx; y = ny; z = nz
                }
            }
        }
        closeLayer()
        if (minX == Double.POSITIVE_INFINITY) { minX = 0.0; minY = 0.0; maxX = 0.0; maxY = 0.0 }
        return Toolpath(layers, minX, minY, maxX, maxY, maxZ, decimated, extruded)
    }

    private fun arc(x0: Double, y0: Double, x1: Double, y1: Double, i: Double, j: Double, clockwise: Boolean, add: (Double, Double, Double, Double) -> Unit) {
        val cx = x0 + i; val cy = y0 + j
        val r = hypot(i, j)
        val a0 = atan2(y0 - cy, x0 - cx)
        val a1 = atan2(y1 - cy, x1 - cx)
        var sweep = a1 - a0
        if (clockwise && sweep >= 0) sweep -= 2 * Math.PI
        if (!clockwise && sweep <= 0) sweep += 2 * Math.PI
        if (abs(x0 - x1) < 1e-9 && abs(y0 - y1) < 1e-9) sweep = if (clockwise) -2 * Math.PI else 2 * Math.PI
        val n = ceil(abs(sweep) * r / ARC_SEGMENT_MM).toInt().coerceIn(1, 360)
        var px = x0; var py = y0
        for (k in 1..n) {
            val a = a0 + sweep * k / n
            val qx = if (k == n) x1 else cx + r * cos(a)
            val qy = if (k == n) y1 else cy + r * sin(a)
            add(px, py, qx, qy); px = qx; py = qy
        }
    }
}

private class FloatArrayBuilder {
    private var a = FloatArray(1024); private var n = 0
    fun add(v1: Float, v2: Float, v3: Float, v4: Float) {
        if (n + 4 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = v1; a[n++] = v2; a[n++] = v3; a[n++] = v4
    }
    fun toArray(): FloatArray = a.copyOf(n)
}

private class ByteArrayBuilder {
    private var a = ByteArray(256); var size = 0; private set
    fun add(v: Byte) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun toArray(): ByteArray = a.copyOf(size)
}
