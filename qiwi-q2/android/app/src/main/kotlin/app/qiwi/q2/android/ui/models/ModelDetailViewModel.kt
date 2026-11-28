package app.qiwi.q2.android.ui.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.data.db.CollectionWithCount
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.library.LibraryModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelDetailUiState(
    val loading: Boolean = true,
    val model: LibraryModel? = null,
    val isFavorite: Boolean = false,
    val collections: List<CollectionWithCount> = emptyList(),
    val memberOf: Set<String> = emptySet(),
)

class ModelDetailViewModel(
    private val modelId: String,
    private val library: LibraryRepository,
) : ViewModel() {

    val state: StateFlow<ModelDetailUiState> = combine(
        library.observeModel(modelId),
        library.observeIsFavorite(modelId),
        library.observeCollections(),
        library.observeCollectionIdsForModel(modelId),
    ) { model, fav, cols, member ->
        ModelDetailUiState(loading = false, model = model, isFavorite = fav, collections = cols, memberOf = member)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelDetailUiState())

    private val _deleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

    private val _notesSaved = MutableStateFlow(false)
    val notesSaved: StateFlow<Boolean> = _notesSaved.asStateFlow()

    init {
        viewModelScope.launch { runCatching { library.touch(modelId) } }
    }

    fun toggleFavorite() {
        viewModelScope.launch { library.toggleFavorite(modelId) }
    }

    fun saveNotes(notes: String) {
        viewModelScope.launch {
            library.updateNotes(modelId, notes)
            _notesSaved.value = true
        }
    }

    fun notesEdited() {
        _notesSaved.value = false
    }

    fun setInCollection(collectionId: String, inCollection: Boolean) {
        viewModelScope.launch { library.setInCollection(collectionId, modelId, inCollection) }
    }

    fun createCollectionWithModel(name: String) {
        viewModelScope.launch { library.createCollectionWithModel(name, modelId) }
    }

    fun delete() {
        viewModelScope.launch {
            library.deleteModel(modelId)
            _deleted.value = true
        }
    }
}
