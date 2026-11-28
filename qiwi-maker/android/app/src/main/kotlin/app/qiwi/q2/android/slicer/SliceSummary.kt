package app.qiwi.q2.android.slicer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.domain.slicing.SlicedPlate

/** Textos e proveniência do resultado do fatiamento (puro, testado). */
object SliceSummary {
    /** Linha de proveniência gravada no histórico local: modelo, perfil, preset, motor e sha. */
    fun provenance(done: SliceProgress.Done, request: SliceRequest, plateId: Int): String {
        val plate = done.plates.firstOrNull { it.plateId == plateId }
        return listOfNotNull(
            "motor=${done.engineId}" + (done.engineVersion?.let { " $it" } ?: ""),
            "perfil=${request.targetProfileId}",
            "qualidade=${request.preset}",
            request.filamentPresets.takeIf { it.isNotEmpty() }?.let { "filamento=${it.joinToString("+")}" },
            request.bedType?.let { "placa_impressao=$it" },
            "placa=$plateId",
            "modelo_sha256=${request.modelSha256.take(16)}",
            plate?.sha256?.let { "gcode_sha256=$it" },
            "experimental=${done.experimental}",
        ).joinToString("; ")
    }

    /** "1 h 05 min · 12,3 g · 245 camadas" — só o que o servidor informou. */
    fun plateStats(p: SlicedPlate, formatDuration: (Long?) -> String?): List<String> = listOfNotNull(
        formatDuration(p.estimatedTimeSec)?.let { AppText.get("Tempo estimado: {0}", it) },
        p.filamentGrams?.let { String.format(app.qiwi.q2.model.AppText.locale(), "Filamento: %.1f g", it) },
        p.layerCount?.let { AppText.get("Camadas: {0}", it) },
    )
}
