package app.qiwi.q2.android.slicer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.printer.NetworkPolicy
import app.qiwi.q2.slicer.remote.QiwiSlicerClient
import app.qiwi.q2.slicer.remote.RemoteSliceEngine
import app.qiwi.q2.slicer.remote.SlicerException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Servidor pessoal de fatiamento (PC na LAN). URL no DataStore; token Bearer cifrado no SecretStore.
 * O token nunca é registrado em log nem exportado.
 */
class SlicerServerRepository(
    private val settings: SettingsStore,
    private val secrets: SecretStore,
    private val outputDir: File,
) {
    private data class EngineKey(val url: String, val tokenHash: Int)

    @Volatile private var cached: Pair<EngineKey, RemoteSliceEngine>? = null

    suspend fun configuredUrl(): String? = settings.settings.first().slicerServerUrl

    private suspend fun token(): String? = withContext(Dispatchers.IO) { secrets.getNamed(SecretStore.SLICER_TOKEN) }

    /** Valida o endereço (formato e LAN-only). Retorna a URL base normalizada. */
    fun normalize(address: String, lanOnly: Boolean): String {
        val url = QiwiSlicerClient.normalizeBaseUrl(address)
        NetworkPolicy.lanOnlyViolation(url.host, lanOnly)?.let { throw SlicerException("LAN_ONLY", it) }
        // O token Bearer não pode sair da LAN em claro: http só para IP privado ou .local.
        NetworkPolicy.slicerUrlProblem(url.scheme, url.host)?.let { throw SlicerException("HTTPS_REQUIRED", it) }
        return url.toString()
    }

    /** Troca o código curto pelo token e guarda a configuração. */
    suspend fun pair(address: String, code: String, lanOnly: Boolean): String {
        val url = normalize(address, lanOnly)
        val token = localSlicerClient(url, null).exchangePairingCode(code)
        withContext(Dispatchers.IO) { secrets.putNamed(SecretStore.SLICER_TOKEN, token) }
        settings.setSlicerServer(url)
        cached = null
        return url
    }

    /** "Testar servidor": capacidades reais do servidor pareado. */
    suspend fun test(): ServerSummary {
        val url = configuredUrl() ?: throw SlicerException("NOT_CONFIGURED", AppText.get("Servidor de preparo não configurado."))
        guardSaved(url)
        val caps = localSlicerClient(url, token()).capabilities()
        return SlicerOptions.summarize(caps)
    }

    /** URL salva por versão antiga que hoje seria recusada (http fora da LAN): não usar com o token. */
    private fun savedUrlProblem(url: String): String? = try {
        val u = QiwiSlicerClient.normalizeBaseUrl(url)
        NetworkPolicy.slicerUrlProblem(u.scheme, u.host)
    } catch (e: SlicerException) {
        e.message
    }

    private fun guardSaved(url: String) {
        savedUrlProblem(url)?.let { throw SlicerException("HTTPS_REQUIRED", AppText.get("{0} Pareie de novo.", it)) }
    }

    suspend fun forget() {
        withContext(Dispatchers.IO) { secrets.removeNamed(SecretStore.SLICER_TOKEN) }
        settings.setSlicerServer(null)
        cached = null
    }

    // ---------------------------------------------------------------- servidor REMOTO (nuvem/VPS/túnel)

    @Volatile private var cachedRemote: Pair<EngineKey, RemoteSliceEngine>? = null

    suspend fun remoteUrl(): String? = settings.settings.first().remoteSlicerUrl

    private suspend fun remoteToken(): String? = withContext(Dispatchers.IO) { secrets.getNamed(REMOTE_TOKEN) }

    /** Remoto: só https (o token e o modelo atravessam a internet). */
    fun normalizeRemote(address: String): String {
        val url = QiwiSlicerClient.normalizeBaseUrl(address)
        RemoteSlicerRules.problem(url.scheme)?.let { throw SlicerException("HTTPS_REQUIRED", it) }
        return url.toString()
    }

    suspend fun pairRemote(address: String, code: String): String {
        val url = normalizeRemote(address)
        val token = localSlicerClient(url, null).exchangePairingCode(code)
        withContext(Dispatchers.IO) { secrets.putNamed(REMOTE_TOKEN, token) }
        settings.setRemoteSlicer(url)
        cachedRemote = null
        return url
    }

    suspend fun testRemote(): ServerSummary {
        val url = remoteUrl() ?: throw SlicerException("NOT_CONFIGURED", AppText.get("Servidor remoto não configurado."))
        normalizeRemote(url)
        return SlicerOptions.summarize(localSlicerClient(url, remoteToken()).capabilities())
    }

    suspend fun forgetRemote() {
        withContext(Dispatchers.IO) { secrets.removeNamed(REMOTE_TOKEN) }
        settings.setRemoteSlicer(null)
        cachedRemote = null
    }

    suspend fun remoteEngine(): RemoteSliceEngine? {
        val url = remoteUrl() ?: return null
        if (RemoteSlicerRules.problem(runCatching { QiwiSlicerClient.normalizeBaseUrl(url).scheme }.getOrNull()) != null) return null
        val tk = remoteToken() ?: return null
        val key = EngineKey(url, tk.hashCode())
        cachedRemote?.let { (k, e) -> if (k == key) return e }
        val engine = RemoteSliceEngine(localSlicerClient(url, tk), outputDir)
        cachedRemote = key to engine
        return engine
    }

    companion object {
        const val REMOTE_TOKEN = "slicer_remote_token"
    }

    /** Motor remoto para o servidor configurado, ou null se não houver servidor/token. */
    suspend fun engine(): RemoteSliceEngine? {
        val url = configuredUrl() ?: return null
        if (savedUrlProblem(url) != null) return null
        val tk = token() ?: return null
        val key = EngineKey(url, tk.hashCode())
        cached?.let { (k, e) -> if (k == key) return e }
        val engine = RemoteSliceEngine(localSlicerClient(url, tk), outputDir)
        cached = key to engine
        return engine
    }
}

/** Regras do servidor remoto (puro, testado). */
object RemoteSlicerRules {
    fun problem(scheme: String?): String? =
        if (scheme.equals("https", ignoreCase = true)) null else AppText.get("Servidor remoto precisa de https:// (o arquivo e o token atravessam a internet).")
}

private fun localSlicerClient(url: String, token: String?) = QiwiSlicerClient(url, token,
    httpClient = app.qiwi.q2.android.printer.TrustedLocalHttp.clientFor(url, QiwiSlicerClient.defaultClient()))
