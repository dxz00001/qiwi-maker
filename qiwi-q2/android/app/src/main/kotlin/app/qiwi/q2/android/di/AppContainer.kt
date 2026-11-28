package app.qiwi.q2.android.di

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import app.qiwi.q2.android.catalog.ThumbnailLoader
import app.qiwi.q2.android.catalog.feed.AutoPrintController
import app.qiwi.q2.android.catalog.feed.CatalogFeedRepository
import app.qiwi.q2.android.catalog.feed.CatalogScripts
import app.qiwi.q2.android.catalog.feed.HiddenPageLoader
import app.qiwi.q2.android.BuildConfig
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.export.LibraryExporter
import app.qiwi.q2.android.data.net.ConnectivityObserver
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.HistoryRepository
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.android.library.ThumbnailRepository
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.library.IntakeCoordinator
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.printer.EngineRegistry
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.android.slicer.SlicerServerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import app.qiwi.q2.android.library.UserWorkRegistry

/** Injeção de dependência manual (sem Hilt/Koin). Criado uma vez em [app.qiwi.q2.android.QiwiApp]. */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val clock: () -> Long = System::currentTimeMillis
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: QiwiDatabase by lazy { QiwiDatabase.build(appContext) }
    val settings: SettingsStore by lazy { SettingsStore(appContext) }
    val secrets: SecretStore by lazy { SecretStore(appContext) }

    val library: LibraryRepository by lazy { LibraryRepository(database, clock) }
    val printers: PrinterRepository by lazy { PrinterRepository(database, secrets, clock) }
    val history: HistoryRepository by lazy { HistoryRepository(database, clock) }
    val audit: AuditRepository by lazy { AuditRepository(database, clock) }
    val spools: SpoolRepository by lazy { SpoolRepository(database, clock) }
    val thumbnails: ThumbnailRepository by lazy { ThumbnailRepository(appContext.filesDir) }

    val importer: ModelImporter by lazy { ModelImporter(appContext, library, clock = clock) }
    val intake: IntakeCoordinator by lazy { IntakeCoordinator(applicationScope, library, importer) }
    val connections: PrinterConnections by lazy { PrinterConnections(printers, audit) }
    val slicerServer: SlicerServerRepository by lazy {
        SlicerServerRepository(settings, secrets, File(appContext.filesDir, "gcode/sliced"))
    }
    val engines: EngineRegistry by lazy { EngineRegistry(slicerServer) }

    val notifier: app.qiwi.q2.android.notify.Notifier by lazy { app.qiwi.q2.android.notify.Notifier(appContext) }

    /** Feed nativo dos catálogos: um WebView oculto compartilhado (sessões do navegador embutido). */
    val catalogLoader: HiddenPageLoader by lazy { HiddenPageLoader(appContext, clock) }
    val catalogScripts: CatalogScripts by lazy { CatalogScripts(appContext) }
    val catalogFeeds: CatalogFeedRepository by lazy {
        CatalogFeedRepository(catalogLoader, catalogScripts, secrets, appContext.filesDir, clock, fast = catalogFastPath)
    }
    /** HTML por HTTP com os cookies que o próprio usuário já tem no domínio (nunca resolve desafio anti-robô). */
    val catalogFastPath: app.qiwi.q2.android.catalog.feed.HttpFastPath by lazy {
        app.qiwi.q2.android.catalog.feed.HttpFastPath(
            client = okhttp3.OkHttpClient.Builder()
                .dns(app.qiwi.q2.android.catalog.SafeDownloader.publicDns())
                .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS).readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true).followSslRedirects(false)
                .addNetworkInterceptor(app.qiwi.q2.android.catalog.SafeDownloader.guardInterceptor())
                .build(),
            cookies = { url -> app.qiwi.q2.android.catalog.BrowserCookies.forRequest(url) },
            userAgent = { app.qiwi.q2.android.catalog.ThumbnailLoader.browserUserAgent },
            clock = clock,
        )
    }
    /** Lembra que o dono abriu um site no navegador do celular para baixar (cartão "Escolher o arquivo baixado"). */
    val externalBrowse: app.qiwi.q2.android.catalog.feed.ExternalBrowseTracker by lazy { app.qiwi.q2.android.catalog.feed.ExternalBrowseTracker(clock) }
    init {
        applicationScope.launch { settings.settings.collect { catalogScripts.consentAuto = it.consentAuto } }
    }
    val autoPrint: AutoPrintController by lazy {
        AutoPrintController(
            applicationScope, catalogLoader, catalogScripts, catalogFeeds, secrets, importer, intake,
            File(appContext.cacheDir, "downloads"), clock = clock, notifier = notifier,
        )
    }
    /** "Testar impressão em todos os sites" (Diagnóstico das fontes): nada vai para a biblioteca nem para a impressora. */
    val siteTest: app.qiwi.q2.android.catalog.feed.SiteTestController by lazy {
        app.qiwi.q2.android.catalog.feed.SiteTestController(applicationScope, catalogFeeds, autoPrint, engines, File(appContext.cacheDir, "site-test"), clock)
    }
    val connectivity: ConnectivityObserver by lazy { ConnectivityObserver(appContext, applicationScope) }
    val exporter: LibraryExporter by lazy {
        LibraryExporter(appContext, library, printers, history, BuildConfig.VERSION_NAME, clock)
    }

    val appVersion: String get() = BuildConfig.VERSION_NAME

    /** Armazenamento privado do app (prévia só abre arquivos aqui dentro). */
    val filesDir: File get() = appContext.filesDir

    /** Lê até [maxBytes] de um content:// (foto do perfil). null = grande demais ou ilegível. */
    fun contentResolverBytes(uri: android.net.Uri, maxBytes: Int): ByteArray? =
        appContext.contentResolver.openInputStream(uri)?.use { app.qiwi.q2.android.printer.CameraSnapshotFetcher.readBounded(it, maxBytes) }

    /** Cache privado (downloads temporários do catálogo antes de importar). */
    val cacheDir: File get() = appContext.cacheDir

    /** Uma vez: apaga modelos de demonstração de versões antigas (o app não semeia mais nada fictício). */
    fun purgeLegacyDemo() {
        applicationScope.launch {
            runCatching {
                if (!settings.current().demoPurged) {
                    library.removeDemo()
                    settings.setDemoPurged()
                }
            }
        }
    }

    /** Limpa G-codes temporários órfãos (> 1 h) em filesDir/gcode, fora da main thread. */
    fun cleanupTemporaryFiles() {
        applicationScope.launch(Dispatchers.IO) {
            runCatching { importer.cleanupStaleTemporaryGcode(clock()) }
            // G-codes fatiados guardados há mais de 7 dias e downloads de catálogo esquecidos (> 1 h).
            runCatching { ModelImporter.deleteStaleFiles(File(appContext.filesDir, "gcode/sliced"), clock(), 7L * 24 * 3_600_000) }
            runCatching { ModelImporter.deleteStaleFiles(File(appContext.cacheDir, "downloads"), clock(), ModelImporter.STALE_TEMP_MS) }
        }
    }

    private val resetMutex = Mutex()
    private val _isWiping = MutableStateFlow(false)
    val isWiping = _isWiping.asStateFlow()
    private val _resetVersion = MutableStateFlow(0L)
    val resetVersion = _resetVersion.asStateFlow()
    @Volatile var resetError: String? = null
        private set

    /** Drain producers before deleting, and restart the UI so retained ViewModels cannot restore data. */
    suspend fun wipeAllData() {
        val caller = currentCoroutineContext()[Job]
        resetMutex.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                _isWiping.value = true
                resetError = null
                try {
                    UserWorkRegistry.pauseAndJoin(caller)
                    intake.pauseForWipe()
                    autoPrint.pauseForWipe()
                    catalogFeeds.pauseForWipe()
                    ThumbnailLoader.clear()
                    catalogLoader.release(clearCache = true)
                    catalogFeeds.invalidate()
                    slicerServer.forget()
                    slicerServer.forgetRemote()
                    externalBrowse.dismiss()
                    withContext(Dispatchers.IO) {
                        if (app.qiwi.q2.android.update.AppUpdates.enabled &&
                            !appContext.deleteSharedPreferences(app.qiwi.q2.android.update.AppUpdates.PREFERENCES)) {
                            throw java.io.IOException("Update preference cleanup failed")
                        }
                        database.clearAllTables()
                        importer.deleteAllFiles()
                        secrets.clearAll()
                        thumbnails.clear()
                        File(appContext.filesDir, "profile").let { if (it.exists() && !it.deleteRecursively()) throw java.io.IOException("Profile cleanup failed") }
                        appContext.cacheDir.listFiles()?.forEach { if (!it.deleteRecursively()) throw java.io.IOException("Cache cleanup failed") }
                    }
                    connections.clear()
                    settings.resetAfterWipe()
                    if (android.os.Build.VERSION.SDK_INT < 33) {
                        val saved = appContext.getSharedPreferences("app_language", Context.MODE_PRIVATE)
                            .edit().clear().commit()
                        if (!saved) throw java.io.IOException("Language preference cleanup failed")
                        app.qiwi.q2.android.i18n.AppLanguages.refreshLegacyResources(appContext)
                    }
                    kotlinx.coroutines.withTimeout(5_000) {
                        withContext(Dispatchers.Main) {
                            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
                                CookieManager.getInstance().removeAllCookies {
                                    if (continuation.isActive) continuation.resumeWith(Result.success(Unit))
                                }
                            }
                            CookieManager.getInstance().flush()
                            WebStorage.getInstance().deleteAllData()
                        }
                    }
                } catch (error: Throwable) {
                    resetError = error.message ?: error.javaClass.simpleName
                    throw error
                } finally {
                    // Owners cancelled for reset cannot be reused, even if a storage cleanup failed.
                    catalogFeeds.resumeAfterWipe()
                    autoPrint.resumeAfterWipe()
                    intake.resumeAfterWipe()
                    UserWorkRegistry.resume()
                    _isWiping.value = false
                    _resetVersion.value++
                }
            }
        }
    }
}
