package app.qiwi.q2.domain

import app.qiwi.q2.domain.gcode.GCodeThumbnail
import app.qiwi.q2.domain.gcode.sha256Of
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Ferramenta de verificação (não versionar saídas): injeta a miniatura em G-code REAL já fatiado.
 * QIWI_THUMB_IN = pasta com *.gcode; QIWI_THUMB_STL = pasta com <modelo>.stl (o modelo é o sufixo do nome
 * do G-code depois do último "_": PLA-balanced-nosup_cube.gcode → cube.stl); QIWI_THUMB_OUT = saída
 * (G-code com miniatura + PNG de cada tamanho). Sem as variáveis, é ignorado.
 */
class RealGcodeThumbnailTool {
    @Test fun `inject thumbnails into real gcode`() {
        val inDir = System.getenv("QIWI_THUMB_IN")?.let(::File)
        val stlDir = System.getenv("QIWI_THUMB_STL")?.let(::File)
        val outDir = System.getenv("QIWI_THUMB_OUT")?.let(::File)
        assumeTrue(inDir?.isDirectory == true && stlDir?.isDirectory == true && outDir != null, "QIWI_THUMB_* não definido")
        outDir!!.mkdirs()
        val files = inDir!!.listFiles { f -> f.extension == "gcode" }!!.sortedBy { it.name }
        assumeTrue(files.isNotEmpty())
        for (g in files) {
            val model = g.nameWithoutExtension.substringAfterLast('_')
            val stl = File(stlDir!!, "$model.stl")
            assumeTrue(stl.isFile, "sem $stl")
            val out = File(outDir, g.name)
            g.copyTo(out, overwrite = true)
            val before = sha256Of(out)
            val t0 = System.nanoTime()
            val thumbs = GCodeThumbnail.fromStl(stl)!!
            val ms = (System.nanoTime() - t0) / 1_000_000
            val r = GCodeThumbnail.inject(out, thumbs)
            thumbs.forEach { File(outDir, "${g.nameWithoutExtension}-${it.width}x${it.height}.png").writeBytes(it.png) }
            println("THUMB ${g.name}: $r render+png=${ms}ms sizes=${thumbs.map { "${it.width}:${it.png.size}B" }} " +
                "bloco=${GCodeThumbnail.block(thumbs).length}B sha ${before.take(12)} -> ${sha256Of(out).take(12)}")
            assertTrue(GCodeThumbnail.hasThumbnail(out))
        }
    }
}
