package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.library.InspectionSummary
import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.model.TargetPrinterProfile

/** Fases do fluxo de um toque da tela Preparar. */
enum class Phase { SETUP, PREPARING, VERIFYING, READY, SENDING, SENT, FAILED }

enum class StepStatus { PENDING, ACTIVE, DONE, FAILED }

data class FlowStep(val label: String, val status: StepStatus)

/** Peça x mesa. */
sealed class Fit {
    data object Unknown : Fit()
    data object Ok : Fit()
    data class TooBig(val axes: List<String>) : Fit() {
        val message: String get() = AppText.get("Não cabe na mesa ({0} acima do limite).", axes.joinToString(" e "))
    }
}

/** O que a tela mostra, decidido por estado (puro, testado). */
object PrepareFlow {
    val MATERIALS = listOf("PLA", "PETG", "ABS", "ASA", "TPU")

    /** Qualidades visíveis no controle principal; "Resistente" fica em Mais opções. */
    val MAIN_QUALITIES = listOf(QualityKey.FAST, QualityKey.BALANCED, QualityKey.DETAILED)

    fun fit(insp: InspectionSummary?, profile: TargetPrinterProfile = TargetPrinterProfile.QIDI_Q2): Fit {
        if (insp == null || !insp.hasDimensions) return Fit.Unknown
        val x = insp.sizeXmm ?: return Fit.Unknown
        val y = insp.sizeYmm ?: return Fit.Unknown
        val z = insp.sizeZmm ?: return Fit.Unknown
        if (profile.fitsBed(x, y, z)) return Fit.Ok
        // Girar 90° na mesa também serve: só reprova se nem assim couber.
        if (profile.fitsBed(y, x, z)) return Fit.Ok
        val axes = buildList {
            if (minOf(x, y) > profile.bedXmm || maxOf(x, y) > maxOf(profile.bedXmm, profile.bedYmm)) add(AppText.get("largura"))
            if (z > profile.maxZmm) add(AppText.get("altura"))
            if (isEmpty()) add(AppText.get("tamanho"))
        }
        return Fit.TooBig(axes)
    }

    /** Tipo de material de um perfil/nome ("Generic PLA" → "PLA"). */
    fun materialOf(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val m = Regex("""(?i)\b(PLA|PETG|ABS|ASA|TPU|PA\d*|PC|PET|PVA|HIPS)\b""").find(name)?.groupValues?.get(1)?.uppercase()
        return m ?: name.trim().uppercase().takeIf { it.length <= 6 }
    }

    /** "200 × 230 × 39 mm" (inteiros; uma casa só abaixo de 10 mm). */
    fun sizeLabel(x: Double, y: Double, z: Double): String {
        fun f(v: Double) = if (v < 10.0) String.format(app.qiwi.q2.model.AppText.locale(), "%.1f", v) else Math.round(v).toString()
        return "${f(x)} × ${f(y)} × ${f(z)} mm"
    }

    fun summary(s: PrepareUiState): String {
        val material = s.selectedSpool?.material?.let { materialOf(it) } ?: materialOf(s.selectedFilament) ?: "PLA"
        val quality = processLabel(s)
        return "$material · $quality"
    }

    fun processLabel(s: PrepareUiState): String = s.projectHints?.layerHeightMm?.let {
        AppText.get("Camada do projeto: {0} mm", java.lang.String.format(AppText.locale(), "%.2f", it))
    } ?: AppText.get("Perfil da QIDI Q2")

    /** Precisa da caixa "Confio neste arquivo experimental" antes de preparar/enviar. */
    fun needsTrust(s: PrepareUiState): Boolean =
        (s.route as? RouteDecision.Use)?.experimental == true ||
            s.gcode?.sliced?.experimental == true ||
            (s.slicing as? SlicingState.Done)?.result?.experimental == true

    /** Mostra os 3 controles principais (material, qualidade, suportes) só quando há o que preparar. */
    fun showsDecisions(s: PrepareUiState): Boolean =
        s.model?.let { it.hasGeometry && it.format in PrepareUiState.SLICEABLE } == true && s.slicing !is SlicingState.Done

