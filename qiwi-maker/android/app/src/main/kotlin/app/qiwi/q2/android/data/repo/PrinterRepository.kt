package app.qiwi.q2.android.data.repo

import app.qiwi.q2.model.AppText
import androidx.room.withTransaction

import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.printer.ProbeJson
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.android.printer.IdentityRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.UUID

/** Resultado de [PrinterRepository.recordProbe]. */
sealed class ProbeRecord {
    data object NotFound : ProbeRecord()
    /** Gravado; [tofuFingerprint] não nulo quando a identidade foi fixada agora (primeiro uso). */
    data class Saved(val tofuFingerprint: String?) : ProbeRecord()
    /** O endereço respondeu com outra máquina: nada foi gravado. */
    data class OtherMachine(val hostname: String) : ProbeRecord()
}

/** Impressoras salvas. A chave de API vai para o [SecretStore]; o Room só guarda hasApiKey. */
class PrinterRepository(
    private val db: QiwiDatabase,
    private val secrets: SecretStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.printerDao()

    fun observeAll(): Flow<List<PrinterEntity>> = dao.observeAll()

    fun observe(id: String): Flow<PrinterEntity?> = dao.observeById(id)

    suspend fun get(id: String): PrinterEntity? = dao.getById(id)

    suspend fun getAll(): List<PrinterEntity> = dao.getAll()

    suspend fun addPrinter(name: String, endpoint: Endpoint, apiKey: String?, probe: ProbeResult?): String {
        val id = UUID.randomUUID().toString()
        val key = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        commitSecretBackedRecord(
            saveSecret = { if (key != null) secrets.putApiKey(id, key) },
            removeSecret = { if (key != null) secrets.remove(id) },
        ) {
            insertPrinter(id, name, endpoint, key, probe)
        }
        return id
    }

    private suspend fun insertPrinter(id: String, name: String, endpoint: Endpoint, key: String?, probe: ProbeResult?) {
        dao.upsert(
            PrinterEntity(
                id = id,
                name = name.trim().ifEmpty { "QIDI Q2" }.take(60),
                host = endpoint.host,
                port = endpoint.port,
                fingerprint = probe?.fingerprint,
                firmware = probe?.let(ProbeJson::firmwareLabel),
                lastSeenAt = probe?.takeIf { it.reachable }?.probedAtMillis,
                lastProbeJson = probe?.let(ProbeJson::encode),
                hasApiKey = key != null,
                isSimulated = false,
                createdAt = clock(),
                useTls = endpoint.useTls,
            ),
        )
    }

    suspend fun addSimulator(): String {
        val id = UUID.randomUUID().toString()
        dao.upsert(
            PrinterEntity(
                id = id,
                name = AppText.get("Q2 simulada (demonstração)"),
                host = SIMULATOR_HOST,
                port = Endpoint.DEFAULT_MOONRAKER_PORT,
                fingerprint = "simulador",
                firmware = AppText.get("Simulador QIWI Maker"),
                lastSeenAt = null,
                lastProbeJson = null,
                hasApiKey = false,
                isSimulated = true,
                createdAt = clock(),
            ),
        )
        return id
    }

    /**
     * Registra uma sondagem SEM nunca trocar a identidade salva: fingerprint nulo do probe não apaga
     * o salvo, e fingerprint diferente do salvo é recusado (outra máquina no mesmo endereço).
     */
    suspend fun recordProbe(id: String, probe: ProbeResult): ProbeRecord = db.withTransaction {
        val current = dao.getById(id) ?: return@withTransaction ProbeRecord.NotFound
        when (val v = IdentityRules.compare(current.fingerprint, probe.fingerprint)) {
            is IdentityRules.Verdict.Mismatch -> ProbeRecord.OtherMachine(probe.hostname ?: v.found)
            else -> {
                dao.updateProbe(
                    id = id,
                    json = ProbeJson.encode(probe),
                    firmware = ProbeJson.firmwareLabel(probe) ?: current.firmware,
                    at = if (probe.reachable) probe.probedAtMillis else (current.lastSeenAt ?: 0L),
                )
                if (v is IdentityRules.Verdict.FirstUse) {
                    if (dao.setFingerprintIfAbsent(id, v.found) > 0) ProbeRecord.Saved(tofuFingerprint = v.found) else ProbeRecord.Saved(null)
                } else {
                    ProbeRecord.Saved(null)
                }
            }
        }
    }

    /** TOFU: grava o fingerprint se ainda não há um. true = gravou agora. */
    suspend fun trustOnFirstUse(id: String, fingerprint: String): Boolean = dao.setFingerprintIfAbsent(id, fingerprint) > 0

    suspend fun markSeen(id: String, at: Long) = dao.updateLastSeen(id, at)

    suspend fun delete(id: String) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable + Dispatchers.IO) {
            secrets.remove(id)
            dao.delete(id)
        }
    }

    suspend fun removeSimulated(): Int = dao.deleteSimulated()

    /** Decifra a chave fora da main thread (Keystore + SharedPreferences). */
    suspend fun apiKeyFor(id: String): String? = withContext(Dispatchers.IO) { secrets.getApiKey(id) }

    companion object {
        const val SIMULATOR_HOST = "simulador.local"
    }
}
