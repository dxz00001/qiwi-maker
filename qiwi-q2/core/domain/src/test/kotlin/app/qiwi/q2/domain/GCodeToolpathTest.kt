package app.qiwi.q2.domain

import app.qiwi.q2.domain.gcode.GCodeToolpathParser
import app.qiwi.q2.domain.gcode.PathType
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GCodeToolpathTest {
    private fun parse(s: String, max: Int = 1_000_000) = GCodeToolpathParser.parse(s.byteInputStream(), max)

    @Test fun `layers from orca markers with types and travel excluded`() {
        val tp = parse("""
            G90
            M83
            ;LAYER_CHANGE
            ;Z:0.2
            G1 Z0.2
            G1 X10 Y10 F9000
            ;TYPE:Outer wall
            G1 X20 Y10 E1
            G1 X20 Y20 E1
            ;TYPE:Sparse infill
            G1 X10 Y20 E0.5
            G1 X50 Y50
            ;LAYER_CHANGE
            ;Z:0.4
            G1 Z0.4
            ;TYPE:Support
            G1 X60 Y50 E1
        """.trimIndent())
        assertEquals(2, tp.layers.size)
        assertEquals(0.2, tp.layers[0].z); assertEquals(0.4, tp.layers[1].z)
        assertEquals(3, tp.layers[0].segmentCount)
        assertEquals(PathType.OUTER_WALL.ordinal.toByte(), tp.layers[0].types[0])
        assertEquals(PathType.SPARSE_INFILL.ordinal.toByte(), tp.layers[0].types[2])
        assertEquals(PathType.SUPPORT.ordinal.toByte(), tp.layers[1].types[0])
        assertEquals(60.0, tp.maxX); assertEquals(10.0, tp.minX)
        assertEquals(3.5, tp.totalExtrusionMm, 1e-9)
    }

    @Test fun `absolute extrusion and G92 reset`() {
        val tp = parse("G90\nM82\nG92 E0\nG1 Z0.3\nG1 X0 Y0\nG1 X10 Y0 E2\nG1 X10 Y10 E2\nG92 E0\nG1 X0 Y10 E1\n")
        val l = tp.layers.single()
        assertEquals(2, l.segmentCount) // o segundo não extrudou (E igual)
        assertEquals(3.0, tp.totalExtrusionMm, 1e-9)
    }

    @Test fun `arcs are linearized and end exactly at target`() {
        // Meia-volta horária de (0,0) a (20,0) com centro (10,0), r=10 → ~31 mm de arco.
        val tp = parse("G90\nM83\nG1 Z0.2\nG1 X0 Y0\nG2 X20 Y0 I10 J0 E1\n")
        val l = tp.layers.single()
        assertTrue(l.segmentCount in 25..40, "segmentos=${l.segmentCount}")
        assertEquals(20f, l.segments[l.segments.size - 2]); assertEquals(0f, l.segments[l.segments.size - 1])
        assertTrue(tp.maxY >= 9.9, "arco horário passa por y=+10: ${tp.maxY}")
    }

    @Test fun `segment cap marks decimation instead of exhausting memory`() {
        val sb = StringBuilder("G90\nM83\nG1 Z0.2\n")
        repeat(5000) { sb.append("G1 X${it % 100} Y${it / 100} E0.1\n") }
        val tp = parse(sb.toString(), max = 1000)
        assertTrue(tp.decimated)
        assertEquals(1000, tp.layers.sumOf { it.segmentCount })
    }

    @Test fun `real orca q2 gcode produces layered toolpath`() {
        val dir = System.getenv("QIWI_REAL_GCODE_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory, "QIWI_REAL_GCODE_DIR não definido")
        val f = dir!!.walkTopDown().first { it.isFile && it.extension == "gcode" && it.length() > 1024 }
        val tp = f.inputStream().use { GCodeToolpathParser.parse(it) }
        println("${f.name}: camadas=${tp.layers.size} segmentos=${tp.layers.sumOf { it.segmentCount }} bbox=(${tp.minX},${tp.minY})-(${tp.maxX},${tp.maxY}) zmax=${tp.maxZ} extrusao=${tp.totalExtrusionMm}mm")
        assertTrue(tp.layers.size > 10)
        assertTrue(tp.maxX <= 270.5 && tp.maxY <= 270.5)
    }
}
