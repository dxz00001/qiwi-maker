package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.domain.PrinterAdapter
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold

/**
 * Estado ao vivo de uma impressora para a UI. [current] é a leitura mais recente (pode ser OFFLINE);
 * [lastData] é a última leitura com dados úteis, mostrada como "último dado" quando cai.
 */
data class LiveStatus(
    val current: PrinterSnapshot? = null,
    val lastData: PrinterSnapshot? = null,
    val error: String? = null,
    val connecting: Boolean = true,
) {
    val isOffline: Boolean
        get() = error != null || current?.state == PrinterState.OFFLINE

    /** Estado exibido: nunca "online" sem leitura. */
    val displayState: PrinterState
        get() = when {
            current == null && error == null -> PrinterState.CONNECTING
            isOffline -> PrinterState.OFFLINE
            else -> current?.state ?: PrinterState.UNKNOWN
        }
}

private sealed class LiveEvent {
    data class Snap(val snapshot: PrinterSnapshot) : LiveEvent()
    data class Fail(val message: String) : LiveEvent()
}

object LiveStatusReducer {
    fun hasData(s: PrinterSnapshot): Boolean = s.state != PrinterState.OFFLINE && s.state != PrinterState.CONNECTING

    fun onSnapshot(acc: LiveStatus, s: PrinterSnapshot): LiveStatus = LiveStatus(
        current = s,
        lastData = if (hasData(s)) s else acc.lastData,
        error = null,
        connecting = false,
    )

    fun onFailure(acc: LiveStatus, message: String): LiveStatus = acc.copy(error = message, connecting = false)

    /** Offline com chave recusada → mensagem específica em vez de "não encontrada". */
    fun withAdapterError(st: LiveStatus, lastError: PrinterError?): LiveStatus =
        if (st.isOffline && lastError is PrinterError.Unauthorized) st.copy(error = AUTH_REJECTED_MESSAGE) else st
}

val AUTH_REJECTED_MESSAGE: String get() = AppText.get("A impressora recusou a chave de API. Confira a chave e teste a conexão novamente.")

/**
 * Coleta [PrinterAdapter.status] tratando falhas como OFFLINE (sem inventar valores).
 * [lastError] permite trocar "não encontrada" por "recusou a chave" quando o adaptador sabe o motivo.
 * Falhas em [onLiveSnapshot] (ex.: gravar lastSeen) nunca derrubam o polling.
 */
fun liveStatusFlow(
    adapter: PrinterAdapter,
    lastError: () -> PrinterError? = { null },
    onLiveSnapshot: suspend (PrinterSnapshot) -> Unit = {},
): Flow<LiveStatus> =
    adapter.status()
        .onEach { s ->
            if (s.origin == DataOrigin.LIVE && LiveStatusReducer.hasData(s)) {
                try {
                    onLiveSnapshot(s)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // ignorado de propósito: efeito colateral não pode parar a leitura de status
                }
            }
        }
        .map<PrinterSnapshot, LiveEvent> { LiveEvent.Snap(it) }
        .catch { e ->
            val msg = when (e) {
                is PrinterError.Unauthorized -> AUTH_REJECTED_MESSAGE
                is PrinterError -> e.userMessage
                else -> PrinterError.Unreachable(e).userMessage
            }
            emit(LiveEvent.Fail(msg))
        }
        .runningFold(LiveStatus()) { acc, ev ->
            when (ev) {
                is LiveEvent.Snap -> LiveStatusReducer.onSnapshot(acc, ev.snapshot)
                is LiveEvent.Fail -> LiveStatusReducer.onFailure(acc, ev.message)
            }
        }
        .map { st -> LiveStatusReducer.withAdapterError(st, lastError()) }

/** Fluxo ao vivo de uma impressora salva (o adaptador é criado fora da main thread). */
fun liveStatusFor(
    connections: PrinterConnections,
    printer: PrinterEntity,
    onLiveSnapshot: suspend (PrinterSnapshot) -> Unit = {},
): Flow<LiveStatus> = flow {
    val adapter = connections.adapterFor(printer)
    emitAll(liveStatusFlow(adapter, { connections.lastErrorOf(adapter) }, onLiveSnapshot))
}
