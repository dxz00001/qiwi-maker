package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceRequest

/** Regras puras do motor local (o que ele aceita fazer), testáveis na JVM. */
object LocalSliceRules {
    val SUPPORTED_FEATURES = setOf(SliceFeature.STL, SliceFeature.THREE_MF)

    /** Motivo (pt-BR) para recusar o pedido antes de abrir o motor; null = pode fatiar. */
    fun rejectReason(request: SliceRequest): String? {
        val unsupported = request.requiredFeatures - SUPPORTED_FEATURES
        return when {
            request.targetProfileId != Q2LocalProfile.PROFILE_ID ->
                AppText.get("O fatiador do celular só tem perfil para a QIDI Q2 (pedido: {0}).", request.targetProfileId)
            unsupported.isNotEmpty() ->
                AppText.get("O fatiador do celular não faz: {0}.", unsupported.joinToString { it.label })
            request.plateIds.size > 1 -> AppText.get("O fatiador do celular prepara uma placa por vez.")
            else -> null
        }
    }

    /** Nome de arquivo derivado só do id local do pedido. */
    fun safeName(jobId: String): String = jobId.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "job" }

    fun tooBigMessage(b: MeshBounds, objectCount: Int = 1, plateId: Int = 1, plateCount: Int = 1): String {
        val what = when {
            plateCount > 1 -> AppText.get("A placa {0}", plateId)
            objectCount > 1 -> AppText.get("A placa ({0} objetos)", objectCount)
            else -> AppText.get("O modelo")
        }
        return String.format(AppText.locale(),
            AppText.get("%s (%.1f × %.1f × %.1f mm) não cabe na mesa da Q2 (%.0f × %.0f × %.0f mm, com %.0f mm de folga nas bordas)."),
            what, b.sizeX, b.sizeY, b.sizeZ, Q2LocalProfile.BED_X, Q2LocalProfile.BED_Y, Q2LocalProfile.MAX_Z, Q2LocalProfile.EDGE_MARGIN) +
            if (objectCount > 1) AppText.get(" Separe os objetos em placas ou diminua a escala.") else ""
    }

    /**
     * Peça mais baixa que 1,5 × a 1ª camada: o Kiri não gera camadas (ou trava, em malhas
     * submilimétricas). Recusa antes com mensagem clara; null = ok.
     */
    fun tooThinMessage(b: MeshBounds, quality: LocalQuality): String? = tooThinMessage(b, quality.firstLayerMm)

    fun tooThinMessage(b: MeshBounds, firstLayerMm: Double): String? {
        val min = firstLayerMm * 1.5
        return if (b.sizeZ < min) String.format(AppText.locale(),
            AppText.get("A peça tem só %.2f mm de altura (menos de 1,5 camada de %.2f mm); o fatiador do celular não consegue prepará-la. Se ela estiver em escala errada, aumente no QIDI Studio."),
            b.sizeZ, firstLayerMm) else null
    }

    /** Nota de posicionamento para os avisos do resultado. */
    fun placementNote(m: PreparedMesh): String = String.format(AppText.locale(),
        AppText.get("%s %s (%.1f × %.1f × %.1f mm), apoiado na mesa e centralizado na Q2%s."),
        if (m.plateCount > 1) AppText.get("Placa {0} de {1}:", m.plateId, m.plateCount) else AppText.get("Peça:"),
        if (m.objectCount > 1) AppText.get("{0} objetos no arranjo do projeto", m.objectCount) else AppText.get("1 objeto"),
        m.bounds.sizeX, m.bounds.sizeY, m.bounds.sizeZ,
        if (m.excludedParts.isNotEmpty()) AppText.get("; fora da malha: {0}", m.excludedParts.joinToString()) else "",
    )

    /**
     * Quanto esperar pelo próximo evento: antes do "ready", até [SliceDeadlines.readyMs] desde o
     * início; depois, até [SliceDeadlines.silenceMs] sem eventos, sem passar do teto total.
     */
    fun waitBudgetMs(sliceSent: Boolean, elapsedMs: Long, silentMs: Long, d: SliceDeadlines): Long {
        val total = d.totalMs - elapsedMs
        return if (!sliceSent) minOf(d.readyMs - elapsedMs, total) else minOf(d.silenceMs - silentMs, total)
    }

    /** Mensagem de travamento com os últimos eventos (para o usuário e para o log do CI). */
    fun stallMessage(sliceSent: Boolean, elapsedMs: Long, d: SliceDeadlines, last: List<String>): String {
        val base = when {
            elapsedMs >= d.totalMs -> AppText.get("O fatiamento no celular passou de {0} min e foi interrompido.", d.totalMs / 60_000)
            !sliceSent -> AppText.get("O fatiador do celular não iniciou em {0} s (o WebView não carregou a página ou a ponte não respondeu).", d.readyMs / 1000)
            else -> AppText.get("O fatiador do celular ficou {0} s sem dar sinal e foi interrompido.", d.silenceMs / 1000)
        }
        return base + trailSuffix(last)
    }

    fun trailSuffix(last: List<String>): String =
        if (last.isEmpty()) AppText.get(" Nenhum evento recebido do WebView.") else AppText.get(" Últimos eventos: ") + last.joinToString(" | ")
}
