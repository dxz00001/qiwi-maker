package app.qiwi.q2.android.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.qiwi.q2.model.Endpoint

/**
 * Modelo da biblioteca local. Enums gravados como texto (nome do enum) para migrações simples.
 * Arquivo copiado fica em filesDir/models/<uuid>.<ext>.
 */
@Entity(
    tableName = "models",
    indices = [Index("sha256"), Index("sourceType"), Index("createdAt"), Index("canonicalUrl")],
)
data class ModelEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceType: String,
    val canonicalUrl: String?,
    val externalId: String?,
    val profileId: String?,
    val author: String?,
    val license: String?,
    val format: String,
    val localPath: String?,
    val sha256: String?,
    val sizeBytes: Long?,
    val inspectionJson: String?,
    val isDemo: Boolean,
    val notes: String,
    val createdAt: Long,
    val lastAccessedAt: Long,
)

@Entity(tableName = "collections", indices = [Index("name")])
data class CollectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
)

@Entity(
    tableName = "collection_models",
    primaryKeys = ["collectionId", "modelId"],
    indices = [Index("modelId")],
)
data class CollectionModelCrossRef(
    val collectionId: String,
    val modelId: String,
    val addedAt: Long,
)

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val modelId: String,
    val createdAt: Long,
)

/** Impressora salva. A chave de API NUNCA é gravada aqui (fica no SecretStore). */
@Entity(tableName = "printers", indices = [Index("fingerprint")])
data class PrinterEntity(
    @PrimaryKey val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val fingerprint: String?,
    val firmware: String?,
    val lastSeenAt: Long?,
    val lastProbeJson: String?,
    val hasApiKey: Boolean,
    /** Impressora simulada (DataOrigin.MOCK): nunca executa nada real. */
    val isSimulated: Boolean,
    val createdAt: Long,
    /** Endpoint com TLS (ex.: proxy HTTPS/VPN). Preservado para nunca rebaixar para HTTP. */
    val useTls: Boolean = false,
)

/** Endpoint completo (host, porta e TLS) da impressora salva. Extensão para o Room não ver como coluna. */
fun PrinterEntity.endpoint(): Endpoint = Endpoint(host, port, useTls)

/** Histórico local (o que o QIWI fez), separado do histórico observado na impressora. */
@Entity(
    tableName = "print_history",
    indices = [Index("printerId"), Index("state"), Index("createdAt"), Index("gcodeSha256")],
)
data class PrintHistoryEntity(
    @PrimaryKey val id: String,
    val printerId: String,
    val modelId: String?,
    val filename: String,
    val gcodeSha256: String?,
    /** Nome de app.qiwi.q2.model.JobState. */
    val state: String,
    val startedAt: Long?,
    val finishedAt: Long?,
    val remoteJobId: String?,
    val provenance: String,
    val notes: String,
    val createdAt: Long,
)

/** Trilha de auditoria de comandos. Sem segredos, sem chaves, sem URLs com credenciais. */
@Entity(tableName = "audit_events", indices = [Index("timestamp")])
data class AuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val action: String,
    val printerId: String?,
    val result: String,
    val detail: String,
)

/** Projeção: coleção com contagem de modelos e capa (1º modelo adicionado). */
data class CollectionWithCount(
    val id: String,
    val name: String,
    val createdAt: Long,
    val modelCount: Int,
    val coverModelId: String?,
)

/**
 * Carretel do inventário de filamentos. Pesos são ESTIMATIVAS (o QIWI não pesa nada):
 * o restante só muda quando o usuário edita ou aceita descontar o consumo estimado.
 */
@Entity(tableName = "spools")
data class SpoolEntity(
    @PrimaryKey val id: String,
    val material: String,
    val brand: String,
    /** "#RRGGBB". */
    val colorHex: String,
    val initialGrams: Double,
    val remainingGrams: Double,
    /** Preço por kg em R$ (opcional). */
    val pricePerKg: Double?,
    /** Preset de filamento do servidor associado (opcional). */
    val filamentPreset: String?,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long,
)
