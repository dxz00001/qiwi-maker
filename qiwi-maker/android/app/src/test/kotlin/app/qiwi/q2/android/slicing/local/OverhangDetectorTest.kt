package app.qiwi.q2.android.slicing.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

class OverhangDetectorTest {
    private fun box(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): List<DoubleArray> {
        fun t(vararg v: Double) = v
        return listOf(
            // fundo (normal −Z) e topo (+Z)
            t(x0, y0, z0, x0, y1, z0, x1, y1, z0), t(x0, y0, z0, x1, y1, z0, x1, y0, z0),
            t(x0, y0, z1, x1, y1, z1, x0, y1, z1), t(x0, y0, z1, x1, y0, z1, x1, y1, z1),
            // laterais (só a área importa: normal horizontal)
            t(x0, y0, z0, x1, y0, z0, x1, y0, z1), t(x0, y0, z0, x1, y0, z1, x0, y0, z1),
            t(x0, y1, z0, x1, y1, z1, x1, y1, z0), t(x0, y1, z0, x0, y1, z1, x1, y1, z1),
            t(x0, y0, z0, x0, y1, z1, x0, y1, z0), t(x0, y0, z0, x0, y0, z1, x0, y1, z1),
            t(x1, y0, z0, x1, y1, z0, x1, y1, z1), t(x1, y0, z0, x1, y1, z1, x1, y0, z1),
        )
    }

    private fun stl(tris: List<DoubleArray>): File {
        val f = File.createTempFile("overhang", ".stl")
        f.deleteOnExit()
        f.writeText(buildString {
            appendLine("solid t")
            tris.forEach { v ->
                appendLine(" facet normal 0 0 0"); appendLine("  outer loop")
                for (i in 0 until 9 step 3) appendLine("   vertex ${v[i]} ${v[i + 1]} ${v[i + 2]}")
                appendLine("  endloop"); appendLine(" endfacet")
            }
            appendLine("endsolid t")
        })
        return f
    }

    @Test fun aCubeOnTheBedNeedsNoSupport() {
        val r = OverhangDetector.analyze(stl(box(0.0, 0.0, 0.0, 20.0, 20.0, 20.0)), "cube.stl", null)
        assertEquals(0.0, r.overhangAreaMm2, 1e-9)
        assertFalse(r.needsSupport)
    }

    @Test fun aFloatingArmNeedsSupport() {
        val stem = box(0.0, 0.0, 0.0, 10.0, 10.0, 20.0)
        val arm = box(10.0, 0.0, 15.0, 40.0, 10.0, 20.0) // braço de 30 × 10 mm no ar
        val r = OverhangDetector.analyze(stl(stem + arm), "l.stl", null)
        assertEquals(300.0, r.overhangAreaMm2, 1e-6)
        assertTrue(r.needsSupport)
    }

    @Test fun theModelIsDroppedToTheBedBeforeMeasuring() {
        // Mesmo cubo flutuando em Z=50: o preparo apoia na mesa, então o fundo não é saliência.
        val r = OverhangDetector.analyze(stl(box(0.0, 0.0, 50.0, 20.0, 20.0, 70.0)), "high.stl", null)
        assertFalse(r.needsSupport)
    }

    @Test fun gentleSlopesPrintWithoutSupport() {
        // Face inclinada cuja normal tem z = −cos(a): a = 60° é rampa suave; a = 10° é quase um teto.
        fun face(a: Double): DoubleArray {
            val r = Math.toRadians(a)
            return doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, cos(r) * 10, 0.0, 10.0 - sin(r) * 10)
        }
        val gentle = OverhangDetector.Sink().apply { triangle(face(60.0)) }
        assertEquals(0.0, gentle.result().overhangAreaMm2, 1e-9)
        assertTrue(gentle.result().totalAreaMm2 > 0)
        val ceiling = OverhangDetector.Sink().apply { triangle(face(10.0)) }
        assertTrue(ceiling.result().overhangAreaMm2 > 0)
    }

    @Test fun tinyDetailsDoNotTriggerSupports() {
        val body = box(0.0, 0.0, 0.0, 40.0, 40.0, 40.0)
        val nub = box(40.0, 0.0, 30.0, 42.0, 5.0, 32.0) // 2 × 5 mm
        assertFalse(OverhangDetector.analyze(stl(body + nub), "nub.stl", null).needsSupport)
    }
}
