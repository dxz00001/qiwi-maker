package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import app.qiwi.q2.android.printer.NetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DownloadException(message: String, val httpStatus: Int? = null) : IOException(message)

/** Arquivo baixado + nome sugerido pelo Content-Disposition da resposta FINAL (após redirects). */
data class DownloadResult(val file: File, val contentDispositionName: String?, val finalUrl: String, val contentType: String? = null, val bytes: Long = 0L)

/**
 * Download HTTPS com limite de tamanho e redirecionamentos seguidos à mão: cabeçalhos sensíveis
 * (Cookie da sessão do site, Authorization) vão SÓ para o host original e nunca são gravados.
 */
class SafeDownloader(
    private val client: OkHttpClient = defaultClient(),
    private val maxRedirects: Int = 5,
) {
    /**
     * @param sensitiveHeaders enviados apenas enquanto o host for o da [url] original.
     * @param plainHeaders enviados sempre (ex.: User-Agent).
     */
    suspend fun download(
        url: String,
        dest: File,
        maxBytes: Long,
        plainHeaders: Map<String, String> = emptyMap(),
        sensitiveHeaders: Map<String, String> = emptyMap(),
        /** (bytes baixados, total declarado ou null); chamado ~a cada 100 ms. Cancelar a coroutine interrompe o download. */
        onProgress: ((Long, Long?) -> Unit)? = null,
    ): DownloadResult = withContext(Dispatchers.IO) {
        if (!CatalogRules.isAllowedDownloadUrl(url)) throw DownloadException(REFUSED_URL)
        var current = url
        var hops = 0
        while (true) {
            val b = Request.Builder().url(current).get()
            plainHeaders.forEach { (k, v) -> b.header(k, v) }
            if (CatalogRules.sameHost(url, current)) sensitiveHeaders.forEach { (k, v) -> if (v.isNotEmpty()) b.header(k, v) }
            val resp = try { client.newCall(b.build()).await() } catch (e: IOException) {
                throw DownloadException(AppText.get("Falha de rede ao baixar: {0}", e.message ?: AppText.get("sem resposta")))
            }
            resp.use { r ->
                if (r.isRedirect) {
                    val loc = r.header("Location") ?: throw DownloadException(AppText.get("Redirecionamento sem destino."))
                    // Resolve contra a URL da requisição que realmente respondeu (OkHttp).
                    val next = r.request.url.resolve(loc)?.toString() ?: throw DownloadException(AppText.get("Redirecionamento inválido."))
                    if (!CatalogRules.isAllowedDownloadUrl(next)) {
                        throw DownloadException(AppText.get("O site redirecionou para um link inseguro (não https ou rede local)."))
                    }
                    hops++
                    if (hops > maxRedirects) throw DownloadException(AppText.get("Redirecionamentos demais."))
                    current = next
                    return@use
                }
                if (!r.isSuccessful) throw DownloadException(AppText.get("O servidor respondeu {0}.", r.code), r.code)
                val declared = r.body?.contentLength() ?: -1L
                if (declared > maxBytes) throw DownloadException(AppText.get("Arquivo maior que {0} MB.", maxBytes / (1024 * 1024)))
                val tmp = File(dest.parentFile, dest.name + ".part")
                try {
                    val body = r.body ?: throw DownloadException(AppText.get("Resposta vazia."))
                    body.byteStream().use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var total = 0L
                            var lastReport = 0L
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (onProgress != null) {
                                    val t = System.nanoTime()
                                    if (t - lastReport > 100_000_000L) { lastReport = t; onProgress(total, declared.takeIf { it > 0 }) }
                                }
                                if (total > maxBytes) throw DownloadException(AppText.get("Arquivo maior que {0} MB.", maxBytes / (1024 * 1024)))
                                out.write(buf, 0, n)
                            }
                            if (total == 0L) throw DownloadException(AppText.get("Arquivo vazio."))
                        }
                    }
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) throw DownloadException(AppText.get("Não foi possível salvar o arquivo."))
                } catch (e: Throwable) {
                    tmp.delete()
                    throw e
                }
                val cdName = CatalogRules.fileNameFromContentDisposition(r.header("Content-Disposition"))
                onProgress?.invoke(dest.length(), dest.length())
                return@withContext DownloadResult(dest, cdName, r.request.url.toString(), r.header("Content-Type"), dest.length())
            }
        }
        @Suppress("UNREACHABLE_CODE")
        DownloadResult(dest, null, current)
    }

    companion object {
        val REFUSED_URL: String get() = AppText.get("Só downloads https de endereços públicos são aceitos.")

        /** Recusa no nível da conexão qualquer requisição a http ou à LAN/loopback (inclui retries internos). */
        fun guardInterceptor(): Interceptor = Interceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || NetworkPolicy.isLanOrLoopback(url.host)) throw DownloadException(REFUSED_URL)
            chain.proceed(chain.request())
        }

        /** Reject private DNS answers before a direct connection can leave the process. */
        fun publicDns(delegate: Dns = Dns.SYSTEM): Dns = PublicDownloadDns(delegate)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .dns(publicDns())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addNetworkInterceptor(guardInterceptor())
            .build()
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

/** Keep cancellation wired through body consumption, not only until the response headers arrive. */
internal suspend fun <T> Call.readResponse(block: (Response) -> T): T = kotlinx.coroutines.coroutineScope {
    val call = this@readResponse
    val cancellation = launch(kotlinx.coroutines.Dispatchers.Unconfined, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        try { kotlinx.coroutines.awaitCancellation() } finally { call.cancel() }
    }
    try { call.await().use(block) }
    catch (e: Exception) { coroutineContext.ensureActive(); throw e }
    finally { cancellation.cancel() }
}
