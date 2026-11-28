package app.qiwi.q2.android.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.printer.LiveStatus
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.android.printer.liveStatusFor
import app.qiwi.q2.domain.SafetyGate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Throttle de gravação de lastSeenAt (evita escrever no banco a cada 2 s). */
class LastSeenWriter(private val printers: PrinterRepository, private val minIntervalMs: Long = 30_000) {
    private val lastWrite = HashMap<String, Long>()

    suspend fun maybeWrite(printerId: String, at: Long) {
        val prev = lastWrite[printerId]
        if (prev == null || at - prev >= minIntervalMs) {
            lastWrite[printerId] = at
            printers.markSeen(printerId, at)
        }
    }
}

class DevicesViewModel(
    private val printers: PrinterRepository,
    private val connections: PrinterConnections,
    settings: SettingsStore,
) : ViewModel() {
    private val seen = LastSeenWriter(printers)
    private val flows = HashMap<String, StateFlow<LiveStatus>>()

    /** null = ainda carregando. */
    val printerList: StateFlow<List<PrinterEntity>?> =
        printers.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val gate: StateFlow<SafetyGate> =
        settings.settings.map { it.safetyGate }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SafetyGate.DEFAULT)

    /** Status ao vivo coletado só enquanto o card está visível (WhileSubscribed + collectAsStateWithLifecycle). */
    fun statusFor(p: PrinterEntity): StateFlow<LiveStatus> {
        val key = "${p.id}|${p.host}|${p.port}|${p.useTls}|${p.hasApiKey}"
        return flows.getOrPut(key) {
            liveStatusFor(connections, p) { s -> seen.maybeWrite(p.id, s.receivedAtMillis) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveStatus())
        }
    }
}
