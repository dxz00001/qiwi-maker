package app.qiwi.q2.android.data.repo

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.data.db.AuditEventEntity
import app.qiwi.q2.android.data.db.PrintHistoryEntity
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.model.JobState
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/** Filtros do histórico local (Eu → Histórico). */
enum class HistoryFilter(private val labelSource: String) {
    ALL("Todos"),
    SLICED("Fatiado"),
    SENT("Enviado"),
    SUCCESS("Concluído"),
    CANCELLED("Cancelado"),
    ERROR("Erro");
    val label: String get() = AppText.get(labelSource)


    fun matches(state: String): Boolean {
        val s = JobState.entries.firstOrNull { it.name == state } ?: JobState.UNKNOWN_REMOTE
        return when (this) {
            ALL -> true
            SLICED -> s == JobState.PREVIEW_READY
            SENT -> s == JobState.UPLOADED
            SUCCESS -> s == JobState.COMPLETED
            CANCELLED -> s == JobState.CANCELLED
            ERROR -> s == JobState.ERROR || s == JobState.INTERRUPTED || s == JobState.INCOMPATIBLE
        }
    }

    companion object {
        fun apply(list: List<PrintHistoryEntity>, filter: HistoryFilter): List<PrintHistoryEntity> =
            list.filter { filter.matches(it.state) }
    }
}

fun jobStateLabel(state: String): String = when (JobState.entries.firstOrNull { it.name == state }) {
    JobState.PREVIEW_READY -> AppText.get("Fatiado (não enviado)")
    JobState.UPLOADED -> AppText.get("Enviado (não iniciado)")
    JobState.UPLOADING -> AppText.get("Enviando")
    JobState.PRINTING -> AppText.get("Imprimindo")
    JobState.PAUSED -> "Pausado"
    JobState.COMPLETED -> AppText.get("Concluído")
    JobState.CANCELLED -> AppText.get("Cancelado")
    JobState.ERROR -> AppText.get("Erro")
    JobState.INTERRUPTED -> AppText.get("Interrompido")
    JobState.INCOMPATIBLE -> AppText.get("Incompatível")
    JobState.UNKNOWN_REMOTE -> AppText.get("Status desconhecido")
    null -> state
    else -> state.lowercase().replace('_', ' ')
}

class HistoryRepository(
    private val db: QiwiDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.historyDao()

    fun observeAll(): Flow<List<PrintHistoryEntity>> = dao.observeAll()

    fun observeForPrinter(printerId: String): Flow<List<PrintHistoryEntity>> = dao.observeForPrinter(printerId)

    suspend fun getAll(): List<PrintHistoryEntity> = dao.getAll()

    suspend fun recordUpload(printerId: String, modelId: String?, filename: String, sha256: String, provenance: String): String {
        val id = UUID.randomUUID().toString()
        dao.insert(
            PrintHistoryEntity(
                id = id,
                printerId = printerId,
                modelId = modelId,
                filename = filename,
                gcodeSha256 = sha256,
                state = JobState.UPLOADED.name,
                startedAt = null,
                finishedAt = null,
                remoteJobId = null,
                provenance = provenance,
                notes = "",
                createdAt = clock(),
            ),
        )
        return id
    }

    /** G-code produzido pelo servidor de fatiamento (ainda não enviado). [printerId] vazio = sem impressora. */
    suspend fun recordSliced(printerId: String?, modelId: String?, filename: String, sha256: String, provenance: String): String {
        val id = UUID.randomUUID().toString()
        dao.insert(
            PrintHistoryEntity(
                id = id,
                printerId = printerId.orEmpty(),
                modelId = modelId,
                filename = filename,
                gcodeSha256 = sha256,
                state = JobState.PREVIEW_READY.name,
                startedAt = null,
                finishedAt = null,
                remoteJobId = null,
                provenance = provenance,
                notes = "",
                createdAt = clock(),
            ),
        )
        return id
    }

    suspend fun deleteAll() = dao.deleteAll()
}

/** Trilha de auditoria. O texto de detalhe nunca deve conter chave de API ou URL com credenciais. */
class AuditRepository(
    private val db: QiwiDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.auditDao()

    fun observeRecent(limit: Int = 50): Flow<List<AuditEventEntity>> = dao.observeRecent(limit)

    suspend fun record(action: String, printerId: String?, result: String, detail: String) {
        dao.insert(
            AuditEventEntity(
                timestamp = clock(),
                action = action,
                printerId = printerId,
                result = result,
                detail = redact(detail).take(1000),
            ),
        )
    }

    suspend fun deleteAll() = dao.deleteAll()

    companion object {
        private val SECRETISH = Regex("""(?i)(api[_-]?key|token|authorization|bearer|password|senha)\s*[:=]\s*\S+""")
        private val URL_USERINFO = Regex("""(?i)(https?://)[^/\s@]+@""")

        /** Remove padrões que parecem segredo antes de gravar. */
        fun redact(s: String): String = s.replace(SECRETISH) { m -> m.groupValues[1] + "=***" }.replace(URL_USERINFO, "$1***@")
    }
}

/** Detalhe legível da linha de proveniência ("chave=valor; ..."). Puro, testado. */
object HistoryDetails {
    private val LABELS get() = mapOf(
        "motor" to "Motor", "perfil" to AppText.get("Perfil"), "qualidade" to AppText.get("Qualidade"), "filamento" to AppText.get("Filamento"),
        "placa_impressao" to AppText.get("Mesa"), "placa" to "Placa", "modelo_sha256" to AppText.get("Modelo (SHA-256)"), "gcode_sha256" to "G-code (SHA-256)",
        "experimental" to "Experimental", "confirmado_pelo_usuario" to AppText.get("Confirmado pelo usuário"), "pre_voo" to AppText.get("Pré-voo"),
    )

    fun parse(provenance: String): List<Pair<String, String>> =
        provenance.split(';').mapNotNull { part ->
            val k = part.substringBefore('=', "").trim()
            val v = part.substringAfter('=', "").trim()
            if (k.isEmpty() || v.isEmpty()) null else (LABELS[k] ?: k) to v.replace("true", "sim").replace("false", "não")
        }
}
