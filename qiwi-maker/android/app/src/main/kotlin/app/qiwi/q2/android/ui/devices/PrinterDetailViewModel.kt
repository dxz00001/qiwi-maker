package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.android.data.db.endpoint
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.repo.ProbeRecord
import app.qiwi.q2.android.printer.IdentityRules
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.printer.CameraErrors
import app.qiwi.q2.android.printer.ConsoleLine
import app.qiwi.q2.android.printer.ConsoleRules
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.printer.ControlUnlock
import app.qiwi.q2.android.printer.ExtrasJson
import app.qiwi.q2.android.printer.DiagnosticExport
import app.qiwi.q2.android.printer.FilamentDetect
import app.qiwi.q2.android.printer.PrinterFilament
import app.qiwi.q2.android.printer.KlipperText
import app.qiwi.q2.android.printer.PrinterExtrasClient
import app.qiwi.q2.domain.SafetyGate
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.android.printer.CameraUrlResolver
import app.qiwi.q2.android.printer.LiveStatus
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.android.printer.ProbeJson
import app.qiwi.q2.android.printer.liveStatusFor
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.SlicingValidation
import app.qiwi.q2.domain.UserApproval
import app.qiwi.q2.model.CameraEndpoint
import app.qiwi.q2.model.PrintRecord
import app.qiwi.q2.model.PrinterFile
import app.qiwi.q2.model.ProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import app.qiwi.q2.printer.moonraker.MjpegCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll

sealed class LoadState<out T> {
    data object Idle : LoadState<Nothing>()
    data object Loading : LoadState<Nothing>()
    data class Loaded<T>(val data: T) : LoadState<T>()
    data class Failed(val message: String) : LoadState<Nothing>()
}

sealed class CameraFrame {
    data object Loading : CameraFrame()
    data class Image(val bitmap: ImageBitmap, val atMillis: Long) : CameraFrame()
    data class Unavailable(val reason: String, val last: Image?) : CameraFrame()
}

private const val MAX_STREAM_FAILURES = 4

