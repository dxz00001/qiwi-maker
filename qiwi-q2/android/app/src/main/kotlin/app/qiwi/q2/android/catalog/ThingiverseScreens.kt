package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.clickable
import app.qiwi.q2.android.ui.theme.TabularNumbers
import app.qiwi.q2.android.ui.components.SearchPill
import app.qiwi.q2.android.ui.components.IndicatorTabs
import app.qiwi.q2.android.ui.components.ImageTag
import app.qiwi.q2.android.ui.components.ImageCard
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.library.ImportOrigin
import app.qiwi.q2.android.library.ImportOutcome
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.ui.components.EmptyState
import app.qiwi.q2.android.ui.components.ErrorState
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.ExternalLinks
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.ModelSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Lê o token do Thingiverse do SecretStore fora da main thread e cria o cliente. */
private suspend fun thingiverseApi(secrets: SecretStore): ThingiverseApi? =
    withContext(Dispatchers.IO) { secrets.getNamed(SecretStore.THINGIVERSE_TOKEN) }?.let { ThingiverseApi(it) }

private val NO_TOKEN: String get() = AppText.get("Configure o token do Thingiverse em Eu → Configurações.")

private fun messageOf(e: Throwable): String = when (e) {
    is ThingiverseException -> e.message ?: AppText.get("Falha no Thingiverse.")
    else -> AppText.get("Falha no Thingiverse: {0}", e.message ?: AppText.get("erro desconhecido"))
}

// ------------------------------------------------------------------ feed e busca

data class ThingSearchUi(
    val query: String = "",
    /** null = resultados da busca; senão o feed escolhido. */
    val feed: ThingFeed? = ThingFeed.POPULAR,
    val loading: Boolean = false,
    val error: String? = null,
    val items: List<ThingSummary> = emptyList(),
    val page: Int = 0,
    val total: Int? = null,
    val endReached: Boolean = false,
    val searched: Boolean = false,
)

class ThingiverseSearchViewModel(private val secrets: SecretStore) : ViewModel() {
    private val _state = MutableStateFlow(ThingSearchUi())
    val state: StateFlow<ThingSearchUi> = _state.asStateFlow()
    private var job: Job? = null

    init {
        loadMore()
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q.take(100)) }

    fun setFeed(f: ThingFeed) {
        job?.cancel()
        _state.update { it.copy(feed = f, items = emptyList(), page = 0, endReached = false, error = null, total = null, loading = false) }
        loadMore()
    }

    fun search() {
        val q = _state.value.query.trim()
        if (q.length < 2) return
        job?.cancel()
        _state.update { it.copy(feed = null, items = emptyList(), page = 0, endReached = false, error = null, total = null, searched = true, loading = false) }
        loadMore()
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.endReached) return
        if (s.feed == null && s.query.isBlank()) return
        val next = s.page + 1
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                val api = thingiverseApi(secrets) ?: throw ThingiverseException(NO_TOKEN)
                val feed = s.feed
                val page = if (feed != null) api.feed(feed, next) else api.search(s.query, next)
                _state.update {
                    it.copy(
                        loading = false,
                        items = (it.items + page.items).distinctBy { t -> t.id },
                        page = next,
                        total = page.total ?: it.total,
                        endReached = page.items.size < 20,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = messageOf(e)) }
            }
        }
    }
}

