package app.qiwi.q2.android.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY lastAccessedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE id = :id")
    fun observeById(id: String): Flow<ModelEntity?>

    @Query("SELECT * FROM models WHERE id = :id")
    suspend fun getById(id: String): ModelEntity?

    @Query("SELECT * FROM models ORDER BY createdAt ASC")
    suspend fun getAll(): List<ModelEntity>

    @Query("SELECT * FROM models WHERE sha256 = :sha256 LIMIT 1")
    suspend fun findBySha256(sha256: String): ModelEntity?

    @Query("SELECT * FROM models WHERE canonicalUrl = :url ORDER BY createdAt, id LIMIT 1")
    suspend fun findByCanonicalUrl(url: String): ModelEntity?

    @Query("SELECT id FROM models WHERE canonicalUrl = :url ORDER BY createdAt, id LIMIT 1")
    fun observeIdByCanonicalUrl(url: String): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(model: ModelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(models: List<ModelEntity>)

    @Update
    suspend fun update(model: ModelEntity)

    @Query("UPDATE models SET notes = :notes WHERE id = :id")
    suspend fun updateNotes(id: String, notes: String)

    @Query("UPDATE models SET lastAccessedAt = :now WHERE id = :id")
    suspend fun touch(id: String, now: Long)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT id FROM models WHERE isDemo = 1")
    suspend fun demoIds(): List<String>

    @Query("DELETE FROM models WHERE isDemo = 1")
    suspend fun deleteDemo(): Int

    @Query("SELECT COUNT(*) FROM models WHERE isDemo = 1")
    suspend fun countDemo(): Int
}

@Dao
interface FavoriteDao {
    @Query("SELECT modelId FROM favorites")
    fun observeIds(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE modelId = :modelId)")
    fun observeIsFavorite(modelId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE modelId = :modelId)")
    suspend fun isFavorite(modelId: String): Boolean

    @Query("SELECT * FROM favorites")
    suspend fun getAll(): List<FavoriteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE modelId = :modelId")
    suspend fun delete(modelId: String)
}

@Dao
interface CollectionDao {
    @Query(
        "SELECT c.id AS id, c.name AS name, c.createdAt AS createdAt, " +
            "(SELECT COUNT(*) FROM collection_models x WHERE x.collectionId = c.id) AS modelCount, " +
            "(SELECT y.modelId FROM collection_models y WHERE y.collectionId = c.id ORDER BY y.addedAt ASC LIMIT 1) AS coverModelId " +
            "FROM collections c ORDER BY c.name COLLATE NOCASE",
    )
    fun observeWithCounts(): Flow<List<CollectionWithCount>>

    @Query("SELECT * FROM collections WHERE id = :id")
    fun observeById(id: String): Flow<CollectionEntity?>

    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<CollectionEntity>

    @Query(
        "SELECT m.* FROM models m INNER JOIN collection_models x ON x.modelId = m.id " +
            "WHERE x.collectionId = :collectionId ORDER BY m.title COLLATE NOCASE",
    )
    fun observeModels(collectionId: String): Flow<List<ModelEntity>>

    @Query("SELECT collectionId FROM collection_models WHERE modelId = :modelId")
    fun observeCollectionIdsForModel(modelId: String): Flow<List<String>>

    @Query("SELECT * FROM collection_models")
    suspend fun getAllCrossRefs(): List<CollectionModelCrossRef>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(collection: CollectionEntity)

    @Query("UPDATE collections SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addModel(ref: CollectionModelCrossRef)

    @Query("DELETE FROM collection_models WHERE collectionId = :collectionId AND modelId = :modelId")
    suspend fun removeModel(collectionId: String, modelId: String)

    @Query("DELETE FROM collection_models WHERE collectionId = :collectionId")
    suspend fun removeAllFromCollection(collectionId: String)

    @Query("DELETE FROM collection_models WHERE modelId = :modelId")
    suspend fun removeModelEverywhere(modelId: String)
}

@Dao
interface PrinterDao {
    @Query("SELECT * FROM printers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PrinterEntity>>

    @Query("SELECT * FROM printers WHERE id = :id")
    fun observeById(id: String): Flow<PrinterEntity?>

    @Query("SELECT * FROM printers WHERE id = :id")
    suspend fun getById(id: String): PrinterEntity?

    @Query("SELECT * FROM printers ORDER BY createdAt ASC")
    suspend fun getAll(): List<PrinterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(printer: PrinterEntity)

    @Query("UPDATE printers SET lastSeenAt = :at WHERE id = :id")
    suspend fun updateLastSeen(id: String, at: Long)

    /** Não toca no fingerprint: identidade só muda por [setFingerprintIfAbsent] (TOFU) ou recadastro. */
    @Query("UPDATE printers SET lastProbeJson = :json, firmware = :firmware, lastSeenAt = :at WHERE id = :id")
    suspend fun updateProbe(id: String, json: String, firmware: String?, at: Long)

    /** Confiança no primeiro uso: grava o fingerprint só se ainda não houver um. Retorna linhas alteradas. */
    @Query("UPDATE printers SET fingerprint = :fingerprint WHERE id = :id AND fingerprint IS NULL")
    suspend fun setFingerprintIfAbsent(id: String, fingerprint: String): Int

    @Query("DELETE FROM printers WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM printers WHERE isSimulated = 1")
    suspend fun deleteSimulated(): Int
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM print_history ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PrintHistoryEntity>>

    @Query("SELECT * FROM print_history WHERE printerId = :printerId ORDER BY createdAt DESC")
    fun observeForPrinter(printerId: String): Flow<List<PrintHistoryEntity>>

    @Query("SELECT * FROM print_history ORDER BY createdAt ASC")
    suspend fun getAll(): List<PrintHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: PrintHistoryEntity)

    @Query("UPDATE print_history SET state = :state, finishedAt = :finishedAt WHERE id = :id")
    suspend fun updateState(id: String, state: String, finishedAt: Long?)

    @Query("DELETE FROM print_history")
    suspend fun deleteAll()
}

@Dao
interface AuditDao {
    @Insert
    suspend fun insert(event: AuditEventEntity): Long

    @Query("SELECT * FROM audit_events ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditEventEntity>>

    @Query("DELETE FROM audit_events")
    suspend fun deleteAll()
}

@Dao
interface SpoolDao {
    @Query("SELECT * FROM spools ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SpoolEntity>>

    @Query("SELECT * FROM spools WHERE id = :id")
    suspend fun getById(id: String): SpoolEntity?

    @Query("SELECT * FROM spools ORDER BY createdAt ASC")
    suspend fun getAll(): List<SpoolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(spool: SpoolEntity)

    @Query("UPDATE spools SET remainingGrams = :remaining, updatedAt = :now WHERE id = :id")
    suspend fun setRemaining(id: String, remaining: Double, now: Long)

    @Query("DELETE FROM spools WHERE id = :id")
    suspend fun delete(id: String)
}
