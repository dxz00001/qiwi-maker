package app.qiwi.q2.android.data.repo

import app.qiwi.q2.model.AppText

import androidx.room.withTransaction
import app.qiwi.q2.android.data.db.CollectionEntity
import app.qiwi.q2.android.data.db.CollectionModelCrossRef
import app.qiwi.q2.android.data.db.CollectionWithCount
import app.qiwi.q2.android.data.db.FavoriteEntity
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.ModelMapper
import app.qiwi.q2.model.CatalogLink
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class SaveLinkResult {
    abstract val modelId: String
    data class Created(override val modelId: String) : SaveLinkResult()
    data class AlreadyExists(override val modelId: String, val title: String) : SaveLinkResult()
}

/** Biblioteca local: modelos, favoritos, coleções e dados de demonstração. */
class LibraryRepository(
    private val db: QiwiDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val models = db.modelDao()
    private val favorites = db.favoriteDao()
    private val collections = db.collectionDao()

    // ---------------------------------------------------------------- modelos

    fun observeModels(): Flow<List<LibraryModel>> =
        models.observeAll().distinctUntilChanged().map { list -> list.map(ModelMapper::toDomain) }.flowOn(Dispatchers.Default)

    fun observeModelIdByUrl(url: String): Flow<String?> = models.observeIdByCanonicalUrl(url).distinctUntilChanged()

    fun observeModel(id: String): Flow<LibraryModel?> =
        models.observeById(id).distinctUntilChanged().map { e -> e?.let(ModelMapper::toDomain) }

    suspend fun getModel(id: String): LibraryModel? = models.getById(id)?.let(ModelMapper::toDomain)

    suspend fun findBySha256(sha256: String): LibraryModel? = models.findBySha256(sha256)?.let(ModelMapper::toDomain)

    suspend fun insert(entity: ModelEntity) = models.insert(entity)

    suspend fun update(entity: ModelEntity) = models.update(entity)

    suspend fun getEntity(id: String): ModelEntity? = models.getById(id)

    suspend fun findEntityByCanonicalUrl(url: String): ModelEntity? = models.findByCanonicalUrl(url)

    suspend fun updateNotes(id: String, notes: String) = models.updateNotes(id, notes.take(MAX_NOTES))

    suspend fun touch(id: String) = models.touch(id, clock())

    /** Salva um link de catálogo como modelo LINK_ONLY (um link NÃO é arquivo imprimível). */
    suspend fun saveLink(link: CatalogLink, title: String): SaveLinkResult = db.withTransaction {
        models.findByCanonicalUrl(link.canonicalUrl)?.let { return@withTransaction SaveLinkResult.AlreadyExists(it.id, it.title) }
        val now = clock()
        val id = UUID.randomUUID().toString()
        models.insert(
            ModelEntity(
                id = id,
                title = title.take(160),
                sourceType = link.source.name,
                canonicalUrl = link.canonicalUrl,
                externalId = link.externalId,
                profileId = link.profileId,
                author = null,
                license = null,
                format = ModelFormat.LINK_ONLY.name,
                localPath = null,
                sha256 = null,
                sizeBytes = null,
                inspectionJson = null,
                isDemo = false,
                notes = "",
                createdAt = now,
                lastAccessedAt = now,
            ),
        )
        SaveLinkResult.Created(id)
    }

    /** Apaga o modelo, o arquivo local copiado, favorito e vínculos de coleção. */
    suspend fun deleteModel(id: String) {
        val entity = models.getById(id) ?: return
        db.withTransaction {
            collections.removeModelEverywhere(id)
            favorites.delete(id)
            models.deleteById(id)
        }
        entity.localPath?.let { path -> withContext(Dispatchers.IO) { runCatching { File(path).delete() } } }
    }

    suspend fun getAllEntities(): List<ModelEntity> = models.getAll()

    // ---------------------------------------------------------------- favoritos

    fun observeFavoriteIds(): Flow<Set<String>> = favorites.observeIds().map { it.toSet() }

    fun observeIsFavorite(modelId: String): Flow<Boolean> = favorites.observeIsFavorite(modelId)

    suspend fun setFavorite(modelId: String, favorite: Boolean) {
        if (favorite) favorites.insert(FavoriteEntity(modelId, clock())) else favorites.delete(modelId)
    }

    suspend fun toggleFavorite(modelId: String) = db.withTransaction {
        setFavorite(modelId, !favorites.isFavorite(modelId))
    }

    suspend fun getAllFavorites(): List<FavoriteEntity> = favorites.getAll()

    // ---------------------------------------------------------------- coleções

    fun observeCollections(): Flow<List<CollectionWithCount>> = collections.observeWithCounts()

    fun observeCollection(id: String): Flow<CollectionEntity?> = collections.observeById(id)

    fun observeCollectionModels(collectionId: String): Flow<List<LibraryModel>> =
        collections.observeModels(collectionId).map { list -> list.map(ModelMapper::toDomain) }

    fun observeCollectionIdsForModel(modelId: String): Flow<Set<String>> =
        collections.observeCollectionIdsForModel(modelId).map { it.toSet() }

    suspend fun createCollection(name: String): String {
        val id = UUID.randomUUID().toString()
        collections.insert(CollectionEntity(id, cleanName(name), clock()))
        return id
    }

    suspend fun createCollectionWithModel(name: String, modelId: String) = db.withTransaction {
        setInCollection(createCollection(name), modelId, true)
    }

    suspend fun renameCollection(id: String, name: String) = collections.rename(id, cleanName(name))

    suspend fun deleteCollection(id: String) {
        db.withTransaction {
            collections.removeAllFromCollection(id)
            collections.delete(id)
        }
    }

    suspend fun setInCollection(collectionId: String, modelId: String, inCollection: Boolean) {
        if (inCollection) collections.addModel(CollectionModelCrossRef(collectionId, modelId, clock()))
        else collections.removeModel(collectionId, modelId)
    }

    suspend fun getAllCollections(): List<CollectionEntity> = collections.getAll()

    suspend fun getAllCrossRefs(): List<CollectionModelCrossRef> = collections.getAllCrossRefs()

    // ---------------------------------------------------------------- demonstração

    suspend fun countDemo(): Int = models.countDemo()

    /** Remove todos os modelos de demonstração e seus vínculos. Retorna quantos foram removidos. */
    suspend fun removeDemo(): Int = db.withTransaction {
        val ids = models.demoIds()
        ids.forEach { id ->
            collections.removeModelEverywhere(id)
            favorites.delete(id)
        }
        models.deleteDemo()
    }

    private fun cleanName(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(80).ifEmpty { AppText.get("Sem nome") }

    companion object {
        const val MAX_NOTES = 4000
    }
}
