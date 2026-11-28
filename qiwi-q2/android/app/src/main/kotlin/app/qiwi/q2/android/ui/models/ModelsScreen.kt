package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.ui.draw.clip
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.ui.components.ProfileAvatar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.AutoPrintRequest
import app.qiwi.q2.android.catalog.feed.CatalogSites
import app.qiwi.q2.android.ui.components.SkeletonBox
import app.qiwi.q2.android.ui.me.CATALOG_SOURCES_NOTE
import androidx.compose.foundation.clickable
import app.qiwi.q2.android.ui.components.IndicatorTabs
import app.qiwi.q2.android.library.FeedRules
import app.qiwi.q2.android.library.FeedMode
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.SortOrder
import app.qiwi.q2.android.library.SourceFilter
import app.qiwi.q2.android.library.label
import app.qiwi.q2.android.ui.components.EmptyAction
import app.qiwi.q2.android.ui.components.EmptyArt
import app.qiwi.q2.android.ui.components.IllustratedEmptyState
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.InitialsAvatar
import app.qiwi.q2.android.ui.components.SearchPill
import app.qiwi.q2.android.ui.components.SectionHeader
import app.qiwi.q2.android.ui.components.SkeletonCards
import app.qiwi.q2.android.ui.components.TabChips
import app.qiwi.q2.android.ui.navigation.ExternalLinks
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.ModelFormat

/** Abas da tela inicial: feed unificado, uma por fonte, e a biblioteca local. */
private enum class ModelsTab(private val labelSource: String, val source: CatalogSource?) {
    FOR_YOU("Destaques", null),
    ALL("Todos", null),
    MAKERWORLD("MakerWorld", CatalogSource.MAKERWORLD),
    PRINTABLES("Printables", CatalogSource.PRINTABLES),
    CREALITY("Creality", CatalogSource.CREALITY),
    THINGIVERSE("Thingiverse", CatalogSource.THINGIVERSE),
    LIBRARY("Minha biblioteca", null),
;
    val label: String get() = AppText.get(labelSource)
}

