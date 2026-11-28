package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.library.ShareIntakeParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ThingSummary(
    val id: Long,
    val name: String,
    val creator: String?,
    val thumbnailUrl: String?,
    val publicUrl: String?,
    val likeCount: Int? = null,
)

/** Abas do feed do Thingiverse. */
enum class ThingFeed(private val labelSource: String) { POPULAR("Em alta"), NEWEST("Recentes"), LIKED("Mais curtidos") ;
    val label: String get() = AppText.get(labelSource)
}

data class ThingDetail(
    val id: Long,
    val name: String,
    val creator: String?,
    val license: String?,
    val publicUrl: String?,
    val description: String?,
    val thumbnailUrl: String?,
)

data class ThingFile(val id: Long, val name: String, val sizeBytes: Long?, val downloadUrl: String?, val thumbnailUrl: String?) {
    val supported: Boolean get() = ShareIntakeParser.extensionOf(name) in setOf("stl", "3mf", "obj")
}

data class ThingSearchPage(val total: Int?, val items: List<ThingSummary>)

class ThingiverseException(message: String, val httpStatus: Int? = null) : IOException(message)

/** Parser defensivo da API do Thingiverse (campos opcionais, chaves desconhecidas ignoradas). */
object ThingiverseJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseSearch(text: String): ThingSearchPage {
        val root = parse(text)
        val (total, hits) = when (root) {
            is JsonArray -> null to root
            is JsonObject -> root.int("total") to ((root["hits"] as? JsonArray) ?: (root["things"] as? JsonArray) ?: JsonArray(emptyList()))
            else -> throw ThingiverseException(AppText.get("Resposta inesperada do Thingiverse."))
        }
        return ThingSearchPage(total, hits.mapNotNull { (it as? JsonObject)?.let(::summary) })
    }

    fun parseThing(text: String): ThingDetail {
        val o = parse(text) as? JsonObject ?: throw ThingiverseException(AppText.get("Resposta inesperada do Thingiverse."))
        val id = o.long("id") ?: throw ThingiverseException(AppText.get("Resposta do Thingiverse sem identificador."))
        return ThingDetail(
            id = id,
            name = o.str("name") ?: "Thing $id",
            creator = creatorOf(o),
            license = o.str("license"),
            publicUrl = o.str("public_url")?.takeIf { it.startsWith("https://") },
            description = o.str("description")?.take(4000),
            thumbnailUrl = imageOf(o),
        )
    }

    fun parseFiles(text: String): List<ThingFile> {
        val root = parse(text)
        val arr = root as? JsonArray ?: ((root as? JsonObject)?.get("files") as? JsonArray) ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.long("id") ?: return@mapNotNull null
            ThingFile(
                id = id,
                name = o.str("name") ?: "arquivo_$id",
                sizeBytes = o.long("size"),
                downloadUrl = (o.str("download_url") ?: o.str("direct_url"))?.takeIf { it.startsWith("https://") },
                thumbnailUrl = o.str("thumbnail")?.takeIf { it.startsWith("https://") }
                    ?: (o["default_image"] as? JsonObject)?.let { imageOf(it) },
            )
        }
    }

    fun errorMessage(code: Int): String = when (code) {
        401, 403 -> AppText.get("Token do Thingiverse inválido ou expirado. Confira em Configurações → Token do Thingiverse.")
        404 -> AppText.get("Não encontrado no Thingiverse.")
        429 -> AppText.get("Limite de pedidos do Thingiverse atingido. Aguarde alguns minutos e tente de novo.")
        in 500..599 -> AppText.get("O Thingiverse está com problemas agora ({0}). Tente mais tarde.", code)
        else -> AppText.get("O Thingiverse respondeu com erro ({0}).", code)
    }

    private fun summary(o: JsonObject): ThingSummary? {
        val id = o.long("id") ?: return null
        return ThingSummary(
            id = id,
            name = o.str("name") ?: "Thing $id",
            creator = creatorOf(o),
            thumbnailUrl = imageOf(o),
            publicUrl = o.str("public_url")?.takeIf { it.startsWith("https://") },
            likeCount = o.int("like_count") ?: o.str("like_count")?.toIntOrNull(),
        )
    }

    private fun creatorOf(o: JsonObject): String? {
        val c = o["creator"]
        return when (c) {
            is JsonObject -> c.str("name") ?: c.str("first_name")
            is JsonPrimitive -> c.contentOrNull
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    private fun imageOf(o: JsonObject): String? =
        listOf("thumbnail", "preview_image", "url").firstNotNullOfOrNull { k -> o.str(k)?.takeIf { it.startsWith("https://") } }

    private fun parse(text: String): JsonElement = try {
        json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw ThingiverseException(AppText.get("Resposta inesperada do Thingiverse."))
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.long(key: String): Long? = prim(key)?.longOrNull ?: prim(key)?.contentOrNull?.toLongOrNull()
    private fun JsonObject.int(key: String): Int? = prim(key)?.intOrNull
}

/** Cliente da API do Thingiverse com App Token (Bearer). O token só vai para api.thingiverse.com. */
class ThingiverseApi(
    private val token: String,
    private val client: OkHttpClient = defaultClient(),
    private val downloader: SafeDownloader = SafeDownloader(),
) {
    suspend fun search(term: String, page: Int): ThingSearchPage {
        val url = BASE.toHttpUrl().newBuilder()
            .addPathSegment("search").addPathSegment(term.trim().take(100))
            .addQueryParameter("type", "things")
            .addQueryParameter("per_page", "20")
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .build()
        return ThingiverseJson.parseSearch(get(url.toString()))
    }

    /**
     * Feeds: /popular e /newest devolvem lista; "Mais curtidos" usa a busca com ordenação por curtidas.
     * (Endpoints da API v1 do Thingiverse; formato tratado de forma defensiva.)
     */
    suspend fun feed(kind: ThingFeed, page: Int): ThingSearchPage {
        val p = page.coerceAtLeast(1).toString()
        val url = when (kind) {
            ThingFeed.POPULAR -> BASE.toHttpUrl().newBuilder().addPathSegment("popular")
            ThingFeed.NEWEST -> BASE.toHttpUrl().newBuilder().addPathSegment("newest")
            ThingFeed.LIKED -> BASE.toHttpUrl().newBuilder().addPathSegment("search").addPathSegment("")
                .addQueryParameter("type", "things").addQueryParameter("sort", "likes")
        }.addQueryParameter("per_page", "20").addQueryParameter("page", p).build()
        return ThingiverseJson.parseSearch(get(url.toString()))
    }

    suspend fun thing(id: Long): ThingDetail = ThingiverseJson.parseThing(get("$BASE/things/$id"))

    suspend fun files(id: Long): List<ThingFile> = ThingiverseJson.parseFiles(get("$BASE/things/$id/files"))

    suspend fun download(file: ThingFile, dest: File): File {
        val url = file.downloadUrl ?: throw ThingiverseException(AppText.get("Este arquivo não tem link de download."))
        return try {
            downloader.download(
                url = url,
                dest = dest,
                maxBytes = CatalogRules.MAX_DOWNLOAD_BYTES,
                sensitiveHeaders = if (CatalogRules.hostOf(url) == API_HOST) mapOf("Authorization" to "Bearer $token") else emptyMap(),
            ).file
        } catch (e: DownloadException) {
            throw ThingiverseException(e.httpStatus?.let { ThingiverseJson.errorMessage(it) } ?: (e.message ?: AppText.get("Falha no download.")), e.httpStatus)
        }
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "application/json").get().build()
        val resp = try { client.newCall(req).await() } catch (e: IOException) {
            throw ThingiverseException(AppText.get("Sem conexão com o Thingiverse. Confira a internet."))
        }
        resp.use { r ->
            if (!r.isSuccessful) throw ThingiverseException(ThingiverseJson.errorMessage(r.code), r.code)
            r.body?.string() ?: throw ThingiverseException(AppText.get("Resposta vazia do Thingiverse."))
        }
    }

    companion object {
        const val API_HOST = "api.thingiverse.com"
        const val BASE = "https://$API_HOST"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
}
