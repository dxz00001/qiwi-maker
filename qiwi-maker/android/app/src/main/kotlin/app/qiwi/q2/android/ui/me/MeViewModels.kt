package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.db.AuditEventEntity
import app.qiwi.q2.android.data.db.CollectionEntity
import app.qiwi.q2.android.data.db.CollectionWithCount
import app.qiwi.q2.android.data.db.PrintHistoryEntity
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.HistoryFilter
import app.qiwi.q2.android.data.repo.HistoryRepository
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.data.settings.ThemeMode
import app.qiwi.q2.android.di.AppContainer
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.data.secret.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MeSummary(
    val models: Int = 0,
    val favorites: Int = 0,
    val collections: Int = 0,
    val history: Int = 0,
    val printers: Int = 0,
    val sliced: Int = 0,
    val sent: Int = 0,
    val spools: Int = 0,
    val filamentUsedGrams: Double = 0.0,
    val nickname: String = "",
    val favoriteModels: List<LibraryModel> = emptyList(),
    val collectionCovers: List<Pair<CollectionWithCount, LibraryModel?>> = emptyList(),
)

class MeViewModel(
    library: LibraryRepository,
    history: HistoryRepository,
    printers: PrinterRepository,
    private val settings: SettingsStore,
    spools: SpoolRepository? = null,
) : ViewModel() {
    val summary: StateFlow<MeSummary> = combine(
        library.observeModels(),
        library.observeFavoriteIds(),
        library.observeCollections(),
        history.observeAll(),
        combine(printers.observeAll(), settings.settings, spools?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList())) { p, s, sp -> Triple(p, s, sp) },
    ) { models, favs, cols, hist, ps ->
        val visible = models.filter { !it.isDemo }
        val byId = visible.associateBy { it.id }
        MeSummary(
            models = visible.size,
            favorites = favs.count { it in byId },
            collections = cols.size,
            history = hist.size,
            printers = ps.first.size,
            sliced = hist.count { it.state == app.qiwi.q2.model.JobState.PREVIEW_READY.name },
            sent = hist.count { it.state == app.qiwi.q2.model.JobState.UPLOADED.name },
            spools = ps.third.size,
            filamentUsedGrams = ps.third.sumOf { SpoolRules.usedGrams(it) },
            nickname = ps.second.nickname,
            favoriteModels = visible.filter { it.id in favs }.take(6),
            collectionCovers = cols.map { c -> c to c.coverModelId?.let { byId[it] } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MeSummary())

    fun setNickname(name: String) {
        viewModelScope.launch { settings.setNickname(name) }
    }
}

class FavoritesViewModel(private val library: LibraryRepository, settings: SettingsStore) : ViewModel() {
    val items: StateFlow<List<LibraryModel>?> = combine(
        library.observeModels(),
        library.observeFavoriteIds(),
        settings.settings,
    ) { models, favs, s -> models.filter { it.id in favs && !it.isDemo } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun unfavorite(id: String) {
        viewModelScope.launch { library.setFavorite(id, false) }
    }
}

class CollectionsViewModel(private val library: LibraryRepository) : ViewModel() {
    val collections: StateFlow<List<CollectionWithCount>?> =
        library.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun create(name: String) {
        viewModelScope.launch { library.createCollection(name) }
    }

    fun rename(id: String, name: String) {
        viewModelScope.launch { library.renameCollection(id, name) }
    }

    fun delete(id: String) {
        viewModelScope.launch { library.deleteCollection(id) }
    }
}

class CollectionDetailViewModel(private val collectionId: String, private val library: LibraryRepository) : ViewModel() {
    val collection: StateFlow<CollectionEntity?> =
        library.observeCollection(collectionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val models: StateFlow<List<LibraryModel>?> =
        library.observeCollectionModels(collectionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val favorites: StateFlow<Set<String>> =
        library.observeFavoriteIds().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setFavorite(modelId: String, favorite: Boolean) {
        viewModelScope.launch { library.setFavorite(modelId, favorite) }
    }

    fun remove(modelId: String) {
        viewModelScope.launch { library.setInCollection(collectionId, modelId, false) }
    }
}

class RecentModelsViewModel(private val library: LibraryRepository) : ViewModel() {
    val models: StateFlow<List<LibraryModel>?> = library.observeModels()
        .map { items -> items.filter { !it.isDemo }.sortedByDescending { it.lastAccessedAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val favorites: StateFlow<Set<String>> = library.observeFavoriteIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setFavorite(modelId: String, favorite: Boolean) {
        viewModelScope.launch { library.setFavorite(modelId, favorite) }
    }
}

data class HistoryUiState(
    val loading: Boolean = true,
    val filter: HistoryFilter = HistoryFilter.ALL,
    val entries: List<PrintHistoryEntity> = emptyList(),
    val printerNames: Map<String, String> = emptyMap(),
    val total: Int = 0,
    val models: Map<String, LibraryModel> = emptyMap(),
)

class HistoryViewModel(
    history: HistoryRepository,
    printers: PrinterRepository,
    private val library: LibraryRepository? = null,
    private val importer: app.qiwi.q2.android.library.ModelImporter? = null,
    private val intake: app.qiwi.q2.android.library.IntakeCoordinator? = null,
    private val slicedDir: java.io.File? = null,
) : ViewModel() {
    private val _reprintMessage = MutableStateFlow<String?>(null)
    val reprintMessage: StateFlow<String?> = _reprintMessage.asStateFlow()
    fun consumeReprintMessage() { _reprintMessage.value = null }

    /**
     * "Imprimir de novo": reaproveita o MESMO arquivo que o QIWI gerou (mesmo SHA-256), se ainda
     * existir no app, e abre a folha "Imprimir na Q2" — que refaz o pré-voo, envia SEM iniciar e só
     * inicia com UserApproval + OperationPolicy. Nada é enviado sozinho. Devolve false se não achou.
     */
    fun reprint(entry: app.qiwi.q2.android.data.db.PrintHistoryEntity, onNotFound: () -> Unit) {
        val sha = entry.gcodeSha256 ?: run { onNotFound(); return }
        viewModelScope.launch {
            // 1) Modelo G-code da biblioteca com o mesmo hash
            val fromLibrary = library?.findBySha256(sha)?.takeIf { it.localPath != null && java.io.File(it.localPath).isFile }
            if (fromLibrary != null) {
                intake?.requestQuickPrint(fromLibrary.id)
                return@launch
            }
            // 2) G-code fatiado guardado pelo app (pasta gcode/sliced, até 7 dias)
            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { slicedDir?.let { ReprintFinder.find(it, sha) } }
            val imp = importer
            if (file == null || imp == null) {
                _reprintMessage.value = AppText.get("O arquivo desta impressão não está mais no aparelho. Prepare de novo a partir do modelo.")
                onNotFound()
                return@launch
            }
            when (val r = imp.importFile(file, entry.filename.substringAfterLast('/').ifBlank { "reimpressao.gcode" }, null)) {
                is app.qiwi.q2.android.library.ImportOutcome.Imported -> intake?.requestQuickPrint(r.modelId)
                is app.qiwi.q2.android.library.ImportOutcome.Duplicate -> intake?.requestQuickPrint(r.existingModelId)
                is app.qiwi.q2.android.library.ImportOutcome.Failed -> { _reprintMessage.value = AppText.get("Não deu para reabrir o arquivo: {0}", r.reason); onNotFound() }
            }
        }
    }

    private val filter = MutableStateFlow(HistoryFilter.ALL)

    val state: StateFlow<HistoryUiState> = combine(
        history.observeAll(),
        printers.observeAll(),
        filter,
        library?.observeModels() ?: kotlinx.coroutines.flow.flowOf(emptyList()),
    ) { list, ps, f, models ->
        HistoryUiState(
            loading = false,
            filter = f,
            entries = HistoryFilter.apply(list, f),
            printerNames = ps.associate { p: PrinterEntity -> p.id to p.name },
            total = list.size,
            models = models.associateBy { it.id },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun setFilter(f: HistoryFilter) {
        filter.value = f
    }
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val settingsStore = container.settings
    private val settingWork = app.qiwi.q2.android.library.PausableWork(viewModelScope)

    val settings: StateFlow<AppSettings?> =
        settingsStore.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val audit: StateFlow<List<AuditEventEntity>> =
        container.audit.observeRecent(20).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    fun consumeMessage() {
        _message.value = null
    }

    fun setTheme(mode: ThemeMode) {
        settingWork.launch { settingsStore.setTheme(mode) }
    }

    /** Avançado: remove impressoras simuladas criadas para testes. */
    fun removeSimulators() {
        settingWork.launch {
            val sims = container.printers.removeSimulated()
            _message.value = if (sims > 0) AppText.get("Simuladores removidos ({0}).", sims) else AppText.get("Nenhum simulador cadastrado.")
        }
    }

    fun setSimulator(enabled: Boolean) {
        settingWork.launch { settingsStore.setSimulatorEnabled(enabled) }
    }

    private val _hasThingiverseToken = MutableStateFlow(false)
    val hasThingiverseToken: StateFlow<Boolean> = _hasThingiverseToken.asStateFlow()

    init {
        settingWork.launch {
            _hasThingiverseToken.value = withContext(Dispatchers.IO) { container.secrets.hasNamed(SecretStore.THINGIVERSE_TOKEN) }
        }
    }

    /** App Token do Thingiverse: cifrado no SecretStore, nunca exportado. */
    fun saveThingiverseToken(token: String) {
        val t = token.trim()
        if (t.length < 8) {
            _message.value = AppText.get("Token muito curto. Copie o App Token completo em thingiverse.com/apps.")
            return
        }
        settingWork.launch {
            withContext(Dispatchers.IO) { container.secrets.putNamed(SecretStore.THINGIVERSE_TOKEN, t) }
            _hasThingiverseToken.value = true
            _message.value = AppText.get("Token do Thingiverse salvo.")
        }
    }

    fun removeThingiverseToken() {
        settingWork.launch {
            withContext(Dispatchers.IO) { container.secrets.removeNamed(SecretStore.THINGIVERSE_TOKEN) }
            _hasThingiverseToken.value = false
            _message.value = AppText.get("Token do Thingiverse removido.")
        }
    }

    fun setLanOnly(lanOnly: Boolean) {
        settingWork.launch { settingsStore.setLanOnly(lanOnly) }
    }

    fun unlockGate(note: String) {
        settingWork.launch {
            settingsStore.unlockSafetyGate(note, container.clock())
            container.audit.record("SAFETY_UNLOCK", null, AppText.get("OK"), "nota=${note.take(200)}")
            _message.value = AppText.get("Trava física liberada. O início de impressão continua bloqueado enquanto não houver fatiador validado.")
        }
    }

    fun lockGate() {
        settingWork.launch {
            settingsStore.lockSafetyGate()
            container.audit.record("SAFETY_LOCK", null, AppText.get("OK"), AppText.get("travada pelo usuário"))
            _message.value = AppText.get("Trava de segurança reativada.")
        }
    }

    fun export(uri: Uri) {
        if (_working.value) return
        _working.value = true
        viewModelScope.launch {
            try {
                val n = container.exporter.exportTo(uri)
                _message.value = AppText.get("Biblioteca exportada ({0} modelos, sem chaves de API).", n)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = AppText.get("Falha ao exportar: {0}", e.message ?: AppText.get("erro de escrita"))
            } finally {
                _working.value = false
            }
        }
    }

    fun wipeAll() {
        if (_working.value) return
        _working.value = true
        viewModelScope.launch {
            try {
                settingWork.pauseAndJoin()
                container.wipeAllData()
                _message.value = AppText.get("Todos os dados do QIWI Maker foram apagados deste aparelho.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = AppText.get("Falha ao apagar dados: {0}", e.message ?: AppText.get("erro"))
            } finally {
                settingWork.resume()
                _working.value = false
            }
        }
    }
}

/** Acha, pelo SHA-256, o G-code que o QIWI guardou (mais recentes primeiro, com limites). */
object ReprintFinder {
    fun sha256(f: java.io.File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun find(dir: java.io.File, sha: String, maxFiles: Int = 60): java.io.File? =
        dir.walkTopDown().maxDepth(3).filter { it.isFile && it.name.endsWith(".gcode", ignoreCase = true) && it.length() < 600L * 1024 * 1024 }
            .sortedByDescending { it.lastModified() }.take(maxFiles)
            .firstOrNull { runCatching { sha256(it) }.getOrNull().equals(sha, ignoreCase = true) }
}