/** Rótulos dos filtros da biblioteca (aba "Minha biblioteca"). */
private val LIBRARY_MODES get() = listOf(FeedMode.FOR_YOU to AppText.get("Tudo"), FeedMode.RECENT to AppText.get("Recentes"), FeedMode.FAVORITES to AppText.get("Favoritos"), FeedMode.IMPORTED to AppText.get("Importados"))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
    onOpenModel: (String) -> Unit,
    onOpenCatalogItem: (CatalogItem) -> Unit = {},
    onOpenSite: (source: String, url: String, mode: String) -> Unit = { _, _, _ -> },
    onOpenSettings: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenDevices: () -> Unit = {},
    onOpenMe: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: ModelsViewModel = viewModel(factory = vmFactory { ModelsViewModel(container.library, container.settings) })
    val feedVm: CatalogFeedViewModel = viewModel(factory = vmFactory { CatalogFeedViewModel(container.catalogFeeds, container.settings) })
    val state by vm.state.collectAsStateWithLifecycle()
    val feed by feedVm.state.collectAsStateWithLifecycle()
    val busy by container.intake.busy.collectAsStateWithLifecycle()
    val importActions = rememberImportActions()
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var searchText by rememberSaveable { mutableStateOf("") }
    var tabName by rememberSaveable { mutableStateOf(ModelsTab.FOR_YOU.name) }
    val tabs = ModelsTab.entries.filter { it.source == null || it.source in feed.enabled }
    val tab = tabs.firstOrNull { it.name == tabName } ?: ModelsTab.FOR_YOU
    val initialFocus = remember { FocusRequester() }

    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), containerColor = androidx.compose.ui.graphics.Color.Transparent) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).statusBarsPadding().focusRequester(initialFocus).focusable()) {
            // Scaffold subcomposes its content during layout. Request focus from
            // inside that content, after this focus target has been attached.
            LaunchedEffect(Unit) { initialFocus.requestFocus() }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SearchPill(
                    value = searchText,
                    onValueChange = { t ->
                        searchText = t.take(100)
                        vm.setText(searchText)
                        if (t.isEmpty()) feedVm.search(null)
                    },
                    placeholder = AppText.get("Buscar modelos"),
                    onSearch = { vm.submitSearch(); feedVm.search(searchText) },
                    modifier = Modifier.weight(1f),
                )
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag("fab_import")) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = AppText.get("Mais opções"))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(AppText.get("Meu perfil")) }, onClick = { menu = false; onOpenMe() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_import)) }, onClick = { menu = false; importActions.openSheet() })
                        DropdownMenuItem(text = { Text(AppText.get("Minha biblioteca")) }, onClick = { menu = false; tabName = ModelsTab.LIBRARY.name })
                        DropdownMenuItem(text = { Text(AppText.get("Atividade recente")) }, onClick = { menu = false; onOpenHistory() })
                        DropdownMenuItem(text = { Text(AppText.get("Fontes de modelos")) }, onClick = { menu = false; onOpenSettings() })
                        DropdownMenuItem(text = { Text(AppText.get("Diagnóstico das fontes")) }, onClick = { menu = false; showDiagnostics = true })
                    }
                }
            }
            SourceChips(
                labels = tabs.map { it.label to it.source?.brandColor() },
                selectedIndex = tabs.indexOf(tab).coerceAtLeast(0),
                onSelect = { i -> tabName = tabs[i].name },
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).testTag("source_row"),
                testTagPrefix = "source_tab_",
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(app.qiwi.q2.android.ui.theme.QiwiShapes.pill))
            // Voltou do navegador do celular? Oferece escolher o arquivo que ele baixou.
            var offerPick by remember { mutableStateOf(false) }
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                    if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) offerPick = container.externalBrowse.shouldOffer()
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }
            val pickDownloaded = androidx.activity.compose.rememberLauncherForActivityResult(DownloadsPicker()) { uri ->
                if (uri != null) { container.externalBrowse.dismiss(); offerPick = false; container.intake.importFiles(listOf(uri)) }
            }
            if (offerPick) {
                DownloadedFileCard(
                    onPick = { pickDownloaded.launch(app.qiwi.q2.android.catalog.feed.ExternalBrowseTracker.MIME_TYPES) },
                    onDismiss = { container.externalBrowse.dismiss(); offerPick = false },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            androidx.compose.animation.Crossfade(targetState = tab, modifier = Modifier.weight(1f).fillMaxWidth().testTag("explore_content"), animationSpec = androidx.compose.animation.core.tween(200), label = "explore-tab") { t ->
                when (t) {
                    ModelsTab.LIBRARY -> LibraryTab(state, vm, importActions, onOpenModel, onOpenFilters = { showFilters = true }, onPrint = { container.intake.requestQuickPrint(it) })
                    else -> {
                        // "Para você" e "Todos" misturam as fontes ligadas, menos as que o dono ocultou por hoje.
                        val sources = t.source?.let { listOf(it) } ?: feed.enabled.filter { it.id !in feed.hiddenToday }
                        CatalogTab(
                            sources = sources,
                            forYou = t == ModelsTab.FOR_YOU,
                            feed = feed,
                            feedVm = feedVm,
                            onOpenCatalogItem = onOpenCatalogItem,
                            onOpenSite = onOpenSite,
                            onOpenLibrary = { tabName = ModelsTab.LIBRARY.name },
                        )
                    }
                }
            }
        }
    }

    if (showDiagnostics) SourceDiagnosticsSheet(onDismiss = { showDiagnostics = false })

    if (showFilters) {
        FiltersSheet(
            source = state.query.source,
            format = state.query.format,
            favoritesOnly = state.query.favoritesOnly,
            sort = state.query.sort,
            onSource = vm::setSource,
            onFormat = vm::setFormat,
            onFavorites = vm::toggleFavoritesOnly,
            onSort = vm::setSort,
            onClear = vm::clearFilters,
            onDismiss = { showFilters = false },
        )
    }
}

