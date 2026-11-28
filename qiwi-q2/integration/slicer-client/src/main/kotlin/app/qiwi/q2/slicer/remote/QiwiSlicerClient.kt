package app.qiwi.q2.slicer.remote

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Falha do servidor de fatiamento com mensagem pt-BR. */
class SlicerException(val code: String, message: String, val httpStatus: Int? = null, cause: Throwable? = null) : Exception(message, cause)

/**
 * Cliente do servidor pessoal QIWI de fatiamento (contrato /v1). O token Bearer vai só no header.
 * Toda rede roda em Dispatchers.IO. O servidor nunca fala com a impressora.
 */
class QiwiSlicerClient(
    baseUrl: String,
    private val token: String?,
    httpClient: OkHttpClient = defaultClient(),
) {
    val base: HttpUrl = normalizeBaseUrl(baseUrl)
    private val http = httpClient
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    suspend fun health(): Unit = request(Request.Builder().url(url("/healthz")).get(), auth = false) { }

    /** Troca o código curto de pareamento (mostrado pelo servidor) pelo token de longo prazo. */
    suspend fun exchangePairingCode(code: String): String {
        val clean = code.trim()
        if (clean.isEmpty()) throw SlicerException("PAIRING_EMPTY", AppText.get("Informe o código de pareamento mostrado no servidor."))
        val req = Request.Builder().url(url("/v1/pairing/exchange"))
            .header("Authorization", "Bearer $clean")
            .post(ByteArray(0).toRequestBody(null))
        return request(req, auth = false) { json.decodeFromString(PairingExchangeDto.serializer(), it).token }
    }

    suspend fun capabilities(): CapabilitiesDto =
        request(Request.Builder().url(url("/v1/capabilities")).get()) { json.decodeFromString(CapabilitiesDto.serializer(), it) }

    suspend fun createSlice(model: File, fileName: String, manifest: SliceManifestDto): SliceStatusDto {
        require(manifest.consent) { AppText.get("consentimento obrigatório") }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("manifest", json.encodeToString(SliceManifestDto.serializer(), manifest))
            .addFormDataPart("file", safeName(fileName), model.asRequestBody("application/octet-stream".toMediaType()))
            .build()
        return request(Request.Builder().url(url("/v1/slices")).post(body)) { json.decodeFromString(SliceStatusDto.serializer(), it) }
    }

    suspend fun status(id: String): SliceStatusDto =
        request(Request.Builder().url(url("/v1/slices/${checkId(id)}")).get()) { json.decodeFromString(SliceStatusDto.serializer(), it) }

    suspend fun cancel(id: String): SliceStatusDto =
        request(Request.Builder().url(url("/v1/slices/${checkId(id)}")).delete()) { json.decodeFromString(SliceStatusDto.serializer(), it) }

    /**
     * Baixa o G-code do artefato para [dest] e confere o SHA-256 contra o status E o header
     * X-Content-SHA256. Em divergência apaga o arquivo e falha.
     */
    suspend fun downloadArtifact(artifact: ArtifactDto, dest: File, maxBytes: Long = MAX_GCODE_BYTES): File = withContext(Dispatchers.IO) {
        val target = resolveSameOrigin(artifact.url)
        val call = http.newCall(authed(Request.Builder().url(target).get()).build())
        val resp = try { call.await() } catch (e: IOException) { throw unreachable(e) }
        resp.use { r ->
            if (!r.isSuccessful) throw errorFrom(r.code, r.body?.string().orEmpty())
            val headerSha = r.header("X-Content-SHA256")?.lowercase()
            val md = MessageDigest.getInstance("SHA-256")
            val tmp = File(dest.parentFile, dest.name + ".part")
            try {
                r.body!!.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            total += n
                            if (total > maxBytes) throw SlicerException("ARTIFACT_TOO_LARGE", "O G-code recebido excede ${maxBytes / (1024 * 1024)} MB; recusado.")
                            md.update(buf, 0, n); out.write(buf, 0, n)
                        }
                    }
                }
            } catch (e: IOException) { tmp.delete(); throw unreachable(e) } catch (e: SlicerException) { tmp.delete(); throw e }
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            if (sha != artifact.sha256.lowercase() || (headerSha != null && headerSha != sha)) {
                tmp.delete()
                throw SlicerException("ARTIFACT_HASH_MISMATCH", AppText.get("O G-code recebido não confere (hash diferente). Fatie novamente."))
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) { tmp.delete(); throw SlicerException("IO", AppText.get("Não foi possível salvar o G-code.")) }
            dest
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun url(path: String): HttpUrl = base.newBuilder().encodedPath(base.encodedPath.trimEnd('/') + path).build()

    /** URLs de artefato podem vir relativas; nunca seguir para outro host (o token iria junto). */
    internal fun resolveSameOrigin(raw: String): HttpUrl {
        val resolved = base.resolve(raw) ?: throw SlicerException("BAD_URL", AppText.get("URL de artefato inválida."))
        if (resolved.host != base.host || resolved.port != base.port || resolved.scheme != base.scheme) {
            throw SlicerException("BAD_URL", AppText.get("O servidor indicou um artefato em outro endereço; recusado por segurança."))
        }
        return resolved
    }

    private fun authed(b: Request.Builder): Request.Builder {
        token?.takeIf { it.isNotBlank() }?.let { b.header("Authorization", "Bearer $it") }
        return b.header("Accept", "application/json")
    }

    private suspend fun <T> request(b: Request.Builder, auth: Boolean = true, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        val call = http.newCall((if (auth) authed(b) else b.header("Accept", "application/json")).build())
        val resp = try { call.await() } catch (e: IOException) { throw unreachable(e) }
        resp.use { r ->
            val body = try { r.body?.string().orEmpty() } catch (e: IOException) { throw unreachable(e) }
            if (!r.isSuccessful) throw errorFrom(r.code, body)
            try { parse(body) } catch (e: Exception) {
                throw SlicerException("PROTOCOL", AppText.get("Resposta inesperada do servidor de fatiamento."), r.code, e)
            }
        }
    }

    private fun errorFrom(code: Int, body: String): SlicerException {
        val err = runCatching { json.decodeFromString(ErrorResponseDto.serializer(), body).error }.getOrNull()
        val msg = when (code) {
            401 -> AppText.get("O servidor de fatiamento recusou o acesso. Pareie o app novamente.")
            404 -> err?.message?.let { AppText.get("Não encontrado: {0}", it) } ?: AppText.get("Não encontrado no servidor.")
            409 -> "Conflito: ${err?.message ?: "pedido repetido com conteúdo diferente"}."
            413 -> AppText.get("Arquivo grande demais para o servidor.")
            415, 422 -> AppText.get("Arquivo ou pedido recusado: {0}.", err?.message ?: AppText.get("formato inválido"))
            503 -> AppText.get("Servidor ocupado ou motor indisponível: {0}.", err?.message ?: AppText.get("tente novamente"))
            else -> AppText.get("Erro do servidor de fatiamento ({0}): {1}.", code, err?.message ?: AppText.get("sem detalhes"))
        }
        return SlicerException(err?.code?.ifBlank { null } ?: "HTTP_$code", msg, code)
    }

    private fun unreachable(e: IOException) =
        SlicerException("UNREACHABLE", AppText.get("Servidor de fatiamento não encontrado. Confira se o PC está ligado e na mesma rede."), null, e)

    companion object {
        /** Mesmo limite do pré-voo de G-code. */
        const val MAX_GCODE_BYTES = 512L * 1024 * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /** Aceita "192.168.0.20:8000", "http://pc.local:8000/". Rejeita credenciais e caminhos estranhos. */
        fun normalizeBaseUrl(input: String): HttpUrl {
            var s = input.trim().trimEnd('/')
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            val u = s.toHttpUrlOrNull() ?: throw SlicerException("BAD_URL", AppText.get("Endereço do servidor inválido."))
            if (u.username.isNotEmpty() || u.password.isNotEmpty()) throw SlicerException("BAD_URL", AppText.get("Não coloque usuário/senha no endereço."))
            if (u.query != null || u.fragment != null) throw SlicerException("BAD_URL", AppText.get("Endereço do servidor não deve ter parâmetros."))
            return u
        }

        private val ID = Regex("^[0-9a-fA-F-]{8,64}$")
        private fun checkId(id: String) = id.also { if (!ID.matches(it)) throw SlicerException("BAD_ID", AppText.get("Identificador de job inválido.")) }
        private fun safeName(n: String) = n.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(120).ifBlank { "modelo.stl" }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) { _, value, _ -> value.close() } }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
