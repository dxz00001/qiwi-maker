package app.qiwi.q2.android.data.export

import app.qiwi.q2.model.AppText

import android.content.Context
import android.net.Uri
import app.qiwi.q2.android.data.db.CollectionEntity
import app.qiwi.q2.android.data.db.CollectionModelCrossRef
import app.qiwi.q2.android.data.db.FavoriteEntity
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.db.PrintHistoryEntity
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.repo.HistoryRepository
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.MessageDigest

/**
 * Exportação JSON da biblioteca (schemaVersion = 1). NÃO inclui segredos: a chave de API
 * fica só no Keystore; aqui vai apenas o booleano hasApiKey. Caminhos locais são omitidos.
 */
object ExportBuilder {
    const val SCHEMA_VERSION = 1

    fun build(
        models: List<ModelEntity>,
        collections: List<CollectionEntity>,
        crossRefs: List<CollectionModelCrossRef>,
        favorites: List<FavoriteEntity>,
        printers: List<PrinterEntity>,
        history: List<PrintHistoryEntity>,
        appVersion: String,
        nowMillis: Long,
    ): String {
        val data: JsonObject = buildJsonObject {
            put("models", buildJsonArray {
                models.forEach { m ->
                    add(buildJsonObject {
                        put("id", m.id)
                        put("title", m.title)
                        put("sourceType", m.sourceType)
                        put("canonicalUrl", m.canonicalUrl)
                        put("externalId", m.externalId)
                        put("profileId", m.profileId)
                        put("author", m.author)
                        put("license", m.license)
                        put("format", m.format)
                        put("hasLocalFile", m.localPath != null)
                        put("sha256", m.sha256)
                        put("sizeBytes", m.sizeBytes)
                        put("isDemo", m.isDemo)
                        put("notes", m.notes)
                        put("createdAt", m.createdAt)
                        put("lastAccessedAt", m.lastAccessedAt)
                        m.inspectionJson?.let { txt ->
                            runCatching { Json.parseToJsonElement(txt) }.getOrNull()?.let { put("inspection", it) }
                        }
                    })
                }
            })
            put("collections", buildJsonArray {
                collections.forEach { c ->
                    add(buildJsonObject {
                        put("id", c.id)
                        put("name", c.name)
                        put("createdAt", c.createdAt)
                        put("modelIds", buildJsonArray {
                            crossRefs.filter { it.collectionId == c.id }.forEach { add(JsonPrimitive(it.modelId)) }
                        })
                    })
                }
            })
            put("favorites", buildJsonArray {
                favorites.forEach { f ->
                    add(buildJsonObject {
                        put("modelId", f.modelId)
                        put("createdAt", f.createdAt)
                    })
                }
            })
            put("printers", buildJsonArray {
                printers.forEach { p ->
                    add(buildJsonObject {
                        put("id", p.id)
                        put("name", p.name)
                        put("host", p.host)
                        put("port", p.port)
                        put("useTls", p.useTls)
                        put("fingerprint", p.fingerprint)
                        put("firmware", p.firmware)
                        put("lastSeenAt", p.lastSeenAt)
                        put("hasApiKey", p.hasApiKey)
                        put("isSimulated", p.isSimulated)
                    })
                }
            })
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("id", h.id)
                        put("printerId", h.printerId)
                        put("modelId", h.modelId)
                        put("filename", h.filename)
                        put("gcodeSha256", h.gcodeSha256)
                        put("state", h.state)
                        put("startedAt", h.startedAt)
                        put("finishedAt", h.finishedAt)
                        put("remoteJobId", h.remoteJobId)
                        put("provenance", h.provenance)
                        put("notes", h.notes)
                        put("createdAt", h.createdAt)
                    })
                }
            })
        }
        val dataText = data.toString()
        val checksum = MessageDigest.getInstance("SHA-256").digest(dataText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put("app", "QIWI Maker")
            put("appVersion", appVersion)
            put("exportedAtMillis", nowMillis)
            put("dataSha256", checksum)
            put("note", AppText.get("Exportação sem segredos: chaves de API não são incluídas."))
            put("data", data)
        }.toString()
    }
}

class LibraryExporter(
    private val context: Context,
    private val library: LibraryRepository,
    private val printers: PrinterRepository,
    private val history: HistoryRepository,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Grava o JSON no documento escolhido pelo usuário (ActivityResultContracts.CreateDocument). */
    suspend fun exportTo(uri: Uri): Int = withContext(Dispatchers.IO) {
        val models = library.getAllEntities()
        val json = ExportBuilder.build(
            models = models,
            collections = library.getAllCollections(),
            crossRefs = library.getAllCrossRefs(),
            favorites = library.getAllFavorites(),
            printers = printers.getAll(),
            history = history.getAll(),
            appVersion = appVersion,
            nowMillis = clock(),
        )
        val out = context.contentResolver.openOutputStream(uri) ?: throw IOException(AppText.get("Não foi possível abrir o destino."))
        out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        models.size
    }
}
