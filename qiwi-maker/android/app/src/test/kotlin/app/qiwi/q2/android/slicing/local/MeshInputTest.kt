package app.qiwi.q2.android.slicing.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MeshInputTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun binaryStl(tris: List<FloatArray>, header: String = "binary"): File {
        val f = tmp.newFile()
        val bb = ByteBuffer.allocate(84 + 50 * tris.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(header.padEnd(80).toByteArray(), 0, 80)
        bb.putInt(tris.size)
        for (t in tris) { repeat(3) { bb.putFloat(0f) }; t.forEach { bb.putFloat(it) }; bb.putShort(0) }
        f.writeBytes(bb.array())
        return f
    }

    private val tri = floatArrayOf(0f, 0f, 0f, 10f, 0f, 0f, 0f, 20f, 5f)

    private fun readTris(stl: File): List<FloatArray> {
        val bb = ByteBuffer.wrap(stl.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val n = bb.getInt(80)
        return (0 until n).map { t -> FloatArray(9) { i -> bb.getFloat(84 + t * 50 + 12 + i * 4) } }
    }

    @Test fun `binary stl is normalised with bounds`() {
        val out = tmp.newFile("out.stl")
        // Cabeçalho começando com "solid" não engana: o tamanho bate com o binário.
        val m = MeshInput.prepare(binaryStl(listOf(tri, tri), header = "solid fake"), "a.stl", out)
        assertEquals(2L, m.triangles)
        assertEquals(10.0, m.bounds.sizeX, 1e-9); assertEquals(20.0, m.bounds.sizeY, 1e-9); assertEquals(5.0, m.bounds.sizeZ, 1e-9)
        assertEquals(84L + 100, out.length())
    }

    @Test fun `ascii stl is read`() {
        val f = tmp.newFile("a.stl")
        f.writeText("""
            solid x
              facet normal 0 0 1
                outer loop
                  vertex 0 0 0
                  vertex 1 0 0
                  vertex 0 1 2.5
                endloop
              endfacet
            endsolid x
        """.trimIndent())
        val m = MeshInput.prepare(f, "a.stl", tmp.newFile("o.stl"))
        assertEquals(1L, m.triangles)
        assertEquals(2.5, m.bounds.maxZ, 1e-9)
    }

    @Test fun `truncated or empty stl fails with a message`() {
        val f = tmp.newFile("t.stl")
        val good = binaryStl(listOf(tri)).readBytes()
        f.writeBytes(good.copyOf(good.size - 10).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(80, 1) })
        expectFailure { MeshInput.prepare(f, "t.stl", tmp.newFile()) }
        val empty = tmp.newFile("e.stl").apply { writeText("solid x\nendsolid x\n") }
        expectFailure { MeshInput.prepare(empty, "e.stl", tmp.newFile()) }
    }

    @Test fun `size and triangle limits are enforced`() {
        val f = binaryStl(List(10) { tri })
        expectFailure { MeshInput.prepare(f, "a.stl", tmp.newFile(), MeshLimits(maxInputBytes = 100)) }
        expectFailure { MeshInput.prepare(f, "a.stl", tmp.newFile(), MeshLimits(maxTriangles = 5)) }
    }

    @Test fun `nan coordinates are rejected`() {
        val f = binaryStl(listOf(floatArrayOf(Float.NaN, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)))
        expectFailure { MeshInput.prepare(f, "a.stl", tmp.newFile()) }
    }

    private fun threeMf(vararg parts: Pair<String, String>): File {
        val f = File(tmp.newFolder(), "m.3mf")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, body) in parts) { z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry() }
        }
        return f
    }

    private val cubeObject = """
        <object id="1" type="model"><mesh>
          <vertices>
            <vertex x="0" y="0" z="0"/><vertex x="10" y="0" z="0"/><vertex x="0" y="10" z="0"/><vertex x="0" y="0" z="10"/>
          </vertices>
          <triangles>
            <triangle v1="0" v2="2" v3="1"/><triangle v1="0" v2="1" v3="3"/><triangle v1="0" v2="3" v3="2"/><triangle v1="1" v2="2" v3="3"/>
          </triangles>
        </mesh></object>
    """

    @Test fun `3mf applies build item transform`() {
        // Escala 2× em X e translação (100, 50, 5).
        val model = """<?xml version="1.0" encoding="UTF-8"?>
            <model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
              <resources>$cubeObject</resources>
              <build><item objectid="1" transform="2 0 0 0 1 0 0 0 1 100 50 5"/></build>
            </model>"""
        val out = tmp.newFile("o.stl")
        val m = MeshInput.prepare(threeMf("3D/3dmodel.model" to model), "peça.3mf", out)
        assertEquals(4L, m.triangles)
        assertEquals(100.0, m.bounds.minX, 1e-6); assertEquals(120.0, m.bounds.maxX, 1e-6)
        assertEquals(50.0, m.bounds.minY, 1e-6); assertEquals(60.0, m.bounds.maxY, 1e-6)
        assertEquals(0.0, m.bounds.minZ, 1e-6); assertEquals(10.0, m.bounds.maxZ, 1e-6) // apoiado na mesa
        assertEquals(84L + 4 * 50, out.length())
    }

    @Test fun `3mf rotation keeps orientation from the build item`() {
        // Rotação de 90° em Z (vetor-linha): x' = -y, y' = x.
        val model = """<model unit="millimeter"><resources>$cubeObject</resources>
            <build><item objectid="1" transform="0 1 0 -1 0 0 0 0 1 0 0 0"/></build></model>"""
        val out = tmp.newFile("o.stl")
        val m = MeshInput.prepare(threeMf("3D/3dmodel.model" to model), "r.3mf", out)
        assertEquals(-10.0, m.bounds.minX, 1e-6); assertEquals(0.0, m.bounds.maxX, 1e-6)
        assertEquals(0.0, m.bounds.minY, 1e-6); assertEquals(10.0, m.bounds.maxY, 1e-6)
        // O vértice (10,0,0) vira (0,10,0).
        assertTrue(readTris(out).any { t -> (0 until 3).any { v -> t[v * 3] == 0f && t[v * 3 + 1] == 10f && t[v * 3 + 2] == 0f } })
    }

    @Test fun `3mf components and units compose`() {
        val model = """<model unit="centimeter"><resources>$cubeObject
              <object id="2" type="model"><components>
                <component objectid="1" transform="1 0 0 0 1 0 0 0 1 1 0 0"/>
                <component objectid="1" transform="1 0 0 0 1 0 0 0 1 3 0 0"/>
              </components></object>
            </resources><build><item objectid="2" transform="1 0 0 0 1 0 0 0 1 0 0 2"/></build></model>"""
        val m = MeshInput.prepare(threeMf("3D/3dmodel.model" to model), "c.3mf", tmp.newFile())
        assertEquals(8L, m.triangles)
        // Tudo em cm (vértices e transformações): x de 1 a 13 cm; Z apoiado na mesa.
        assertEquals(10.0, m.bounds.minX, 1e-6); assertEquals(130.0, m.bounds.maxX, 1e-6)
        assertEquals(0.0, m.bounds.minZ, 1e-6); assertEquals(100.0, m.bounds.maxZ, 1e-6) // apoiado na mesa
    }

    @Test fun `3mf without items or with bad index fails`() {
        val noItems = """<model><resources>$cubeObject</resources><build/></model>"""
        expectFailure { MeshInput.prepare(threeMf("3D/3dmodel.model" to noItems), "x.3mf", tmp.newFile()) }
        val badIdx = """<model><resources><object id="1"><mesh><vertices><vertex x="0" y="0" z="0"/></vertices>
            <triangles><triangle v1="0" v2="1" v3="2"/></triangles></mesh></object></resources>
            <build><item objectid="1"/></build></model>"""
        expectFailure { MeshInput.prepare(threeMf("3D/3dmodel.model" to badIdx), "x.3mf", tmp.newFile()) }
        expectFailure { MeshInput.prepare(threeMf("other.txt" to "x"), "x.3mf", tmp.newFile()) }
    }

    @Test fun `3mf with doctype is refused (no XXE)`() {
        val evil = """<?xml version="1.0"?><!DOCTYPE m [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <model><resources>$cubeObject</resources><build><item objectid="1"/></build></model>"""
        expectFailure { MeshInput.prepare(threeMf("3D/3dmodel.model" to evil), "x.3mf", tmp.newFile()) }
    }

    @Test fun `3mf zip bomb limit`() {
        val model = """<model><resources>$cubeObject</resources><build><item objectid="1"/></build></model>""" + " ".repeat(5000)
        expectFailure { MeshInput.prepare(threeMf("3D/3dmodel.model" to model), "x.3mf", tmp.newFile(), MeshLimits(maxUncompressedBytes = 1000)) }
    }

    @Test fun `matrix composition applies child first`() {
        val child = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 5.0, 0.0, 0.0)
        val parentScale = doubleArrayOf(2.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 1.0)
        val r = ThreeMf.multiply(child, parentScale)
        // ponto (1,0,0): filho → (6,0,0); pai → (12,0,1)
        val x = 1 * r[0] + r[9]; val z = 1 * r[2] + r[11]
        assertEquals(12.0, x, 1e-9); assertEquals(1.0, z, 1e-9)
    }

    private fun expectFailure(block: () -> Unit) {
        try { block(); fail("esperava MeshInputException") } catch (e: MeshInputException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }
}