    /** Material mostrado como selecionado nos chips (carretel tem prioridade). */
    fun selectedMaterial(s: PrepareUiState): String? =
        s.selectedSpool?.material?.let { materialOf(it) } ?: materialOf(s.selectedFilament)

    fun phase(s: PrepareUiState, started: Boolean): Phase {
        if (s.currentReceipt != null) return Phase.SENT
        if (s.uploading) return Phase.SENDING
        when (val sl = s.slicing) {
            is SlicingState.Running -> return Phase.PREPARING
            is SlicingState.Failed -> return Phase.FAILED
            else -> Unit
        }
        if (s.verified != null) return Phase.READY
        if (s.gcode != null) {
            val r = s.report
            return when {
                s.gcodeError != null -> Phase.FAILED
                r != null && !r.passed -> if (started || s.slicing is SlicingState.Done) Phase.FAILED else Phase.SETUP
                s.gcodeBusy || r == null -> if (started || s.slicing is SlicingState.Done) Phase.VERIFYING else Phase.SETUP
                else -> Phase.SETUP
            }
        }
        return Phase.SETUP
    }

    fun steps(phase: Phase, s: PrepareUiState): List<FlowStep> {
        val labels = listOf(AppText.get("Preparando"), AppText.get("Verificando"), AppText.get("Enviando"))
        val st = when (phase) {
            Phase.SETUP -> listOf(StepStatus.PENDING, StepStatus.PENDING, StepStatus.PENDING)
            Phase.PREPARING -> listOf(StepStatus.ACTIVE, StepStatus.PENDING, StepStatus.PENDING)
            Phase.VERIFYING -> listOf(StepStatus.DONE, StepStatus.ACTIVE, StepStatus.PENDING)
            Phase.READY -> listOf(StepStatus.DONE, StepStatus.DONE, StepStatus.PENDING)
            Phase.SENDING -> listOf(StepStatus.DONE, StepStatus.DONE, StepStatus.ACTIVE)
            Phase.SENT -> listOf(StepStatus.DONE, StepStatus.DONE, StepStatus.DONE)
            Phase.FAILED -> when {
                s.slicing is SlicingState.Failed -> listOf(StepStatus.FAILED, StepStatus.PENDING, StepStatus.PENDING)
                else -> listOf(StepStatus.DONE, StepStatus.FAILED, StepStatus.PENDING)
            }
        }
        return labels.zip(st) { l, x -> FlowStep(l, x) }
    }

    /** Mensagem curta do motivo da falha (sem ids técnicos). */
    fun failureText(s: PrepareUiState): String? = when {
        s.slicing is SlicingState.Failed -> (s.slicing as SlicingState.Failed).reason
        s.gcodeError != null -> s.gcodeError
        s.report?.passed == false -> SendFailure.reportText(s.report, experimental = s.gcode?.sliced?.experimental == true)
        else -> null
    }

    /** Detalhes técnicos copiáveis da falha atual (pré-voo ou envio); null sem falha. */
    fun failureDetails(s: PrepareUiState): String? = when {
        s.report?.passed == false -> SendFailure.reportDetails(s.report, s.gcode)
        s.uploadError != null -> s.uploadErrorDetails
        else -> null
    }

    /** O botão principal deve estar habilitado? (a decisão de segurança continua no ViewModel/OperationPolicy). */
    fun canPrint(s: PrepareUiState, trusted: Boolean): Boolean = when {
        s.uploading || s.isSlicing -> false
        s.verified != null -> true
        s.canSlice -> !needsTrust(s) || trusted
        else -> false
    }

    /** Rótulo do botão principal por fase. */
    fun primaryLabel(phase: Phase, s: PrepareUiState): String = when (phase) {
        Phase.SETUP, Phase.FAILED -> AppText.get("Imprimir na Q2")
        Phase.PREPARING -> AppText.get("Preparando…")
        Phase.VERIFYING -> AppText.get("Verificando…")
        Phase.READY -> AppText.get("Imprimir na Q2")
        Phase.SENDING -> AppText.get("Enviando…")
        Phase.SENT -> AppText.get("Concluir")
    }

