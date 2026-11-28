package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.util.Perf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogDetail
import app.qiwi.q2.android.catalog.feed.CatalogFeedRepository
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogSourceException
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.FeedMix
import app.qiwi.q2.android.catalog.feed.SourceState
import app.qiwi.q2.android.catalog.feed.SourceHealthRules
import app.qiwi.q2.android.catalog.feed.LoginPref
import app.qiwi.q2.android.data.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SourceFeedState(
    val items: List<CatalogItem> = emptyList(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    /** Atualizando por baixo de um feed antigo já exibido (sem skeleton nem barra). */
    val revalidating: Boolean = false,
    val nextPage: Int? = 1,
    val error: FailureKind? = null,
    val errorMessage: String? = null,
    /** Quando a lista atual chegou (para o gesto de atualizar só as velhas). */
    val loadedAt: Long = 0L,
)

/** O gesto de atualizar só mexe nas fontes com problema ou velhas (puro, testado). */
object RefreshRules {
    const val STALE_AFTER_MS = 5 * 60_000L
    fun needsRefresh(f: SourceFeedState, now: Long): Boolean =
        f.error != null || !f.loadedOnce || f.revalidating || f.items.isEmpty() || now - f.loadedAt > STALE_AFTER_MS
}

data class CatalogFeedUiState(
    val query: String? = null,
    val enabled: List<CatalogSource> = CatalogSource.entries,
    val feeds: Map<CatalogSource, SourceFeedState> = emptyMap(),
    val refreshing: Boolean = false,
    /** Fontes que o dono ocultou "por hoje" (ids). */
    val hiddenToday: Set<String> = emptySet(),
    val loginPref: app.qiwi.q2.android.catalog.feed.LoginPref = app.qiwi.q2.android.catalog.feed.LoginPref.ASK,
) {
    fun feed(s: CatalogSource): SourceFeedState = feeds[s] ?: SourceFeedState()

    /** Itens a mostrar para as fontes pedidas ("Para você" intercala todas as ligadas). */
    fun itemsFor(sources: List<CatalogSource>): List<CatalogItem> =
        if (sources.size == 1) feed(sources.first()).items else FeedMix.interleave(sources.map { feed(it).items })

    fun loadingAny(sources: List<CatalogSource>): Boolean = sources.any { feed(it).loading }
}

/** Feed nativo: cada fonte carrega e falha sozinha; "Para você" mistura as que responderem. */
class CatalogFeedViewModel(private val repo: CatalogFeedRepository, private val settingsStore: SettingsStore, private val clock: () -> Long = System::currentTimeMillis) : ViewModel() {
    companion object {
        const val MAX_IMAGE_WORKERS = 3
        const val RETRY_BACKOFF_MS = 3_000L
        const val STALE_AFTER_MS = 5 * 60_000L
    }

    private val _state = MutableStateFlow(CatalogFeedUiState())
    val state: StateFlow<CatalogFeedUiState> = _state.asStateFlow()
    private val jobs = HashMap<CatalogSource, Job>()

    init {
        viewModelScope.launch {
            settingsStore.settings.collect { s ->
                _state.update { it.copy(hiddenToday = SourceHealthRules.hiddenToday(s.hiddenSourcesUntil, clock()), loginPref = LoginPref.of(s.loginMode)) }
            }
        }
        viewModelScope.launch {
            settingsStore.settings.map { s -> CatalogSource.entries.filter { it.id !in s.disabledCatalogs } }
                .distinctUntilChanged()
                .collect { en -> _state.update { it.copy(enabled = en) } }
        }
        // Depois que o usuário entrou/verificou no site visível, a fonte volta a "não usada": recarrega.
        viewModelScope.launch {
            repo.status.collect { map ->
                map.forEach { (src, st) ->
                    val f = _state.value.feeds[src] ?: return@forEach
                    if ((f.error == FailureKind.CHALLENGE || f.error == FailureKind.LOGIN) && st.state == SourceState.UNKNOWN) load(src, 1, force = true)
                }
            }
        }
    }

    fun ensureLoaded(sources: List<CatalogSource>) {
        sources.filter { it in _state.value.enabled }.forEach { s ->
            val f = _state.value.feeds[s]
            if (f == null || (!f.loadedOnce && !f.loading && f.error == null)) load(s, 1, force = false)
        }
    }

    fun loadMore(sources: List<CatalogSource>) {
        sources.filter { it in _state.value.enabled }.forEach { s ->
            val f = _state.value.feeds[s] ?: return@forEach
            val next = f.nextPage
            if (f.loadedOnce && !f.loading && f.error == null && next != null && next > 1) load(s, next, force = false)
        }
    }

    fun refresh(sources: List<CatalogSource>) {
        // O gesto atualiza só as fontes com problema ou velhas; as que acabaram de carregar ficam como estão.
        val active = sources.filter { it in _state.value.enabled && needsRefresh(_state.value.feed(it)) }
        retried.clear()
        imageRecovery.retryFailed()
        if (active.isEmpty()) return
        _state.update { it.copy(refreshing = true) }
        active.forEach { load(it, 1, force = true) }
        viewModelScope.launch {
            active.mapNotNull { jobs[it] }.forEach { runCatching { it.join() } }
            _state.update { it.copy(refreshing = false) }
        }
    }

    private fun needsRefresh(f: SourceFeedState): Boolean = RefreshRules.needsRefresh(f, clock())

    fun retry(source: CatalogSource) { retried.remove(source); imageRecovery.retryFailed(); load(source, 1, force = true) }

    fun search(query: String?) {
        val q = query?.trim()?.take(100)?.ifBlank { null }
        if (q == _state.value.query) return
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        retried.clear()
        imageRecovery.clear()
        _state.update { it.copy(query = q, feeds = emptyMap()) }
    }

    private fun load(source: CatalogSource, page: Int, force: Boolean) {
        if (jobs[source]?.isActive == true) {
            if (!force) return
            jobs[source]?.cancel()
        }
        val query = _state.value.query
        jobs[source] = viewModelScope.launch {
            // Stale-while-revalidate: mostra na hora o que estiver guardado (mesmo velho) e atualiza por baixo.
            var silent = false
            if (page <= 1 && !force) {
                val cached = repo.peek(source, query, 1)
                if (cached != null) {
                    update(source) { it.copy(items = knownImages(FeedMix.append(emptyList(), cached.page.items).first, it.items), loading = false, loadedOnce = true, nextPage = cached.page.nextPage, error = null, errorMessage = null, revalidating = !cached.fresh, loadedAt = clock() - cached.ageMs) }
                    Perf.mark("feed_first_items_cache:${source.id}", "items=${cached.page.items.size} age=${cached.ageMs / 1000}s")
                    if (cached.fresh) return@launch
                    silent = true
                }
            }
            if (!silent) update(source) { it.copy(loading = true, error = null, errorMessage = null) }
            try {
                val p = repo.page(source, query, page, forceRefresh = force, onPartial = if (page <= 1) { part ->
                    // Primeiros cartões do HTML do servidor: aparecem já; a lista completa do WebView troca por baixo.
                    update(source) { prev ->
                        val partial = FeedMix.append(emptyList(), part.items).first
                        val items = if (prev.items.size >= partial.size) knownImages(prev.items, partial) else knownImages(partial, prev.items)
                        prev.copy(items = items, loadedOnce = true, loading = !silent, error = null, errorMessage = null)
                    }
                    Perf.mark("feed_first_items_net:${source.id}", "items=${part.items.size} via=http")
                } else null)
                update(source) { prev ->
                    val base = if (page <= 1) emptyList() else prev.items
                    val (list, fresh) = FeedMix.append(base, p.items)
                    val illustrated = knownImages(list, prev.items)
                    prev.copy(
                        items = if (page <= 1 && illustrated == prev.items) prev.items else illustrated,
                        loading = false, revalidating = false, loadedOnce = true, error = null, errorMessage = null, loadedAt = clock(),
                        // Página que não trouxe nada novo encerra a rolagem infinita desta fonte.
                        nextPage = if (page > 1 && fresh == 0) null else p.nextPage,
                    )
                }
                Perf.mark("feed_first_items_net:${source.id}", "items=${p.items.size}")
            } catch (e: CancellationException) {
                // A replacement request already owns this source's state (new search/retry).
                throw e
            } catch (e: CatalogSourceException) {
                // Travou/caiu: UMA nova tentativa em segundo plano (com espera), sem o dono precisar puxar para atualizar.
                if (page <= 1 && retryable(e.kind) && retried.add(source)) {
                    delay(RETRY_BACKOFF_MS)
                    // Keep retry in this job so refresh waits for its actual completion.
                    retryLoad(source, query)
                    return@launch
                }
                // Com o feed antigo na tela, uma falha ao atualizar não vira erro (a lista continua útil).
                update(source) { it.copy(loading = false, revalidating = false, loadedOnce = true, error = if ((page > 1 || silent) && it.items.isNotEmpty()) null else e.kind, errorMessage = e.message, nextPage = if (page > 1) null else it.nextPage) }
            } catch (e: Throwable) {
                update(source) { it.copy(loading = false, revalidating = false, loadedOnce = true, error = if (silent && it.items.isNotEmpty()) null else FailureKind.NETWORK, errorMessage = e.message) }
            }
        }
    }

    private val retried = HashSet<CatalogSource>()
    private fun retryable(k: FailureKind) = k == FailureKind.TIMEOUT || k == FailureKind.NETWORK || k == FailureKind.PARSE || k == FailureKind.EMPTY

    private suspend fun retryLoad(source: CatalogSource, query: String?) {
        try {
            val p = repo.page(source, query, 1, forceRefresh = true)
            update(source) { it.copy(items = knownImages(FeedMix.append(emptyList(), p.items).first, it.items), loading = false, revalidating = false, loadedOnce = true, error = null, errorMessage = null, nextPage = p.nextPage, loadedAt = clock()) }
            Perf.mark("feed_first_items_net:${source.id}", "items=${p.items.size} retry=1")
        } catch (e: CancellationException) {
            throw e
        } catch (e: CatalogSourceException) {
            update(source) { it.copy(loading = false, revalidating = false, loadedOnce = true, error = if (it.items.isNotEmpty()) null else e.kind, errorMessage = e.message) }
        } catch (e: Throwable) {
            update(source) { it.copy(loading = false, revalidating = false, loadedOnce = true, error = if (it.items.isNotEmpty()) null else FailureKind.NETWORK, errorMessage = e.message) }
        }
    }

    /** "Ocultar por hoje": a fonte some de Para você/Todos até o fim do dia (continua na própria aba). */
    fun hideToday(source: CatalogSource) {
        viewModelScope.launch { settingsStore.hideSourceUntil(source.id, SourceHealthRules.endOfToday(clock())) }
    }

    // ---------------------------------------------------------------- fotos que faltaram (og:image)

    private fun knownImages(items: List<CatalogItem>, previous: List<CatalogItem>) =
        FeedMix.withKnownImages(items, previous) { repo.cachedImage(it.url) }
    private val imageRecovery = app.qiwi.q2.android.catalog.RetryingImageQueue<CatalogItem, String>(
        scope = viewModelScope,
        keyOf = { it.key + "|" + it.imageUrl.orEmpty() },
        recover = { repo.imageFor(it) },
        onRecovered = { item, url ->
            // A late fallback must not overwrite a newer cover supplied by the page.
            update(item.source) { prev -> prev.copy(items = prev.items.map { current ->
                if (current.key == item.key && current.imageUrl == item.imageUrl) current.copy(imageUrl = url) else current
            }) }
        },
        maxConcurrent = MAX_IMAGE_WORKERS,
    )

    /** Keep every visible request; a full queue used to drop cards permanently. */
    fun requestImage(item: CatalogItem) = imageRecovery.enqueue(item)

    private fun update(source: CatalogSource, f: (SourceFeedState) -> SourceFeedState) {
        _state.update { s -> s.copy(feeds = s.feeds + (source to f(s.feed(source)))) }
        // Marco para o teste de velocidade: "Todos" já tem 20 itens?
        val total = _state.value.feeds.values.sumOf { it.items.size }
        if (total >= 20) Perf.mark("feed_all_items_ge20", "items=$total")
        // Recover the first screen even before a lazy card's composition/scroll callback runs.
        val feed = _state.value.feed(source)
        if (feed.loadedOnce && !feed.loading) feed.items.take(12).filter { it.imageUrl == null }.forEach(::requestImage)
    }
}

sealed class DetailUi {
    data object Loading : DetailUi()
    data class Loaded(val detail: CatalogDetail) : DetailUi()
    data class Failed(val kind: FailureKind, val message: String, val previous: CatalogDetail? = null) : DetailUi()
}

class CatalogItemViewModel(private val repo: CatalogFeedRepository, private val source: CatalogSource, private val url: String) : ViewModel() {
    private val _state = MutableStateFlow<DetailUi>(repo.cachedDetail(url)?.let { DetailUi.Loaded(it) } ?: DetailUi.Loading)
    val state: StateFlow<DetailUi> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var loadVersion = 0
    private var communityVersion = -1
    private var communityJob: Job? = null
    private val _community = MutableStateFlow(repo.cachedCommunity(url))
    val community = _community.asStateFlow()
    private val _communityLoading = MutableStateFlow(false)
    val communityLoading = _communityLoading.asStateFlow()
    private val _communityError = MutableStateFlow<String?>(null)
    val communityError = _communityError.asStateFlow()
    init { loadInternal(false) }

    fun load() { loadInternal(true) }
    fun loadCommunity() { loadCommunityPage(0, force = true) }
    fun loadMoreCommunity() { _community.value?.nextOffset?.let { loadCommunityPage(it) } }

    private fun autoCommunity(version: Int) {
        if (communityVersion == version) return
        communityVersion = version
        loadCommunityPage(0, force = source == CatalogSource.MAKERWORLD)
    }

    private fun loadCommunityPage(offset: Int, force: Boolean = false) {
        if (communityJob?.isActive == true) return
        val version = loadVersion
        _communityLoading.value = true
        _communityError.value = null
        communityJob = viewModelScope.launch {
            try {
                val result = repo.communityPage(source, url, offset, force)
                if (version == loadVersion) _community.value = result
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (version == loadVersion) _communityError.value = AppText.get("Não foi possível carregar as avaliações.")
            } finally { if (version == loadVersion) _communityLoading.value = false }
        }
    }

    private fun publish(detail: CatalogDetail, version: Int, final: Boolean) {
        if (version != loadVersion) return
        val previous = (_state.value as? DetailUi.Loaded)?.detail ?: (_state.value as? DetailUi.Failed)?.previous
        _state.value = DetailUi.Loaded(app.qiwi.q2.android.catalog.feed.mergeCatalogDetails(previous, detail))
        if (_community.value == null && detail.community.reviews.isNotEmpty()) _community.value = detail.community
        if (source == CatalogSource.MAKERWORLD || final) autoCommunity(version)
    }

    private fun loadInternal(force: Boolean) {
        val version = ++loadVersion
        loadJob?.cancel()
        communityJob?.cancel()
        communityJob = null
        _communityLoading.value = false
        _communityError.value = null
        if (source == CatalogSource.MAKERWORLD) autoCommunity(version)
        if (!force) repo.cachedDetail(url)?.let { publish(it, version, final = true); return }
        val previous = (_state.value as? DetailUi.Loaded)?.detail ?: (_state.value as? DetailUi.Failed)?.previous
        if (previous == null) _state.value = DetailUi.Loading
        loadJob = viewModelScope.launch {
            try {
                val result = repo.detail(source, url, forceRefresh = force) { publish(it, version, final = false) }
                publish(result, version, final = true)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (version == loadVersion) {
                    val useful = (_state.value as? DetailUi.Loaded)?.detail ?: previous
                    _state.value = DetailUi.Failed((e as? CatalogSourceException)?.kind ?: FailureKind.NETWORK,
                        e.message ?: AppText.get("falha"), useful)
                }
            }
        }
    }
}
