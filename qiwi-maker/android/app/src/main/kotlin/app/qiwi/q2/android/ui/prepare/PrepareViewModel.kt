package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.db.endpoint
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.HistoryRepository
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.gcode.GCodeGenerator
import app.qiwi.q2.android.gcode.GCodeHeaderSniffer
import app.qiwi.q2.android.gcode.RemoteFileNames
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.printer.EngineRegistry
import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxRules
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.printer.ExtrasJson
import app.qiwi.q2.android.printer.PrinterExtrasClient
import app.qiwi.q2.android.printer.AppRouting
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.domain.SlicingValidation
import app.qiwi.q2.domain.UserApproval
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.sha256Of
import app.qiwi.q2.domain.gcode.PreflightReport
import app.qiwi.q2.domain.gcode.VerifiedGCode
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.domain.slicing.SliceRouter
import app.qiwi.q2.domain.slicing.SlicedPlate
import app.qiwi.q2.android.slicer.FilamentGroup
import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.android.slicer.QualityOption
import app.qiwi.q2.android.slicer.SliceSummary
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.slicer.SlicerOptions
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.TargetPrinterProfile
import app.qiwi.q2.model.UploadReceipt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class GcodeSelection(
    val file: File,
    val displayName: String,
    val remoteName: String,
    val generator: GCodeGenerator?,
    /** true = cópia temporária em filesDir/gcode (apagada ao trocar/sair); false = arquivo do app. */
    val temporary: Boolean,
    /** G-code fatiado pelo servidor pareado; null = decidir pelo cabeçalho. */
    val sliced: SlicedSource? = null,
    /** Resumo para o histórico quando veio do fatiamento (perfil, preset, motor...). */
    val sliceInfo: String? = null,
)

/** Estado do fatiamento no servidor. */
sealed class SlicingState {
    data object Idle : SlicingState()
    data class Running(val percent: Int, val stage: String) : SlicingState()
    data class Done(val result: SliceProgress.Done) : SlicingState()
    data class Failed(val reason: String) : SlicingState()
    data object Cancelled : SlicingState()
}

data class PrepareUiState(
    val modelLoaded: Boolean = false,
    val model: LibraryModel? = null,
    // Servidor de fatiamento e presets reais
    val serverUrl: String? = null,
    val serverConsent: Boolean = false,
    /** Servidor remoto pareado (https); o consentimento é dado no pareamento. */
    val remoteUrl: String? = null,
    /** Motor do celular instalado (outro módulo). */
    val phoneEngine: Boolean = false,
    val allowExperimental: Boolean = false,
    /** Sem motor validado, mas o servidor serviria em modo experimental (toggle desligado). */
    val experimentalWouldWork: Boolean = false,
    val serverLoading: Boolean = false,
    val plateOptions: List<Int> = listOf(1),
    val selectedPlate: Int = 1,
    val filamentGroups: List<FilamentGroup> = emptyList(),
    val selectedFilament: String? = null,
    val qualityOptions: List<QualityOption> = emptyList(),
    val selectedQuality: QualityKey? = null,
    val bedType: String = SlicerOptions.DEFAULT_BED,
    /** Suportes automáticos: ligado ⇒ "auto"; desligado ⇒ padrão do perfil (no celular, sem suporte). */
    val supportsAuto: Boolean = false,
    val supportsTouched: Boolean = false,
    /** Suporte decidido sozinho (projeto ou análise de saliências da malha); null = ainda não decidido. */
    val supportsDetected: Boolean? = null,
    /** Preço por kg padrão (bobina sem carretel cadastrado), das configurações. */
    val defaultPricePerKg: Double? = null,
    /** Gravar time-lapse nesta impressão (preferência lembrada; padrão ligado, como no QIDI Maker). */
    val timelapse: Boolean = true,
    /** Último filamento lido de cada impressora (para mostrar quando ela está desligada). */
    val lastPrinterFilaments: Map<String, app.qiwi.q2.android.data.settings.LastFilament> = emptyMap(),
    /** A leitura do Box/bobina da impressora selecionada já terminou (com ou sem resposta). */
    val boxTried: Boolean = false,
    /** Aviso curto do time-lapse (ex.: a Q2 não expôs o recurso). */
    val timelapseNote: String? = null,
    val routeMode: RouteMode = RouteMode.AUTO,
    /** Locais de preparo que responderam como disponíveis na última consulta (estado do seletor). */
    val enginesAvailable: Set<app.qiwi.q2.domain.slicing.EngineLocation> = emptySet(),
    val requiredFeatures: Set<SliceFeature> = emptySet(),
    val route: RouteDecision? = null,
    val slicing: SlicingState = SlicingState.Idle,
    val selectedResultPlate: Int? = null,
    // G-code
    val gcode: GcodeSelection? = null,
    val gcodeBusy: Boolean = false,
    val gcodeError: String? = null,
    val userConfirmedProfile: Boolean = false,
    /** O usuário marcou "Confio neste arquivo experimental" (vale para o arquivo experimental que sair do preparo). */
    val trustExperimental: Boolean = false,
    /** Placas do projeto 3MF com miniatura (vazio = só os números de [plateOptions]). */
    val plateInfos: List<LocalPlateInfo> = emptyList(),
    /** Sugestão de material/qualidade lida do projeto (aplicada se o usuário ainda não escolheu). */
    val projectHints: ProjectHints? = null,
    /** O usuário mexeu em material/qualidade nesta tela: as sugestões não sobrescrevem mais. */
    val userTouchedChoices: Boolean = false,
    /** Placas/sugestões do 3MF já lidas (o preparo automático espera por elas para usar a sugestão). */
    val projectInfoLoaded: Boolean = false,
    /** "Imprimir na Q2": envio → confirmação na Q2 → início → observação (um fluxo só). */
    val startFlow: StartFlowState = StartFlowState(),
    /** QIDI Box lido da Q2 (null = ainda não lido; `supported=false` = sem Box → só "Bobina externa"). */
    val box: app.qiwi.q2.android.printer.BoxState? = null,
    val boxLoading: Boolean = false,
    /** Slot/bobina escolhidos pelo dono para ESTA impressão (null = o que a Q2 já tem). */
    val boxChoice: app.qiwi.q2.android.printer.BoxChoice? = null,
    /** O dono confirmou imprimir com um slot de tipo diferente do arquivo. */
    val boxAck: Boolean = false,
    /** Miniatura que a Q2 mostra do arquivo enviado (ou a do modelo da biblioteca). */
    val remoteThumb: android.graphics.Bitmap? = null,
    /** Erro ao carregar o modelo (não encontrado ou sem resposta): mostrado com "Detalhes" e "Tentar de novo". */
    val modelError: String? = null,
    /** O id pedido não existe mais na biblioteca (a folha fecha e passa para o próximo). */
    val modelMissing: Boolean = false,
    /** Controles liberados para a impressora selecionada (por impressora, como na aba Impressora). */
    val printerUnlocks: Map<String, Long> = emptyMap(),
    val report: PreflightReport? = null,
    val verified: VerifiedGCode? = null,
    // Destino
    val printers: List<PrinterEntity> = emptyList(),
    val selectedPrinterId: String? = null,
    /** Snapshot e a impressora a que ele pertence (nunca mostrar leitura de outra máquina). */
    val snapshot: PrinterSnapshot? = null,
    val snapshotPrinterId: String? = null,
    val snapshotBusy: Boolean = false,
    val snapshotError: String? = null,
    val gate: SafetyGate = SafetyGate.DEFAULT,
    // Envio
    val uploading: Boolean = false,
    val uploadError: String? = null,
    /** Texto técnico copiável da última falha de envio (HTTP, exceção, arquivo); "Detalhes" na UI. */
    val uploadErrorDetails: String? = null,
    val receipt: UploadReceipt? = null,
    /** Impressora que recebeu o arquivo do [receipt]. */
    val receiptPrinterId: String? = null,
    val starting: Boolean = false,
    val startMessage: String? = null,
    // Inventário de filamentos
    val spools: List<SpoolEntity> = emptyList(),
    val selectedSpoolId: String? = null,
    val deductMessage: String? = null,
    val deducted: Boolean = false,
) {
    val selectedSpool: SpoolEntity? get() = spools.firstOrNull { it.id == selectedSpoolId }

    /** Placa fatiada escolhida para envio (métricas, custo e desconto do carretel). */
    val chosenSlicedPlate: SlicedPlate?
        get() = (slicing as? SlicingState.Done)?.result?.plates?.firstOrNull { it.plateId == selectedResultPlate }

    val selectedPrinter: PrinterEntity? get() = printers.firstOrNull { it.id == selectedPrinterId }

    /** Snapshot válido só se for da impressora selecionada. */
    val currentSnapshot: PrinterSnapshot?
        get() = snapshot?.takeIf { snapshotPrinterId != null && snapshotPrinterId == selectedPrinterId }

    /** Recibo válido só para a impressora selecionada. */
    val currentReceipt: UploadReceipt?
        get() = receipt?.takeIf { receiptPrinterId != null && receiptPrinterId == selectedPrinterId }

    val isSlicing: Boolean get() = slicing is SlicingState.Running

    /** Fatiar exige modelo com geometria local fatiável e rota com motor. */
    /** Onde vai preparar agora (do roteador). */
    val routeLocation: app.qiwi.q2.domain.slicing.EngineLocation?
        get() = (route as? RouteDecision.Use)?.engine?.location

    /** Consentimento necessário só para o PC na LAN (o remoto consente no pareamento; o celular não envia nada). */
    val needsConsent: Boolean
        get() = routeLocation == app.qiwi.q2.domain.slicing.EngineLocation.HOME_SERVER && !serverConsent

    /** Algum lugar para preparar está configurado. */
    val anyEngineConfigured: Boolean get() = serverUrl != null || remoteUrl != null || phoneEngine

    /** Pronto para o preparo automático: 3MF só depois de ler placas e sugestões do projeto. */
    val readyForAutoSlice: Boolean
        get() = canSlice && (model?.format != ModelFormat.THREE_MF || projectInfoLoaded) &&
            // Como no app oficial: primeiro descobre o filamento que está na impressora, depois prepara.
            (selectedPrinterId == null || boxTried)

    /** O que está na impressora agora (ou o último lido / carretel), para "Combinar meu filamento". */
    val printerFilament: app.qiwi.q2.android.printer.FilamentNow?
        get() = app.qiwi.q2.android.printer.FilamentNow.resolve(
            box, boxChoice, selectedPrinterId?.let { lastPrinterFilaments[it] }, selectedSpool?.material, selectedSpool?.colorHex,
        )

    /** Preço por kg usado no custo: do carretel escolhido, senão o padrão. */
    val pricePerKg: Double?
        get() = selectedSpool?.pricePerKg?.takeIf { it.isFinite() && it >= 0 } ?: defaultPricePerKg

    val canSlice: Boolean
        get() = model?.let { it.hasGeometry && it.format in SLICEABLE } == true &&
            route is RouteDecision.Use && !isSlicing && !uploading && !starting && !startFlow.active

    companion object {
        val SLICEABLE = setOf(ModelFormat.STL, ModelFormat.THREE_MF, ModelFormat.OBJ)
    }
}

