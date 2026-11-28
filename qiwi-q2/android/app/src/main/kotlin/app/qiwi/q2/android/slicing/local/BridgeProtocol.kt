package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.security.MessageDigest

/** Mensagens que a página `slicer-local/qiwi-slice.html` devolve pelo MessagePort. */
sealed class BridgeEvent {
    /** A página está viva (qiwi-boot.js recebeu o porto); [module] = loading|loaded|failed. */
    data class Boot(val module: String, val userAgent: String?) : BridgeEvent()
    /** Erro de JS ou aviso repassado pela página (vai para o logcat). */
    data class Log(val level: String, val message: String) : BridgeEvent()
    /** Batimento a cada ~5 s durante um trabalho. */
    data class Heartbeat(val jobId: String, val stage: String) : BridgeEvent()
    data class Ready(val engine: String, val version: String?) : BridgeEvent()
    data class Progress(val jobId: String, val percent: Int, val stage: String) : BridgeEvent()
    data class Chunk(val jobId: String, val seq: Int, val data: String) : BridgeEvent()
    data class Done(val jobId: String, val stats: SliceStats, val warnings: List<String>) : BridgeEvent()
    data class Error(val jobId: String?, val code: String, val message: String) : BridgeEvent()
    data class Cancelled(val jobId: String) : BridgeEvent()
}

data class SliceStats(
    val timeSec: Long?,
    val filamentMm: Double?,
    val layers: Int,
    val bytes: Long,
    val lines: Long,
)

/** Protocolo JSON da ponte (mesmo contrato descrito no topo de qiwi-slice.js). Puro e testável. */
object BridgeProtocol {
    const val PORT_HANDSHAKE = "qiwi-port"
    /** Origem virtual servida pelo app (domínio reservado do Android para assets locais). */
    const val ORIGIN = "https://appassets.androidplatform.net"
    const val PAGE_URL = "$ORIGIN/qiwi-slice.html"
    const val JOB_PREFIX = "/job/"

    fun jobInputPath(token: String) = "$JOB_PREFIX$token/model.stl"

    fun sliceMessage(jobId: String, token: String, settingsJson: String, maxGcodeBytes: Long): String {
        // settingsJson já é JSON válido (Q2LocalProfile.settingsJson); relido para validar e embutir como objeto.
        val settings = MiniJson.parse(settingsJson)
        return MiniJson.write(linkedMapOf(
            "type" to "slice",
            "jobId" to jobId,
            "input" to jobInputPath(token),
            "settings" to settings,
            "maxGcodeBytes" to maxGcodeBytes,
        ))
    }

    fun cancelMessage(jobId: String): String = MiniJson.write(linkedMapOf("type" to "cancel", "jobId" to jobId))

    /** null para mensagem desconhecida/malformada (ignorada pelo host). */
    fun parse(raw: String): BridgeEvent? {
        val m = runCatching { MiniJson.parse(raw) }.getOrNull() as? Map<*, *> ?: return null
        val jobId = m["jobId"] as? String
        return when (m["type"]) {
            "boot" -> BridgeEvent.Boot((m["module"] as? String ?: "?").take(20), (m["ua"] as? String)?.take(200))
            "log" -> BridgeEvent.Log((m["level"] as? String ?: "info").take(10), (m["message"] as? String ?: "").take(500))
            "heartbeat" -> BridgeEvent.Heartbeat(jobId ?: return null, (m["stage"] as? String).orEmpty().take(80))
            "ready" -> BridgeEvent.Ready(m["engine"] as? String ?: "?", m["version"] as? String)
            "progress" -> BridgeEvent.Progress(jobId ?: return null, ((m["percent"] as? Double) ?: 0.0).toInt().coerceIn(0, 99), (m["stage"] as? String).orEmpty().take(80))
            "chunk" -> BridgeEvent.Chunk(jobId ?: return null, (m["seq"] as? Double)?.toInt() ?: return null, m["data"] as? String ?: return null)
            "done" -> {
                val s = m["stats"] as? Map<*, *> ?: return null
                BridgeEvent.Done(jobId ?: return null, SliceStats(
                    timeSec = (s["timeSec"] as? Double)?.toLong(),
                    filamentMm = s["filamentMm"] as? Double,
                    layers = (s["layers"] as? Double)?.toInt() ?: 0,
                    bytes = (s["bytes"] as? Double)?.toLong() ?: 0,
                    lines = (s["lines"] as? Double)?.toLong() ?: 0,
                ), (m["warnings"] as? List<*>).orEmpty().filterIsInstance<String>().map { it.take(200) })
            }
            "error" -> BridgeEvent.Error(jobId, (m["code"] as? String ?: "error").take(40), (m["message"] as? String ?: AppText.get("erro")).take(500))
            "cancelled" -> BridgeEvent.Cancelled(jobId ?: return null)
            else -> null
        }
    }

    /** Mensagem amigável para os códigos de erro da ponte. */
    fun userMessage(e: BridgeEvent.Error): String = when (e.code) {
        "too_big" -> AppText.get("O modelo não cabe na mesa da Q2: {0}.", e.message)
        "too_large" -> AppText.get("O G-code ficou maior que o limite do celular. Use o servidor ou o QIDI Studio.")
        "empty_model" -> AppText.get("O modelo está vazio ou é plano.")
        "no_layers" -> AppText.get("O fatiador não gerou nenhuma camada.")
        "busy" -> AppText.get("O fatiador do celular já está ocupado.")
        "boot_failed" -> AppText.get("O WebView não carregou o fatiador do celular: {0}.", e.message)
        "renderer_gone" -> AppText.get("O WebView do sistema parou durante o fatiamento: {0}.", e.message)
        "page_failed" -> AppText.get("O WebView não abriu a página do fatiador: {0}.", e.message)
        else -> AppText.get("Falha no fatiador do celular: {0}", e.message)
    }
}

