package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.SlicingValidation
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.UploadReceipt

/** Etapas do "Imprimir na Q2" depois do [Imprimir] do dono. */
enum class StartStage(private val labelSource: String) {
    SENDING("Enviando"), CONFIRMING("Confirmando na Q2"), STARTING("Iniciando"), PRINTING("Imprimindo")
;
    val label: String get() = AppText.get(labelSource)
}

/** Estado do fluxo completo (liberação → envio → confirmação → início → observação). */
data class StartFlowState(
    /** Em andamento (alguma etapa rodando). */
    val active: Boolean = false,
    val stage: StartStage? = null,
    /** "Imprimindo!": a Q2 começou. */
    val done: Boolean = false,
    val failedAt: StartStage? = null,
    val error: String? = null,
    val details: String? = null,
    /** Só vira true depois de confirmar que a impressão NÃO começou (e o início não ficou com resultado desconhecido). */
    val canRetryStart: Boolean = false,
    /** Prova do envio: nome e tamanho que a Q2 LISTA. */
    val remoteName: String? = null,
    val remoteSizeBytes: Long? = null,
    /** Observação curta da etapa atual (ex.: "Ajustando o slot do Box…"). */
    val note: String? = null,
) {
    val visible: Boolean get() = active || done || error != null
}

/** Erro já traduzido para a tela. [definite] = a Q2 recusou/falhou de forma clara (não é "resultado desconhecido"). */
data class FlowError(val message: String, val details: String, val definite: Boolean)

/** Regras puras do fluxo (testadas): nada aqui fala com a rede. */
object StartRules {
    val UNLOCK_NEEDED: String get() = AppText.get("Falta liberar a impressão remota (uma vez).")
    val NOT_LISTED: String get() = AppText.get("A Q2 não lista o arquivo enviado. Não vou iniciar a impressão.")
    val UNKNOWN_OUTCOME: String get() = AppText.get("Não deu para saber se a impressão começou. Confira na tela da Q2 antes de tentar de novo.")
    val SELECTION_CHANGED: String get() = AppText.get("O envio terminou, mas o arquivo ou a impressora selecionada mudou. Confira o histórico antes de continuar.")

    /** Ignore display/last-seen updates, but never retarget an already approved print. TOFU may
     * legitimately fill an initially absent fingerprint during the upload/identity check. */
    internal fun samePrinterDestination(expected: PrinterEntity?, current: PrinterEntity?): Boolean =
        expected != null && current != null && expected.id == current.id &&
            expected.host == current.host && expected.port == current.port && expected.useTls == current.useTls &&
            expected.isSimulated == current.isSimulated && expected.hasApiKey == current.hasApiKey &&
            (expected.fingerprint == null || expected.fingerprint == current.fingerprint)

    /** Bind every suspended step to the file, destination and filament consent the owner confirmed. */
    internal fun samePrintSelection(expected: PrepareUiState, current: PrepareUiState, receipt: UploadReceipt? = null): Boolean =
        samePrinterDestination(expected.selectedPrinter, current.selectedPrinter) &&
            expected.gcode == current.gcode && expected.verified != null &&
            expected.verified.sha256 == current.verified?.sha256 &&
            expected.verified.remoteFileName == current.verified?.remoteFileName &&
            expected.userConfirmedProfile == current.userConfirmedProfile &&
            expected.boxChoice == current.boxChoice && expected.boxAck == current.boxAck &&
            (receipt == null || current.currentReceipt == receipt)

    /**
     * Confiança para o início: SOMENTE quando o dono marcou "Confio neste arquivo experimental" para ESTE arquivo
     * (fatiador experimental) e a verificação de segurança o aprovou (`verified`).
     */
    fun experimentalTrusted(s: PrepareUiState): Boolean =
        s.gcode?.sliced?.experimental == true && s.userConfirmedProfile && s.verified != null

    /** Validação entregue à OperationPolicy no START. */
    fun validation(trusted: Boolean): SlicingValidation =
        if (trusted) SlicingValidation(experimentalTrusted = true) else SlicingValidation()

    fun needsUnlock(s: PrepareUiState): Boolean = s.selectedPrinter != null && !s.gate.physicalActionsUnlocked

    /** A Q2 já está aquecendo/imprimindo (observação do adaptador)? */
    fun isActive(state: PrinterState): Boolean = state == PrinterState.HEATING || state == PrinterState.PRINTING

    /** Tradução de erros do início/envio (puro): mensagem curta + detalhes copiáveis. */
    fun mapError(t: Throwable?, what: String): FlowError {
        val details = buildString {
            appendLine("etapa=$what")
            when (t) {
                is PrinterError.Remote -> appendLine("HTTP ${t.code}: ${t.userMessage}")
                is PrinterError -> appendLine("${t::class.simpleName}: ${t.userMessage}")
                null -> appendLine(AppText.get("sem exceção"))
                else -> appendLine("${t::class.simpleName}: ${t.message}")
            }
            t?.cause?.let { appendLine("causa: ${it::class.simpleName}: ${it.message}") }
        }.trimEnd()
        return when (t) {
            is PrinterError.UnknownOutcome -> FlowError(UNKNOWN_OUTCOME, details, definite = false)
            is PrinterError.Unreachable -> FlowError(AppText.get("A Q2 não respondeu. Confira o Wi‑Fi e tente de novo."), details, definite = true)
            is PrinterError.Unauthorized -> FlowError(AppText.get("A Q2 pede a chave de API. Configure na aba Impressora."), details, definite = true)
            is PrinterError.Blocked -> FlowError(t.reason.take(160), details, definite = true)
            is PrinterError.Remote -> FlowError(t.userMessage.take(160), details, definite = true)
            is PrinterError -> FlowError(t.userMessage.take(160), details, definite = true)
            else -> FlowError("Falha: ${t?.message ?: "erro desconhecido"}".take(160), details, definite = true)
        }
    }

    fun steps(f: StartFlowState): List<FlowStep> = StartStage.entries.map { st ->
        val status = when {
            f.failedAt == st -> StepStatus.FAILED
            f.done -> StepStatus.DONE
            f.failedAt != null -> if (st.ordinal < f.failedAt.ordinal) StepStatus.DONE else StepStatus.PENDING
            f.stage == null -> StepStatus.PENDING
            st.ordinal < f.stage.ordinal -> StepStatus.DONE
            st == f.stage -> StepStatus.ACTIVE
            else -> StepStatus.PENDING
        }
        FlowStep(st.label, status)
    }

    /** "Confirmado na Q2: nome.gcode · 1,2 MB" (puro). */
    fun confirmedLine(name: String?, size: Long?): String? {
        if (name == null) return null
        val mb = size?.takeIf { it > 0 }?.let { String.format(app.qiwi.q2.model.AppText.locale(), " · %.1f MB", it / 1_048_576.0) }.orEmpty()
        return AppText.get("Confirmado na Q2: {0}{1}", name.substringAfterLast('/'), mb)
    }
}

/** Atalhos entre telas (pilha simples): "Ver arquivos da Q2" abre a aba Impressora já na lista de arquivos. */
object DeviceNavHints {
    @Volatile var openFiles: Boolean = false
    fun consumeFiles(): Boolean = openFiles.also { openFiles = false }
}
