package app.qiwi.q2.domain

import app.qiwi.q2.domain.files.ModelThumbnail
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelThumbnailTest {
    private val pal = ModelThumbnail.Palette(background = 0xFF101210.toInt(), base = 0xFF8BD320.toInt())

    private fun cubeStl(s: Float): ByteArray {
        val v = listOf(0f, s).flatMap { x -> listOf(0f, s).flatMap { y -> listOf(0f, s).map { z -> floatArrayOf(x, y, z) } } }
        val faces = listOf(intArrayOf(0, 1, 3, 2), intArrayOf(4, 6, 7, 5), intArrayOf(0, 4, 5, 1), intArrayOf(2, 3, 7, 6), intArrayOf(0, 2, 6, 4), intArrayOf(1, 5, 7, 3))
        val tris = faces.flatMap { f -> listOf(listOf(f[0], f[1], f[2]), listOf(f[0], f[2], f[3])) }
        val bb = ByteBuffer.allocate(84 + 50 * tris.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(ByteArray(80)); bb.putInt(tris.size)
        for (t in tris) { repeat(3) { bb.putFloat(0f) }; t.forEach { i -> v[i].forEach { bb.putFloat(it) } }; bb.putShort(0) }
        return bb.array()
    }

    @Test fun `stl cube renders shaded pixels centered with background margins`() {
        val data = cubeStl(20f)
        val img = ModelThumbnail.renderStl(data.inputStream(), data.size.toLong(), 128, 128, pal)
        val filled = img.argb.count { it != pal.background }
        assertTrue(filled in 2000..12000, "pixels do objeto: $filled")
        assertEquals(pal.background, img.argb[0], "canto livre")
        assertTrue(img.argb[64 * 128 + 64] != pal.background, "centro preenchido")
        val shades = img.argb.filter { it != pal.background }.toSet().size
        assertTrue(shades >= 2, "faces com sombreamento diferente: $shades")
    }

    @Test fun `empty stl gives background only`() {
        val img = ModelThumbnail.renderStl("solid x\nendsolid x\n".byteInputStream(), 20, 32, 32, pal)
        assertTrue(img.argb.all { it == pal.background })
    }

    @Test fun `3mf embedded plate thumbnail is extracted preferring plate_1`() {
        val png1 = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4, 5, 1)
        val png2 = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9, 9, 9, 9, 9, 2)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, b) in listOf("Metadata/top_1.png" to png2, "Metadata/plate_2.png" to png2, "Metadata/plate_1.png" to png1, "3D/3dmodel.model" to "<model/>".toByteArray())) {
                z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
            }
        }
        assertContentEquals(png1, ModelThumbnail.extract3mfThumbnail(out.toByteArray().inputStream()))
    }

    @Test fun `3mf without images or with non image bytes gives null`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("Metadata/plate_1.png")); z.write("not a png".toByteArray()); z.closeEntry() }
        assertNull(ModelThumbnail.extract3mfThumbnail(out.toByteArray().inputStream()))
    }
}