/**
 * Recebe os pedaços de G-code em ordem e grava num arquivo temporário, calculando o SHA-256.
 * Rejeita pedaço fora de ordem ou além do limite (não confia na página).
 */
class GcodeSink(val file: File, private val maxBytes: Long) : AutoCloseable {
    private val md = MessageDigest.getInstance("SHA-256")
    private val out = BufferedWriter(OutputStreamWriter(DigestOutput(file.outputStream(), md), Charsets.UTF_8), 1 shl 16)
    private var nextSeq = 0
    var chars = 0L; private set

    fun append(seq: Int, data: String) {
        if (seq != nextSeq) throw IllegalStateException(AppText.get("pedaço de G-code fora de ordem ({0}, esperado {1})", seq, nextSeq))
        nextSeq++
        chars += data.length
        if (chars > maxBytes) throw IllegalStateException(AppText.get("G-code maior que o limite"))
        out.write(data)
    }

    /** Fecha e devolve o SHA-256 (hex) do arquivo. */
    fun finish(): String {
        out.flush(); out.close()
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    override fun close() { runCatching { out.close() } }

    private class DigestOutput(private val inner: java.io.OutputStream, private val md: MessageDigest) : java.io.OutputStream() {
        override fun write(b: Int) { md.update(b.toByte()); inner.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { md.update(b, off, len); inner.write(b, off, len) }
        override fun flush() = inner.flush()
        override fun close() = inner.close()
    }
}

/** O que a origem virtual serve: só arquivos do bundle e o modelo do trabalho atual. */
object AssetRoutes {
    sealed class Route {
        data class Asset(val assetPath: String, val mime: String) : Route()
        data class JobModel(val token: String) : Route()
        data object Denied : Route()
    }

    private val MIME = mapOf(
        "html" to "text/html", "js" to "application/javascript", "wasm" to "application/wasm",
        "txt" to "text/plain", "json" to "application/json",
    )
    private val SAFE_SEGMENT = Regex("^[A-Za-z0-9._-]{1,80}$")
    private val TOKEN = Regex("^[a-f0-9]{32}$")

    /** [host]/[path] da requisição → rota. Qualquer outra origem (internet incluída) é negada. */
    fun resolve(scheme: String?, host: String?, path: String?, assetDir: String = LocalSlicerRequirements.ASSET_DIR): Route {
        if (scheme != "https" || host != "appassets.androidplatform.net" || path == null) return Route.Denied
        val segs = path.split('/').filter { it.isNotEmpty() }
        if (segs.isEmpty() || segs.size > 4 || segs.any { !SAFE_SEGMENT.matches(it) || it == "." || it == ".." }) return Route.Denied
        if (segs[0] == "job") {
            return if (segs.size == 3 && TOKEN.matches(segs[1]) && segs[2] == "model.stl") Route.JobModel(segs[1]) else Route.Denied
        }
        val mime = MIME[segs.last().substringAfterLast('.', "").lowercase()] ?: return Route.Denied
        return Route.Asset("$assetDir/" + segs.joinToString("/"), mime)
    }

    fun newToken(random: java.security.SecureRandom = java.security.SecureRandom()): String =
        ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
}

/** Últimas linhas de diagnóstico (eventos da ponte e console do WebView), para mensagens de falha. */
class BridgeTrail(private val capacity: Int = 30) {
    private val lines = ArrayDeque<String>()

    @Synchronized fun add(line: String) {
        if (lines.size == capacity) lines.removeFirst()
        lines.addLast(line.take(300))
    }

    @Synchronized fun last(n: Int): List<String> = lines.toList().takeLast(n)

    companion object {
        /** Resumo de uma linha por evento (o G-code em si não vai para o log). */
        fun describe(ev: BridgeEvent): String = when (ev) {
            is BridgeEvent.Boot -> "boot module=${ev.module}"
            is BridgeEvent.Log -> "js ${ev.level}: ${ev.message}"
            is BridgeEvent.Heartbeat -> "heartbeat ${ev.stage}"
            is BridgeEvent.Ready -> "ready ${ev.engine} ${ev.version}"
            is BridgeEvent.Progress -> "progress ${ev.percent}% ${ev.stage}"
            is BridgeEvent.Chunk -> "chunk #${ev.seq} ${ev.data.length} chars"
            is BridgeEvent.Done -> "done ${ev.stats}"
            is BridgeEvent.Error -> "error ${ev.code}: ${ev.message}"
            is BridgeEvent.Cancelled -> "cancelled"
        }

        fun isError(ev: BridgeEvent) = ev is BridgeEvent.Error || (ev is BridgeEvent.Log && ev.level == "error")
    }
}

/** Prazos do motor local: falhar rápido em vez de travar. */
data class SliceDeadlines(
    /** Página + ponte até o "ready" (inclui carregar ~6 MB de JS). */
    val readyMs: Long = 30_000,
    /** Sem nenhum evento da ponte (progresso, batimento, pedaço) por este tempo = travou. */
    val silenceMs: Long = 120_000,
    /** Teto total do trabalho. */
    val totalMs: Long = 20 * 60_000L,
    /** Reenvio do handshake do MessagePort enquanto a página não responde "boot". */
    val handshakeRetryMs: Long = 2_000,
)
