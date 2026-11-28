package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import app.qiwi.q2.android.catalog.BlockLog
import app.qiwi.q2.android.catalog.await
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.ThingiverseApi
import app.qiwi.q2.android.data.secret.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

/** Estado de uma fonte mostrado em Configurações › Catálogos e nos cartões do feed. */
enum class SourceState(private val labelSource: String) { UNKNOWN("Ainda não usado"), OK("OK"), LOGIN("Precisa de login"), VERIFY("Verificação pendente"), ERROR("Erro") ;
    val label: String get() = AppText.get(labelSource)
}

data class SourceStatus(val state: SourceState, val message: String? = null, val atMillis: Long? = null)

/** Último carregamento de uma fonte (Diagnóstico das fontes; endereços sem parâmetros). */
data class SourceDiagnostic(val lastUrl: String?, val items: Int, val failure: String?, val atMillis: Long, val loadMs: Long? = null)

/** Feed guardado: página + idade (usado para mostrar na hora e atualizar em segundo plano). */
data class CachedFeed(val page: CatalogPage, val ageMs: Long) {
    // Previous extraction could persist a complete list of titles without a single cover.
    // Show those titles immediately, but don't let the 30-minute TTL suppress the fixed parser.
    val fresh: Boolean get() = ageMs <= CatalogCacheCodec.TTL_MS && page.items.any { !it.imageUrl.isNullOrBlank() }
}

object SourceStatusRules {
    fun fromFailure(kind: FailureKind, message: String?, at: Long): SourceStatus = when (kind) {
        FailureKind.CHALLENGE -> SourceStatus(SourceState.VERIFY, message, at)
        FailureKind.LOGIN -> SourceStatus(SourceState.LOGIN, message, at)
        else -> SourceStatus(SourceState.ERROR, message ?: AppText.get("falha"), at)
    }

    fun label(s: SourceStatus): String = when (s.state) {
        SourceState.ERROR -> AppText.get("Erro: {0}", s.message ?: AppText.get("falha"))
        else -> s.state.label
    }
}

/** Cache do feed em JSON (memória + disco), com validade de 30 min (puro, testado). */
object CatalogCacheCodec {
    const val TTL_MS = 30 * 60_000L

