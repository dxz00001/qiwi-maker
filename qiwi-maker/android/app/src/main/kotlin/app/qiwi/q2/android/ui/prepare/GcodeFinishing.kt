package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.android.slicing.local.LocalGcodeThumbnail
import app.qiwi.q2.domain.gcode.GCodeThumbnail
import java.io.File

/**
 * Último acabamento do G-code antes do pré-voo e do envio: toda impressão enviada à Q2 leva miniatura
 * (o Orca CLI do servidor e muito G-code importado não trazem; sem ela a tela da Q2 mostra o quadro vazio).
 * Reescreve o arquivo: quem chama DEVE recalcular o SHA-256 depois (o pré-voo já calcula do arquivo final).
 */
internal object GcodeFinishing {
    /**
     * Garante o bloco `; thumbnail begin` no [gcode]. Origem da imagem: placa do 3MF / malha de [model] (se for um
     * modelo fatiável) e, sem isso, o ícone neutro. Não duplica (arquivo que já tem miniatura fica intacto).
     * Nunca lança; devolve true se o arquivo mudou.
     */
    fun ensureThumbnail(gcode: File, model: File?, plateId: Int): Boolean = try {
        when {
            GCodeThumbnail.hasThumbnail(gcode) -> false
            model != null && model.isFile && LocalGcodeThumbnail.embed(gcode, model, plateId, model) -> true
            else -> GCodeThumbnail.inject(gcode, GCodeThumbnail.placeholder()) == GCodeThumbnail.Injection.INJECTED
        }
    } catch (e: Exception) {
        false
    }

    /** Quadros de time-lapse por camada; ver [TimelapseFrames.ensure]. */
    fun ensureTimelapseFrames(gcode: File): Boolean = TimelapseFrames.ensure(gcode)
}
