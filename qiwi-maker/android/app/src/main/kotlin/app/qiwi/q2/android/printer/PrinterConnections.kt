package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import android.graphics.Bitmap
import app.qiwi.q2.android.catalog.readResponse
import android.graphics.BitmapFactory
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.db.endpoint
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.domain.PrinterAdapter
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.printer.moonraker.MoonrakerPrinterAdapter
import app.qiwi.q2.printer.moonraker.SimulatedPrinterAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Cria e reaproveita adaptadores por impressora salva. Impressora simulada → SimulatedPrinterAdapter
 * (DataOrigin.MOCK, nunca executa nada real). A chave de API é decifrada só aqui, fora da main thread.
 */
class PrinterConnections(
    private val printers: PrinterRepository,
    private val audit: AuditRepository,
) {
    private data class Key(
        val id: String,
        val host: String,
        val port: Int,
        val useTls: Boolean,
        val simulated: Boolean,
        val hasKey: Boolean,
    )

    private val cache = HashMap<Key, PrinterAdapter>()

    suspend fun adapterFor(p: PrinterEntity): PrinterAdapter {
        val key = Key(p.id, p.host, p.port, p.useTls, p.isSimulated, p.hasApiKey)
        synchronized(cache) { cache[key]?.let { return it } }
        val endpoint = p.endpoint()
        val adapter: PrinterAdapter = if (p.isSimulated) {
            SimulatedPrinterAdapter(endpoint)
        } else {
            val apiKey = if (p.hasApiKey) printers.apiKeyFor(p.id) else null
            withContext(Dispatchers.IO) { MoonrakerPrinterAdapter(endpoint, apiKey, httpClient = TrustedLocalHttp.clientFor(endpoint.baseUrl, MoonrakerPrinterAdapter.defaultHttpClient())).also { it.intervalProvider = PollIntervals::currentMs } }
        }
        synchronized(cache) {
            cache[key]?.let { return it }
            cache.keys.filter { it.id == p.id }.forEach { cache.remove(it) }
            cache[key] = adapter
        }
        return adapter
    }

    fun forget(printerId: String) {
        synchronized(cache) { cache.keys.filter { it.id == printerId }.forEach { cache.remove(it) } }
    }

    fun clear() {
        synchronized(cache) { cache.clear() }
    }

    /** Identidade usada em UserApproval: deve coincidir com a do adaptador. */
    fun fingerprintFor(adapter: PrinterAdapter): String =
        (adapter as? MoonrakerPrinterAdapter)?.fingerprint() ?: "endpoint:${adapter.endpoint}"

    /**
     * Confere, antes de upload/comando físico, que a máquina neste endereço é a mesma cadastrada
     * (fingerprint "moonraker:<hostname>"). Sem fingerprint salvo, aplica confiança no primeiro uso
     * (TOFU): grava o fingerprint atual e audita "TOFU_FINGERPRINT". Retorna null quando OK, ou o motivo.
     */
    suspend fun identityProblem(adapter: PrinterAdapter, p: PrinterEntity): String? {
        if (p.isSimulated) return null
        val moonraker = adapter as? MoonrakerPrinterAdapter ?: return null
        val r = moonraker.verifyIdentity(p.fingerprint)
        val current = r.getOrNull()
        if (current == null) {
            return when (val e = r.exceptionOrNull()) {
                is PrinterError.Blocked -> IDENTITY_MISMATCH
                is PrinterError.Unauthorized -> unauthorizedMessage(p)
                is PrinterError -> e.userMessage
                else -> IDENTITY_MISMATCH
            }
        }
        return when (val v = IdentityRules.compare(p.fingerprint, current)) {
            IdentityRules.Verdict.Same -> null
            is IdentityRules.Verdict.FirstUse -> {
                // Outra tela pode ter gravado antes: só aceita se o salvo agora for nulo ou igual.
                if (printers.trustOnFirstUse(p.id, v.found)) {
                    audit.record("TOFU_FINGERPRINT", p.id, AppText.get("OK"), "identidade fixada no primeiro uso: ${v.found}")
                    null
                } else {
                    val saved = printers.get(p.id)?.fingerprint
                    if (saved == null || saved == v.found) null else IDENTITY_MISMATCH
                }
            }
            is IdentityRules.Verdict.Mismatch -> IDENTITY_MISMATCH
            IdentityRules.Verdict.Unknown -> IDENTITY_MISMATCH
        }
    }

    /** Mensagem de 401/403 considerando se há chave salva. */
    fun unauthorizedMessage(p: PrinterEntity): String =
        if (p.hasApiKey) KEY_REJECTED_SAVED else PrinterError.Unauthorized().userMessage

    /** Mensagem amigável para falhas de leitura/comando desta impressora. */
    fun messageFor(t: Throwable, p: PrinterEntity): String = when (t) {
        is PrinterError.Unauthorized -> unauthorizedMessage(p)
        is PrinterError -> t.userMessage
        else -> t.message ?: AppText.get("Erro desconhecido.")
    }

    /** Adaptador avulso para "Testar conexão" antes de salvar. */
    fun transientAdapter(endpoint: Endpoint, apiKey: String?): PrinterAdapter =
        MoonrakerPrinterAdapter(endpoint, apiKey?.trim()?.takeIf { it.isNotEmpty() }, httpClient = TrustedLocalHttp.clientFor(endpoint.baseUrl, MoonrakerPrinterAdapter.defaultHttpClient()))

    /** Último erro do adaptador Moonraker (ex.: chave recusada); null para simulador/sem erro. */
    fun lastErrorOf(adapter: PrinterAdapter): PrinterError? = (adapter as? MoonrakerPrinterAdapter)?.lastError

    companion object {
        val IDENTITY_MISMATCH: String get() = AppText.get("A impressora neste endereço não é a mesma cadastrada. Teste a conexão novamente.")
        val KEY_REJECTED_SAVED: String get() = AppText.get("A impressora recusou a chave de API salva.")
    }
}

