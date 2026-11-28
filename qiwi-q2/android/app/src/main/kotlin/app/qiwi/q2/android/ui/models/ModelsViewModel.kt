package app.qiwi.q2.android.ui.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.library.LibraryFilter
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.LibraryQuery
import app.qiwi.q2.android.library.FeedMode
import app.qiwi.q2.android.library.FeedRules
import app.qiwi.q2.android.library.SortOrder
import app.qiwi.q2.android.library.SourceFilter
import app.qiwi.q2.model.ModelFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModelsUiState(
    val loading: Boolean = true,
    val query: LibraryQuery = LibraryQuery(),
    val searchHistory: List<String> = emptyList(),
    /** Total na biblioteca (respeitando a opção de mostrar demonstração). */
    val totalVisible: Int = 0,
    val items: List<LibraryModel> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val gridView: Boolean = true,
    val sections: LibraryFilter.Sections = LibraryFilter.Sections(emptyList(), emptyList(), emptyList()),
    val nickname: String = "",
    val feedMode: FeedMode = FeedMode.FOR_YOU,
    /** Prateleira "Continuar" (só na aba Para você, sem filtros); itens dela não se repetem em [items]. */
    val shelf: List<LibraryModel> = emptyList(),
)

class ModelsViewModel(
    private val library: LibraryRepository,
    settings: SettingsStore,
) : ViewModel() {
    private val query = MutableStateFlow(LibraryQuery())
    private val history = MutableStateFlow<List<String>>(emptyList())
    private val grid = MutableStateFlow(true)
    private val feedMode = MutableStateFlow(FeedMode.FOR_YOU)

    val state: StateFlow<ModelsUiState> = combine(
        library.observeModels(),
        library.observeFavoriteIds(),
        settings.settings,
        query,
        combine(history, grid, feedMode) { h, g, f -> Triple(h, g, f) },
    ) { models, favs, s, q, hg ->
        val effective = q.copy(showDemo = false)
        val filtered = LibraryFilter.apply(models, favs, effective)
        val sections = LibraryFilter.sections(models, favs, false)
        val feed = if (effective.isFiltering) filtered else FeedRules.apply(hg.third, filtered, favs)
        val layout = if (!effective.isFiltering && hg.third == FeedMode.FOR_YOU) FeedRules.forYouLayout(feed, sections.recent)
        else FeedRules.ForYouLayout(emptyList(), feed)
        ModelsUiState(
            loading = false,
            query = effective,
            searchHistory = hg.first,
            totalVisible = models.count { !it.isDemo },
            items = layout.grid,
            shelf = layout.shelf,
            feedMode = hg.third,
            favorites = favs,
            gridView = hg.second,
            sections = sections,
            nickname = s.nickname,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelsUiState())

    val currentQuery: StateFlow<LibraryQuery> = query.asStateFlow()

    fun setText(text: String) = query.update { it.copy(text = text) }

    fun submitSearch() {
        val t = query.value.text
        history.update { LibraryFilter.pushHistory(it, t) }
    }

    fun useHistory(term: String) = query.update { it.copy(text = term) }

    fun clearHistory() = history.update { emptyList() }

    fun setSource(f: SourceFilter) = query.update { it.copy(source = f) }

    fun toggleFavoritesOnly() = query.update { it.copy(favoritesOnly = !it.favoritesOnly) }

    fun toggleGrid() = grid.update { !it }

    fun setFeedMode(m: FeedMode) {
        feedMode.value = m
    }

    fun setFormat(f: ModelFormat?) = query.update { it.copy(format = f) }

    fun setSort(o: SortOrder) = query.update { it.copy(sort = o) }

    fun clearFilters() = query.update { LibraryQuery(text = it.text) }

    fun toggleFavorite(modelId: String, currentlyFavorite: Boolean) {
        viewModelScope.launch { library.setFavorite(modelId, !currentlyFavorite) }
    }
}