@Composable
fun ThingiverseSearchScreen(onBack: () -> Unit, onOpenThing: (Long) -> Unit) {
    val container = LocalAppContainer.current
    val vm: ThingiverseSearchViewModel = viewModel(factory = vmFactory { ThingiverseSearchViewModel(container.secrets) })
    val state by vm.state.collectAsStateWithLifecycle()
    val c = QiwiTheme.colors

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Voltar")) }
            SearchPill(
                value = state.query,
                onValueChange = vm::setQuery,
                placeholder = AppText.get("Buscar no Thingiverse"),
                onSearch = vm::search,
                modifier = Modifier.weight(1f),
                testTag = "thingiverse_search",
            )
        }
        IndicatorTabs(
            items = ThingFeed.entries.map { it.label } + listOf("Busca"),
            selectedIndex = state.feed?.ordinal ?: ThingFeed.entries.size,
            onSelect = { i -> if (i < ThingFeed.entries.size) vm.setFeed(ThingFeed.entries[i]) else vm.search() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        )
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            state.error?.let { e -> item(span = StaggeredGridItemSpan.FullLine) { ErrorState(e, onRetry = vm::loadMore) } }
            if (state.searched && state.feed == null && !state.loading && state.items.isEmpty() && state.error == null) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    EmptyState(AppText.get("Nada encontrado"), AppText.get("Tente outros termos (em inglês costuma dar mais resultados)."), emptyList())
                }
            }
            items(state.items, key = { it.id }) { t ->
                ImageCard(
                    title = t.name,
                    onClick = { onOpenThing(t.id) },
                    aspectRatio = app.qiwi.q2.android.library.FeedRules.aspectFor(t.id.toString()),
                    author = t.creator,
                    overlay = { ImageTag("Thingiverse", Modifier.padding(8.dp)) },
                    footer = {
                        t.likeCount?.let { n ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ThumbUp, contentDescription = AppText.get("Curtidas"), tint = c.textSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text(n.toString(), style = MaterialTheme.typography.labelMedium.merge(TabularNumbers), color = c.textSecondary)
                            }
                        }
                    },
                ) { RemoteThumbnail(t.thumbnailUrl, contentDescription = null, modifier = Modifier.fillMaxSize()) }
            }
            if (state.loading) item(span = StaggeredGridItemSpan.FullLine) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (state.items.isNotEmpty() && !state.endReached && !state.loading) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    OutlinedButton(onClick = vm::loadMore, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) { Text(AppText.get("Carregar mais")) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ detalhe

data class ThingDetailUi(
    val loading: Boolean = true,
    val error: String? = null,
    val thing: ThingDetail? = null,
    val files: List<ThingFile> = emptyList(),
    val downloadingFileId: Long? = null,
    val message: String? = null,
    val importedModelId: String? = null,
)

class ThingDetailViewModel(
    private val thingId: Long,
    private val secrets: SecretStore,
    private val importer: ModelImporter,
    private val downloadDir: File,
) : ViewModel() {
    private val _state = MutableStateFlow(ThingDetailUi())
    val state: StateFlow<ThingDetailUi> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val api = thingiverseApi(secrets) ?: throw ThingiverseException(NO_TOKEN)
                val thing = api.thing(thingId)
                val files = api.files(thingId)
                _state.update { it.copy(loading = false, thing = thing, files = files) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = messageOf(e)) }
            }
        }
    }

    fun importFile(file: ThingFile) {
        if (_state.value.downloadingFileId != null || !file.supported) return
        val thing = _state.value.thing ?: return
        _state.update { it.copy(downloadingFileId = file.id, message = null) }
        viewModelScope.launch {
            val dest = File(downloadDir.apply { mkdirs() }, "thing-${UUID.randomUUID()}-${CatalogRules.safeFileName(file.name, "https://x/${file.name}")}")
            try {
                val api = thingiverseApi(secrets) ?: throw ThingiverseException(NO_TOKEN)
                api.download(file, dest)
                val origin = ImportOrigin(
                    source = ModelSourceType.THINGIVERSE,
                    canonicalUrl = thing.publicUrl ?: "https://www.thingiverse.com/thing:${thing.id}",
                    externalId = thing.id.toString(),
                    author = thing.creator,
                    license = thing.license,
                    title = thing.name,
                )
                when (val r = importer.importFile(dest, CatalogRules.safeFileName(file.name, "https://x/${file.name}"), origin)) {
                    is ImportOutcome.Imported -> _state.update { it.copy(downloadingFileId = null, importedModelId = r.modelId) }
                    is ImportOutcome.Duplicate -> _state.update {
                        it.copy(downloadingFileId = null, importedModelId = r.existingModelId, message = AppText.get("Já estava na biblioteca."))
                    }
                    is ImportOutcome.Failed -> _state.update { it.copy(downloadingFileId = null, message = r.reason) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(downloadingFileId = null, message = messageOf(e)) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { dest.delete() }
            }
        }
    }

    fun consumeImported() = _state.update { it.copy(importedModelId = null) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThingDetailScreen(thingId: Long, onBack: () -> Unit, onOpenModel: (String) -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val vm: ThingDetailViewModel = viewModel(
        key = "thing-$thingId",
        factory = vmFactory { ThingDetailViewModel(thingId, container.secrets, container.importer, File(container.cacheDir, "downloads")) },
    )
    val state by vm.state.collectAsStateWithLifecycle()

    // Arquivo importado → folha "Imprimir na Q2" (fluxo um toque).
    LaunchedEffect(state.importedModelId) {
        state.importedModelId?.let {
            vm.consumeImported()
            container.intake.requestQuickPrint(it)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = app.qiwi.q2.android.ui.components.qiwiTopBarColors(),
                title = { Text(state.thing?.name ?: "Thingiverse", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Voltar")) }
                },
            )
        },
    ) { padding ->
        val thing = state.thing
        when {
            state.loading -> LoadingState(modifier = Modifier.padding(padding))
            state.error != null -> ErrorState(state.error ?: "", onRetry = vm::load, modifier = Modifier.padding(padding).padding(16.dp))
            thing == null -> EmptyState(AppText.get("Não encontrado"), null, emptyList(), modifier = Modifier.padding(padding))
            else -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RemoteThumbnail(thing.thumbnailUrl, contentDescription = AppText.get("Imagem de {0}", thing.name), modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                Text(thing.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                SectionCard {
                    SectionTitle(AppText.get("Origem"))
                    KeyValueRow(AppText.get("Autor"), thing.creator ?: AppText.get("Desconhecido"))
                    KeyValueRow(AppText.get("Licença"), thing.license ?: AppText.get("Não informada — confira no site"))
                    thing.publicUrl?.let { url ->
                        OutlinedButton(onClick = { ExternalLinks.open(context, url) }, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                            Text(AppText.get("Abrir no Thingiverse"))
                        }
                    }
                }
                state.message?.let { WarningBanner(it) }
                SectionCard {
                    SectionTitle(AppText.get("Arquivos"))
                    if (state.files.isEmpty()) Text(AppText.get("Nenhum arquivo listado."), style = MaterialTheme.typography.bodyMedium)
                    state.files.forEach { f ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MinTouchTarget)
                                .clickable(enabled = f.supported && state.downloadingFileId == null) { vm.importFile(f) },
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    listOfNotNull(Formatters.bytes(f.sizeBytes), if (f.supported) AppText.get("Toque para importar") else AppText.get("Formato não suportado"))
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QiwiTheme.colors.textSecondary,
                                )
                            }
                            if (state.downloadingFileId == f.id) LinearProgressIndicator(Modifier.size(width = 48.dp, height = 4.dp))
                        }
                    }
                }
            }
        }
    }
}
