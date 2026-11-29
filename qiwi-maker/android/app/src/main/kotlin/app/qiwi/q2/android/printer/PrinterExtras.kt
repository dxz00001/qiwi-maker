package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.Endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class FileThumb(val relativePath: String, val width: Int, val height: Int)

/** Tempo e peso estimados que o fatiador gravou no arquivo da impressora (metadata do Moonraker). */
data class PrinterFileEstimate(val seconds: Double?, val grams: Double?)

data class ConsoleLine(val message: String, val time: Double?, val isResponse: Boolean)

/** Parsers puros das respostas extras do Moonraker (testados). */
object ExtrasJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** `/server/files/metadata` → tempo (`estimated_time`) e peso (`filament_weight_total`); valores inválidos viram null. */
    fun fileEstimate(text: String): PrinterFileEstimate {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return PrinterFileEstimate(null, null)
        val result = (root["result"] as? JsonObject) ?: root
        fun read(key: String): Double? =
            (result[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }
        return PrinterFileEstimate(read("estimated_time"), read("filament_weight_total"))
    }

    /** `/server/files/metadata` → miniaturas (`thumbnails[].relative_path`). */
    fun thumbnails(text: String): List<FileThumb> {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyList()
        val result = (root["result"] as? JsonObject) ?: root
        return (result["thumbnails"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val path = (o["relative_path"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            FileThumb(path, (o["width"] as? JsonPrimitive)?.intOrNull ?: 0, (o["height"] as? JsonPrimitive)?.intOrNull ?: 0)
        }
    }

    /**
     * Caminho do maior thumbnail relativo à pasta do arquivo (`a/b/x.gcode` + `.thumbs/x.png` →
     * `a/b/.thumbs/x.png`). Recusa "..", caminhos absolutos e esquemas.
     */
    fun bestThumbPath(filename: String, thumbs: List<FileThumb>): String? {
        val best = thumbs.maxByOrNull { it.width * it.height } ?: return null
        val rel = best.relativePath.trim()
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains("..") || rel.contains("://")) return null
        val dir = filename.substringBeforeLast('/', "")
        return if (dir.isEmpty()) rel else "$dir/$rel"
    }

    fun gcodeStore(text: String): List<ConsoleLine> {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyList()
        val result = (root["result"] as? JsonObject) ?: root
        return (result["gcode_store"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val msg = (o["message"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            ConsoleLine(msg.take(500), (o["time"] as? JsonPrimitive)?.doubleOrNull, (o["type"] as? JsonPrimitive)?.contentOrNull == "response")
        }
    }

    /** `/printer/objects/list` → nomes de objetos (macros: "gcode_macro LOAD_FILAMENT"). */
    fun objectList(text: String): Set<String> {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptySet()
        val result = (root["result"] as? JsonObject) ?: root
        return (result["objects"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    /** Nomes das ventoinhas controláveis (`fan_generic <nome>`), para SET_FAN_SPEED. */
    fun genericFans(objects: Set<String>): List<String> =
        objects.filter { it.startsWith("fan_generic ") }.map { it.removePrefix("fan_generic ").trim() }.filter { it.matches(Regex("[A-Za-z0-9_]{1,40}")) }

    fun encodePath(path: String): String = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
}

/**
 * Chamadas extras ao Moonraker que o adaptador de integração não expõe: miniaturas, console,
 * lista de objetos (leitura) e `gcode/script` + `emergency_stop` (comandos). Só o host da impressora,
 * só rede local (verificado por quem cria), chave de API só em header. Comandos NUNCA são repetidos.
 */
class PrinterExtrasClient(private val endpoint: Endpoint, private val apiKey: String?) {
    private val readClient = TrustedLocalHttp.clientFor(endpoint.baseUrl, OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(true).build())
    private val commandClient = TrustedLocalHttp.clientFor(endpoint.baseUrl, OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .addNetworkInterceptor { chain ->
            val r = chain.proceed(chain.request())
            if (r.header("Retry-After") != null) r.newBuilder().removeHeader("Retry-After").build() else r
        }
        .build())

    private fun req(path: String, query: Map<String, String> = emptyMap()): Request.Builder {
        val b = (endpoint.baseUrl + path).toHttpUrl().newBuilder()
        query.forEach { (k, v) -> b.addQueryParameter(k, v) }
        val r = Request.Builder().url(b.build())
        apiKey?.takeIf { it.isNotBlank() }?.let { r.header("X-Api-Key", it) }
        return r
    }

    private suspend fun readText(path: String, query: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        readClient.newCall(req(path, query).get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    /** GET somente leitura com resposta crua (diagnóstico, metadata). */
    suspend fun rawGet(path: String, query: Map<String, String> = emptyMap()): String = readText(path, query)

    /** `printer/objects/query?obj1&obj2` (somente leitura). */
    suspend fun queryObjects(names: List<String>): String = withContext(Dispatchers.IO) {
        val b = (endpoint.baseUrl + "/printer/objects/query").toHttpUrl().newBuilder()
        names.take(30).forEach { b.addQueryParameter(it, null) }
        val r = Request.Builder().url(b.build()).get().also { rb -> apiKey?.takeIf { it.isNotBlank() }?.let { rb.header("X-Api-Key", it) } }.build()
        readClient.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
    }

    suspend fun metadataThumbs(filename: String): List<FileThumb> =
        ExtrasJson.thumbnails(readText("/server/files/metadata", mapOf("filename" to filename)))

    /** GET de um arquivo da pasta gcodes com limite de bytes (miniaturas, .gcode.3mf). */
    suspend fun gcodesFile(path: String, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        val url = endpoint.baseUrl + "/server/files/gcodes/" + ExtrasJson.encodePath(path)
        val r = Request.Builder().url(url).get().also { b -> apiKey?.takeIf { it.isNotBlank() }?.let { b.header("X-Api-Key", it) } }.build()
        readClient.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("vazio")
            if (body.contentLength() > maxBytes) throw IOException(AppText.get("grande demais"))
            body.byteStream().use { CameraSnapshotFetcher.readBounded(it, maxBytes) }
        }
    }

    suspend fun console(count: Int = 60): List<ConsoleLine> =
        ExtrasJson.gcodeStore(readText("/server/gcode_store", mapOf("count" to count.coerceIn(1, 200).toString())))

    suspend fun objects(): Set<String> = ExtrasJson.objectList(readText("/printer/objects/list"))

    /** Comando G-code único (já validado). Uma tentativa; o erro do Klipper volta como mensagem. */
    suspend fun gcodeScript(script: String): Result<Unit> = command("/printer/gcode/script", mapOf("script" to script))

    /** Parada de emergência: sempre disponível (reduz risco). */
    suspend fun emergencyStop(): Result<Unit> = command("/printer/emergency_stop", emptyMap())

    /**
     * Liga/desliga a gravação de time-lapse (componente `timelapse` do Moonraker, o mesmo da aba
     * Timelapse do Fluidd da Q2). Só muda essa preferência; não move nem aquece nada.
     */
    suspend fun setTimelapse(enabled: Boolean): Result<Unit> =
        command("/machine/timelapse/settings", mapOf("enabled" to enabled.toString()))

    private suspend fun command(path: String, query: Map<String, String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            commandClient.newCall(req(path, query).post(ByteArray(0).toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
                if (!r.isSuccessful) {
                    val msg = r.body?.string()?.let { b -> Regex("\"message\"\\s*:\\s*\"([^\"]{1,300})\"").find(b)?.groupValues?.get(1) }
                    throw IOException(KlipperText.translate(msg) ?: AppText.get("A impressora respondeu {0}.", r.code))
                }
            }
        }
    }
}
