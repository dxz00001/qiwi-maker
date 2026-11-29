package app.qiwi.q2.android.slicing.local

import java.io.File
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Decide sozinho se a peça precisa de suporte, como os apps oficiais: mede a área das faces
 * voltadas para baixo com saliência além do limite (ângulo a partir da vertical) que NÃO estão
 * apoiadas na mesa. Pontes curtas e chanfros leves passam; balanços reais pedem suporte.
 * Puro Kotlin/JVM (testado).
 */
object OverhangDetector {
    /** Mesmo ângulo do perfil local (sliceSupportAngle = 50° a partir da vertical). */
    const val THRESHOLD_DEG = 50.0

    /** Faces até esta altura (mm) contam como apoiadas na mesa. */
    const val BED_CONTACT_MM = 0.3

    /** Área mínima sem apoio (mm²) para pedir suporte, e fração mínima da área total. */
    const val MIN_AREA_MM2 = 40.0
    const val MIN_FRACTION = 0.004

    data class Result(val overhangAreaMm2: Double, val totalAreaMm2: Double) {
        val fraction: Double get() = if (totalAreaMm2 > 0) overhangAreaMm2 / totalAreaMm2 else 0.0
        val needsSupport: Boolean get() = overhangAreaMm2 >= MIN_AREA_MM2 && fraction >= MIN_FRACTION
    }

    /** Acumulador de triângulos (já apoiados em Z=0 por [MeshInput.assemble]). */
    internal class Sink : TriangleSink {
        private val limit = -cos(Math.toRadians(90.0 - THRESHOLD_DEG)) // normal.z abaixo disto = saliência
        var overhang = 0.0; private set
        var total = 0.0; private set

        override fun triangle(v: DoubleArray) {
            val ux = v[3] - v[0]; val uy = v[4] - v[1]; val uz = v[5] - v[2]
            val wx = v[6] - v[0]; val wy = v[7] - v[1]; val wz = v[8] - v[2]
            val nx = uy * wz - uz * wy
            val ny = uz * wx - ux * wz
            val nz = ux * wy - uy * wx
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len == 0.0 || !len.isFinite()) return
            val area = len / 2
            total += area
            if (nz / len >= limit) return
            val minZ = minOf(v[2], v[5], v[8])
            if (minZ <= BED_CONTACT_MM) return
            overhang += area
        }

        fun result() = Result(overhang, total)
    }

    /** Analisa a placa [plateId] do arquivo (STL/OBJ/3MF). Lança [MeshInputException] em arquivo inválido. */
    fun analyze(input: File, fileName: String?, plateId: Int?, limits: MeshLimits = MeshLimits()): Result =
        MeshInput.forEachTriangle(input, fileName, plateId, limits, Sink()).result()
}
