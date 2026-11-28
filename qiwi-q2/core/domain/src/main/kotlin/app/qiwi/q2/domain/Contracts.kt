package app.qiwi.q2.domain

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.gcode.VerifiedGCode
import app.qiwi.q2.model.CameraEndpoint
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrintJobId
import app.qiwi.q2.model.PrintRecord
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.PrinterFile
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.RemoteFile
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.UploadReceipt
import kotlinx.coroutines.flow.Flow

/** Falhas tipadas com mensagem pt-BR orientada a ação (Plano §14 "Estados globais"). */
sealed class PrinterError(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause) {
    class Unreachable(cause: Throwable? = null) :
        PrinterError(AppText.get("QIDI Q2 não foi encontrada na rede. Verifique o Wi‑Fi e tente novamente ou informe o IP."), cause)
    class Unauthorized : PrinterError(AppText.get("A impressora exige autenticação. Configure a chave de API nas configurações do dispositivo."))
    class NotSupported(feature: String) : PrinterError(AppText.get("Este firmware não oferece \"{0}\".", feature))
    class Blocked(val reason: String) : PrinterError(reason)
    class Remote(val code: Int, message: String) : PrinterError(AppText.get("A impressora respondeu com erro ({0}): {1}", code, message))
    class Protocol(detail: String) : PrinterError(AppText.get("Resposta inesperada da impressora: {0}", detail))
    class UnknownOutcome(action: String) :
        PrinterError(AppText.get("Status desconhecido após \"{0}\" — confira a QIDI Q2 antes de tentar novamente.", action))
}

/**
 * O que foi visto na Q2 depois de pedir o início: [state] é PRINTING ou HEATING (arquivo ativo),
 * [filename] o arquivo que a Q2 reporta em `print_stats`, [message] a mensagem do Klipper (pode ser null).
 */
data class PrintStartObserved(val state: PrinterState, val filename: String?, val message: String?)

/** Contrato do conector de impressora (Plano §16, ADR-02). */
interface PrinterAdapter {
    val endpoint: Endpoint
    suspend fun probe(): ProbeResult
    suspend fun capabilities(): PrinterCapabilities
    /** Fluxo contínuo de snapshots; emite OFFLINE/UNKNOWN em falha, nunca inventa estado. */
    fun status(): Flow<PrinterSnapshot>
    suspend fun snapshotOnce(): Result<PrinterSnapshot>
    suspend fun listFiles(): Result<List<PrinterFile>>
    /** Envia SEM iniciar a impressão (print=false sempre). */
    suspend fun upload(gcode: VerifiedGCode): Result<UploadReceipt>
    /**
     * Confirma, DEPOIS do upload e ANTES do start, que a Q2 lista o arquivo (nome exato do recibo e
     * tamanho igual). Só leitura. Falha com mensagem clara se não listar; nesse caso nada deve ser iniciado.
     */
    suspend fun confirmUploaded(receipt: UploadReceipt): Result<RemoteFile>
    /** Pede o início. Exige [UserApproval] de START amarrada ao sha256 do recibo. Nunca repetido automaticamente. */
    suspend fun start(receipt: UploadReceipt, approval: UserApproval): Result<PrintJobId>
    /**
     * Depois do [start] (inclusive depois de `UnknownOutcome`): observa `print_stats`/`webhooks` até a
     * impressão estar ativa (PRINTING, ou HEATING com arquivo ativo) ou até dar erro, com a mensagem do
     * Klipper. Só leitura. Se o tempo acabar sem prova, falha com `UnknownOutcome` (o estado real é
     * desconhecido: a UI deve mandar conferir a Q2, nunca reenviar o início).
     */
    suspend fun awaitPrintStart(timeoutMs: Long = 90_000): Result<PrintStartObserved>
    suspend fun pause(approval: UserApproval): Result<Unit>
    suspend fun resume(approval: UserApproval): Result<Unit>
    suspend fun cancel(approval: UserApproval): Result<Unit>
    suspend fun getHistory(limit: Int = 50): Result<List<PrintRecord>>
    suspend fun cameras(): Result<List<CameraEndpoint>>
}
