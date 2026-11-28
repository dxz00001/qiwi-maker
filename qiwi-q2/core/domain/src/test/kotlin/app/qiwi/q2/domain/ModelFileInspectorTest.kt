package app.qiwi.q2.domain

import app.qiwi.q2.domain.files.InspectionLimits
import app.qiwi.q2.domain.files.ModelFileInspector
import app.qiwi.q2.domain.files.UnsafeFileException
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.TargetPrinterProfile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelFileInspectorTest {
    private val q2 = TargetPrinterProfile.QIDI_Q2

    private fun binaryStl(vararg tris: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(84 + 50 * tris.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(ByteArray(80)); bb.putInt(tris.size)
        for (t in tris) { repeat(3) { bb.putFloat(0f) }; t.forEach { bb.putFloat(it) }; bb.putShort(0) }
        return bb.array()
    }

    @Test fun `binary stl bbox and fit`() {
        val data = binaryStl(floatArrayOf(0f, 0f, 0f, 20f, 0f, 0f, 0f, 30f, 10f))
        val r = ModelFileInspector.inspectStl(data.inputStream(), data.size.toLong(), q2)
        assertTrue(r.binary); assertEquals(1, r.triangles)
        assertEquals(20f, r.bbox!!.sizeX); assertEquals(30f, r.bbox!!.sizeY); assertEquals(10f, r.bbox!!.sizeZ)
        assertEquals(true, r.fitsTarget)
    }

    @Test fun `oversized stl warns`() {
        val data = binaryStl(floatArrayOf(0f, 0f, 0f, 300f, 0f, 0f, 0f, 10f, 10f))
        val r = ModelFileInspector.inspectStl(data.inputStream(), data.size.toLong(), q2)
        assertEquals(false, r.fitsTarget)
        assertTrue(r.warnings.any { it.contains("excede o volume") })
    }

    @Test fun `ascii stl`() {
        val txt = "solid t\nfacet normal 0 0 1\nouter loop\nvertex 0 0 0\nvertex 5 0 0\nvertex 0 5 5\nendloop\nendfacet\nendsolid t\n".toByteArray()
        val r = ModelFileInspector.inspectStl(txt.inputStream(), txt.size.toLong(), q2)
        assertFalse(r.binary); assertEquals(1, r.triangles); assertEquals(5f, r.bbox!!.sizeZ)
    }

    @Test fun `garbage is rejected`() {
        val g = "isto nao e um stl de verdade, so texto aleatorio......................................................".toByteArray()
        assertFailsWith<UnsafeFileException> { ModelFileInspector.inspectStl(g.inputStream(), g.size.toLong(), q2) }
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    /** Estrutura de 3MF Bambu equivalente ao caso Leaper (3 placas, X1C, G-code embutido). */
    private fun bambu3mf(): ByteArray = zip(
        "[Content_Types].xml" to "<Types/>".toByteArray(),
        "3D/3dmodel.model" to """<model><metadata name="Application">BambuStudio-01.09.00.70</metadata><resources><object id="1" type="model"/><object id="2" type="model"/></resources></model>""".toByteArray(),
        "Metadata/project_settings.config" to """{"printer_model":"Bambu Lab X1 Carbon","nozzle_diameter":["0.4"],"filament_colour":["#FFFFFF"]}""".toByteArray(),
        "Metadata/model_settings.config" to """<config><plate><metadata key="plater_id" value="1"/></plate><plate><metadata key="plater_id" value="2"/></plate><plate><metadata key="plater_id" value="3"/></plate></config>""".toByteArray(),
        "Metadata/plate_1.png" to ByteArray(10),
        "Metadata/plate_1.gcode" to "M620 S0A\n".toByteArray(),
    )

    @Test fun `bambu 3mf is flagged foreign with three plates and ignored gcode`() {
        val data = bambu3mf()
        assertEquals(ModelFormat.THREE_MF, ModelFileInspector.detectFormat("leaper.3mf", data.copyOf(4)))
        val r = ModelFileInspector.inspect3mf(data.inputStream(), data.size.toLong(), q2)
        assertEquals("Bambu Lab X1 Carbon", r.sourcePrinterModel)
        assertTrue(r.isForeignPrinter)
        assertEquals(listOf(1, 2, 3), r.plateIds)
        assertEquals(2, r.objectCount)
        assertEquals(listOf(1), r.embeddedGcodePlates)
        assertEquals("BambuStudio-01.09.00.70", r.application)
        assertTrue(r.warnings.any { it.contains("configurado para outra impressora") })
        assertTrue(r.warnings.any { it.contains("nunca envia esse G-code") })
        assertTrue(r.parametersToReplace.first().contains("Bambu Lab X1 Carbon → QIDI Q2"))
    }

    @Test fun `q2 3mf is not foreign`() {
        val data = zip(
            "3D/3dmodel.model" to "<model><object id=\"1\"/></model>".toByteArray(),
            "Metadata/project_settings.config" to """{"printer_model":"Q2"}""".toByteArray(),
        )
        val r = ModelFileInspector.inspect3mf(data.inputStream(), data.size.toLong(), q2)
        assertFalse(r.isForeignPrinter); assertEquals(listOf(1), r.plateIds)
    }

    @Test fun `path traversal and zip bomb are rejected`() {
        val trav = zip("../../evil.sh" to "x".toByteArray())
        assertFailsWith<UnsafeFileException> { ModelFileInspector.inspect3mf(trav.inputStream(), trav.size.toLong(), q2) }
        val bomb = zip("3D/3dmodel.model" to ByteArray(2 * 1024 * 1024))
        val limits = InspectionLimits(maxTotalUncompressed = 1024 * 1024)
        assertFailsWith<UnsafeFileException> { ModelFileInspector.inspect3mf(bomb.inputStream(), bomb.size.toLong(), q2, limits) }
        val ratio = InspectionLimits(maxCompressionRatio = 5.0)
        val big = zip("3D/3dmodel.model" to ByteArray(60 * 1024 * 1024))
        val e = assertFailsWith<UnsafeFileException> { ModelFileInspector.inspect3mf(big.inputStream(), big.size.toLong(), q2, ratio) }
        assertTrue(e.reason.contains("zip bomb"))
    }

    @Test fun `fake 3mf extension is unknown format`() {
        assertEquals(ModelFormat.UNKNOWN, ModelFileInspector.detectFormat("x.3mf", "solid".toByteArray()))
    }
}
