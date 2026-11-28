package app.qiwi.q2.android

import app.qiwi.q2.android.ui.preview.PathColors
import app.qiwi.q2.android.ui.preview.PreviewFiles
import app.qiwi.q2.android.ui.preview.PreviewMath
import app.qiwi.q2.domain.gcode.GCodeToolpathParser
import app.qiwi.q2.domain.gcode.PathType
import app.qiwi.q2.domain.gcode.ToolpathLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PreviewMathTest {
    private val eps = 1e-3f

    @Test
    fun fitCentersBedAndKeepsAspect() {
        val t = PreviewMath.fit(viewW = 1000f, viewH = 600f, bedW = 270f, bedH = 270f, paddingPx = 30f)
        assertEquals(2f, t.scale, eps) // (600 - 60) / 270
        assertEquals((1000f - 540f) / 2f, t.offsetX, eps)
        assertEquals(30f, t.offsetY, eps)
    }

    @Test
    fun mmToPxFlipsYSoBedOriginIsBottomLeft() {
        val t = PreviewMath.fit(540f, 540f, 270f, 270f, 0f)
        assertEquals(0f, PreviewMath.xPx(t, 0f), eps)
        assertEquals(540f, PreviewMath.yPx(t, 0f, 270f), eps) // origem embaixo
        assertEquals(0f, PreviewMath.yPx(t, 270f, 270f), eps) // fundo da mesa em cima
        assertEquals(270f, PreviewMath.xPx(t, 135f), eps)
    }

    @Test
    fun userZoomKeepsViewCenterFixed() {
        val fit = PreviewMath.fit(400f, 400f, 270f, 270f, 0f)
        val z = PreviewMath.withUser(fit, zoom = 2f, panX = 0f, panY = 0f, viewW = 400f, viewH = 400f)
        assertEquals(fit.scale * 2, z.scale, eps)
        // O centro da mesa continua no centro da tela.
        assertEquals(200f, PreviewMath.xPx(z, 135f), eps)
        assertEquals(200f, PreviewMath.yPx(z, 135f, 270f), eps)
        val panned = PreviewMath.withUser(fit, 1f, 10f, -5f, 400f, 400f)
        assertEquals(fit.offsetX + 10f, panned.offsetX, eps)
        assertEquals(fit.offsetY - 5f, panned.offsetY, eps)
        assertEquals(fit.scale * PreviewMath.MAX_ZOOM, PreviewMath.withUser(fit, 1000f, 0f, 0f, 400f, 400f).scale, eps)
    }

    @Test
    fun degenerateViewDoesNotCrash() {
        assertEquals(1f, PreviewMath.fit(0f, 0f).scale, eps)
    }

    @Test
    fun previousLayersWindow() {
        assertEquals(0 until 0, PreviewMath.previousLayers(0))
        assertEquals(2 until 5, PreviewMath.previousLayers(5))
        assertEquals(0 until 2, PreviewMath.previousLayers(2))
    }

    @Test
    fun paletteCoversEveryTypeDistinctAndOpaque() {
        listOf(false, true).forEach { dark ->
            val colors = PathType.entries.map { PathColors.argb(it, dark) }
            assertEquals(PathType.entries.size, colors.toSet().size)
            assertTrue(colors.all { (it ushr 24) == 0xFFL })
            assertTrue(PathColors.previousLayerArgb(dark) !in colors)
        }
    }

    @Test
    fun typesInLayerAndUnknownCode() {
        val layer = ToolpathLayer(0, 0.2, FloatArray(12), byteArrayOf(PathType.SUPPORT.ordinal.toByte(), PathType.OUTER_WALL.ordinal.toByte(), 99))
        assertEquals(listOf(PathType.OUTER_WALL, PathType.SUPPORT), PreviewMath.typesIn(layer))
        assertEquals(PathType.OTHER, PreviewMath.pathTypeOf(99))
    }

    @Test
    fun parserOutputFeedsPreview() {
        val gcode = """
            ;TYPE:Outer wall
            G1 Z0.2 F600
            G1 X10 Y10 F3000
            G1 X20 Y10 E1
            ;TYPE:Sparse infill
            G1 X20 Y20 E2
            ;LAYER_CHANGE
            G1 Z0.4
            ;TYPE:Outer wall
            G1 X10 Y20 E3
        """.trimIndent()
        val tp = GCodeToolpathParser.parse(gcode.byteInputStream())
        assertTrue(tp.layers.isNotEmpty())
        val all = tp.layers.flatMap { PreviewMath.typesIn(it) }.toSet()
        assertTrue(PathType.OUTER_WALL in all)
    }

    @Test
    fun previewOnlyOpensFilesInsideAppStorage() {
        val root = Files.createTempDirectory("qiwi-files").toFile()
        try {
            val inside = File(root, "gcode/a.gcode").apply { parentFile?.mkdirs(); writeText("G1") }
            assertEquals(inside.canonicalFile, PreviewFiles.checkInside(inside, root))
            val outside = File.createTempFile("fora", ".gcode")
            try {
                assertThrowsSecurity { PreviewFiles.checkInside(outside, root) }
                assertThrowsSecurity { PreviewFiles.checkInside(File(root, "../" + outside.name), root) }
            } finally {
                outside.delete()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun assertThrowsSecurity(block: () -> Unit) {
        try {
            block()
            throw AssertionError("esperava SecurityException")
        } catch (e: SecurityException) {
            // ok
        }
    }
}
