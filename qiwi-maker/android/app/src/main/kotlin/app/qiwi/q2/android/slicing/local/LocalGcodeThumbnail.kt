package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.domain.gcode.GCodeThumbnail
import java.io.File
import java.util.zip.ZipFile

/**
 * Embute a miniatura do modelo no G-code fatiado no celular (o Kiri:Moto não gera uma), no formato que o
 * Moonraker/Q2 lê (`; thumbnail begin LxA N` + base64, ver [GCodeThumbnail]).
 *
 * Origem da imagem: 1) `Metadata/plate_<N>.png` do 3MF original (preferido: é a imagem que o produtor do projeto
 * fez da placa); 2) senão, a malha enviada ao fatiador, renderizada em vista 3/4 com fundo transparente.
 * Falhar aqui nunca falha o fatiamento: o G-code continua válido, só sem miniatura.
 */
internal object LocalGcodeThumbnail {
    private const val MAX_PLATE_PNG = 4L * 1024 * 1024

    /** true se o arquivo foi reescrito (o chamador então recalcula o SHA-256). */
    fun embed(gcode: File, original: File, plateId: Int, stl: File): Boolean = try {
        val thumbs = plateThumbs(original, plateId) ?: GCodeThumbnail.fromStl(stl)
        thumbs != null && GCodeThumbnail.inject(gcode, thumbs) == GCodeThumbnail.Injection.INJECTED
    } catch (e: Exception) {
        false
    }

    private fun plateThumbs(original: File, plateId: Int): List<GCodeThumbnail.Thumb>? = runCatching {
        ZipFile(original).use { zip ->
            val e = zip.entries().asSequence().firstOrNull { it.name.equals("Metadata/plate_$plateId.png", ignoreCase = true) }
                ?: return@use null
            if (e.size !in 1..MAX_PLATE_PNG) return@use null
            GCodeThumbnail.fromPlatePng(zip.getInputStream(e).use { it.readBytes() })
        }
    }.getOrNull()
}