/**
 * Feed nativo em grade contínua com rolagem infinita e fontes independentes.
 * Erros de uma fonte viram um chip discreto; as outras continuam.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogTab(
    sources: List<CatalogSource>,
    forYou: Boolean,
    feed: CatalogFeedUiState,
    feedVm: CatalogFeedViewModel,
    onOpenCatalogItem: (CatalogItem) -> Unit,
    onOpenSite: (String, String, String) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val container = LocalAppContainer.current
    LaunchedEffect(sources, feed.query) { feedVm.ensureLoaded(sources) }
    val perSource = sources.map { it to feed.feed(it).items }
    val layout = remember(perSource, forYou, feed.query) {
        // Keep discovery in one scrollable grid. Highlight photo-bearing models without
        // stacking a carousel, per-source shelves and a second discovery feed above it.
        if (forYou && feed.query == null) {
            val curated = ExploreLayout.build(perSource, withShelves = false)
            ExploreLayout(emptyList(), emptyList(), (curated.highlights + curated.mosaic).distinctBy { it.key })
        } else ExploreLayout(emptyList(), emptyList(), feed.itemsFor(sources))
    }
    val anyItems = perSource.any { it.second.isNotEmpty() }
    val loading = feed.loadingAny(sources)
    val grid = rememberLazyStaggeredGridState()
    LaunchedEffect(feed.query, sources) { grid.scrollToItem(0) }
    LaunchedEffect(grid, sources) {
        snapshotFlow { val info = grid.layoutInfo; (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount }
            .collect { (last, total) -> if (total > 0 && last >= total - 6) feedVm.loadMore(sources) }
    }
    LaunchedEffect(grid, layout.mosaic) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.map { it.key }.filterIsInstance<String>().take(2) }
            .collectLatest { keys ->
                kotlinx.coroutines.delay(200)
                container.catalogFeeds.prefetchDetails(layout.mosaic.filter { it.key in keys }.take(2))
            }
    }
    val online by container.connectivity.isOnline.collectAsStateWithLifecycle()
    val notices = SourceNotices.of(sources, feed.feeds, offline = !online)
    var noticeOpen by remember { mutableStateOf<SourceNotice?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current

    noticeOpen?.let { n ->
        SourceActionsDialog(
            n, feed.loginPref,
            onAction = { a ->
                noticeOpen = null
                runSourceAction(a, n, feed.query, context, feedVm, onOpenSite, onBrowserOpened = { container.externalBrowse.opened() })
            },
            onDismiss = { noticeOpen = null },
        )
    }
    PullToRefreshBox(isRefreshing = feed.refreshing, onRefresh = { feedVm.refresh(sources) }, modifier = Modifier.fillMaxSize()) {
        LazyVerticalStaggeredGrid(
            state = grid,
            columns = StaggeredGridCells.Adaptive(if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 200.dp else 144.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalItemSpacing = 12.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (notices.isNotEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine, key = "problems") {
                    SourceNoticeChips(notices) { noticeOpen = it }
                }
            }
            if (!anyItems && loading) {
                items(6, key = { "skeleton-$it" }) { i ->
                    Column {
                        SkeletonBox(Modifier.fillMaxWidth().aspectRatio(if (i % 2 == 0) 0.8f else 1.1f))
                        Spacer(Modifier.height(8.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.8f).height(14.dp), shape = app.qiwi.q2.android.ui.theme.QiwiShapes.pill)
                    }
                }
            }
            if (!anyItems && !loading && notices.size == sources.size && sources.isNotEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    IllustratedEmptyState(
                        title = if (online) AppText.get("Nenhum site respondeu") else AppText.get("Sem internet"),
                        message = if (online) AppText.get("Toque num aviso acima para entrar ou tentar de novo.") else AppText.get("Seus modelos da biblioteca continuam disponíveis."),
                        art = if (online) EmptyArt.SITE_ERROR else EmptyArt.OFFLINE,
                        actions = listOf(EmptyAction(AppText.get("Abrir minha biblioteca"), onOpenLibrary)),
                    )
                }
            }
            if (sources.isEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    IllustratedEmptyState(
                        title = AppText.get("Todas as fontes estão desligadas"),
                        message = AppText.get("Ligue as fontes em Configurações › Catálogos."),
                        art = EmptyArt.SEARCH,
                    )
                }
            }
            if (layout.mosaic.isNotEmpty() && feed.query != null) {
                item(span = StaggeredGridItemSpan.FullLine, key = "mosaic-header") {
                    SectionHeader(
                        AppText.get("Resultados"),
                        overline = "\u201C${feed.query}\u201D",
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                }
            }
            items(layout.mosaic, key = { it.key }, contentType = { "catalog_card" }) { item ->
                CatalogItemCard(
                    item,
                    onClick = { onOpenCatalogItem(item) },
                    onNeedImage = feedVm::requestImage,
                )
            }
            if (loading && anyItems) {
                // Texto estático (uma barra indeterminada ficaria animando enquanto a próxima página demora).
                item(span = StaggeredGridItemSpan.FullLine) {
                    Text(AppText.get("Carregando mais…"), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }

        }
    }
}

/** Executa a ação escolhida para uma fonte com problema (entrar aqui / navegador do celular / tentar de novo / ocultar). */
private fun runSourceAction(
    a: app.qiwi.q2.android.catalog.feed.SourceAction, n: SourceNotice, query: String?, context: android.content.Context,
    feedVm: CatalogFeedViewModel, onOpenSite: (String, String, String) -> Unit, onBrowserOpened: () -> Unit,
) {
    val s = n.source
    when (a) {
        app.qiwi.q2.android.catalog.feed.SourceAction.LOGIN_HERE ->
            if (n.health == app.qiwi.q2.android.catalog.feed.SourceHealth.COOKIES) onOpenSite(s.id, feedUrlFor(s, query), BrowserMode.BROWSE)
            else onOpenSite(s.id, s.startUrl, BrowserMode.LOGIN)
        app.qiwi.q2.android.catalog.feed.SourceAction.VERIFY_HERE -> onOpenSite(s.id, feedUrlFor(s, query), BrowserMode.VERIFY)
        app.qiwi.q2.android.catalog.feed.SourceAction.OPEN_BROWSER -> {
            if (PhoneBrowser.open(context, app.qiwi.q2.android.catalog.feed.LoginChoice.browserUrl(s, feedUrlFor(s, query)))) onBrowserOpened()
        }
        app.qiwi.q2.android.catalog.feed.SourceAction.RETRY -> feedVm.retry(s)
        app.qiwi.q2.android.catalog.feed.SourceAction.HIDE_TODAY -> feedVm.hideToday(s)
    }
}