@OptIn(ExperimentalCoroutinesApi::class)
class PrinterDetailViewModel(
    private val printerId: String,
    private val printers: PrinterRepository,
    private val connections: PrinterConnections,
    private val audit: AuditRepository,
    private val settingsStore: SettingsStore,
    private val clock: () -> Long,
    spools: SpoolRepository? = null,
    /** Cache de miniaturas da impressora (filesDir/thumbs/printer). */
    private val thumbDir: java.io.File? = null,
    private val library: app.qiwi.q2.android.data.repo.LibraryRepository? = null,
    private val thumbnails: app.qiwi.q2.android.library.ThumbnailRepository? = null,
) : ViewModel() {
    /** Inventário de carretéis (aba Filamento). */
    val spoolList: StateFlow<List<SpoolEntity>> =
        (spools?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Associa o carretel ao "Ext" desta impressora (só no app; nada é enviado à máquina). */
    fun setSpool(spoolId: String?) {
        viewModelScope.launch { settingsStore.setPrinterSpool(printerId, spoolId) }
    }

    private val spoolRepo = spools

    /**
     * Preço por kg do filamento na extrusora: grava no carretel associado (se houver) ou como preço
     * padrão da bobina externa. null apaga. Só no app.
     */
    fun setPricePerKg(price: Double?, spool: SpoolEntity?) {
        viewModelScope.launch {
            if (spool != null && spoolRepo != null) {
                runCatching {
                    spoolRepo.save(spool.id, spool.material, spool.brand, spool.colorHex, spool.initialGrams,
                        spool.remainingGrams, price, spool.filamentPreset, spool.notes)
                }
            } else {
                settingsStore.setDefaultPricePerKg(price)
            }
        }
    }

    /** Box/bobina externa lidos da Q2 (null = ainda não lido ou sem resposta). */
    private val _box = MutableStateFlow<app.qiwi.q2.android.printer.BoxState?>(null)
    val box: StateFlow<app.qiwi.q2.android.printer.BoxState?> = _box.asStateFlow()

    private val seen = LastSeenWriter(printers)
    private val retry = MutableStateFlow(0)

    val printer: StateFlow<PrinterEntity?> =
        printers.observe(printerId).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val appSettings: StateFlow<AppSettings> =
        settingsStore.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private data class ConnKey(val id: String, val host: String, val port: Int, val useTls: Boolean, val hasKey: Boolean, val simulated: Boolean)

    /** Coleta status() só com assinantes (tela visível); "Reconectar" reinicia a coleta. */
    val live: StateFlow<LiveStatus> = combine(
        printer.map { p -> p?.let { ConnKey(it.id, it.host, it.port, it.useTls, it.hasApiKey, it.isSimulated) } }.distinctUntilChanged(),
        retry,
    ) { key, n -> key to n }
        .flatMapLatest { (key, _) ->
            val p = printer.value
            if (key == null || p == null) emptyFlow()
            else liveStatusFor(connections, p) { s -> seen.maybeWrite(p.id, s.receivedAtMillis) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveStatus())

    private val _files = MutableStateFlow<LoadState<List<PrinterFile>>>(LoadState.Idle)
    val files: StateFlow<LoadState<List<PrinterFile>>> = _files.asStateFlow()

    private val _history = MutableStateFlow<LoadState<List<PrintRecord>>>(LoadState.Idle)
    val remoteHistory: StateFlow<LoadState<List<PrintRecord>>> = _history.asStateFlow()

    private val _cameras = MutableStateFlow<LoadState<List<CameraEndpoint>>>(LoadState.Idle)
    val cameras: StateFlow<LoadState<List<CameraEndpoint>>> = _cameras.asStateFlow()

    private val _probe = MutableStateFlow<LoadState<ProbeResult?>>(LoadState.Idle)
    val probe: StateFlow<LoadState<ProbeResult?>> = _probe.asStateFlow()

    /** Aviso de identidade divergente encontrado no diagnóstico. */
    private val _probeWarning = MutableStateFlow<String?>(null)
    val probeWarning: StateFlow<String?> = _probeWarning.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _busyAction = MutableStateFlow<PrinterAction?>(null)
    val busyAction: StateFlow<PrinterAction?> = _busyAction.asStateFlow()

    private val _deleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

    fun reconnect() {
        retry.value = retry.value + 1
    }

    fun loadFiles() = load(_files) { p -> connections.adapterFor(p).listFiles() }

    fun loadHistory() = load(_history) { p -> connections.adapterFor(p).getHistory(50) }

    fun loadCameras() = load(_cameras) { p -> connections.adapterFor(p).cameras() }

    /** Último ProbeResult salvo; [rerun] faz nova sondagem somente leitura. */
    fun loadProbe(rerun: Boolean) {
        viewModelScope.launch {
            val p = printers.get(printerId)
            if (p == null) {
                _probe.value = LoadState.Failed(AppText.get("Impressora não encontrada."))
                return@launch
            }
            if (!rerun) {
                _probe.value = LoadState.Loaded(ProbeJson.decode(p.lastProbeJson))
                return@launch
            }
            _probe.value = LoadState.Loading
            _probeWarning.value = null
            try {
                val r = connections.adapterFor(p).probe()
                val record = if (p.isSimulated) null else printers.recordProbe(p.id, r)
                when (record) {
                    is ProbeRecord.OtherMachine -> {
                        val warning = IdentityRules.otherMachineMessage(record.hostname)
                        audit.record("PROBE", p.id, "IDENTIDADE_DIVERGENTE", "destino=${p.host}:${p.port}; salvo=${p.fingerprint}; encontrado=${r.fingerprint}")
                        _probeWarning.value = warning
                    }
                    is ProbeRecord.Saved -> {
                        record.tofuFingerprint?.let { fp ->
                            audit.record("TOFU_FINGERPRINT", p.id, AppText.get("OK"), AppText.get("identidade fixada no diagnóstico: {0}", fp))
                        }
                        audit.record("PROBE", p.id, if (r.reachable) AppText.get("OK") else AppText.get("INALCANÇÁVEL"), "destino=${p.host}:${p.port}")
                    }
                    else -> audit.record("PROBE", p.id, if (r.reachable) AppText.get("OK") else AppText.get("INALCANÇÁVEL"), "destino=${p.host}:${p.port}")
                }
                _probe.value = LoadState.Loaded(r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _probe.value = LoadState.Failed(connections.messageFor(e, p))
            }
        }
    }

    private fun <T> load(target: MutableStateFlow<LoadState<T>>, block: suspend (PrinterEntity) -> Result<T>) {
        viewModelScope.launch {
            val p = printers.get(printerId)
            if (p == null) {
                target.value = LoadState.Failed(AppText.get("Impressora não encontrada."))
                return@launch
            }
            target.value = LoadState.Loading
            val r = block(p)
            target.value = r.fold(onSuccess = { LoadState.Loaded(it) }, onFailure = { LoadState.Failed(connections.messageFor(it, p)) })
        }
    }

    /** Último erro técnico da câmera (classe + mensagem sem parâmetros), só para o Diagnóstico. */
    private val _cameraDiagnostic = MutableStateFlow<String?>(null)
    val cameraDiagnostic: StateFlow<String?> = _cameraDiagnostic.asStateFlow()

    private fun noteCameraError(e: Throwable, source: String = "snapshot") {
        val at = Formatters.dateTime(clock()) ?: ""
        _cameraDiagnostic.value = "[$source] ${CameraErrors.classify(e).name} · ${CameraErrors.technicalDetail(e)} · $at"
    }

    /** Snapshot periódico (~1 s) da câmera; erro mantém o último quadro e mostra o motivo. */
    fun cameraFeed(camera: CameraEndpoint, initialLast: CameraFrame.Image? = null, periodMs: Long = 1_000): Flow<CameraFrame> {
        val p = printer.value ?: return flow { emit(CameraFrame.Unavailable(AppText.get("Impressora não encontrada."), null)) }
        val endpoint = p.endpoint()
        return flow {
            if (p.isSimulated) {
                emit(CameraFrame.Unavailable(AppText.get("O simulador não tem câmera."), null))
                return@flow
            }
            val resolved = CameraUrlResolver.resolve(endpoint, camera.snapshotUrl, appSettings.value.lanOnly)
            if (resolved is CameraUrlResolver.Resolved.Refused) {
                emit(CameraFrame.Unavailable(resolved.reason, null))
                return@flow
            }
            val ok = resolved as CameraUrlResolver.Resolved.Ok
            // Chave só para o mesmo host e nunca por http quando a impressora usa TLS.
            val key = if (p.hasApiKey && CameraUrlResolver.mayAttachApiKey(endpoint, ok.url)) printers.apiKeyFor(p.id) else null
            var last: CameraFrame.Image? = initialLast
            if (last == null) emit(CameraFrame.Loading)
            var failures = 0
            while (true) {
                try {
                    val bmp = CameraSnapshotFetcher.fetch(ok.url, key)
                    val img = CameraFrame.Image(bmp.asImageBitmap(), clock())
                    last = img
                    failures = 0
                    emit(img)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OutOfMemoryError) {
                    failures++
                    noteCameraError(e)
                    emit(CameraFrame.Unavailable(CameraErrors.friendly(e), last))
                } catch (e: Exception) {
                    failures++
                    noteCameraError(e)
                    emit(CameraFrame.Unavailable(CameraErrors.friendly(e), last))
                }
                delay(if (failures >= 3) 5_000 else periodMs)
            }
        }
    }

    /**
     * Vídeo ao vivo (MJPEG do streamUrl, só no MESMO host da impressora e respeitando LAN-only),
     * descartando quadros quando a tela atrasa; se o stream falhar, cai para o snapshot periódico.
     */
    fun cameraLive(camera: CameraEndpoint): Flow<CameraFrame> = flow {
        val p = printer.value
        val stream = if (p == null || p.isSimulated) null else camera.streamUrl?.let {
            CameraUrlResolver.resolve(p.endpoint(), it, appSettings.value.lanOnly) as? CameraUrlResolver.Resolved.Ok
        }?.takeIf { it.sameHost }
        var last: CameraFrame.Image? = null
        if (stream != null) {
            // Reconecta com espera crescente, SEM perder o último quadro (a tela nunca pisca para vazio).
            var failures = 0
            while (failures < MAX_STREAM_FAILURES) {
                var gotFrame = false
                try {
                    MjpegCamera.frames(stream.url, client = app.qiwi.q2.android.printer.TrustedLocalHttp.clientFor(stream.url, MjpegCamera.defaultClient()))
                        .map { bytes -> CameraFrame.Image(CameraSnapshotFetcher.decodeSampled(bytes, 1280).asImageBitmap(), clock()) }
                        .flowOn(Dispatchers.IO) // decodifica fora da main
                        .conflate()
                        .collect { img ->
                            gotFrame = true
                            last = img
                            emit(img)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    noteCameraError(e, source = AppText.get("vídeo"))
                }
                failures = if (gotFrame) 1 else failures + 1
                emit(CameraFrame.Unavailable("reconectando…", last))
                delay(1_000L shl failures.coerceAtMost(4))
            }
        }
        // Plano B: snapshot a cada ~1 s.
        if (camera.snapshotUrl != null) emitAll(cameraFeed(camera, initialLast = last, periodMs = 1_000))
        else emit(CameraFrame.Unavailable(AppText.get("sem vídeo nem foto"), last))
    }

    // ---------------------------------------------------------------- portão por impressora (P0-01)

    /** Liberação desta impressora (checklist do dono) ou a trava global; padrão: TRAVADA. */
    fun gate(): SafetyGate {
        val s = appSettings.value
        val at = s.printerUnlocks[printerId] ?: return s.safetyGate
        return SafetyGate(physicalActionsUnlocked = true, unlockNote = ControlUnlock.OWNER_STATEMENT, unlockedAtMillis = at)
    }

    val controlsUnlocked: Boolean get() = gate().physicalActionsUnlocked

    val printerIdForUi: String get() = printerId

    fun showMessage(m: String) { _actionMessage.value = m }

    fun unlockControls() {
        viewModelScope.launch {
            val now = clock()
            val name = printer.value?.name ?: printerId
            settingsStore.setPrinterUnlock(printerId, now)
            audit.record("LIBERAR_CONTROLES", printerId, AppText.get("OK"), ControlUnlock.auditDetail(name, Formatters.dateTime(now) ?: now.toString()))
            _actionMessage.value = AppText.get("Controles liberados para {0}. Cada ação ainda pede confirmação.", name)
        }
    }

    fun revokeControls() {
        viewModelScope.launch {
            settingsStore.setPrinterUnlock(printerId, null)
            audit.record("REVOGAR_CONTROLES", printerId, AppText.get("OK"), AppText.get("Controles remotos bloqueados de novo."))
        }
    }

    // ---------------------------------------------------------------- comandos manuais

    private var extrasCache: Pair<String, PrinterExtrasClient>? = null

    private suspend fun extras(): PrinterExtrasClient? {
        val p = printers.get(printerId) ?: return null
        if (p.isSimulated) return null
        if (appSettings.value.lanOnly && !app.qiwi.q2.android.printer.NetworkPolicy.isLanOrLoopback(p.host)) return null
        val key = "${p.host}:${p.port}:${p.useTls}:${p.hasApiKey}"
        extrasCache?.takeIf { it.first == key }?.let { return it.second }
        val client = PrinterExtrasClient(p.endpoint(), if (p.hasApiKey) printers.apiKeyFor(p.id) else null)
        extrasCache = key to client
        return client
    }

    private val _busyControl = MutableStateFlow<String?>(null)
    val busyControl: StateFlow<String?> = _busyControl.asStateFlow()

    /** Limites do comando primeiro; depois a OperationPolicy com o portão desta impressora. */
    fun commandDecision(cmd: ControlCommand, now: Long): Decision {
        val snap = live.value.current
        cmd.validate(snap)?.let { return Decision.Denied(it) }
        return OperationPolicy.evaluate(cmd.action, snap, now, gate(), SlicingValidation())
    }

    /** Envia UM comando após a confirmação de um toque. Nunca repete sozinho; mostra resultado/erro. */
    fun sendCommand(cmd: ControlCommand) {
        if (_busyControl.value != null) return
        _busyControl.value = cmd.describe()
        viewModelScope.launch {
            try {
                val p = printers.get(printerId) ?: return@launch
                val adapter = connections.adapterFor(p)
                val fresh = adapter.snapshotOnce().getOrNull()
                cmd.validate(fresh)?.let { reason ->
                    _actionMessage.value = reason
                    audit.record("COMANDO", p.id, "BLOQUEADO", "${cmd.describe()}: $reason")
                    return@launch
                }
                val d = OperationPolicy.evaluate(cmd.action, fresh, clock(), gate(), SlicingValidation())
                if (d is Decision.Denied) {
                    _actionMessage.value = d.reason
                    audit.record("COMANDO", p.id, "BLOQUEADO", "${cmd.describe()}: ${d.reason}")
                    return@launch
                }
                connections.identityProblem(adapter, p)?.let { problem ->
                    _actionMessage.value = problem
                    audit.record("COMANDO", p.id, "BLOQUEADO", problem)
                    return@launch
                }
                val client = extras() ?: run {
                    _actionMessage.value = AppText.get("Comandos só pela rede local, numa impressora real.")
                    return@launch
                }
                val r = client.gcodeScript(cmd.gcode())
                val msg = if (r.isSuccess) AppText.get("{0}: comando aceito.", cmd.describe()) else "Falhou: ${r.exceptionOrNull()?.message ?: "erro"}"
                _actionMessage.value = msg
                audit.record("COMANDO", p.id, if (r.isSuccess) AppText.get("OK") else "FALHA", "${cmd.describe()} [${cmd.gcode().replace('\n', ' ')}] $msg")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _actionMessage.value = AppText.get("Falha: {0}. Confira a impressora antes de tentar de novo.", e.message ?: AppText.get("erro"))
            } finally {
                _busyControl.value = null
            }
        }
    }

    /** Parada de emergência: sempre disponível (reduz risco), com confirmação na tela. */
    fun emergencyStop() {
        viewModelScope.launch {
            val p = printers.get(printerId) ?: return@launch
            val client = extras()
            if (client == null) {
                _actionMessage.value = AppText.get("Parada de emergência indisponível (simulador ou fora da rede local).")
                return@launch
            }
            val r = client.emergencyStop()
            val msg = if (r.isSuccess) AppText.get("Parada de emergência enviada. Reinicie a impressora pela tela dela.") else "Falhou: ${r.exceptionOrNull()?.message}"
            _actionMessage.value = msg
            audit.record("PARADA_EMERGENCIA", p.id, if (r.isSuccess) AppText.get("OK") else "FALHA", msg)
        }
    }

    // ---------------------------------------------------------------- objetos (macros, ventoinhas) e console

    private val _objects = MutableStateFlow<Set<String>>(emptySet())
    val objects: StateFlow<Set<String>> = _objects.asStateFlow()

    fun loadObjects() {
        viewModelScope.launch { runCatching { extras()?.objects() }.getOrNull()?.let { _objects.value = it } }
    }

    private val _console = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val console: StateFlow<List<ConsoleLine>> = _console.asStateFlow()

    fun loadConsole() {
        viewModelScope.launch {
            val r = runCatching { extras()?.console(80) }
            r.getOrNull()?.let { _console.value = it }
            if (r.isFailure) _actionMessage.value = AppText.get("Não deu para ler o console: {0}", r.exceptionOrNull()?.message)
        }
    }

    /** Linha do console: listas do pré-voo + portão (como MOVE) + confirmação na tela. */
    fun consoleDecision(line: String, now: Long): Decision {
        ConsoleRules.check(line)?.let { return Decision.Denied(it) }
        return OperationPolicy.evaluate(PrinterAction.MOVE, live.value.current, now, gate(), SlicingValidation())
    }

    fun sendConsole(line: String) {
        val t = line.trim()
        sendCommand(ControlCommand.Console(t))
        viewModelScope.launch { delay(1_200); loadConsole() }
    }

    // ---------------------------------------------------------------- filamento ("Na impressora agora")

    private val _filament = MutableStateFlow<PrinterFilament?>(null)
    val filament: StateFlow<PrinterFilament?> = _filament.asStateFlow()

    /** Sensores, QIDI Box (save_variables/objetos) e o filamento do arquivo atual ou do último impresso. */
    fun loadFilament() {
        viewModelScope.launch {
            val c = extras() ?: run {
                _filament.value = PrinterFilament()
                return@launch
            }
            val objs = runCatching { c.objects() }.getOrDefault(emptySet())
            _objects.value = objs
            // Bobina externa / slot em uso, como a Q2 informa; o último lido fica guardado para quando ela desligar.
            val boxNames = app.qiwi.q2.android.printer.BoxRules.queryNames(objs)
            val boxState = when {
                !app.qiwi.q2.android.printer.BoxRules.supported(objs) || boxNames.isEmpty() -> app.qiwi.q2.android.printer.BoxState.NONE
                else -> runCatching { app.qiwi.q2.android.printer.BoxRules.parse(c.queryObjects(boxNames), objs) }.getOrNull()
            }
            if (boxState != null) _box.value = boxState
            app.qiwi.q2.android.printer.FilamentNow.live(boxState)?.let { now ->
                runCatching { settingsStore.rememberPrinterFilament(printerId, app.qiwi.q2.android.data.settings.LastFilament(now.type, now.colorHex)) }
            }
            val names = FilamentDetect.queryNames(objs)
            val q = if (names.isEmpty()) null else runCatching { c.queryObjects(names) }.getOrNull()
            val file = live.value.current?.filename?.takeIf { it.isNotBlank() }
                ?: runCatching { connections.adapterFor(printers.get(printerId) ?: return@launch).getHistory(1).getOrNull()?.firstOrNull()?.filename }.getOrNull()
            val meta = file?.let { f -> runCatching { c.rawGet("/server/files/metadata", mapOf("filename" to f)) }.getOrNull() }
            val macros = FilamentDetect.macros(objs).toSet()
            _filament.value = PrinterFilament(
                sensors = q?.let { FilamentDetect.sensors(it, names) } ?: FilamentDetect.sensorObjects(objs).let { FilamentDetect.sensors("", it) },
                boxObjects = FilamentDetect.boxObjects(objs),
                boxVariables = q?.let { FilamentDetect.boxVariables(it) }.orEmpty(),
                file = meta?.let { FilamentDetect.fileFilament(it) },
                fileName = file,
                hasLoadMacro = "LOAD_FILAMENT" in macros,
                hasUnloadMacro = "UNLOAD_FILAMENT" in macros,
            )
        }
    }

    /** JSON de diagnóstico SEM IP, chave, serial ou hostname (para descobrir o que a Q2 expõe). */
    suspend fun exportDiagnostic(appVersion: String): String? {
        val p = printers.get(printerId) ?: return null
        val c = extras() ?: return null
        val objsText = runCatching { c.rawGet("/printer/objects/list") }.getOrNull()
        val objs = objsText?.let { ExtrasJson.objectList(it) }.orEmpty()
        val names = FilamentDetect.queryNames(objs) + FilamentDetect.boxObjects(objs).take(10)
        val last = runCatching { connections.adapterFor(p).getHistory(1).getOrNull()?.firstOrNull()?.filename }.getOrNull()
        val printerInfo = runCatching { c.rawGet("/printer/info") }.getOrNull()
        val hostname = printerInfo?.let { Regex("\"hostname\"\\s*:\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        val secrets = listOfNotNull(p.host, hostname, if (p.hasApiKey) printers.apiKeyFor(p.id) else null, p.fingerprint)
        return DiagnosticExport.build(
            appVersion,
            linkedMapOf(
                "printer_info" to printerInfo,
                "server_info" to runCatching { c.rawGet("/server/info") }.getOrNull(),
                "objects_list" to objsText,
                "objects_query" to names.takeIf { it.isNotEmpty() }?.let { runCatching { c.queryObjects(it) }.getOrNull() },
                "ultimo_arquivo_metadata" to last?.let { runCatching { c.rawGet("/server/files/metadata", mapOf("filename" to it)) }.getOrNull() },
            ),
            secrets,
        )
    }

    // ---------------------------------------------------------------- miniaturas dos arquivos da impressora

    private val thumbMemory = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()
    private val thumbMissing = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val thumbLock = kotlinx.coroutines.sync.Semaphore(2)

    /**
     * Miniatura de um arquivo da impressora: 1º metadata do Moonraker (maior thumbnail), 2º imagem do
     * .gcode.3mf (download só leitura ≤ 50 MB, sob demanda), 3º modelo da biblioteca com o mesmo nome.
     * Cache em disco.
     */
    suspend fun thumbnailFor(filename: String): ImageBitmap? {
        thumbMemory[filename]?.let { return it }
        if (filename in thumbMissing) return null
        val key = java.security.MessageDigest.getInstance("SHA-1").digest("$printerId|$filename".toByteArray()).joinToString("") { "%02x".format(it) }
        val file = thumbDir?.let { java.io.File(it, "$key.png") }
        val bmp: android.graphics.Bitmap? = thumbLock.withPermit {
            withContext(Dispatchers.IO) {
                if (file != null && file.isFile) return@withContext android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                val client = extras()
                val bytes: ByteArray? = runCatching {
                    client?.let { c ->
                        ExtrasJson.bestThumbPath(filename, c.metadataThumbs(filename))?.let { path -> c.gcodesFile(path, 4 * 1024 * 1024) }
                    }
                }.getOrNull() ?: runCatching {
                    if (client != null && filename.endsWith(".3mf", ignoreCase = true)) {
                        val data = client.gcodesFile(filename, 50 * 1024 * 1024)
                        app.qiwi.q2.domain.files.ModelThumbnail.extract3mfThumbnail(data.inputStream())
                    } else null
                }.getOrNull()
                val decoded = bytes?.let { runCatching { CameraSnapshotFetcher.decodeSampled(it, 512) }.getOrNull() }
                    ?: libraryThumbnail(filename)
                if (decoded != null && file != null) runCatching {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { decoded.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                decoded
            }
        }
        val img = bmp?.asImageBitmap()
        if (img != null) thumbMemory[filename] = img else thumbMissing += filename
        return img
    }

    private suspend fun libraryThumbnail(filename: String): android.graphics.Bitmap? {
        val lib = library ?: return null
        val repo = thumbnails ?: return null
        val wanted = KlipperText.cleanFileName(filename).lowercase()
        val m = lib.observeModels().first().firstOrNull { it.localPath != null && KlipperText.cleanFileName(it.title).lowercase() == wanted } ?: return null
        return repo.modelThumbnail(m.localPath, m.sha256, m.format, 0xFF1F2224.toInt(), 0xFF8BD320.toInt())
    }

    fun decision(action: PrinterAction, now: Long): Decision =
        OperationPolicy.evaluate(action, live.value.current, now, gate(), SlicingValidation())

    /** Executa pausa/retomada/cancelamento após confirmação explícita. Nunca repete sozinho. */
    fun execute(action: PrinterAction) {
        if (printer.value == null) return
        if (_busyAction.value != null) return
        _busyAction.value = action
        viewModelScope.launch {
            try {
                // Relê do banco: fingerprint/endereço podem ter mudado (ex.: TOFU em outra tela).
                val p = printers.get(printerId) ?: run {
                    _actionMessage.value = AppText.get("Impressora não encontrada.")
                    return@launch
                }
                val adapter = connections.adapterFor(p)
                val fresh = adapter.snapshotOnce().getOrNull()
                val now = clock()
                val d = OperationPolicy.evaluate(action, fresh, now, gate(), SlicingValidation())
                if (d is Decision.Denied) {
                    audit.record(action.name, p.id, "BLOQUEADO", d.reason)
                    _actionMessage.value = d.reason
                    return@launch
                }
                val identity = connections.identityProblem(adapter, p)
                if (identity != null) {
                    audit.record(action.name, p.id, "BLOQUEADO", identity)
                    _actionMessage.value = identity
                    return@launch
                }
                val approval = UserApproval.grant(action, connections.fingerprintFor(adapter), null, now)
                val r = when (action) {
                    PrinterAction.PAUSE -> adapter.pause(approval)
                    PrinterAction.RESUME -> adapter.resume(approval)
                    PrinterAction.CANCEL -> adapter.cancel(approval)
                    else -> Result.failure(PrinterError.Blocked(AppText.get("Ação não disponível nesta tela.")))
                }
                val msg = if (r.isSuccess) AppText.get("{0}: comando aceito. Confira o estado na impressora.", action.label)
                else r.exceptionOrNull()?.let { connections.messageFor(it, p) } ?: AppText.get("Falha desconhecida.")
                _actionMessage.value = msg
                audit.record(action.name, p.id, if (r.isSuccess) AppText.get("OK") else "FALHA", msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _actionMessage.value = AppText.get("Falha ao executar \"{0}\": {1}. Confira a impressora antes de tentar de novo.", action.label, e.message ?: AppText.get("erro desconhecido"))
            } finally {
                _busyAction.value = null
            }
        }
    }

    fun dismissMessage() {
        _actionMessage.value = null
    }

    fun delete() {
        viewModelScope.launch {
            connections.forget(printerId)
            printers.delete(printerId)
            audit.record("REMOVE_PRINTER", printerId, AppText.get("OK"), AppText.get("removida pelo usuário"))
            _deleted.value = true
        }
    }

}