val MODEL_MISSING: String get() = AppText.get("Este modelo não está mais na biblioteca.")

class PrepareViewModel(
    private val modelId: String?,
    private val library: LibraryRepository,
    private val printers: PrinterRepository,
    private val history: HistoryRepository,
    private val audit: AuditRepository,
    private val settings: SettingsStore,
    private val importer: ModelImporter,
    private val connections: PrinterConnections,
    private val engines: EngineRegistry,
    private val clock: () -> Long,
    private val spoolRepo: SpoolRepository? = null,
    /** Fatiamento concluído (ex.: notificação "Pronto para enviar à Q2" quando o app está em segundo plano). */
    private val onReady: ((String) -> Unit)? = null,
) : ViewModel() {
    private val target = TargetPrinterProfile.QIDI_Q2
    private val preflight = GCodePreflight(target)

    private val _state = MutableStateFlow(PrepareUiState())
    val state: StateFlow<PrepareUiState> = _state.asStateFlow()

    private var analyzeJob: Job? = null
    private var sliceJob: Job? = null
    /** A cancelled/replaced job must never update the newer preparation. */
    private var sliceSeq = 0L
    /** Pedido do último fatiamento concluído (para o histórico/proveniência de cada placa). */
    private var lastSliceRequest: SliceRequest? = null
    private var enginesJob: Job? = null
    /** Últimas capacidades dos motores (consultadas ao abrir e quando o servidor muda). */
    private var engineCaps: List<SliceCapabilities> = EngineRegistry.unavailableEngines()
    /** Cada escolha de G-code incrementa; resultados de escolhas antigas são descartados. */
    private var selectionSeq = 0L
    /** Cada leitura de status incrementa; só a mais recente atualiza a tela. */
    private var snapshotSeq = 0L
    private var preloadedFromModel = false
    private var inspectedModelPath: String? = null

    init {
        if (modelId == null) {
            _state.update { it.copy(modelLoaded = true) }
            recomputeRoute()
        } else {
            observeModel(modelId)
        }
        viewModelScope.launch {
            printers.observeAll().collect { list ->
                val prev = _state.value.selectedPrinterId
                val sel = if (list.any { it.id == prev }) prev else list.firstOrNull()?.id
                if (sel != prev) {
                    // Troca automática (impressora removida/adicionada): nada da anterior pode sobrar.
                    _state.update { it.copy(printers = list, selectedPrinterId = sel).withoutPrinterData() }
                    regate()
                    if (sel != null) { refreshSnapshot(); loadBox() }
                } else {
                    _state.update { it.copy(printers = list) }
                }
            }
        }
        spoolRepo?.let { repo ->
            viewModelScope.launch {
                repo.observeAll().collect { list ->
                    _state.update { st ->
                        st.copy(spools = list, selectedSpoolId = st.selectedSpoolId?.takeIf { id -> list.any { it.id == id } })
                    }
                }
            }
        }
        viewModelScope.launch {
            settings.settings.collect { s ->
                val serverChanged = s.slicerServerUrl != _state.value.serverUrl || s.remoteSlicerUrl != _state.value.remoteUrl
                val experimentalChanged = s.allowExperimentalSlicing != _state.value.allowExperimental
                _state.update {
                    it.copy(
                        gate = effectiveGate(s.safetyGate, s.printerUnlocks, it.selectedPrinterId),
                        printerUnlocks = s.printerUnlocks,
                        serverUrl = s.slicerServerUrl,
                        serverConsent = s.hasSlicerConsentFor(s.slicerServerUrl),
                        remoteUrl = s.remoteSlicerUrl,
                        phoneEngine = engines.phoneEngineInstalled,
                        allowExperimental = s.allowExperimentalSlicing,
                        defaultPricePerKg = s.defaultPricePerKg,
                        timelapse = s.timelapse,
                        lastPrinterFilaments = s.lastPrinterFilament,
                    )
                }
                if (serverChanged || enginesJob == null) refreshEngines()
                else if (experimentalChanged) recomputeRoute()
            }
        }
    }

    private var modelJob: Job? = null

    /** Observa o modelo com limite de tempo: sem resposta em [PrepareRules.MODEL_TIMEOUT_MS], erro com "Tentar de novo". */
    private fun observeModel(modelId: String) {
        modelJob?.cancel()
        _state.update { it.copy(modelError = null, modelMissing = false) }
            modelJob = viewModelScope.launch {
                library.observeModel(modelId).collect { m ->
                    if (m == null) {
                        // Sem o modelo no banco (apagado ou id antigo): vira estado visível, nunca "Carregando…" para sempre.
                        _state.update { it.copy(modelLoaded = true, model = null, modelMissing = true, modelError = MODEL_MISSING) }
                        return@collect
                    }
                    _state.update { it.copy(modelMissing = false, modelError = null) }
                    val plates = SlicerOptions.plateOptions(m.inspection?.plateIds)
                    updateSliceOptions {
                        val changedFile = it.model?.localPath != m.localPath
                        it.copy(
                            plateInfos = if (changedFile) emptyList() else it.plateInfos,
                            projectHints = if (changedFile) null else it.projectHints,
                            projectInfoLoaded = !changedFile && it.projectInfoLoaded,
                            modelLoaded = true,
                            model = m,
                            requiredFeatures = requiredFeaturesFor(m),
                            plateOptions = plates,
                            selectedPlate = if (it.selectedPlate in plates) it.selectedPlate else plates.first(),
                        )
                    }
                    recomputeRoute()
                    if (m.format == ModelFormat.THREE_MF && m.localPath != null && inspectedModelPath != m.localPath) {
                        inspectedModelPath = m.localPath
                        loadProjectInfo(File(m.localPath))
                    }
                    if (m.isGcode && !preloadedFromModel) {
                        preloadedFromModel = true
                        val path = m.localPath
                        if (path != null) selectGcodeFile(File(path), m.title + ".gcode", temporary = false)
                    }
                }
            }
        viewModelScope.launch {
            delay(PrepareRules.MODEL_TIMEOUT_MS)
            if (_state.value.model == null && _state.value.modelError == null) {
                _state.update { it.copy(modelError = AppText.get("O modelo não carregou em {0} s.", PrepareRules.MODEL_TIMEOUT_MS / 1000)) }
            }
        }
    }

    /** "Tentar de novo" do erro de carregamento do modelo. */
    fun reloadModel() { modelId?.let { observeModel(it) } }

    private fun PrepareUiState.withoutPrinterData(): PrepareUiState = copy(
        snapshot = null,
        snapshotPrinterId = null,
        snapshotError = null,
        box = null,
        boxTried = false,
        boxLoading = false,
        boxChoice = null,
        boxAck = false,
        receipt = null,
        receiptPrinterId = null,
        uploadError = null,
        startMessage = null,
    )

    // ------------------------------------------------------------ preferências do preparo

    /** Mesma regra da aba Impressora: a liberação desta impressora vale; senão, a trava global. */
    private fun effectiveGate(global: SafetyGate, unlocks: Map<String, Long>, printerId: String?): SafetyGate {
        val at = printerId?.let { unlocks[it] } ?: return global
        return SafetyGate(physicalActionsUnlocked = true, unlockNote = app.qiwi.q2.android.printer.ControlUnlock.OWNER_STATEMENT, unlockedAtMillis = at)
    }

    private suspend fun regate() {
        val g = settings.current().safetyGate
        _state.update { it.copy(gate = effectiveGate(g, it.printerUnlocks, it.selectedPrinterId)) }
    }

    /** "Liberar controles" (checklist do dono feita na folha): mesma gravação e auditoria da aba Impressora. */
    fun unlockSelectedPrinter() {
        val p = _state.value.selectedPrinter ?: return
        viewModelScope.launch {
            val now = clock()
            settings.setPrinterUnlock(p.id, now)
            audit.record("LIBERAR_CONTROLES", p.id, AppText.get("OK"), app.qiwi.q2.android.printer.ControlUnlock.auditDetail(p.name, Formatters.dateTime(now) ?: now.toString()))
            // O portão desta impressora vale já (sem esperar a coleta das preferências).
            _state.update { st ->
                val unlocks = st.printerUnlocks + (p.id to now)
                st.copy(printerUnlocks = unlocks, gate = effectiveGate(st.gate, unlocks, st.selectedPrinterId))
            }
        }
    }

    /** Caixa "Confio neste arquivo experimental"; se já houver arquivo experimental, vale para ele. */
    fun setTrustExperimental(on: Boolean) {
        _state.update { it.copy(trustExperimental = on) }
        if (_state.value.gcode?.sliced?.experimental == true) setUserConfirmedProfile(on)
    }

    /** Placas com miniatura e sugestões do 3MF (gancho do motor do celular; padrão: leitura do próprio pacote). */
    private fun loadProjectInfo(file: File) {
        viewModelScope.launch {
            val insp = ProjectInspectorHook.inspector
            // Ler o projeto nunca segura o preparo: teto de tempo e, em erro, segue sem miniaturas/sugestões.
            val plates = withTimeoutOrNull(PrepareRules.INSPECT_TIMEOUT_MS) { withContext(Dispatchers.IO) { runCatching { insp.plates(file) }.getOrDefault(emptyList()) } }.orEmpty()
            val hints = withTimeoutOrNull(PrepareRules.INSPECT_TIMEOUT_MS) { withContext(Dispatchers.IO) { runCatching { insp.hints(file) }.getOrNull() } }
            if (_state.value.model?.localPath == file.path) {
                _state.update { it.copy(plateInfos = plates, projectHints = hints, projectInfoLoaded = true) }
                applyHints()
            }
        }
    }

    /** Pré-seleciona material/qualidade sugeridos pelo projeto, se o usuário ainda não escolheu nesta tela. */
    private fun applyHints() = updateSliceOptions { s ->
        val h = s.projectHints ?: return@updateSliceOptions s
        if (s.userTouchedChoices || !s.canEditSliceOptions) return@updateSliceOptions s
        val group = h.material?.let { m -> s.filamentGroups.firstOrNull { it.type.equals(m, ignoreCase = true) } }
        val filament = when {
            h.material == null -> s.selectedFilament
            group != null -> group.presets.firstOrNull { it.contains("generic", ignoreCase = true) } ?: group.presets.firstOrNull()
            s.filamentGroups.isEmpty() -> h.material
            else -> s.selectedFilament
        }
        s.copy(
            selectedFilament = filament,
            selectedSpoolId = s.selectedSpool?.takeIf { sp -> h.material == null || sp.material.equals(h.material, ignoreCase = true) }?.id,
            supportsAuto = if (s.supportsTouched) s.supportsAuto else h.supports ?: s.supportsAuto,
        )
    }

    private fun updateSlice(seq: Long, change: (PrepareUiState) -> PrepareUiState) = _state.update { s ->
        if (seq == sliceSeq) change(s) else s
    }

    private fun updateSliceOptions(change: (PrepareUiState) -> PrepareUiState) {
        var invalidated = false
        _state.update { before ->
            val after = change(before)
            if (PreparedOutputRules.needsInvalidation(before, after)) {
                invalidated = true
                PreparedOutputRules.clear(after)
            } else after
        }
        if (invalidated) {
            sliceSeq++
            sliceJob?.cancel()
            selectionSeq++
            analyzeJob?.cancel()
            lastSliceRequest = null
        }
    }

    /** Carretel escolhido define cor, custo e (se associado) o preset de filamento do servidor. */
    fun setSpool(id: String?) = updateSliceOptions { s0 ->
        if (!s0.canEditSliceOptions) return@updateSliceOptions s0
        val s = s0.copy(userTouchedChoices = true)
        val spool = s.spools.firstOrNull { it.id == id }
        val preset = spool?.filamentPreset?.takeIf { p -> s.filamentGroups.any { p in it.presets } }
        val byMaterial = if (s.filamentGroups.isEmpty()) spool?.material?.uppercase() else null
        s.copy(selectedSpoolId = spool?.id, selectedFilament = preset ?: byMaterial ?: s.selectedFilament)
    }

    /** Após o envio: desconta do carretel o consumo ESTIMADO pelo fatiador (confirmação do usuário). */
    fun deductFromSpool() {
        val s = _state.value
        val spool = s.selectedSpool ?: return
        val grams = s.chosenSlicedPlate?.filamentGrams ?: return
        if (s.deducted) return
        val repo = spoolRepo ?: return
        viewModelScope.launch {
            val left = repo.deduct(spool.id, grams)
            _state.update {
                it.copy(
                    deducted = true,
                    deductMessage = left?.let { l -> AppText.get("Descontado {0} (estimativa). Restam {1} em {2} {3}.", SpoolRules.grams(grams), SpoolRules.grams(l), spool.material, spool.brand) },
                )
            }
        }
    }
    fun setPlate(id: Int) = updateSliceOptions { if (id in it.plateOptions && it.canEditSliceOptions) it.copy(selectedPlate = id) else it }

    /**
     * Tocar na miniatura de uma placa: o arquivo preparado da placa anterior é DESCARTADO (nunca pode ser enviado
     * como se fosse a nova) e a nova placa é preparada. Único caminho de escolha de placa da folha.
     */
    fun selectPlate(id: Int) {
        val s = _state.value
        if (id !in s.plateOptions || !s.canEditSliceOptions || s.gcodeBusy || id == s.selectedPlate) return
        if (s.gcode != null) clearGcode()
        setPlate(id)
        if (_state.value.readyForAutoSlice) slice()
    }
    /** Chip de material (PLA/PETG/…): usa o perfil do servidor desse tipo, ou o próprio nome (fatiador do celular). */
    fun setMaterial(type: String) = updateSliceOptions { s0 ->
        if (!s0.canEditSliceOptions) return@updateSliceOptions s0
        val s = s0.copy(userTouchedChoices = true)
        val group = s.filamentGroups.firstOrNull { it.type.equals(type, ignoreCase = true) }
        val keepSpool = s.selectedSpool?.takeIf { it.material.equals(type, ignoreCase = true) }
        s.copy(
            selectedSpoolId = keepSpool?.id,
            selectedFilament = if (group != null) {
                group.presets.firstOrNull { it.contains("generic", ignoreCase = true) } ?: group.presets.firstOrNull()
            } else type,
        )
    }

    fun setFilament(name: String) = updateSliceOptions { if (!it.canEditSliceOptions) it else it.copy(selectedFilament = name, userTouchedChoices = true) }
    fun setQuality(q: QualityKey) = _state.update { s ->
        // Sem perfis do servidor (ex.: fatiador do celular) qualquer qualidade vale; com servidor, só as que ele tem.
        val unrestricted = s.qualityOptions.none { it.available }
        if (s.isSlicing || (!unrestricted && s.qualityOptions.none { it.quality == q && it.available })) s else s.copy(selectedQuality = q, userTouchedChoices = true)
    }
    fun setSupportsAuto(on: Boolean) = updateSliceOptions { if (it.canEditSliceOptions) it.copy(supportsAuto = on, supportsTouched = true) else it }

    fun setBedType(bed: String) = updateSliceOptions { if (bed in SlicerOptions.BED_TYPES && it.canEditSliceOptions) it.copy(bedType = bed) else it }

    fun setRouteMode(mode: RouteMode) {
        updateSliceOptions { if (it.canEditSliceOptions) it.copy(routeMode = mode) else it }
        recomputeRoute()
    }

    /** Consulta as capacidades reais dos motores (servidor pareado incluído) e os presets. */
    fun refreshEngines() {
        enginesJob?.cancel()
        enginesJob = viewModelScope.launch {
            _state.update { it.copy(serverLoading = true) }
            val caps = try {
                engines.engines()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                EngineRegistry.unavailableEngines()
            }
            engineCaps = caps
            val dto = try {
                engines.serverCapabilities()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            val profile = SlicerOptions.profile(dto)
            val groups = SlicerOptions.filamentGroups(profile)
            val qualities = SlicerOptions.qualityOptions(profile)
            val last = try { settings.current() } catch (e: Exception) { null }
            updateSliceOptions { s ->
                val lastFilament = last?.lastFilamentPreset?.takeIf { f -> groups.any { f in it.presets } }
                val lastQuality = QualityKey.entries.firstOrNull { it.key == last?.lastQualityKey }
                    ?.takeIf { q -> qualities.any { it.quality == q && it.available } }
                s.copy(
                    serverLoading = false,
                    enginesAvailable = caps.filter { it.available && !it.isMock }.map { it.location }.toSet(),
                    filamentGroups = groups,
                    selectedFilament = if (!s.canEditSliceOptions) s.selectedFilament
                    else if (groups.isEmpty()) (s.selectedFilament ?: last?.lastFilamentPreset ?: "PLA")
                    else s.selectedFilament?.takeIf { f -> groups.any { f in it.presets } } ?: lastFilament ?: SlicerOptions.defaultFilament(groups),
                    qualityOptions = qualities,
                    selectedQuality = if (qualities.none { it.available }) (s.selectedQuality ?: QualityKey.entries.firstOrNull { it.key == last?.lastQualityKey } ?: QualityKey.BALANCED)
                    else s.selectedQuality?.takeIf { q -> qualities.any { it.quality == q && it.available } }
                        ?: lastQuality ?: SlicerOptions.defaultQuality(qualities),
                    selectedSpoolId = s.selectedSpoolId ?: last?.lastSpoolId?.takeIf { id -> s.spools.any { it.id == id } },
                )
            }
            applyHints()
            recomputeRoute()
        }
    }

    private fun recomputeRoute() {
        val s = _state.value
        val remoteConsent = s.remoteUrl != null
        val decision = AppRouting.route(
            mode = s.routeMode,
            targetProfileId = target.id,
            required = s.requiredFeatures,
            engines = engineCaps,
            cloudConsentGiven = remoteConsent,
            allowUnvalidated = s.allowExperimental,
        )
        // Se nada atende mas o modo experimental atenderia, a tela oferece o atalho para ligá-lo.
        val wouldWork = decision is RouteDecision.NoEngine && !s.allowExperimental &&
            AppRouting.route(s.routeMode, target.id, s.requiredFeatures, engineCaps, remoteConsent, allowUnvalidated = true) is RouteDecision.Use
        _state.update { it.copy(route = decision, experimentalWouldWork = wouldWork) }
    }

    private fun requiredFeaturesFor(m: LibraryModel?): Set<SliceFeature> = PrepareRules.requiredFeatures(m)

    @Suppress("unused")
    private fun requiredFeaturesLegacy(m: LibraryModel?): Set<SliceFeature> {
        if (m == null) return emptySet()
        val out = mutableSetOf<SliceFeature>()
        when (m.format) {
            ModelFormat.STL -> out += SliceFeature.STL
            ModelFormat.THREE_MF -> out += SliceFeature.THREE_MF
            ModelFormat.OBJ -> out += SliceFeature.OBJ
            else -> Unit
        }
        val insp = m.inspection
        if (insp != null) {
            if (insp.plateIds.size > 1) out += SliceFeature.MULTI_PLATE
            if (insp.distinctColorCount > 1) out += SliceFeature.MULTI_COLOR
        }
        return out
    }

    // ------------------------------------------------------------ fatiar no servidor

    /** Atalho da tela Preparar para ligar o fatiamento experimental (com o texto explicativo). */
    fun enableExperimental() {
        viewModelScope.launch { settings.setAllowExperimentalSlicing(true) }
    }

    /** Primeira vez: a UI mostra o consentimento e chama isto ao confirmar. */
    fun giveConsentAndSlice() {
        val url = _state.value.serverUrl ?: return
        viewModelScope.launch {
            settings.setSlicerConsent(url)
            _state.update { it.copy(serverConsent = true) }
            slice()
        }
    }

    fun slice() {
        val s = _state.value
        if (!s.canSlice || s.needsConsent) return
        val m = s.model ?: return
        val path = m.localPath ?: return
        val route = s.route as? RouteDecision.Use ?: return
        val seq = ++sliceSeq
        sliceJob?.cancel()
        // Um arquivo preparado antes (outra placa/opção) NUNCA pode ser enviado enquanto o novo é preparado.
        if (s.gcode?.sliced != null && canChangeGcode) clearGcode()
        _state.update { it.copy(slicing = SlicingState.Running(0, AppText.get("Preparando")), selectedResultPlate = null) }
        sliceJob = viewModelScope.launch {
            try {
                settings.setLastSliceChoices(s.selectedFilament, null, s.selectedSpoolId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // preferência é acessória
            }
            val engine = try {
                engines.engineFor(route.engine)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (engine == null) {
                updateSlice(seq) { it.copy(slicing = SlicingState.Failed(AppText.get("Nenhum lugar para preparar está disponível agora. Confira Configurações › Onde preparar."))) }
                return@launch
            }
            if (seq != sliceSeq) return@launch
            val ext = File(path).extension.ifEmpty { if (m.format == ModelFormat.THREE_MF) "3mf" else "stl" }
            // Suporte automático: o projeto decide; sem decisão no arquivo, a análise de saliências da malha decide.
            val projectSupports = s.projectHints?.supports
            val detected = if (s.supportsTouched || projectSupports != null) null else withContext(Dispatchers.IO) {
                runCatching {
                    app.qiwi.q2.android.slicing.local.OverhangDetector.analyze(File(path), "x.$ext", s.selectedPlate).needsSupport
                }.getOrNull()
            }
            if (seq != sliceSeq) return@launch
            updateSlice(seq) { it.copy(supportsDetected = if (s.supportsTouched) s.supportsAuto else projectSupports ?: detected) }
            val request = SliceRequest(
                jobId = UUID.randomUUID().toString(),
                modelSha256 = m.sha256.orEmpty(),
                targetProfileId = target.id,
                requiredFeatures = s.requiredFeatures,
                plateIds = listOf(s.selectedPlate),
                preset = "profile",
                inputPath = path,
                inputFileName = RemoteFileNames.sanitize(app.qiwi.q2.android.ui.models.CleanTitle.of(m.title, m.author)).removeSuffix(".gcode") + "." + ext,
                filamentPresets = listOfNotNull(s.selectedFilament),
                bedType = s.bedType,
                supports = when {
                    s.supportsTouched -> if (s.supportsAuto) "auto" else "off"
                    projectSupports == null && detected == true -> "auto"
                    else -> null
                },
                consent = true,
            )
            try {
                // Nenhuma etapa fica muda: o preparo tem teto de tempo e sempre termina em Done/Failed/Cancelled.
                val finished = withTimeoutOrNull(PrepareRules.SLICE_TIMEOUT_MS) {
                    engine.slice(request).collect { p ->
                        when (p) {
                            is SliceProgress.Running -> updateSlice(seq) { it.copy(slicing = SlicingState.Running(p.percent, p.stage)) }
                            is SliceProgress.Failed -> updateSlice(seq) { it.copy(slicing = SlicingState.Failed(p.reason)) }
                            SliceProgress.Cancelled -> updateSlice(seq) { it.copy(slicing = SlicingState.Cancelled) }
                            is SliceProgress.Done -> if (seq == sliceSeq) onSliced(p, request, m, seq)
                        }
                    }
                    true
                }
                if (finished == null) {
                    runCatching { engine.cancel(request.jobId) }
                    updateSlice(seq) { it.copy(slicing = SlicingState.Failed(AppText.get("O preparo passou de {0} min e foi interrompido.", PrepareRules.SLICE_TIMEOUT_MS / 60_000))) }
                } else {
                    // O motor terminou o fluxo sem resultado: vira erro visível (antes ficava "Preparando" para sempre).
                    updateSlice(seq) { if (it.slicing is SlicingState.Running) it.copy(slicing = SlicingState.Failed(AppText.get("O preparo terminou sem entregar o arquivo."))) else it }
                }
            } catch (e: CancellationException) {
                updateSlice(seq) { if (it.slicing is SlicingState.Running) it.copy(slicing = SlicingState.Cancelled) else it }
                throw e
            } catch (e: Throwable) {
                updateSlice(seq) { it.copy(slicing = SlicingState.Failed(AppText.get("Falha no preparo: {0}", e.message ?: AppText.get("erro desconhecido")))) }
            }
        }
    }

    /** Cancelar a coleta cancela o job no servidor (RemoteSliceEngine). */
    fun cancelSlice() {
        sliceSeq++
        sliceJob?.cancel()
        _state.update { if (it.slicing is SlicingState.Running) it.copy(slicing = SlicingState.Cancelled) else it }
    }

    private suspend fun onSliced(done: SliceProgress.Done, request: SliceRequest, m: LibraryModel, seq: Long) {
        val plates = done.plates.ifEmpty {
            listOf(SlicedPlate(plateId = request.plateIds.firstOrNull() ?: 1, gcodePath = done.gcodePath, sha256 = done.sha256))
        }
        // Todo G-code enviado à Q2 leva miniatura (Orca CLI do servidor não gera; o do celular já vem com ela).
        // O arquivo é reescrito: o SHA-256 do plate e do resultado passam a ser o do arquivo FINAL, antes do
        // histórico, do pré-voo e do upload (checksum).
        val modelFile = modelSourceFile(m)
        val finished = withContext(Dispatchers.IO) {
            plates.map { p ->
                val f = File(p.gcodePath)
                val thumb = GcodeFinishing.ensureThumbnail(f, modelFile, p.plateId)
                val frames = GcodeFinishing.ensureTimelapseFrames(f)
                if (thumb || frames) p.copy(sha256 = sha256Of(f)) else p
            }
        }
        if (seq != sliceSeq) return
        val normalized = done.copy(plates = finished, sha256 = finished.firstOrNull { it.gcodePath == done.gcodePath }?.sha256 ?: done.sha256)
        lastSliceRequest = request
        updateSlice(seq) { it.copy(slicing = SlicingState.Done(normalized)) }
        onReady?.invoke(_state.value.model?.title ?: AppText.get("Modelo"))
        finished.forEach { plate ->
            if (seq != sliceSeq) return
            try {
                history.recordSliced(
                    printerId = _state.value.selectedPrinterId,
                    modelId = m.id,
                    filename = File(plate.gcodePath).name,
                    sha256 = plate.sha256,
                    provenance = SliceSummary.provenance(normalized, request, plate.plateId),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // histórico é acessório
            }
        }
        if (seq == sliceSeq) useSlicedPlate(finished.first().plateId)
    }

    /** Arquivo do modelo (STL/OBJ/3MF) de onde sai a miniatura; null para modelo que é só G-code/link. */
    private fun modelSourceFile(m: LibraryModel?): File? =
        m?.takeIf { it.hasGeometry && it.format in PrepareUiState.SLICEABLE }?.localPath?.let(::File)

    /** Escolhe o G-code de uma placa fatiada para pré-voo e envio. */
    fun useSlicedPlate(plateId: Int) {
        if (!canChangeGcode) return
        val done = (_state.value.slicing as? SlicingState.Done)?.result ?: return
        val plate = done.plates.firstOrNull { it.plateId == plateId } ?: return
        val m = _state.value.model
        val request = lastSliceRequest
        _state.update { it.copy(selectedResultPlate = plateId, gcodeError = null) }
        // Nome limpo ("Vaso | Download free…" → "Vaso"); RemoteFileNames translitera e garante .gcode.
        val title = m?.title?.let { app.qiwi.q2.android.ui.models.CleanTitle.of(it, m.author) }?.ifBlank { null } ?: AppText.get("modelo")
        val display = if (done.plates.size > 1 || plateId != 1) "${title} placa ${plateId}.gcode" else "$title.gcode"
        analyzeJob?.cancel()
        selectGcodeFile(
            File(plate.gcodePath),
            display,
            temporary = false,
            sliced = SlicedSource(done.engineId, done.engineVersion, done.experimental),
            sliceInfo = request?.let { SliceSummary.provenance(done, it, plateId) },
        )
    }

    // ------------------------------------------------------------ "Já tenho o arquivo pronto"

    /** Troca de arquivo é bloqueada enquanto um envio está em andamento. */
    val canChangeGcode: Boolean get() = !_state.value.uploading && !_state.value.starting && !_state.value.startFlow.active

    fun onGcodePicked(uri: Uri) {
        if (!canChangeGcode) return
        cancelSlice()
        _state.update { it.copy(slicing = SlicingState.Idle, selectedResultPlate = null) }
        lastSliceRequest = null
        analyzeJob?.cancel()
        val seq = ++selectionSeq
        viewModelScope.launch {
            _state.update { it.copy(gcodeBusy = true, gcodeError = null, report = null, verified = null, receipt = null, receiptPrinterId = null) }
            try {
                val (file, name) = importer.copyGcodeForPreflight(uri)
                if (!name.lowercase().endsWith(".gcode") && !name.lowercase().endsWith(".gco")) {
                    _state.update { it.copy(gcodeError = AppText.get("\"{0}\" não tem extensão .gcode; a verificação de segurança vai conferir o conteúdo.", name)) }
                }
                if (!canChangeGcode || seq != selectionSeq) {
                    withContext(Dispatchers.IO) { importer.deleteTemporaryGcode(file) }
                    if (seq == selectionSeq) _state.update { it.copy(gcodeBusy = false) }
                    return@launch
                }
                selectGcodeFile(file, name, temporary = true, seq = seq)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                _state.update { if (seq == selectionSeq) it.copy(gcodeBusy = false, gcodeError = AppText.get("Arquivo grande demais para a memória do aparelho.")) else it }
            } catch (e: Throwable) {
                _state.update { if (seq == selectionSeq) it.copy(gcodeBusy = false, gcodeError = AppText.get("Não foi possível ler o G-code: {0}", e.message ?: AppText.get("erro de leitura"))) else it }
            }
        }
    }

    private fun selectGcodeFile(
        file: File,
        displayName: String,
        temporary: Boolean,
        seq: Long = ++selectionSeq,
        sliced: SlicedSource? = null,
        sliceInfo: String? = null,
    ) {
        _state.update { it.copy(gcodeBusy = true, report = null, verified = null, receipt = null, receiptPrinterId = null) }
        viewModelScope.launch {
            val generator = withContext(Dispatchers.IO) {
                try {
                    file.inputStream().use { GCodeHeaderSniffer.detect(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    null
                }
            }
            // Reconfere depois de suspender: upload começou ou outra escolha chegou → descarta esta.
            if (!canChangeGcode || seq != selectionSeq) {
                if (temporary) withContext(Dispatchers.IO) { runCatching { importer.deleteTemporaryGcode(file) } }
                if (seq == selectionSeq) _state.update { it.copy(gcodeBusy = false) }
                return@launch
            }
            // G-code importado: mesma regra (miniatura do modelo carregado, senão ícone neutro). O fatiado já saiu pronto
            // de onSliced. O pré-voo (analyze) lê o SHA-256 do arquivo final.
            if (sliced == null) {
                val src = modelSourceFile(_state.value.model)
                withContext(Dispatchers.IO) { GcodeFinishing.ensureThumbnail(file, src, 1) }
            }
            if (!canChangeGcode || seq != selectionSeq) {
                if (temporary) withContext(Dispatchers.IO) { runCatching { importer.deleteTemporaryGcode(file) } }
                return@launch
            }
            val selection = GcodeSelection(
                file, displayName, RemoteFileNames.sanitize(displayName), generator, temporary,
                sliced = sliced, sliceInfo = sliceInfo,
            )
            val old = _state.value.gcode
            _state.update {
                // "Confio neste arquivo experimental" marcado antes do preparo vale para o arquivo experimental que sair dele.
                val trust = sliced?.experimental == true && it.trustExperimental
                it.copy(gcode = selection, userConfirmedProfile = trust, receipt = null, receiptPrinterId = null, uploadError = null)
            }
            discardTemporary(old, keep = selection)
            analyze()
        }
    }

    fun setUserConfirmedProfile(confirmed: Boolean) {
        if (!canChangeGcode) return
        _state.update { it.copy(userConfirmedProfile = confirmed) }
        analyze()
    }

    fun clearGcode() {
        if (!canChangeGcode) return
        analyzeJob?.cancel()
        selectionSeq++
        val old = _state.value.gcode
        _state.update {
            it.copy(
                gcode = null, report = null, verified = null, userConfirmedProfile = false, gcodeError = null,
                gcodeBusy = false, receipt = null, receiptPrinterId = null,
            )
        }
        discardTemporary(old, keep = null)
    }

    private fun discardTemporary(old: GcodeSelection?, keep: GcodeSelection?) {
        if (old == null || !old.temporary || old.file == keep?.file) return
        if (_state.value.uploading) return // nunca apagar arquivo que pode estar sendo enviado
        val f = old.file
        viewModelScope.launch(Dispatchers.IO) { runCatching { importer.deleteTemporaryGcode(f) } }
    }

    override fun onCleared() {
        val sel = _state.value.gcode
        // Durante um upload o arquivo pode estar em leitura: fica para a limpeza de órfãos na inicialização.
        if (sel != null && sel.temporary && !_state.value.uploading) runCatching { importer.deleteTemporaryGcode(sel.file) }
        super.onCleared()
    }

    private fun analyze() {
        val sel = _state.value.gcode ?: return
        val confirmed = _state.value.userConfirmedProfile
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            _state.update { it.copy(gcodeBusy = true, verified = null) }
            try {
                // G-code do servidor pareado: motor conhecido (Plano: proveniência confiável); senão cabeçalho + confirmação.
                // Servidor: trustedEngine = !experimental || usuário confirmou; senão cabeçalho + confirmação.
                val provenance = sel.sliced?.provenance(confirmed) ?: GCodeHeaderSniffer.provenance(sel.generator, confirmed)
                val (report, verified) = withContext(Dispatchers.IO) {
                    val r = sel.file.inputStream().use { preflight.analyze(it, provenance, sel.file.length()) }
                    val v = if (r.passed) preflight.verify(sel.file, sel.remoteName, provenance).getOrNull() else null
                    r to v
                }
                // Resultado de uma seleção antiga não vale para a atual.
                if (_state.value.gcode != sel || _state.value.userConfirmedProfile != confirmed) return@launch
                _state.update { it.copy(gcodeBusy = false, report = report, verified = verified) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                _state.update { if (it.gcode == sel && it.userConfirmedProfile == confirmed) it.copy(gcodeBusy = false, gcodeError = AppText.get("Arquivo grande demais para a memória do aparelho.")) else it }
            } catch (e: Throwable) {
                _state.update { if (it.gcode == sel && it.userConfirmedProfile == confirmed) it.copy(gcodeBusy = false, gcodeError = AppText.get("Falha na verificação de segurança: {0}", e.message ?: AppText.get("erro desconhecido"))) else it }
            }
        }
    }

    // ------------------------------------------------------------ destino e envio

    fun selectPrinter(id: String) {
        if (_state.value.uploading || _state.value.starting || _state.value.startFlow.active) return
        if (_state.value.printers.none { it.id == id }) return
        if (id == _state.value.selectedPrinterId) return
        _state.update { it.copy(selectedPrinterId = id).withoutPrinterData() }
        viewModelScope.launch { regate() }
        loadBox()
        refreshSnapshot()
    }

    fun refreshSnapshot() {
        val selected = _state.value.selectedPrinter ?: return
        val seq = ++snapshotSeq
        _state.update { it.copy(snapshotBusy = true, snapshotError = null) }
        viewModelScope.launch {
            var snap: PrinterSnapshot? = null
            var error: String? = null
            try {
                val p = printers.get(selected.id) ?: selected
                val adapter = connections.adapterFor(p)
                // Com identidade salva, só exibe leitura se a máquina for a mesma.
                val identity = if (p.fingerprint != null) connections.identityProblem(adapter, p) else null
                if (identity != null) {
                    error = identity
                } else {
                    val r = adapter.snapshotOnce()
                    snap = r.getOrNull()
                    error = r.exceptionOrNull()?.let { connections.messageFor(it, p) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = AppText.get("Falha ao ler o status: {0}", e.message ?: AppText.get("erro desconhecido"))
            }
            // Leitura mais nova em curso ou impressora trocada: esta resposta não vale mais.
            if (seq != snapshotSeq || _state.value.selectedPrinterId != selected.id) return@launch
            val result = snap
            _state.update {
                it.copy(
                    snapshotBusy = false,
                    snapshot = result,
                    snapshotPrinterId = if (result != null) selected.id else null,
                    snapshotError = error,
                )
            }
            if (result != null && result.origin == DataOrigin.LIVE) {
                try {
                    printers.markSeen(selected.id, result.receivedAtMillis)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // gravar lastSeen é acessório
                }
            }
        }
    }

    fun uploadDecision(now: Long): Decision {
        val s = _state.value
        if (s.selectedPrinter == null) return Decision.Denied(AppText.get("Selecione ou adicione uma impressora."))
        return OperationPolicy.evaluate(PrinterAction.UPLOAD, s.currentSnapshot, now, s.gate)
    }

    fun startDecision(now: Long): Decision {
        val s = _state.value
        if (s.selectedPrinter == null) return Decision.Denied(AppText.get("Selecione ou adicione uma impressora."))
        if (s.currentReceipt == null) return Decision.Denied(AppText.get("O arquivo foi enviado para outra impressora. Envie de novo para a selecionada."))
        return OperationPolicy.evaluate(PrinterAction.START, s.currentSnapshot, now, s.gate, SlicingValidation())
    }

    /** Chamado só pelo botão "Confirmar envio" do diálogo. Reconsulta status e identidade antes de enviar. */
    fun confirmUpload() {
        if (_state.value.startFlow.active) return
        viewModelScope.launch { uploadNow() }
    }

    /** Envia SEM iniciar (print=false). Devolve true se o recibo chegou e confere. */
    private suspend fun uploadNow(fromStartFlow: Boolean = false): Boolean {
        val s = _state.value
        val selected = s.selectedPrinter ?: return false
        val verified = s.verified ?: return false
        if (s.uploading || s.starting || (s.startFlow.active && !fromStartFlow)) return false
        var ok = false
        val generator = s.gcode?.generator
        val sliceInfo = s.gcode?.sliceInfo
        val confirmedProfile = s.userConfirmedProfile
        val modelIdAtStart = s.model?.id
        if (!_state.compareAndSet(s, s.copy(uploading = true, uploadError = null, uploadErrorDetails = null))) return false
        run {
            try {
                // Relê do banco (fingerprint pode ter sido fixado por TOFU em outra tela).
                val p = printers.get(selected.id) ?: selected
                val adapter = connections.adapterFor(p)
                val fresh = adapter.snapshotOnce().getOrNull()
                val decision = OperationPolicy.evaluate(PrinterAction.UPLOAD, fresh, clock(), _state.value.gate)
                if (decision is Decision.Denied) {
                    audit.record("UPLOAD", p.id, "BLOQUEADO", decision.reason)
                    _state.update {
                        it.copy(
                            uploadError = decision.reason,
                            uploadErrorDetails = AppText.get("Bloqueado antes do envio (nada foi mandado).\nestado={0} klippy={1} mensagem={2}", fresh?.state, fresh?.klippyState, fresh?.stateMessage ?: "—"),
                        )
                    }
                    return false
                }
                val identity = connections.identityProblem(adapter, p)
                if (identity != null) {
                    audit.record("UPLOAD", p.id, "BLOQUEADO", identity)
                    _state.update { it.copy(uploadError = identity, snapshot = null, snapshotPrinterId = null) }
                    return false
                }
                // Só depois de confirmar a identidade a leitura nova é exibida.
                if (_state.value.selectedPrinterId == p.id) {
                    snapshotSeq++
                    _state.update { it.copy(snapshot = fresh, snapshotPrinterId = if (fresh != null) p.id else null, snapshotBusy = false) }
                }
                val result = adapter.upload(verified)
                val receipt = result.getOrNull()
                if (receipt == null) {
                    val err = result.exceptionOrNull()
                    val msg = err?.let { connections.messageFor(it, p) } ?: AppText.get("Falha desconhecida no envio.")
                    audit.record("UPLOAD", p.id, "FALHA", msg)
                    val details = SendFailure.uploadDetails(err, p.host, p.port, verified.remoteFileName, verified.sha256)
                    _state.update { it.copy(uploadError = msg, uploadErrorDetails = details) }
                    return false
                }
                // O envio aconteceu: registra o fato com os dados capturados no início.
                val provenance = if (sliceInfo != null) "$sliceInfo; pre_voo=aprovado" else "motor=${generator?.engineId ?: GCodeHeaderSniffer.UNKNOWN_ENGINE}" +
                    (generator?.version?.let { " $it" } ?: "") + "; confirmado_pelo_usuario=$confirmedProfile; pre_voo=aprovado"
                history.recordUpload(p.id, modelIdAtStart, receipt.remotePath, receipt.sha256, provenance)
                audit.record(
                    "UPLOAD", p.id, if (receipt.sha256 == verified.sha256) AppText.get("OK") else "HASH_DIVERGENTE",
                    "arquivo=${receipt.remotePath}; sha256=${receipt.sha256}; destino=${p.host}:${p.port}; iniciado=${receipt.printStarted}",
                )
                val now = _state.value
                when {
                    receipt.sha256 != verified.sha256 ->
                        _state.update { it.copy(uploadError = AppText.get("A impressora confirmou um arquivo com hash diferente do verificado. Não inicie; confira o arquivo.")) }
                    now.verified?.sha256 != receipt.sha256 || now.selectedPrinterId != p.id ->
                        _state.update { it.copy(uploadError = AppText.get("O envio terminou, mas o arquivo ou a impressora selecionada mudou. Confira o histórico antes de continuar.")) }
                    else -> {
                        _state.update { it.copy(receipt = receipt, receiptPrinterId = p.id, deducted = false, deductMessage = null) }
                        ok = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        uploadError = AppText.get("Falha no envio: {0}", e.message ?: AppText.get("erro desconhecido")),
                        uploadErrorDetails = SendFailure.uploadDetails(e, selected.host, selected.port, verified.remoteFileName, verified.sha256),
                    )
                }
            } finally {
                _state.update { it.copy(uploading = false) }
            }
        }
        return ok
    }

    // ------------------------------------------------------------ filamento (QIDI Box): leitura e escolha

    private var boxJob: Job? = null

    private suspend fun extrasFor(p: PrinterEntity): PrinterExtrasClient? {
        if (p.isSimulated) return null
        if (settings.current().lanOnly && !app.qiwi.q2.android.printer.NetworkPolicy.isLanOrLoopback(p.host)) return null
        return PrinterExtrasClient(p.endpoint(), if (p.hasApiKey) printers.apiKeyFor(p.id) else null)
    }

    /** Só LEITURA: `objects/list` e `objects/query?multi_color_controller&save_variables`. Sem o objeto, "sem Box". */
    private suspend fun readBox(p: PrinterEntity): app.qiwi.q2.android.printer.BoxState? {
        val c = extrasFor(p) ?: return app.qiwi.q2.android.printer.BoxState.NONE
        val objs = runCatching { c.objects() }.getOrNull() ?: return null
        val names = app.qiwi.q2.android.printer.BoxRules.queryNames(objs)
        if (!app.qiwi.q2.android.printer.BoxRules.supported(objs) || names.isEmpty()) return app.qiwi.q2.android.printer.BoxState.NONE
        val text = runCatching { c.queryObjects(names) }.getOrNull() ?: return null
        return app.qiwi.q2.android.printer.BoxRules.parse(text, objs)
    }

    fun loadBox() {
        val p = _state.value.selectedPrinter ?: return
        boxJob?.cancel()
        _state.update { it.copy(boxLoading = true) }
        boxJob = viewModelScope.launch {
            // Impressora desligada não pode segurar o preparo: teto curto e segue com o último lido.
            val st = try { withTimeoutOrNull(PrepareRules.BOX_READ_TIMEOUT_MS) { readBox(p) } } catch (e: CancellationException) { throw e } catch (e: Throwable) { null }
            _state.update { s ->
                if (s.selectedPrinterId != p.id) s
                else s.copy(box = st ?: s.box, boxLoading = false, boxTried = true, boxChoice = s.boxChoice?.takeIf { st?.canChoose == true })
            }
            app.qiwi.q2.android.printer.FilamentNow.live(st)?.let { now ->
                runCatching { settings.rememberPrinterFilament(p.id, app.qiwi.q2.android.data.settings.LastFilament(now.type, now.colorHex)) }
            }
            matchPrinterFilament()
        }
    }

    /**
     * Automático, como no QIDI Maker: se o arquivo não diz o material (STL/OBJ ou 3MF sem filamento),
     * prepara com o tipo que está na impressora. Escolha do dono nesta tela sempre vence.
     */
    private fun matchPrinterFilament() = updateSliceOptions { s ->
        if (s.userTouchedChoices || !s.canEditSliceOptions || s.slicing != SlicingState.Idle || s.gcode != null) return@updateSliceOptions s
        if (s.projectHints?.material != null || s.selectedSpool != null) return@updateSliceOptions s
        val type = app.qiwi.q2.android.printer.BoxRules.baseType(s.printerFilament?.type) ?: return@updateSliceOptions s
        if (PrepareFlow.materialOf(s.selectedFilament) == type) return@updateSliceOptions s
        val group = s.filamentGroups.firstOrNull { it.type.equals(type, ignoreCase = true) }
        s.copy(selectedFilament = group?.let { g -> g.presets.firstOrNull { it.contains("generic", ignoreCase = true) } ?: g.presets.firstOrNull() } ?: type)
    }

    /** Liga/desliga o time-lapse desta e das próximas impressões. */
    fun setTimelapse(on: Boolean) {
        _state.update { it.copy(timelapse = on, timelapseNote = null) }
        viewModelScope.launch { runCatching { settings.setTimelapse(on) } }
    }

    /** Escolhe o slot (ou "Bobina externa") para esta impressão; só vale se a leitura do Box funcionou. */
    fun chooseBox(choice: app.qiwi.q2.android.printer.BoxChoice?) {
        val st = _state.value
        if (st.uploading || st.starting || st.startFlow.active) return
        val box = st.box
        if (choice != null) {
            val bad = if (box == null) AppText.get("Box não lido.") else app.qiwi.q2.android.printer.BoxRules.validate(choice, box)
            if (bad != null) { _state.update { it.copy(startFlow = it.startFlow.copy(error = bad)) }; return }
        }
        // Escolher exatamente o que a Q2 já usa = nada a gravar.
        val same = choice != null && box != null && app.qiwi.q2.android.printer.BoxRules.currentChoice(box) == choice
        _state.update { it.copy(boxChoice = if (same) null else choice, boxAck = false) }
    }

    fun acknowledgeBoxMismatch() = _state.update {
        if (it.uploading || it.starting || it.startFlow.active) it else it.copy(boxAck = true)
    }

    /** "Usar PETG neste arquivo": troca o material do preparo e prepara de novo (o G-code antigo é descartado). */
    fun useMaterialOfSlot(type: String) {
        val base = app.qiwi.q2.android.printer.BoxRules.baseType(type) ?: return
        setMaterial(base)
        _state.update { it.copy(boxAck = false) }
        if (_state.value.canSlice && !_state.value.needsConsent) slice()
    }

    private suspend fun loadRemoteThumb(p: PrinterEntity, remoteName: String, flowSeq: Long) {
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                val c = extrasFor(p) ?: return@runCatching null
                val path = ExtrasJson.bestThumbPath(remoteName, c.metadataThumbs(remoteName)) ?: return@runCatching null
                CameraSnapshotFetcher.decodeSampled(c.gcodesFile(path, 4 * 1024 * 1024), 512)
            }.getOrNull()
        }
        _state.update {
            if (flowSeq == startSeq && it.receiptPrinterId == p.id && it.currentReceipt?.remotePath == remoteName)
                it.copy(remoteThumb = bmp) else it
        }
    }

    // ------------------------------------------------------------ "Imprimir na Q2": enviar → confirmar → iniciar → observar

    private var startJob: Job? = null
    private var startSeq = 0L

    private fun setFlow(f: (StartFlowState) -> StartFlowState) = _state.update { it.copy(startFlow = f(it.startFlow)) }

    private fun failFlow(at: StartStage, message: String, details: String?, canRetry: Boolean = false) = setFlow {
        it.copy(active = false, stage = null, failedAt = at, error = message, details = details, canRetryStart = canRetry)
    }

    /** Aplica o slot escolhido. Devolve null se deu certo e foi CONFIRMADO por leitura de volta; senão o motivo. */
    private suspend fun applyBoxChoice(
        p: PrinterEntity,
        choice: app.qiwi.q2.android.printer.BoxChoice,
        fresh: PrinterSnapshot?,
        stillCurrent: () -> Boolean,
    ): String? {
        val current = readBox(p) ?: return AppText.get("Não consegui ler o Box da Q2; não troquei o slot e não iniciei.")
        if (!stillCurrent()) return StartRules.SELECTION_CHANGED
        BoxRules.validate(choice, current)?.let { return it }
        val cmds = BoxRules.commands(choice, current)
        if (cmds.isEmpty()) {
            _state.update { it.copy(box = current, boxChoice = null) }
            return null // already as requested, confirmed by the fresh read
        }
        val c = extrasFor(p) ?: return AppText.get("Sem acesso à Q2 para trocar o slot.")
        if (!stillCurrent()) return StartRules.SELECTION_CHANGED
        setFlow { it.copy(note = AppText.get("Ajustando o slot do Box…")) }
        for (g in cmds) {
            if (!stillCurrent()) return StartRules.SELECTION_CHANGED
            val cmd: ControlCommand = if (g.contains("enable_box")) ControlCommand.SetBoxEnabled(g.endsWith("1")) else
                ControlCommand.SetBoxSlot((choice as? BoxChoice.Slot)?.klipperName ?: return AppText.get("Slot inválido."))
            cmd.validate(fresh)?.let { return it }
            val d = OperationPolicy.evaluate(cmd.action, fresh, clock(), _state.value.gate)
            if (d is Decision.Denied) { audit.record("BOX_SLOT", p.id, "BLOQUEADO", d.reason); return d.reason.take(160) }
            if (cmd.gcode() != g) return AppText.get("Comando do Box inesperado; abortei.") // defesa: só o texto fixo gerado por BoxRules
            val r = c.gcodeScript(g)
            if (!stillCurrent()) return StartRules.SELECTION_CHANGED
            audit.record("BOX_SLOT", p.id, if (r.isSuccess) AppText.get("OK") else "FALHA", g)
            if (r.isFailure) return AppText.get("A Q2 recusou a troca do slot: {0}. Não iniciei.", r.exceptionOrNull()?.message?.take(120) ?: AppText.get("erro"))
        }
        val after = readBox(p) ?: return AppText.get("Não consegui conferir o slot depois de trocar; não iniciei.")
        if (!stillCurrent()) return StartRules.SELECTION_CHANGED
        if (!BoxRules.confirms(after, choice)) return AppText.get("A Q2 não confirmou o slot escolhido; não iniciei. Confira na tela da Q2.")
        _state.update { it.copy(box = after, boxChoice = null) }
        setFlow { it.copy(note = null) }
        return null
    }

    /** Fecha o cartão do fluxo (só quando nada está rodando). */
    fun dismissStartFlow() {
        if (_state.value.startFlow.active) return
        setFlow { StartFlowState() }
    }

    /**
     * Chamado SÓ pelo [Imprimir] do diálogo de confirmação do dono. Passo a passo, cada um com fim visível:
     *  1. Envia (print=false) — pulado se o arquivo já foi enviado e confere;
     *  2. `confirmUploaded`: a Q2 precisa LISTAR o arquivo (senão NÃO inicia);
     *  3. status novo + OperationPolicy(START) + identidade + UserApproval → UM `start` (nunca repetido sozinho);
     *  4. `awaitPrintStart`: observa o estado real (também depois de resultado desconhecido).
     */
    fun startPrint() {
        val s0 = _state.value
        if (s0.startFlow.active || s0.uploading || s0.starting) return
        val selected = s0.selectedPrinter ?: return
        if (s0.verified == null) return
        FilamentAdvice.blocker(s0)?.let { failFlow(StartStage.SENDING, it, AppText.get("filamento ≠ arquivo")); return }
        if (StartRules.needsUnlock(s0)) {
            failFlow(StartStage.SENDING, StartRules.UNLOCK_NEEDED, AppText.get("controles da impressora ainda não liberados"))
            return
        }
        // Reserve the entire flow synchronously, including confirmation GETs before START.
        if (!_state.compareAndSet(s0, s0.copy(startFlow = StartFlowState(active = true, stage = StartStage.SENDING)))) return
        val flowSeq = ++startSeq
        var approved = s0
        fun stillCurrent(receipt: UploadReceipt? = null): Boolean = flowSeq == startSeq &&
            _state.value.startFlow.active && StartRules.samePrintSelection(approved, _state.value, receipt)
        fun requireCurrent(stage: StartStage, receipt: UploadReceipt? = null): Boolean {
            if (stillCurrent(receipt)) return true
            if (flowSeq == startSeq) failFlow(stage, StartRules.SELECTION_CHANGED, StartRules.SELECTION_CHANGED, canRetry = false)
            return false
        }
        startJob = viewModelScope.launch {
            try {
                if (!requireCurrent(StartStage.SENDING)) return@launch
                // 1) Envio (print=false)
                var receipt = _state.value.currentReceipt
                if (receipt == null) {
                    if (!uploadNow(fromStartFlow = true)) {
                        val st = _state.value
                        failFlow(StartStage.SENDING, st.uploadError ?: AppText.get("Não deu para enviar o arquivo."), st.uploadErrorDetails)
                        return@launch
                    }
                    receipt = _state.value.currentReceipt ?: run {
                        failFlow(StartStage.SENDING, _state.value.uploadError ?: AppText.get("Não deu para enviar o arquivo."), _state.value.uploadErrorDetails)
                        return@launch
                    }
                }
                val p = printers.get(selected.id)
                if (!requireCurrent(StartStage.CONFIRMING, receipt)) return@launch
                if (!StartRules.samePrinterDestination(selected, p)) {
                    failFlow(StartStage.CONFIRMING, StartRules.SELECTION_CHANGED, StartRules.SELECTION_CHANGED, canRetry = false)
                    return@launch
                }
                val adapter = connections.adapterFor(p!!)
                // 2) A Q2 precisa listar o arquivo
                setFlow { it.copy(stage = StartStage.CONFIRMING) }
                val listed = adapter.confirmUploaded(receipt)
                if (!requireCurrent(StartStage.CONFIRMING, receipt)) return@launch
                val file = listed.getOrNull()
                if (file == null) {
                    val e = StartRules.mapError(listed.exceptionOrNull(), AppText.get("confirmar arquivo na Q2"))
                    audit.record("CONFIRMAR_ARQUIVO", p.id, "FALHA", e.message)
                    _state.update { it.copy(receipt = null, receiptPrinterId = null) } // o próximo [Imprimir] reenvia
                    failFlow(StartStage.CONFIRMING, if (e.definite && listed.exceptionOrNull() !is app.qiwi.q2.domain.PrinterError.Blocked) StartRules.NOT_LISTED else e.message, e.details)
                    return@launch
                }
                audit.record("CONFIRMAR_ARQUIVO", p.id, AppText.get("OK"), "arquivo=${file.path}; tamanho=${file.sizeBytes}")
                if (!requireCurrent(StartStage.CONFIRMING, receipt)) return@launch
                setFlow { it.copy(remoteName = file.path, remoteSizeBytes = file.sizeBytes) }
                launch { loadRemoteThumb(p, file.path, flowSeq) }
                // Time-lapse: liga/desliga a gravação na Q2 antes de iniciar (best-effort, nunca bloqueia a impressão).
                val lapse = _state.value.timelapse
                val lapseFail = try {
                    val r = withTimeoutOrNull(4_000) {
                        extrasFor(p)?.setTimelapse(lapse) ?: Result.failure(IllegalStateException("sem conexão com a Q2"))
                    } ?: Result.failure(IllegalStateException("a Q2 demorou a responder"))
                    r.exceptionOrNull()
                } catch (e: CancellationException) { throw e } catch (e: Throwable) { e }
                _state.update {
                    it.copy(timelapseNote = if (lapse && lapseFail != null) AppText.get("Time-lapse não foi ativado: a Q2 não aceitou o pedido.") else null)
                }
                audit.record("TIMELAPSE", p.id, if (lapseFail == null) AppText.get("OK") else "FALHA", "enabled=$lapse")
                // 3) Início: status novo, política, identidade, aprovação — UM comando
                setFlow { it.copy(stage = StartStage.STARTING) }
                val fresh = adapter.snapshotOnce().getOrNull()
                if (!requireCurrent(StartStage.STARTING, receipt)) return@launch
                val now = clock()
                val trusted = StartRules.experimentalTrusted(approved)
                val decision = OperationPolicy.evaluate(PrinterAction.START, fresh, now, _state.value.gate, StartRules.validation(trusted))
                if (decision is Decision.Denied) {
                    audit.record("START", p.id, "BLOQUEADO", decision.reason)
                    failFlow(StartStage.STARTING, decision.reason.take(180), "OperationPolicy(START): ${decision.reason}\nestado=${fresh?.state} klippy=${fresh?.klippyState}", canRetry = true)
                    return@launch
                }
                val identity = connections.identityProblem(adapter, p)
                if (!requireCurrent(StartStage.STARTING, receipt)) return@launch
                if (identity != null) {
                    audit.record("START", p.id, "BLOQUEADO", identity)
                    failFlow(StartStage.STARTING, identity.take(180), identity, canRetry = false)
                    return@launch
                }
                // 3b) Slot do QIDI Box escolhido (SAVE_VARIABLE, como o QIDI Studio): só se difere do atual, com a Q2 parada,
                // com a mesma liberação do início, LENDO DE VOLTA para confirmar; só então inicia. Cada comando uma vez.
                val boxChoice = approved.boxChoice
                if (boxChoice != null) {
                    val ok = applyBoxChoice(p, boxChoice, fresh) { stillCurrent(receipt) }
                    if (ok != null) {
                        failFlow(StartStage.STARTING, ok, AppText.get("Slot do Box: {0}", ok), canRetry = true)
                        return@launch
                    }
                    approved = approved.copy(boxChoice = null)
                }
                if (!requireCurrent(StartStage.STARTING, receipt)) return@launch
                val approval = UserApproval.grant(PrinterAction.START, connections.fingerprintFor(adapter), receipt.sha256, now)
                _state.update { it.copy(starting = true) }
                val r = try { adapter.start(receipt, approval) } finally { _state.update { it.copy(starting = false) } }
                audit.record("START", p.id, if (r.isSuccess) AppText.get("OK") else "FALHA", r.exceptionOrNull()?.message ?: AppText.get("início pedido; arquivo={0}", receipt.remotePath))
                val startError = r.exceptionOrNull()
                // 4) Observa o estado REAL (também depois de falha/resultado desconhecido: nunca repete o início)
                val obs = adapter.awaitPrintStart(if (startError == null) 90_000 else 12_000)
                val seen = obs.getOrNull()
                when {
                    seen != null && StartRules.isActive(seen.state) -> {
                        audit.record("IMPRESSAO_OBSERVADA", p.id, AppText.get("OK"), "estado=${seen.state}; arquivo=${seen.filename ?: "?"}")
                        setFlow { it.copy(active = false, stage = null, done = true, error = null, details = null) }
                    }
                    startError != null -> {
                        val e = StartRules.mapError(startError, AppText.get("iniciar impressão"))
                        // Só oferece "Tentar de novo" quando está PROVADO que não começou (falha clara + a Q2 não está imprimindo).
                        val notStarted = e.definite && !(seen != null && StartRules.isActive(seen.state))
                        failFlow(StartStage.STARTING, e.message, e.details, canRetry = notStarted)
                    }
                    else -> {
                        val e = StartRules.mapError(obs.exceptionOrNull() ?: app.qiwi.q2.domain.PrinterError.UnknownOutcome(AppText.get("iniciar impressão")), AppText.get("observar início"))
                        failFlow(StartStage.STARTING, if (seen?.message != null) seen.message!!.take(180) else e.message, (seen?.message ?: "") + "\n" + e.details, canRetry = false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val fe = StartRules.mapError(e, AppText.get("imprimir"))
                failFlow(_state.value.startFlow.stage ?: StartStage.SENDING, fe.message, fe.details)
            } finally {
                _state.update { it.copy(starting = false) }
            }
        }
    }

    /** Legacy callers use the same confirmed, destination-bound flow. */
    fun confirmStart() = startPrint()

}

/** Regras puras do preparo (testadas). */
object PrepareRules {
    const val SLICE_TIMEOUT_MS = 10 * 60_000L
    const val INSPECT_TIMEOUT_MS = 20_000L
    const val MODEL_TIMEOUT_MS = 15_000L
    /** Leitura do filamento/Box antes do preparo automático (impressora desligada não segura a tela). */
    const val BOX_READ_TIMEOUT_MS = 5_000L

    /**
     * O que o fatiador PRECISA suportar. Um 3MF com várias placas é preparado UMA placa por vez (a escolhida),
     * então "Várias placas" não é exigido; multicor vira uma cor com aviso (não bloqueia). Antes, os dois
     * eram exigidos e o fatiador do celular era recusado em silêncio para qualquer 3MF do MakerWorld com
     * mais de uma placa (botão "Enviar" desabilitado sem motivo).
     */
    fun requiredFeatures(m: LibraryModel?): Set<SliceFeature> = when (m?.format) {
        ModelFormat.STL -> setOf(SliceFeature.STL)
        ModelFormat.THREE_MF -> setOf(SliceFeature.THREE_MF)
        ModelFormat.OBJ -> setOf(SliceFeature.OBJ)
        else -> emptySet()
    }
}