private fun feedUrlFor(s: CatalogSource, query: String?): String =
    if (query.isNullOrBlank()) CatalogSites.feedUrl(s) else CatalogSites.searchUrl(s, query)

/** Aba "Minha biblioteca": arquivos importados e links salvos (o que já existia na tela inicial). */
@Composable
private fun LibraryTab(
    state: ModelsUiState,
    vm: ModelsViewModel,
    importActions: ImportActions,
    onOpenModel: (String) -> Unit,
    onOpenFilters: () -> Unit,
    onPrint: (String) -> Unit,
) {
    // The home feed splits recent models into a shelf. The library must show the whole list.
    val visibleItems = if (state.feedMode == FeedMode.FOR_YOU && !state.query.isFiltering)
        (state.shelf + state.items).distinctBy { it.id } else state.items
    val grid = rememberLazyStaggeredGridState()
    LaunchedEffect(state.query, state.feedMode) { grid.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        TabChips(
            items = LIBRARY_MODES.map { it.second },
            selectedIndex = LIBRARY_MODES.indexOfFirst { it.first == state.feedMode }.coerceAtLeast(0),
            onSelect = { i -> vm.setFeedMode(LIBRARY_MODES[i].first) },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        when {
            state.loading -> SkeletonCards(count = 4)
            state.totalVisible == 0 -> IllustratedEmptyState(
                title = stringResource(R.string.empty_library),
                message = AppText.get("Toque em Imprimir num modelo do feed, importe um arquivo do aparelho ou cole um link."),
                art = EmptyArt.BOX,
                actions = listOf(
                    EmptyAction(AppText.get("Importar STL/3MF"), importActions.pickFiles),
                    EmptyAction(AppText.get("Colar link"), importActions.openPasteDialog),
                ),
            )
            else -> LazyVerticalStaggeredGrid(
                state = grid,
                columns = StaggeredGridCells.Adaptive(if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 200.dp else 144.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalItemSpacing = 10.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    FilterRow(filtering = state.query.isFiltering, sort = state.query.sort, onOpenFilters = onOpenFilters, onClear = vm::clearFilters)
                }
                if (visibleItems.isEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        IllustratedEmptyState(
                            title = AppText.get("Nada por aqui"),
                            message = if (state.query.isFiltering) AppText.get("Nada na sua biblioteca corresponde à busca/filtros.") else AppText.get("Esta lista ainda está vazia."),
                            art = EmptyArt.SEARCH,
                            actions = if (state.query.isFiltering) listOf(EmptyAction(AppText.get("Limpar filtros"), vm::clearFilters)) else emptyList(),
                        )
                    }
                }
                items(visibleItems, key = { it.id }, contentType = { "library_card" }) { m ->
                    val fav = m.id in state.favorites
                    ModelCard(
                        model = m,
                        isFavorite = fav,
                        onClick = { onOpenModel(m.id) },
                        onToggleFavorite = { vm.toggleFavorite(m.id, fav) },
                        aspectRatio = FeedRules.aspectFor(m.id),
                        onPrint = if (m.hasGeometry || m.isGcode) ({ onPrint(m.id) }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterRow(filtering: Boolean, sort: SortOrder, onOpenFilters: () -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onOpenFilters, modifier = Modifier.heightIn(min = MinTouchTarget)) {
            Icon(Icons.Rounded.Menu, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(AppText.get("Filtros · {0}", sort.label))
        }
        Spacer(Modifier.weight(1f))
        if (filtering) TextButton(onClick = onClear, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Limpar")) }
    }
}

@Composable
private fun ShelfRow(
    title: String,
    models: List<LibraryModel>,
    favorites: Set<String>,
    onOpenModel: (String) -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    onSeeAll: (() -> Unit)? = null,
) {
    Column {
        SectionHeader(title, onAction = onSeeAll)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(models, key = { "$title-${it.id}" }) { m ->
                val fav = m.id in favorites
                ModelCard(
                    model = m,
                    isFavorite = fav,
                    onClick = { onOpenModel(m.id) },
                    onToggleFavorite = { onToggleFavorite(m.id, fav) },
                    modifier = Modifier.width(160.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FiltersSheet(
    source: SourceFilter,
    format: ModelFormat?,
    favoritesOnly: Boolean,
    sort: SortOrder,
    onSource: (SourceFilter) -> Unit,
    onFormat: (ModelFormat?) -> Unit,
    onFavorites: () -> Unit,
    onSort: (SortOrder) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = QiwiTheme.colors.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(AppText.get("Filtros"), style = MaterialTheme.typography.titleLarge)
            Text(AppText.get("Fonte"), style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SourceFilter.entries.filter { it != SourceFilter.DEMO }) { f ->
                    FilterChip(selected = source == f, onClick = { onSource(f) }, label = { Text(f.label) })
                }
            }
            Text(AppText.get("Formato"), style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = format == null, onClick = { onFormat(null) }, label = { Text(AppText.get("Todos")) }) }
                items(listOf(ModelFormat.STL, ModelFormat.THREE_MF, ModelFormat.OBJ, ModelFormat.GCODE, ModelFormat.LINK_ONLY)) { f ->
                    FilterChip(selected = format == f, onClick = { onFormat(f) }, label = { Text(f.label()) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable(onClick = onFavorites)) {
                Text(AppText.get("Só favoritos"), modifier = Modifier.weight(1f))
                Switch(checked = favoritesOnly, onCheckedChange = { onFavorites() })
            }
            Text(AppText.get("Ordenar por"), style = MaterialTheme.typography.titleSmall)
            SortOrder.entries.forEach { o ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
                        .selectable(selected = sort == o, onClick = { onSort(o) }, role = Role.RadioButton),
                ) {
                    RadioButton(selected = sort == o, onClick = null)
                    Text(o.label, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Row {
                TextButton(onClick = onClear, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Limpar filtros")) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Aplicar")) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
