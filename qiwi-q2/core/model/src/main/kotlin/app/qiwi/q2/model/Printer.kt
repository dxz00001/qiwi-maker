package app.qiwi.q2.model

import app.qiwi.q2.model.AppText

import kotlinx.serialization.Serializable

/** Endereço LAN de uma impressora. Nunca contém credenciais. */
@Serializable
data class Endpoint(val host: String, val port: Int = DEFAULT_MOONRAKER_PORT, val useTls: Boolean = false) {
    init {
        require(host.isNotBlank()) { AppText.get("host vazio") }
        require(port in 1..65535) { AppText.get("porta inválida: {0}", port) }
        require(host.none { it == '/' || it == '@' || it == '?' || it == '#' || it.isWhitespace() }) {
            AppText.get("host deve ser apenas nome/IP, sem caminho, credenciais ou query")
        }
    }

    val baseUrl: String
        get() = (if (useTls) "https://" else "http://") +
            (if (host.contains(':') && !host.startsWith("[")) "[$host]" else host) + ":" + port

    /** Base HTTP na porta 80 do mesmo host (UI web de fábrica e proxy /webcam/ na Q2 — hipótese INV-003). */
    val webUiBaseUrl: String
        get() = (if (useTls) "https://" else "http://") +
            (if (host.contains(':') && !host.startsWith("[")) "[$host]" else host)

    override fun toString(): String = "$host:$port"

    companion object {
        /** Porta do Moonraker na Q2 (moonraker.conf do fork QIDI V1.1.1; INV-001, não verificada no hardware). */
        const val DEFAULT_MOONRAKER_PORT = 7125

        /** Aceita "192.168.0.10", "192.168.0.10:7125", "http://q2.local:80". */
        fun parse(input: String, defaultPort: Int = DEFAULT_MOONRAKER_PORT): Endpoint {
            var s = input.trim()
            var tls = false
            when {
                s.startsWith("https://", ignoreCase = true) -> { tls = true; s = s.substring(8) }
                s.startsWith("http://", ignoreCase = true) -> s = s.substring(7)
            }
            s = s.trimEnd('/')
            require(s.isNotEmpty()) { AppText.get("Informe o IP ou nome da impressora.") }
            require(!s.contains('/')) { AppText.get("Informe só o IP ou nome, sem caminho.") }
            val bracket = Regex("""^\[([0-9a-fA-F:]+)](?::(\d+))?$""").matchEntire(s)
            if (bracket != null) {
                val port = bracket.groupValues[2].ifEmpty { null }?.toInt() ?: defaultPort
                return Endpoint(bracket.groupValues[1], port, tls)
            }
            val parts = s.split(':')
            return when (parts.size) {
                1 -> Endpoint(parts[0], defaultPort, tls)
                2 -> Endpoint(parts[0], parts[1].toIntOrNull() ?: throw IllegalArgumentException(AppText.get("Porta inválida.")), tls)
                else -> Endpoint(s, defaultPort, tls) // IPv6 sem colchetes
            }
        }
    }
}

/** Estado confiável da máquina (Plano §4.4 / §39.1). */
enum class PrinterState(private val labelSource: String) {
    OFFLINE("Offline"),
    CONNECTING("Conectando"),
    READY("Pronta"),
    HEATING("Aquecendo"),
    PRINTING("Imprimindo"),
    PAUSED("Pausada"),
    COMPLETED("Concluída"),
    CANCELLED("Cancelada"),
    ERROR("Erro"),
    UNKNOWN("Desconhecido"),
;
    val label: String get() = AppText.get(labelSource)
}

/** De onde veio um dado exibido. MOCK nunca pode habilitar ação física. */
enum class DataOrigin { LIVE, CACHED, MOCK }

@Serializable
data class Temperature(val current: Double, val target: Double) {
    val isHeating: Boolean get() = target > 0.0 && current < target - 2.0
}

data class PrinterSnapshot(
    val state: PrinterState,
    val klippyState: String?,
    val stateMessage: String?,
    val extruder: Temperature?,
    val bed: Temperature?,
    val chamber: Temperature?,
    /** 0.0–1.0 quando fornecido pelo firmware. */
    val progress: Double?,
    val filename: String?,
    val printDurationSec: Double?,
    val totalDurationSec: Double?,
    val currentLayer: Int?,
    val totalLayers: Int?,
    val receivedAtMillis: Long,
    val origin: DataOrigin,
    /** Ventoinhas presentes (0.0–1.0), por papel. Ausente = sensor/objeto não existe. Só leitura. */
    val fans: Map<FanRole, Double> = emptyMap(),
    /** Luz da câmara (0.0–1.0) quando o objeto existe. Só leitura. */
    val light: Double? = null,
)

enum class FanRole(private val labelSource: String) { PART("Peça"), AUXILIARY("Auxiliar"), CHAMBER("Câmara/Exaustão") ;
    val label: String get() = AppText.get(labelSource)
}

data class PrinterCapabilities(
    val klipperObjects: Set<String>,
    val moonrakerComponents: Set<String>,
    val hasFileManager: Boolean,
    val hasHistory: Boolean,
    val hasWebcamApi: Boolean,
    val hasChamberSensor: Boolean,
    /** null = desconhecido. QIDI Box só é considerado presente após prova real (P1-02). */
    val qidiBoxDetected: Boolean?,
    val authRequired: Boolean,
) {
    companion object {
        val NONE = PrinterCapabilities(emptySet(), emptySet(), false, false, false, false, null, false)
    }
}

/** Resultado de uma etapa de sondagem read-only. */
data class ProbeStep(
    val name: String,
    val method: String,
    val path: String,
    val httpStatus: Int?,
    val latencyMillis: Long?,
    val supported: Boolean,
    val note: String?,
)

data class ProbeResult(
    val endpoint: Endpoint,
    val reachable: Boolean,
    val moonrakerVersion: String?,
    val apiVersion: String?,
    val klippyState: String?,
    val klipperVersion: String?,
    val hostname: String?,
    val capabilities: PrinterCapabilities,
    val steps: List<ProbeStep>,
    val probedAtMillis: Long,
) {
    /** Impressão digital estável (não secreta) para reconhecer a máquina após troca de IP. */
    val fingerprint: String?
        get() = hostname?.let { "moonraker:$it" }
}

data class PrinterFile(val path: String, val sizeBytes: Long, val modifiedEpochSec: Double)

/** Arquivo como a Q2 o lista em `gcodes` (usado por `confirmUploaded`). */
typealias RemoteFile = PrinterFile

enum class RemoteJobStatus { COMPLETED, CANCELLED, ERROR, KLIPPY_SHUTDOWN, KLIPPY_DISCONNECT, IN_PROGRESS, INTERRUPTED, UNKNOWN }

data class PrintRecord(
    val remoteJobId: String,
    val filename: String,
    val status: RemoteJobStatus,
    val startEpochSec: Double?,
    val endEpochSec: Double?,
    val printDurationSec: Double?,
    val filamentUsedMm: Double?,
)

data class CameraEndpoint(val name: String, val streamUrl: String?, val snapshotUrl: String?, val service: String?)

data class UploadReceipt(val remotePath: String, val sha256: String, val sizeBytes: Long, val printStarted: Boolean)

@JvmInline
value class PrintJobId(val filename: String)