/** Baixa um snapshot JPEG/PNG com transporte LAN restrito e limites de memória. */
object CameraSnapshotFetcher {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_DIMENSION_PX = 1920

    suspend fun fetch(url: String, apiKey: String?): Bitmap = withContext(Dispatchers.IO) {
        try {
            val client = TrustedLocalHttp.clientFor(url, snapshotClient)
            val request = okhttp3.Request.Builder().url(url).get()
            apiKey?.let { request.header("X-Api-Key", it) }
            client.newCall(request.build()).readResponse { response ->
                if (response.code != 200) throw CameraHttpException(response.code)
                val body = response.body ?: throw CameraFormatException(AppText.get("imagem inválida (não é JPEG/PNG)"))
                if (body.contentLength() > MAX_BYTES) throw CameraTooLargeException(AppText.get("imagem maior que 8 MB"))
                val bytes = body.byteStream().use { readBounded(it, MAX_BYTES) }
                decodeSampled(bytes)
            }
        } catch (e: OutOfMemoryError) {
            throw CameraTooLargeException(AppText.get("imagem grande demais para a memória do aparelho"))
        }
    }

    private val snapshotClient by lazy {
        okhttp3.OkHttpClient.Builder().connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
    }

    /** Lê no máximo [max] bytes em blocos; acima disso falha (nunca aloca sem limite). */
    fun readBounded(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val buf = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            total += r
            if (total > max) throw IOException(AppText.get("imagem maior que {0} MB", max / (1024 * 1024)))
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    /** Lê até [max] bytes e PARA (sem erro) — para o começo de uma página HTML. */
    fun readBoundedLenient(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val buf = ByteArray(32 * 1024)
        while (out.size() < max) {
            val r = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (r < 0) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    /** Potência de 2 para que o maior lado fique ≤ [maxDim]. */
    fun sampleSizeFor(width: Int, height: Int, maxDim: Int = MAX_DIMENSION_PX): Int {
        var sample = 1
        val largest = maxOf(width, height)
        while (largest / sample > maxDim) sample *= 2
        return sample
    }

    /** Decodifica com amostragem para o maior lado ficar ≤ [maxDim] (evita estourar memória). */
    fun decodeSampled(bytes: ByteArray, maxDim: Int = MAX_DIMENSION_PX): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw CameraFormatException(AppText.get("imagem inválida (não é JPEG/PNG)"))
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDim) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw CameraFormatException(AppText.get("imagem inválida (não é JPEG/PNG)"))
    }
}

/** Polling adaptativo: 1,5 s com a tela da impressora visível, 10 s nas outras telas (em 2º plano a coleta para). */
object PollIntervals {
    const val DEVICE_SCREEN_MS = 1_500L
    const val OTHER_SCREENS_MS = 10_000L
    private val visible = java.util.concurrent.atomic.AtomicInteger(0)

    fun enterDeviceScreen() { visible.incrementAndGet() }
    fun leaveDeviceScreen() { visible.updateAndGet { (it - 1).coerceAtLeast(0) } }
    fun currentMs(): Long = if (visible.get() > 0) DEVICE_SCREEN_MS else OTHER_SCREENS_MS
}
