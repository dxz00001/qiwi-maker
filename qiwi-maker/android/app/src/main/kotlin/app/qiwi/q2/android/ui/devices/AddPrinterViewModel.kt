package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.printer.NetworkPolicy
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.ProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AddPrinterUiState(
    val name: String = "QIDI Q2",
    val host: String = "",
    val apiKey: String = "",
    val hostError: String? = null,
    val testing: Boolean = false,
    val probe: ProbeResult? = null,
    val probeError: String? = null,
    val saving: Boolean = false,
    val savedId: String? = null,
    val saveError: String? = null,
)

/** Resultado da validação do campo de host (puro, testável). */
object HostInput {
    fun parse(text: String, lanOnly: Boolean): Result<Endpoint> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException(AppText.get("Informe o IP ou nome da impressora.")))
        val ep = try {
            Endpoint.parse(text)
        } catch (e: IllegalArgumentException) {
            return Result.failure(IllegalArgumentException(e.message ?: AppText.get("Endereço inválido.")))
        }
        NetworkPolicy.lanOnlyViolation(ep.host, lanOnly)?.let { return Result.failure(IllegalArgumentException(it)) }
        return Result.success(ep)
    }
}

/** Mensagem do "Testar conexão" (pura, testável). */
object ProbeMessages {
    val AUTH: String get() = AppText.get("A impressora exige chave de API ou recusou a chave informada.")
    val UNREACHABLE: String get() = AppText.get("QIDI Q2 não foi encontrada na rede. Verifique o Wi‑Fi e tente novamente ou informe o IP.")

    fun problemFor(r: ProbeResult): String? {
        val authFailed = r.steps.any { it.httpStatus == 401 || it.httpStatus == 403 }
        return when {
            authFailed || (!r.reachable && r.capabilities.authRequired) -> AUTH
            !r.reachable -> UNREACHABLE
            else -> null
        }
    }
}

class AddPrinterViewModel(
    private val printers: PrinterRepository,
    private val connections: PrinterConnections,
    private val audit: AuditRepository,
    settings: SettingsStore,
) : ViewModel() {
    private val _state = MutableStateFlow(AddPrinterUiState())
    val state: StateFlow<AddPrinterUiState> = _state.asStateFlow()

    val simulatorEnabled: StateFlow<Boolean> =
        settings.settings.map { it.simulatorEnabled }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    private val lanOnly: StateFlow<Boolean> =
        settings.settings.map { it.lanOnly }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val probes = LatestPrinterProbe(
        scope = viewModelScope,
        probe = { ep, key ->
            val result = withContext(Dispatchers.IO) { connections.transientAdapter(ep, key).probe() }
            audit.record("PROBE", null, if (result.reachable) AppText.get("OK") else AppText.get("INALCANÇÁVEL"), "destino=${ep.host}:${ep.port}")
            result
        },
        onStart = { _state.update { it.copy(testing = true, probe = null, probeError = null) } },
        onResult = { result -> _state.update { it.copy(testing = false, probe = result, probeError = ProbeMessages.problemFor(result)) } },
        onFailure = { e -> _state.update { it.copy(testing = false, probeError = e.message ?: AppText.get("Falha na sondagem.")) } },
    )

    fun setName(v: String) {
        if (!_state.value.saving) _state.update { it.copy(name = v.take(60)) }
    }

    fun setHost(v: String) {
        if (_state.value.saving) return
        val host = v.trim().take(255)
        if (host == _state.value.host) return
        probes.invalidate()
        _state.update { it.copy(host = host, hostError = null, testing = false, probe = null, probeError = null) }
    }

    fun setApiKey(v: String) {
        if (_state.value.saving) return
        val key = v.trim().take(512)
        if (key == _state.value.apiKey) return
        probes.invalidate()
        _state.update { it.copy(apiKey = key, testing = false, probe = null, probeError = null) }
    }

    private fun endpointOrError(): Endpoint? {
        val r = HostInput.parse(_state.value.host, lanOnly.value)
        val ep = r.getOrNull()
        if (ep == null) _state.update { it.copy(hostError = r.exceptionOrNull()?.message ?: AppText.get("Endereço inválido.")) }
        return ep
    }

    /** Sondagem SOMENTE LEITURA (GETs). Não aquece, não move, não inicia. */
    fun testConnection() {
        if (_state.value.saving || _state.value.savedId != null) return
        val ep = endpointOrError() ?: return
        probes.start(ep, _state.value.apiKey.ifBlank { null })
    }

    fun save() {
        val s = _state.value
        if (s.saving || s.savedId != null) return
        val ep = endpointOrError() ?: return
        // Só aproveita a sondagem se ela foi feita para este mesmo endereço.
        val probe = s.probe?.takeIf { it.endpoint == ep }
        probes.invalidate()
        // Reserve synchronously: another tap must not enqueue a second insert before launch runs.
        _state.update { it.copy(saving = true, testing = false, saveError = null) }
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.IO) { printers.addPrinter(s.name, ep, s.apiKey.ifBlank { null }, probe) }
                _state.update { it.copy(saving = false, savedId = id) }
                audit.record("ADD_PRINTER", id, AppText.get("OK"), "destino=${ep.host}:${ep.port}; chave_api=${if (s.apiKey.isBlank()) "não" else "sim"}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The printer may already be committed even when writing its audit entry fails.
                if (_state.value.savedId == null) _state.update { it.copy(saving = false, saveError = AppText.get("Não foi possível salvar a impressora: {0}", e.message ?: AppText.get("erro desconhecido"))) }
            }
        }
    }

    fun addSimulator() {
        if (_state.value.saving || _state.value.savedId != null) return
        probes.invalidate()
        _state.update { it.copy(saving = true, testing = false, saveError = null) }
        viewModelScope.launch {
            try {
                val id = printers.addSimulator()
                _state.update { it.copy(saving = false, savedId = id) }
                audit.record("ADD_SIMULATOR", id, AppText.get("OK"), AppText.get("simulador de demonstração"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_state.value.savedId == null) _state.update { it.copy(saving = false, saveError = AppText.get("Não foi possível adicionar o simulador: {0}", e.message ?: AppText.get("erro desconhecido"))) }
            }
        }
    }
}

/** Owns one read-only request. Changing input invalidates its identity even after A → B → A. */
internal class LatestPrinterProbe(
    private val scope: CoroutineScope,
    private val probe: suspend (Endpoint, String?) -> ProbeResult,
    private val onStart: () -> Unit,
    private val onResult: (ProbeResult) -> Unit,
    private val onFailure: (Exception) -> Unit,
) {
    private var generation = 0L
    private var job: Job? = null

    fun invalidate() {
        generation++
        job?.cancel()
        job = null
    }

    fun start(endpoint: Endpoint, apiKey: String?) {
        invalidate()
        val request = generation
        onStart()
        job = scope.launch {
            try {
                val result = probe(endpoint, apiKey)
                ensureActive()
                if (generation == request) onResult(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == request) onFailure(e)
            }
        }
    }
}