    /** Feed velho ainda serve para mostrar IMEDIATAMENTE (stale-while-revalidate); depois disso é descartado. */
    const val STALE_MAX_MS = 7L * 24 * 3_600_000
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(page: CatalogPage, at: Long): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(1),
            "at" to JsonPrimitive(at),
            "next" to (page.nextPage?.let(::JsonPrimitive) ?: JsonNull),
            "items" to JsonArray(page.items.map { i ->
                JsonObject(
                    mapOf(
                        "source" to JsonPrimitive(i.source.id), "id" to JsonPrimitive(i.id), "title" to JsonPrimitive(i.title),
                        "url" to JsonPrimitive(i.url), "image" to (i.imageUrl?.let(::JsonPrimitive) ?: JsonNull),
                        "author" to (i.author?.let(::JsonPrimitive) ?: JsonNull),
                        "likes" to (i.likes?.let(::JsonPrimitive) ?: JsonNull),
                        "downloads" to (i.downloads?.let(::JsonPrimitive) ?: JsonNull),
                    ),
                )
            }),
        ),
    ).toString()

    /** null = ausente, corrompido ou vencido. */
    fun decode(text: String?, now: Long, ttlMs: Long = TTL_MS): CatalogPage? = decodeAged(text, now, ttlMs)?.page

    /** Como [decode], mas devolve também a idade (aceita feeds até [maxAgeMs], ex.: [STALE_MAX_MS]). */
    fun decodeAged(text: String?, now: Long, maxAgeMs: Long = STALE_MAX_MS): CachedFeed? {
        if (text.isNullOrBlank()) return null
        val o = try { json.parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null } ?: return null
        val at = (o["at"] as? JsonPrimitive)?.longOrNull ?: return null
        if (now - at > maxAgeMs || at > now + 60_000) return null
        val items = (o["items"] as? JsonArray)?.mapNotNull { el ->
            val i = el as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (i[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
            fun n(k: String) = (i[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
            val source = CatalogSource.fromId(s("source")) ?: return@mapNotNull null
            CatalogItem(source, s("id") ?: return@mapNotNull null, s("title") ?: return@mapNotNull null, s("url") ?: return@mapNotNull null,
                s("image"), s("author"), n("likes"), n("downloads"))
        } ?: return null
        if (items.isEmpty()) return null
        return CachedFeed(CatalogPage(items, (o["next"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull), (now - at).coerceAtLeast(0))
    }

    fun key(source: CatalogSource, query: String?, page: Int): String =
        "${source.id}|${query?.trim()?.lowercase() ?: "~feed"}|$page"

    fun fileName(key: String): String =
        MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } + ".json"
}

/**
 * Feed nativo dos catálogos: escolhe a implementação de cada fonte, guarda cache (30 min), estado e
 * diagnóstico por fonte. Uma fonte com erro nunca derruba as outras (cada chamada é independente).
 */
class CatalogFeedRepository(
    private val loader: HiddenPageLoader,
    private val scripts: CatalogScripts,
    private val secrets: SecretStore,
    cacheDir: File,
    private val clock: () -> Long,
    /** Caminho rápido por HTTP (HTML do servidor) antes/ao lado do WebView; null = só WebView. */
    val fast: HttpFastPath? = null,
) {
    private val dir = File(cacheDir, "catalog_feed")
    private val detailDir = File(cacheDir, "catalog_details")
    private val memory = HashMap<String, Pair<Long, CatalogPage>>()
    private val rejectedCovers = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val details = object : LinkedHashMap<String, Pair<Long, CatalogDetail>>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, CatalogDetail>>?) = size > 64
    }
    private val detailScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val detailRequests = app.qiwi.q2.android.catalog.SharedProgressiveRequests<CatalogDetail>(detailScope)
    private data class QuickDetail(val detail: CatalogDetail?)
    private val quickDetailRequests = app.qiwi.q2.android.catalog.SharedProgressiveRequests<QuickDetail>(detailScope, cancelWhenUnobserved = true)
    private val quickDetailPermits = Semaphore(2)
    private val pageRequests = app.qiwi.q2.android.catalog.SharedProgressiveRequests<CatalogPage>(detailScope, cancelWhenUnobserved = true)
    private val publicReviewRequests = app.qiwi.q2.android.catalog.SharedImageRequests<CatalogCommunity>(detailScope)
    private val publicCommunities = HashMap<String, Pair<Long, CatalogCommunity>>()
    private val publicReviews by lazy { MakerWorldPublicReviews() }
    private val communityRequests = app.qiwi.q2.android.catalog.SharedImageRequests<CatalogDetail>(detailScope)
    private val pageWriteMutex = kotlinx.coroutines.sync.Mutex()
    private val detailWriteMutex = kotlinx.coroutines.sync.Mutex()

    private val _status = MutableStateFlow<Map<CatalogSource, SourceStatus>>(emptyMap())
    val status: StateFlow<Map<CatalogSource, SourceStatus>> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow<Map<CatalogSource, SourceDiagnostic>>(emptyMap())
    val diagnostics: StateFlow<Map<CatalogSource, SourceDiagnostic>> = _diagnostics.asStateFlow()

    private val sink = DiagnosticsSink { source, url, items, failure ->
        _diagnostics.update { it + (source to SourceDiagnostic(url?.let { u -> BlockLog.sanitize(u) }, items, failure, clock())) }
    }

    private suspend fun implFor(source: CatalogSource): CatalogFeedSource {
        if (source == CatalogSource.THINGIVERSE) {
            val token = withContext(Dispatchers.IO) { secrets.getNamed(SecretStore.THINGIVERSE_TOKEN) }
            if (token != null) return ThingiverseApiSource(ThingiverseApi(token), sink)
        }
        return PageCatalogSource(source, loader, scripts, sink)
    }

    /**
     * Feed guardado (memória, depois disco) de QUALQUER idade até [CatalogCacheCodec.STALE_MAX_MS], para a tela
     * mostrar na hora e atualizar em segundo plano ("stale-while-revalidate"). null = nada guardado.
     */
    suspend fun peek(source: CatalogSource, query: String?, page: Int): CachedFeed? {
        val key = CatalogCacheCodec.key(source, query, page)
        val now = clock()
        synchronized(memory) { memory[key] }?.let { (at, p) ->
            if (now - at <= CatalogCacheCodec.STALE_MAX_MS) {
                warmImages(source, p)
                return CachedFeed(p, (now - at).coerceAtLeast(0))
            }
        }
        val disk = readDiskAged(key, now) ?: return null
        synchronized(memory) { memory[key] = (now - disk.ageMs) to disk.page }
        warmImages(source, disk.page)
        return disk
    }

    private fun warmImages(source: CatalogSource, page: CatalogPage) {
        synchronized(ogCache) {
            page.items.forEach { item -> item.imageUrl?.takeIf { it !in rejectedCovers }?.let { ogCache[item.url] = it } }
        }
        app.qiwi.q2.android.catalog.ThumbnailLoader.prefetch(page.items.mapNotNull { it.imageUrl }, CatalogSites.siteBase(source) + "/")
    }

    /**
     * Página fresca: do cache (até 30 min) ou da rede. Chamadas simultâneas da mesma página (prefetch + tela)
     * dividem UMA só carga.
     */
    suspend fun page(
        source: CatalogSource, query: String?, page: Int, forceRefresh: Boolean = false,
        /** Primeiros itens (HTML do servidor) antes da lista completa do WebView; progressivo por fonte. */
        onPartial: ((CatalogPage) -> Unit)? = null,
    ): CatalogPage {
        requireAvailable()
        val key = CatalogCacheCodec.key(source, query, page)
        val now = clock()
        if (!forceRefresh) {
            synchronized(memory) { memory[key] }?.takeIf { CachedFeed(it.second, now - it.first).fresh }?.let {
                warmImages(source, it.second)
                return it.second
            }
            readDiskAged(key, now)?.takeIf { it.fresh }?.let { c ->
                synchronized(memory) { memory[key] = (now - c.ageMs) to c.page }
                warmImages(source, c.page)
                return c.page
            }
        }
        if (forceRefresh) pageRequests.cancel(key)
        return try {
            pageRequests.get(key, onPartial) { publishPartial ->
                val t0 = clock()
                var degraded = false
                val loaded = tracked(source) {
                    val impl = implFor(source)
                    if (page == 1 && fast != null && impl is PageCatalogSource) {
                        val r = loadWithFastPath(impl, source, query, publishPartial)
                        degraded = r.second
                        r.first
                    } else if (query.isNullOrBlank()) impl.feed(FeedSection.HOME, page) else impl.search(query, page)
                }
                val p = loaded.copy(items = FeedMix.withKnownImages(loaded.items.map { item ->
                    if (item.imageUrl != null && item.imageUrl in rejectedCovers) item.copy(imageUrl = cachedImage(item.url)?.takeIf { it !in rejectedCovers }) else item
                }, emptyList()) { cachedImage(it.url)?.takeIf { image -> image !in rejectedCovers } })
                val ms = clock() - t0
                warmImages(source, p)
                // Lista parcial (o WebView falhou) serve para mostrar, mas não fica 30 min no cache como se fosse a completa.
                if (!degraded) {
                    synchronized(memory) { memory[key] = clock() to p }
                    writeDisk(key)
                }
                _diagnostics.update { m ->
                    m + (source to (m[source]?.copy(loadMs = ms) ?: SourceDiagnostic(null, p.items.size, null, clock(), ms)))
                }
                app.qiwi.q2.android.util.Perf.duration("feed_network", ms, "${source.id} page=$page items=${p.items.size}")
                p
            }
        } catch (e: CancellationException) {
            // An explicit refresh can replace a shared request while another screen still waits.
            // A cancelled screen must leave; a live waiter joins the replacement and its partials.
            currentCoroutineContext().ensureActive()
            page(source, query, page, forceRefresh = false, onPartial = onPartial)
        }
    }

    /**
     * Página 1: o HTTP começa primeiro, com até 300 ms para evitar iniciar Chromium quando
     * já entrega cartões suficientes. Resultado nulo/parcial libera o WebView imediatamente;
     * HTTP lento continua concorrendo com o navegador depois desse prazo. Resultados parciais
     * aparecem por [onPartial]; falha do navegador pode conservar os cartões HTTP como parciais.
     */
    private suspend fun loadWithFastPath(
        impl: PageCatalogSource, source: CatalogSource, query: String?, onPartial: ((CatalogPage) -> Unit)?,
    ): Pair<CatalogPage, Boolean> {
        val url = if (query.isNullOrBlank()) CatalogSites.feedUrl(source) else CatalogSites.searchUrl(source, query)
        return loadProgressively(
            quickLoad = {
                val quick = fast!!.fetch(source, url)
                if (quick is FastOutcome.Items) {
                    app.qiwi.q2.android.util.Perf.mark("feed_first_items_http:${source.id}", "items=${quick.items.size}")
                    CatalogPage(quick.items, 2)
                        .also { warmImages(source, it) }
                } else null
            },
            webLoad = { if (query.isNullOrBlank()) impl.feed(FeedSection.HOME, 1) else impl.search(query, 1) },
            onPartial = onPartial,
        )
    }

    /** Depois do primeiro frame: busca (em paralelo) a 1ª página das fontes, para a tela já encontrar pronto. */
    suspend fun prefetch(sources: List<CatalogSource>) = coroutineScope {
        sources.map { s -> async { runCatching { page(s, null, 1) } } }.awaitAll()
        Unit
    }

    fun cachedDetail(url: String): CatalogDetail? {
        val key = catalogDetailKey(url) ?: return null
        return synchronized(details) { details[key]?.takeIf { clock() - it.first <= CatalogCacheCodec.TTL_MS }?.second }
    }

    /** Only the two actually visible candidates: HTTP metadata, never a hidden browser. */
    suspend fun prefetchDetails(items: List<CatalogItem>) = coroutineScope {
        requireAvailable()
        items.distinctBy { it.key }.take(2).map { item -> async {
            if (cachedDetail(item.url) == null) {
                try { quickDetail(item.source, item.url) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Foreground load retains its own typed fallback. */ }
            }
        } }.awaitAll()
        Unit
    }

    private suspend fun quickDetail(source: CatalogSource, url: String, refresh: Boolean = false): CatalogDetail? {
        val key = catalogDetailKey(source, url) ?: return null
        if (!refresh) cachedDetail(url)?.let { return it }
        return quickDetailRequests.get(if (refresh) "$key|refresh" else key, null) {
            QuickDetail(kotlinx.coroutines.withTimeoutOrNull(2_000) {
                quickDetailPermits.withPermit {
                    requireAvailable()
                    fast?.detail(source, url)?.let { if (it.variants.isNotEmpty() || it.images.size > 1) storeDetail(it) else it }
                }
            })
        }.detail
    }

    suspend fun detail(source: CatalogSource, url: String, forceRefresh: Boolean = false,
        onPartial: ((CatalogDetail) -> Unit)? = null): CatalogDetail {
        requireAvailable()
        val key = catalogDetailKey(source, url) ?: throw CatalogSourceException(FailureKind.PARSE, AppText.get("Link inválido."))
        val now = clock()
        if (!forceRefresh) synchronized(details) { details[key] }?.takeIf { now - it.first <= CatalogCacheCodec.TTL_MS }?.let { return it.second }
        val file = File(detailDir, source.id + "-" + CatalogCacheCodec.fileName(key))
        if (!forceRefresh) {
            val disk = withContext(Dispatchers.IO) { runCatching { file.takeIf { it.length() in 1..512_000 }?.readText()?.let { CatalogDetailCache.decode(it, now) } }.getOrNull() }
            if (disk != null && disk.second.source == source && catalogDetailKey(source, disk.second.url) == key) {
                synchronized(details) { details[key] = disk }
                if (now - disk.first <= CatalogCacheCodec.TTL_MS) return disk.second
                onPartial?.invoke(disk.second)
            }
        }
        if (forceRefresh) detailRequests.cancel(key)
        return detailRequests.get(key, onPartial) { publishPartial ->
            val t0 = clock()
            tracked(source) {
                val d = loadDetailProgressively(
                    quickLoad = { quickDetail(source, url, refresh = forceRefresh) },
                    webLoad = {
                        val impl = implFor(source)
                        if (impl is PageCatalogSource) impl.progressiveDetail(url, publishPartial) else impl.detail(url)
                    }, onPartial = publishPartial,
                )
                val complete = storeDetail(d)
                app.qiwi.q2.android.catalog.ThumbnailLoader.prefetch(d.images.take(2).map { app.qiwi.q2.android.catalog.CatalogImageUrls.sized(it, 1200) }, CatalogSites.siteBase(source) + "/", maxDim = 1200)
                app.qiwi.q2.android.util.Perf.duration("model_detail", clock() - t0, "${source.id} photos=${d.images.size} variants=${d.variants.size}")
                complete
            }
        }
    }

    fun cachedCommunity(url: String): CatalogCommunity? {
        val key = catalogDetailKey(url) ?: return null
        return synchronized(publicCommunities) { publicCommunities[key]?.takeIf { clock() - it.first <= CatalogCacheCodec.TTL_MS }?.second }
            ?: cachedDetail(url)?.community?.takeIf { it.totalRecords != null || it.reviews.isNotEmpty() }
    }

    suspend fun communityPage(source: CatalogSource, url: String, offset: Int = 0, force: Boolean = false): CatalogCommunity {
        requireAvailable()
        if (source != CatalogSource.MAKERWORLD) return communityDetail(source, url).community
        val key = catalogDetailKey(source, url) ?: throw CatalogSourceException(FailureKind.PARSE, AppText.get("Link inválido."))
        val id = CatalogExtraction.idAndUrl(source, url)?.first ?: throw CatalogSourceException(FailureKind.PARSE, AppText.get("Link inválido."))
        if (offset == 0 && !force) cachedCommunity(url)?.takeIf { it.totalRecords != null }?.let { return it }
        return publicReviewRequests.get("$key|$offset") {
            requireAvailable()
            val page = publicReviews.page(id, offset)
            val previous = if (offset > 0) cachedCommunity(url) else null
            val combined = if (previous == null) page else mergeCommunityPages(previous, page)
            synchronized(publicCommunities) { publicCommunities[key] = clock() to combined }
            cachedDetail(url)?.let { storeDetail(it.copy(community = combined), metadataFresh = false) }
            combined
        }
    }

    /** Public reviews hydrate on demand, without making the initial photo wait for a browser page. */
    suspend fun communityDetail(source: CatalogSource, url: String): CatalogDetail {
        requireAvailable()
        val key = catalogDetailKey(source, url) ?: throw CatalogSourceException(FailureKind.PARSE, AppText.get("Link inválido."))
        cachedDetail(url)?.takeIf { it.community.reviews.isNotEmpty() }?.let { return it }
        return communityRequests.get(key) {
            tracked(source) {
                val impl = implFor(source)
                storeDetail(if (impl is PageCatalogSource) impl.communityDetail(url) else impl.detail(url))
            }
        }
    }

    private suspend fun storeDetail(detail: CatalogDetail, metadataFresh: Boolean = true): CatalogDetail {
        currentCoroutineContext().ensureActive()
        val key = requireNotNull(catalogDetailKey(detail.source, detail.url))
        val hydrated = synchronized(publicCommunities) { publicCommunities[key]?.takeIf { clock() - it.first <= CatalogCacheCodec.TTL_MS }?.second }
        val enriched = hydrated?.let { detail.copy(community = it) } ?: detail
        val merged = synchronized(details) {
            val at = if (metadataFresh) clock() else details[key]?.first ?: clock()
            mergeCatalogDetails(details[key]?.second, enriched).also { details[key] = at to it }
        }
        detailWriteMutex.withLockCompat {
            withContext(Dispatchers.IO) {
                // Another request may have enriched the same model while this writer waited.
                val latest = synchronized(details) { details[key] } ?: return@withContext
                runCatching {
                    detailDir.mkdirs()
                    val file = File(detailDir, detail.source.id + "-" + CatalogCacheCodec.fileName(key))
                    val temp = File(detailDir, file.name + ".tmp")
                    temp.writeText(CatalogDetailCache.encode(latest.second, latest.first))
                    if (!temp.renameTo(file)) temp.delete()
                    detailDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(64)?.forEach { it.delete() }
                }
            }
        }
        return merged
    }

    suspend fun downloadPlan(source: CatalogSource, url: String): DownloadPlan = implFor(source).download(url)

    // ---------------------------------------------------------------- foto de cartão sem imagem (og:image)

    private val ogCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 2048
    }
    private val ogMutexes = CatalogSource.entries.associateWith { kotlinx.coroutines.sync.Mutex() }
    private val ogLastAt = java.util.concurrent.ConcurrentHashMap<CatalogSource, Long>()
    // A legitimate browser session may supply the context missing from an OG HTTP 401/403.
    private val imagePageRefusals = app.qiwi.q2.android.catalog.ImageRequestBackoff(clock, statuses = setOf(402, 404, 410))

    fun cachedImage(url: String): String? = synchronized(ogCache) { ogCache[url] }
        ?: synchronized(details) { catalogDetailKey(url)?.let { details[it]?.second?.images?.firstOrNull() } }
        ?: synchronized(memory) { memory.values.asSequence().flatMap { it.second.items.asSequence() }.firstOrNull { it.url == url }?.imageUrl }
    private val ogClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .dns(app.qiwi.q2.android.catalog.SafeDownloader.publicDns())
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(false)
            .addNetworkInterceptor(app.qiwi.q2.android.catalog.SafeDownloader.guardInterceptor())
            .build()
    }

    /**
     * og:image da página do modelo, buscada em segundo plano só para cartões visíveis sem foto,
     * respeitando 1 carga a cada 1,5 s por fonte. null = não achou (fica o placeholder).
     */
    suspend fun imageFor(item: CatalogItem): String? {
        val repair = item.imageUrl != null
        if (!repair) cachedImage(item.url)?.let { return it }
        if (imagePageRefusals.blocked(item.url)) return null
        if (!CatalogSites.hostAllowed(item.source, app.qiwi.q2.android.catalog.CatalogRules.hostOf(item.url))) return null
        val found = ogMutexes.getValue(item.source).withLockCompat {
            if (imagePageRefusals.blocked(item.url)) return@withLockCompat null
            if (!repair) synchronized(ogCache) { ogCache[item.url] }?.let { return@withLockCompat it }
            val wait = (ogLastAt[item.source] ?: 0L) + HiddenPageLoader.MIN_INTERVAL_MS - clock()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            ogLastAt[item.source] = clock()
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = okhttp3.Request.Builder().url(item.url)
                        .header("User-Agent", app.qiwi.q2.android.catalog.ThumbnailLoader.browserUserAgent)
                        .header("Accept", "text/html").get().build()
                    ogClient.newCall(req).apply { timeout().timeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }.await().use { r ->
                        if (!r.isSuccessful) { imagePageRefusals.remember(item.url, r.code); return@use null }
                        val bytes = r.body?.byteStream()?.use { app.qiwi.q2.android.printer.CameraSnapshotFetcher.readBoundedLenient(it, 512 * 1024) }
                        bytes?.let { OgImage.parse(String(it, Charsets.UTF_8), item.source) }
                    }
                }.getOrNull()
            }
        }
        // Do not reopen an explicitly unavailable/missing page. 401/403 retain browser fallback.
        if (imagePageRefusals.blocked(item.url)) return null
        val recovered = found?.takeIf { !repair || it != item.imageUrl } ?: kotlinx.coroutines.withTimeoutOrNull(8000) {
            try { implFor(item.source).detail(item.url).images.firstOrNull { it != item.imageUrl } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
        if (recovered != null) {
            if (repair && recovered != item.imageUrl) item.imageUrl?.let { rejectedCovers.add(it) }
            val current = synchronized(ogCache) { if (repair) recovered.also { ogCache[item.url] = it } else ogCache[item.url] ?: recovered.also { ogCache[item.url] = it } }
            // Keep the repaired cover across navigation and process restart, not only in this screen.
            val repaired = synchronized(memory) {
                memory.entries.mapNotNull { entry ->
                    val changed = entry.value.second.items.map { cached ->
                        if (cached.key == item.key && (cached.imageUrl == null || cached.imageUrl == item.imageUrl)) cached.copy(imageUrl = current) else cached
                    }
                    if (changed == entry.value.second.items) null else {
                        entry.setValue(entry.value.first to entry.value.second.copy(items = changed))
                        entry.key
                    }
                }
            }
            repaired.forEach { key -> writeDisk(key) }
            app.qiwi.q2.android.catalog.ThumbnailLoader.prefetch(listOf(current), CatalogSites.siteBase(item.source) + "/")
            return current
        }
        return null
    }

    private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLockCompat(block: suspend () -> T): T {
        lock()
        try { return block() } finally { unlock() }
    }

    private suspend fun <T> tracked(source: CatalogSource, block: suspend () -> T): T = try {
        block().also { setStatus(source, SourceStatus(SourceState.OK, null, clock())) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: CatalogSourceException) {
        setStatus(source, SourceStatusRules.fromFailure(e.kind, e.message, clock()))
        throw e
    } catch (e: Throwable) {
        sink.record(source, null, 0, e.message ?: e.javaClass.simpleName)
        setStatus(source, SourceStatus(SourceState.ERROR, e.message ?: AppText.get("falha"), clock()))
        throw CatalogSourceException(FailureKind.NETWORK, e.message ?: AppText.get("falha ao ler {0}", source.label))
    }

    fun setStatus(source: CatalogSource, s: SourceStatus) = _status.update { it + (source to s) }

    @Volatile private var resetting = false
    private fun requireAvailable() { if (resetting) throw CancellationException("Data reset in progress") }

    suspend fun pauseForWipe() {
        resetting = true
        pageRequests.clearAndJoin()
        detailRequests.clearAndJoin()
        quickDetailRequests.clearAndJoin()
        communityRequests.clearAndJoin()
        publicReviewRequests.clearAndJoin()
    }

    fun resumeAfterWipe() { resetting = false }

    /** Depois de entrar/sair/verificar: descarta o cache daquela fonte. */
    suspend fun invalidate(source: CatalogSource? = null) {
        rejectedCovers.clear()
        imagePageRefusals.clear()
        pageRequests.clear()
        detailRequests.clear()
        quickDetailRequests.clear()
        communityRequests.clear()
        publicReviewRequests.clear()
        if (source == null || source == CatalogSource.MAKERWORLD) synchronized(publicCommunities) { publicCommunities.clear() }
        if (source == null) {
            _status.value = emptyMap()
            _diagnostics.value = emptyMap()
        }
        fast?.unblock(source)
        synchronized(ogCache) {
            if (source == null) ogCache.clear()
            else ogCache.keys.removeAll { CatalogSites.hostAllowed(source, app.qiwi.q2.android.catalog.CatalogRules.hostOf(it)) }
        }
        synchronized(memory) { if (source == null) memory.clear() else memory.keys.removeAll { it.startsWith("${source.id}|") } }
        synchronized(details) { if (source == null) details.clear() else details.values.removeAll { it.second.source == source } }
        withContext(Dispatchers.IO) { runCatching {
            dir.deleteRecursively()
            if (source == null) detailDir.deleteRecursively() else detailDir.listFiles()?.filter { it.name.startsWith(source.id + "-") }?.forEach { it.delete() }
        } }
    }

    private suspend fun readDiskAged(key: String, now: Long): CachedFeed? = withContext(Dispatchers.IO) {
        runCatching { File(dir, CatalogCacheCodec.fileName(key)).takeIf { it.isFile && it.length() < CatalogExtraction.MAX_RAW_CHARS }?.readText() }
            .getOrNull()?.let { CatalogCacheCodec.decodeAged(it, now) }
    }

    private suspend fun writeDisk(key: String) = pageWriteMutex.withLockCompat {
        withContext(Dispatchers.IO) {
            // Serialize writers and persist the latest repaired page, rather than an older snapshot.
            val latest = synchronized(memory) { memory[key] } ?: return@withContext
            runCatching {
                dir.mkdirs()
                val f = File(dir, CatalogCacheCodec.fileName(key))
                val tmp = File(dir, f.name + ".tmp")
                tmp.writeText(CatalogCacheCodec.encode(latest.second, latest.first))
                if (!tmp.renameTo(f)) tmp.delete()
            }
        }
    }
}
