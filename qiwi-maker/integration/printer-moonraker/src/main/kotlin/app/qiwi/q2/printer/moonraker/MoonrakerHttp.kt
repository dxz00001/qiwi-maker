package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.model.Endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Resposta HTTP já lida, com latência medida. */
internal data class HttpResult(val code: Int, val body: String, val latencyMillis: Long) {
    val ok get() = code in 200..299
    fun json(): JsonElement? = runCatching { MoonrakerHttp.json.parseToJsonElement(body) }.getOrNull()
    /** Conteúdo de `result` (envelope padrão do Moonraker) ou o corpo inteiro. */
    fun result(): JsonElement? = json()?.let { (it as? JsonObject)?.get("result") ?: it }
    /**
     * Motivo do erro. O Moonraker da QIDI (Tornado) põe em `message` só a frase padrão do HTTP
     * ("Forbidden", "Internal Server Error") e o motivo real no `traceback`
     * ("HTTPError: HTTP 403: Forbidden (File is loaded, upload not permitted)"); o detalhe vence.
     */
    fun errorMessage(): String? {
        val e = (json() as? JsonObject)?.get("error")
        val obj = e as? JsonObject
        val msg = (obj?.get("message") as? JsonPrimitive)?.contentOrNull ?: (e as? JsonPrimitive)?.contentOrNull
        val detail = (obj?.get("traceback") as? JsonPrimitive)?.contentOrNull?.let { tb ->
            TRACE_DETAIL.findAll(tb).lastOrNull()?.groupValues?.get(1)?.trim()
        }
        if (obj == null && msg == null) {
            if (body.isBlank()) return null
            // Proxy/nginx devolve HTML: tira as tags para não exibir marcação.
            return body.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(200).ifBlank { null }
        }
        return when {
            detail != null && (msg == null || msg in GENERIC_REASONS || detail.length > msg.length) -> detail
            else -> msg ?: detail
        }?.take(300)
    }

    private companion object {
        val TRACE_DETAIL = Regex("""HTTP \d{3}: [^(\n]*\((.+)\)\s*$""", RegexOption.MULTILINE)
        val GENERIC_REASONS = setOf(
            "Bad Request", "Unauthorized", "Forbidden", "Not Found", "Method Not Allowed", "Conflict",
            "Request Entity Too Large", "Payload Too Large", "Unprocessable Entity", "Internal Server Error",
            "Service Unavailable", "Bad Gateway", "Gateway Timeout",
        )
    }
}

/**
 * Transporte HTTP mínimo para Moonraker. A chave de API só vai em header (nunca em URL ou log).
 */
internal class MoonrakerHttp(
    private val endpoint: Endpoint,
    private val apiKey: String?,
    client: OkHttpClient,
    private val clock: () -> Long,
    /**
     * Espera pela resposta de um COMANDO. O `start` da Q2 copia o arquivo para `.cache`/`.temp` antes de
     * responder (vários segundos em arquivos grandes), então o limite de leitura dos comandos é longo.
     * Estourar = resultado desconhecido (nunca repetido), não falha.
     */
    commandReadTimeoutMs: Long = COMMAND_READ_TIMEOUT_MS,
) {
    /** Leituras idempotentes: podem repetir em conexão reaproveitada que caiu. */
    private val readClient: OkHttpClient = client.newBuilder().retryOnConnectionFailure(true).build()

    /**
     * Comandos (upload/start/pause/cancel): conexão nova a cada chamada e NUNCA repetidos
     * automaticamente — repetir um start poderia iniciar duas impressões (Plano §25).
     */
    private val commandClient: OkHttpClient = client.newBuilder()
        .retryOnConnectionFailure(false)
        .readTimeout(commandReadTimeoutMs, TimeUnit.MILLISECONDS)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        // O OkHttp repete sozinho um 503 com "Retry-After: 0" mesmo sem retryOnConnectionFailure.
        // Removendo o cabeçalho, um comando físico nunca é reenviado automaticamente.
        .addNetworkInterceptor { chain ->
            val r = chain.proceed(chain.request())
            if (r.header("Retry-After") != null) r.newBuilder().removeHeader("Retry-After").build() else r
        }
        .build()

    fun url(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val b = (endpoint.baseUrl + path).toHttpUrl().newBuilder()
        query.forEach { (k, v) -> b.addQueryParameter(k, v) }
        return b.build()
    }

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): HttpResult =
        execute(Request.Builder().url(url(path, query)).get(), readClient)

    /** POST somente de leitura (ex.: `printer/objects/query`). */
    suspend fun queryJson(path: String, body: JsonElement, query: Map<String, String> = emptyMap()): HttpResult =
        execute(Request.Builder().url(url(path, query)).post(body.toString().toRequestBody(JSON_TYPE)), readClient)

    /** POST com efeito na máquina: nunca repetido automaticamente. */
    suspend fun command(path: String, body: RequestBody, query: Map<String, String> = emptyMap()): HttpResult =
        execute(Request.Builder().url(url(path, query)).post(body), commandClient)

    /**
     * Rede SEMPRE em Dispatchers.IO: no Android, ler o corpo da resposta na thread principal
     * lança NetworkOnMainThreadException (os ViewModels chamam a partir de Dispatchers.Main).
     */
    private suspend fun execute(builder: Request.Builder, client: OkHttpClient): HttpResult = withContext(Dispatchers.IO) {
        apiKey?.takeIf { it.isNotBlank() }?.let { builder.header("X-Api-Key", it) }
        builder.header("Accept", "application/json")
        val call = client.newCall(builder.build())
        val start = clock()
        val response = try { call.await() } catch (e: IOException) { throw PrinterError.Unreachable(e) }
        response.use { r ->
            val body = try { r.body?.string().orEmpty() } catch (e: IOException) { throw PrinterError.Unreachable(e) }
            HttpResult(r.code, body, clock() - start)
        }
    }

    companion object {
        const val COMMAND_READ_TIMEOUT_MS = 90_000L
        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