    /** Linha curta para impressora fora do ar; null se estiver bem ou ainda sem leitura. */
    fun offlineLine(s: PrepareUiState): String? =
        if (s.selectedPrinter != null && s.snapshotError != null && s.currentSnapshot == null && !s.snapshotBusy) AppText.get("Q2 offline — tentar de novo") else null

    /** Pílula da impressora: "QIDI Q2 · Pronta". */
    fun printerPill(name: String?, stateLabel: String?): String =
        listOfNotNull(name ?: AppText.get("Impressora"), stateLabel).joinToString(" · ")
}

/** Motivo SEMPRE visível do botão "Enviar" desabilitado (puro, testado). null = pode enviar. */
object SendBlocker {
    val TRUST_NEEDED: String get() = AppText.get("Falta confirmar o arquivo experimental (caixa acima).")

    /**
     * Mostrar o motivo sob o botão? Não quando um aviso da folha já diz a mesma coisa (erro do preparo/arquivo,
     * cancelamento, sem lugar para preparar, item sem arquivo) nem quando a caixa de confirmação está ao lado.
     */
    fun showInline(reason: String): Boolean {
        val source = AppText.original(reason)
        return !(source.startsWith("Erro") || reason == TRUST_NEEDED || source.startsWith("Preparo cancelado") ||
            source.startsWith("Sem lugar para preparar") || source.startsWith("Este item não tem") ||
            source == "O arquivo não passou na verificação de segurança.")
    }

    fun reason(s: PrepareUiState, uploadDenied: String?): String? {
        if (s.uploading) return AppText.get("Enviando…")
        s.modelError?.let { return AppText.get("Erro: {0}", it) }
        if (s.currentReceipt != null) return null
        when (val sl = s.slicing) {
            is SlicingState.Running -> return "Preparando… ${sl.percent}%"
            is SlicingState.Failed -> return AppText.get("Erro no preparo: {0}", sl.reason.take(120))
            SlicingState.Cancelled -> return AppText.get("Preparo cancelado. Toque numa placa ou em Mudar opções para tentar de novo.")
            else -> Unit
        }
        if (s.verified != null) return uploadDenied ?: if (StartRules.needsUnlock(s)) StartRules.UNLOCK_NEEDED else FilamentAdvice.blocker(s)
        val g = s.gcode
        if (g != null) {
            if (s.gcodeBusy) return AppText.get("Verificando o arquivo…")
            if (g.sliced?.experimental == true && !s.userConfirmedProfile) return TRUST_NEEDED
            s.gcodeError?.let { return AppText.get("Erro: {0}", it.take(120)) }
            if (s.report?.passed == false) return AppText.get("O arquivo não passou na verificação de segurança.")
            return AppText.get("Verificando o arquivo…")
        }
        val sliceable = s.model?.let { it.hasGeometry && it.format in PrepareUiState.SLICEABLE } == true
        return when {
            s.model == null -> AppText.get("Carregando o modelo…")
            !sliceable -> AppText.get("Este item não tem arquivo 3MF/STL para preparar.")
            s.serverLoading -> AppText.get("Procurando onde preparar…")
            s.route is RouteDecision.NoEngine -> AppText.get("Sem lugar para preparar: ") + noEngineText(s.route as RouteDecision.NoEngine)
            s.needsConsent -> AppText.get("Confirme o envio do modelo ao seu PC.")
            s.model.format == app.qiwi.q2.model.ModelFormat.THREE_MF && !s.projectInfoLoaded -> "Lendo o projeto…"
            else -> AppText.get("Preparando…")
        }
    }

    /** Motivo curto da recusa do roteador, sem ids internos (ex.: "phone-orca-core"). */
    fun noEngineText(d: RouteDecision.NoEngine): String =
        d.reasons.firstOrNull { !AppText.original(it).startsWith("Nenhum motor") }
            ?.replace(Regex("\\s*\\([^)]*\\)"), "")?.replace("motor", "preparo")?.take(120)
            ?: AppText.get("nenhum preparo disponível agora.")
}
