package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.PrinterAdapter
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.PrintStartObserved
import app.qiwi.q2.model.RemoteFile
import app.qiwi.q2.domain.UserApproval
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.gcode.VerifiedGCode
import app.qiwi.q2.domain.gcode.sha256Of
import app.qiwi.q2.model.CameraEndpoint
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrintJobId
import app.qiwi.q2.model.PrintRecord
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.PrinterFile
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.ProbeStep
import app.qiwi.q2.model.UploadReceipt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.random.Random

/**
 * Conector Moonraker/QIDI (ADR-02). Detecta capacidades por sondagem read-only e nunca
 * executa ação física sem [UserApproval] válida. O chamador continua obrigado a consultar
 * [app.qiwi.q2.domain.OperationPolicy] antes de oferecer a ação na UI.
 */
class MoonrakerPrinterAdapter(
    override val endpoint: Endpoint,
    apiKey: String? = null,
    httpClient: OkHttpClient = MoonrakerHttp.defaultClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollIntervalMs: Long = 2_000L,
    private val maxBackoffMs: Long = 30_000L,
    commandReadTimeoutMs: Long = MoonrakerHttp.COMMAND_READ_TIMEOUT_MS,
    /** Intervalo de leitura de `awaitPrintStart`. */
    private val startPollMs: Long = 1_000L,
    /** Depois de ver a impressão ativa, continua olhando este tempo para pegar erro imediato (ex.: falha do M4050). */
    private val startSettleMs: Long = 3_000L,
    /** Tentativas e pausa de `confirmUploaded` (leitura repetível; o comando de envio nunca é repetido). */
    private val confirmAttempts: Int = 3,
    private val confirmDelayMs: Long = 500L,
) : PrinterAdapter {

    /**
     * Intervalo de leitura ajustável em tempo real (ex.: 1–2 s com a tela da impressora aberta,
     * 10 s nas outras). null = [pollIntervalMs]. Mudanças valem já na espera em andamento.
     */
    @Volatile var intervalProvider: (() -> Long)? = null

    private fun currentInterval(): Long = intervalProvider?.invoke()?.let { PollTiming.clamp(it) } ?: pollIntervalMs

    /** Espera o intervalo em fatias, para reagir logo quando ele diminui (tela da impressora aberta). */
    private suspend fun waitInterval() {
        var waited = 0L
        while (true) {
            val step = PollTiming.nextSlice(waited, currentInterval())
            if (step <= 0) return
            delay(step)
            waited += step
        }
    }

    private val http = MoonrakerHttp(endpoint, apiKey, httpClient, clock, commandReadTimeoutMs)
    /** Nonces de aprovação de START já gastos: cada confirmação do dono vale UM início. */
    private val spentStartApprovals = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val startMutex = Mutex()
    /** Arquivo do último `start` pedido (usado por `awaitPrintStart`, inclusive depois de UnknownOutcome). */
    @Volatile private var pendingStartFile: String? = null
    /** Erro antigo (print_stats) visto ANTES do start: se ainda aparecer igual, não é falha deste início. */
    @Volatile private var staleErrorBeforeStart: String? = null
    private val capsMutex = Mutex()
    @Volatile private var cachedCaps: PrinterCapabilities? = null
    @Volatile private var lastSnapshot: PrinterSnapshot? = null
    @Volatile private var hostname: String? = null

    /** Erro da última leitura de status (null se deu certo) — permite à UI distinguir rede de chave inválida. */
    @Volatile var lastError: PrinterError? = null
        private set

    // ------------------------------------------------------------------ sondagem

    override suspend fun probe(): ProbeResult {
        val steps = mutableListOf<ProbeStep>()
        var authRequired = false

        suspend fun step(name: String, method: String, path: String, call: suspend () -> HttpResult): HttpResult? = try {
            val r = call()
            if (r.code == 401 || r.code == 403) authRequired = true
            steps += ProbeStep(name, method, path, r.code, r.latencyMillis, r.ok, if (r.ok) null else r.errorMessage())
            r
        } catch (e: CancellationException) {
            throw e
        } catch (e: PrinterError) {
            steps += ProbeStep(name, method, path, null, null, false, e.userMessage)
            null
        }

        val server = step("Identidade Moonraker", "GET", "/server/info") { http.get("/server/info") }
        if (server == null) {
            return ProbeResult(endpoint, false, null, null, null, null, null, PrinterCapabilities.NONE, steps, clock())
        }
        val serverRes = server.result().obj()
        if (!server.ok || serverRes == null || (serverRes["klippy_state"] == null && serverRes["moonraker_version"] == null)) {
            if (server.ok) steps[steps.lastIndex] = steps.last().copy(supported = false, note = AppText.get("Resposta não parece de um servidor Moonraker. Confira IP e porta (padrão 7125)."))
            return ProbeResult(endpoint, false, null, null, null, null, null,
                PrinterCapabilities.NONE.copy(authRequired = authRequired), steps, clock())
        }
        val components = (serverRes?.get("components") as? JsonArray)?.mapNotNull { it.str() }?.toSet().orEmpty()

        val printerInfo = step(AppText.get("Identificação Klipper"), "GET", "/printer/info") { http.get("/printer/info") }?.takeIf { it.ok }?.result().obj()
        hostname = printerInfo?.get("hostname").str()

        val objectsRes = step(AppText.get("Objetos Klipper"), "GET", "/printer/objects/list") { http.get("/printer/objects/list") }
        val objects = (objectsRes?.takeIf { it.ok }?.result().obj()?.get("objects") as? JsonArray)?.mapNotNull { it.str() }?.toSet()

        step(AppText.get("Consulta de status"), "POST", "/printer/objects/query") {
            http.queryJson("/printer/objects/query", SnapshotMapper.queryBody(objects))
        }
        val files = step(AppText.get("Arquivos"), "GET", "/server/files/list?root=gcodes") { http.get("/server/files/list", mapOf("root" to "gcodes")) }
        val history = if ("history" in components || components.isEmpty())
            step(AppText.get("Histórico"), "GET", "/server/history/list?limit=1") { http.get("/server/history/list", mapOf("limit" to "1")) } else null
        val webcams = step(AppText.get("Câmeras"), "GET", "/server/webcams/list") { http.get("/server/webcams/list") }
        val access = step(AppText.get("Autenticação"), "GET", "/access/info") { http.get("/access/info") }
        access?.takeIf { it.ok }?.result().obj()?.get("login_required").bool()?.let { if (it) authRequired = true }

        val caps = PrinterCapabilities(
            klipperObjects = objects.orEmpty(),
            moonrakerComponents = components,
            hasFileManager = files?.ok == true,
            hasHistory = history?.ok == true,
            hasWebcamApi = webcams?.ok == true,
            hasChamberSensor = objects?.contains(SnapshotMapper.CHAMBER_OBJECT) == true,
            // Presença de objetos do Box é só indício; uso real exige prova (P1-02).
            qidiBoxDetected = objects?.let { o -> if (o.any { it.startsWith("box_stepper") || it == "multi_color_controller" }) true else null },
            authRequired = authRequired,
        )
        cachedCaps = caps
        return ProbeResult(
            endpoint = endpoint,
            reachable = true,
            moonrakerVersion = serverRes?.get("moonraker_version").str(),
            apiVersion = serverRes?.get("api_version_string").str(),
            klippyState = serverRes?.get("klippy_state").str(),
            klipperVersion = printerInfo?.get("software_version").str(),
            hostname = hostname,
            capabilities = caps,
            steps = steps,
            probedAtMillis = clock(),
        )
    }

    override suspend fun capabilities(): PrinterCapabilities = capsMutex.withLock {
        cachedCaps ?: probe().capabilities
    }

    // ------------------------------------------------------------------ status

    /** Objetos Klipper da última leitura que deu certo (evita 1 GET por leitura; zerado quando algo falha). */
    @Volatile private var knownObjects: Set<String>? = null

    override suspend fun snapshotOnce(): Result<PrinterSnapshot> = runCatchingPrinter {
        try {
            val objects = cachedCaps?.klipperObjects?.takeIf { it.isNotEmpty() } ?: knownObjects ?: run {
                val r = http.get("/printer/objects/list")
                checkOk(r)
                (r.result().obj()?.get("objects") as? JsonArray)?.mapNotNull { it.str() }?.toSet()?.also { knownObjects = it }
            }
            val r = http.queryJson("/printer/objects/query", SnapshotMapper.queryBody(objects))
            checkOk(r)
            val status = r.result().obj()?.get("status").obj() ?: throw PrinterError.Protocol(AppText.get("status ausente"))
            SnapshotMapper.map(status, clock(), DataOrigin.LIVE).also { lastSnapshot = it }
        } catch (e: PrinterError.Remote) {
            // O Moonraker respondeu, mas o Klipper não está pronto (iniciando, desligado por erro, desconectado):
            // a Q2 ESTÁ na rede. Não é "fora do ar": lê /server/info e mostra o estado real do firmware.
            knownObjects = null
            klipperNotReadySnapshot() ?: throw e
        } catch (e: PrinterError) {
            knownObjects = null
            throw e
        }
    }.also { r -> lastError = r.exceptionOrNull() as? PrinterError }

    /** Leitura mínima quando só o Moonraker responde; null se nem o /server/info responder. */
    private suspend fun klipperNotReadySnapshot(): PrinterSnapshot? {
        val r = runCatching { http.get("/server/info") }.getOrNull()?.takeIf { it.ok } ?: return null
        val info = r.result().obj() ?: return null
        val klippy = info["klippy_state"].str() ?: if (info["klippy_connected"].bool() == false) "disconnected" else null
        if (klippy == "ready") return null
        val state = when (klippy) {
            "shutdown", "error" -> PrinterState.ERROR
            else -> PrinterState.CONNECTING // startup, disconnected, null
        }
        val msg = runCatching { http.get("/printer/info") }.getOrNull()?.takeIf { it.ok }?.result().obj()?.get("state_message").str()
        return PrinterSnapshot(
            state = state, klippyState = klippy ?: "disconnected", stateMessage = msg?.ifBlank { null },
            extruder = null, bed = null, chamber = null, progress = null, filename = null,
            printDurationSec = null, totalDurationSec = null, currentLayer = null, totalLayers = null,
            receivedAtMillis = clock(), origin = DataOrigin.LIVE,
        ).also { lastSnapshot = lastSnapshot?.let { prev -> prev.copy(state = state, klippyState = it.klippyState, stateMessage = it.stateMessage, receivedAtMillis = it.receivedAtMillis) } ?: it }
    }

    /**
     * Confirma que a máquina neste endereço é a cadastrada (troca de IP por DHCP pode apontar
     * para outra impressora). Lê /printer/info; devolve o fingerprint atual.
     */
    suspend fun verifyIdentity(expectedFingerprint: String?): Result<String> = runCatchingPrinter {
        val r = http.get("/printer/info")
        checkOk(r, AppText.get("identificação"))
        val host = r.result().obj()?.get("hostname").str() ?: throw PrinterError.Protocol("hostname ausente")
        hostname = host
        val fp = "moonraker:$host"
        if (expectedFingerprint != null && expectedFingerprint != fp) {
            throw PrinterError.Blocked(AppText.get("A impressora neste endereço não é a mesma cadastrada. Teste a conexão novamente."))
        }
        fp
    }

    /**
     * Polling com backoff exponencial + jitter (Plano §26). Em falha emite OFFLINE com os
     * últimos valores marcados como CACHED e o horário original — nunca inventa estado.
     */
    override fun status(): Flow<PrinterSnapshot> = flow {
        var failures = 0
        while (true) {
            val r = snapshotOnce()
            val snap = r.getOrNull()
            if (snap != null) {
                failures = 0
                emit(snap)
                waitInterval()
            } else {
                failures++
                // Uma falha isolada (Wi-Fi acordando, pacote perdido) não vira "fora do ar": tenta de novo logo.
                // Só a 2ª seguida é OFFLINE. Depois, backoff exponencial limitado por [maxBackoffMs].
                if (failures < OFFLINE_AFTER_FAILURES) {
                    delay(QUICK_RETRY_MS)
                    continue
                }
                emit(offlineSnapshot())
                val base = currentInterval()
                val backoff = (base shl minOf(failures - 1, 4)).coerceAtMost(maxBackoffMs)
                delay(backoff + Random.nextLong(0, base.coerceAtMost(1_000)))
            }
        }
    }

    private fun offlineSnapshot(): PrinterSnapshot = lastSnapshot?.copy(state = PrinterState.OFFLINE, origin = DataOrigin.CACHED)
        ?: PrinterSnapshot(PrinterState.OFFLINE, null, null, null, null, null, null, null, null, null, null, null, 0L, DataOrigin.CACHED)

    companion object {
        /** Falhas seguidas antes de declarar a impressora fora do ar. */
        const val OFFLINE_AFTER_FAILURES = 2
        const val QUICK_RETRY_MS = 600L

        /** Cliente HTTP padrão (timeouts do QIWI); o app pode trocar o `socketFactory` (rede Wi‑Fi da LAN). */
        fun defaultHttpClient(): OkHttpClient = MoonrakerHttp.defaultClient()
    }

    // ------------------------------------------------------------------ arquivos/histórico/câmera

    override suspend fun listFiles(): Result<List<PrinterFile>> = runCatchingPrinter {
        val r = http.get("/server/files/list", mapOf("root" to "gcodes"))
        checkOk(r, AppText.get("lista de arquivos"))
        parseFiles(r)
    }

    private fun parseFiles(r: HttpResult): List<PrinterFile> =
        (r.result() as? JsonArray ?: throw PrinterError.Protocol(AppText.get("lista de arquivos"))).mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val path = o["path"].str() ?: return@mapNotNull null
            PrinterFile(path, o["size"].dbl()?.toLong() ?: 0L, o["modified"].dbl() ?: 0.0)
        }.sortedByDescending { it.modifiedEpochSec }

    override suspend fun getHistory(limit: Int): Result<List<PrintRecord>> = runCatchingPrinter {
        val r = http.get("/server/history/list", mapOf("limit" to limit.coerceIn(1, 500).toString(), "order" to "desc"))
        checkOk(r, AppText.get("histórico"))
        val jobs = r.result().obj()?.get("jobs") as? JsonArray ?: throw PrinterError.Protocol(AppText.get("histórico"))
        jobs.mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            PrintRecord(
                remoteJobId = o["job_id"].str() ?: return@mapNotNull null,
                filename = o["filename"].str().orEmpty(),
                status = SnapshotMapper.historyStatus(o["status"].str()),
                startEpochSec = o["start_time"].dbl(),
                endEpochSec = o["end_time"].dbl(),
                printDurationSec = o["print_duration"].dbl(),
                filamentUsedMm = o["filament_used"].dbl(),
            )
        }
    }

    override suspend fun cameras(): Result<List<CameraEndpoint>> = runCatchingPrinter {
        val fromApi = runCatching {
            val r = http.get("/server/webcams/list")
            if (!r.ok) emptyList() else (r.result().obj()?.get("webcams") as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e.obj() ?: return@mapNotNull null
                if (o["enabled"].bool() == false) return@mapNotNull null
                CameraEndpoint(
                    name = o["name"].str() ?: AppText.get("Câmera"),
                    streamUrl = resolveCameraUrl(o["stream_url"].str()),
                    snapshotUrl = resolveCameraUrl(o["snapshot_url"].str()),
                    service = o["service"].str(),
                )
            }
        }.getOrDefault(emptyList())
        fromApi.ifEmpty {
            // Fallback documentado em qidi-q2-firmware-matrix.md §3 (QIDIStudio usa /webcam/ na porta 80). HIPÓTESE.
            listOf(CameraEndpoint(AppText.get("Câmera Q2 (padrão provável, não verificado)"),
                "${endpoint.webUiBaseUrl}/webcam/?action=stream", "${endpoint.webUiBaseUrl}/webcam/?action=snapshot", "fallback"))
        }
    }

    /** URLs relativas são relativas ao HOST (porta 80), não à porta do Moonraker. Só http(s). */
    internal fun resolveCameraUrl(raw: String?): String? {
        val s = raw?.trim()?.ifEmpty { null } ?: return null
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) {
            return s.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
        }
        if (!s.startsWith("/")) return null
        return (endpoint.webUiBaseUrl + s).toHttpUrlOrNull()?.toString()
    }

    // ------------------------------------------------------------------ envio e comandos

    /** Envia SEM iniciar (`print=false`) e com checksum SHA-256 verificado pelo servidor. */
    override suspend fun upload(gcode: VerifiedGCode): Result<UploadReceipt> = runCatchingPrinter {
        val current = withContext(Dispatchers.IO) { sha256Of(gcode.file) }
        if (current != gcode.sha256) throw PrinterError.Blocked(AppText.get("O arquivo mudou depois da verificação. Verifique novamente antes de enviar."))
        checkFreeSpace(gcode.file.length())
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("root", "gcodes")
            .addFormDataPart("print", "false")
            .addFormDataPart("checksum", current)
            .addFormDataPart("file", gcode.remoteFileName, gcode.file.asRequestBody("application/octet-stream".toMediaType()))
            .build()
        val r = try {
            http.command("/server/files/upload", body)
        } catch (e: PrinterError.Unreachable) {
            // O arquivo pode ter chegado: não afirmar "não encontrada"; consultar a lista antes de reenviar.
            throw PrinterError.UnknownOutcome(AppText.get("envio do arquivo"))
        }
        if (!r.ok) throw uploadFailure(r, gcode.remoteFileName)
        val o = r.json().obj() ?: throw PrinterError.Protocol(AppText.get("resposta de upload"))
        val item = (o["item"] ?: o["result"].obj()?.get("item")).obj() ?: throw PrinterError.Protocol(AppText.get("upload sem item"))
        val started = (o["print_started"] ?: o["result"].obj()?.get("print_started")).bool() ?: false
        if (started) throw PrinterError.UnknownOutcome(AppText.get("envio (a impressora indicou início automático)"))
        UploadReceipt(item["path"].str() ?: gcode.remoteFileName, current, gcode.file.length(), printStarted = false)
    }

    /**
     * Confere na Q2 (lista de `gcodes`) que o arquivo enviado está lá com o nome do recibo e o mesmo tamanho.
     * O Moonraker não devolve checksum na lista; o checksum já foi validado no upload (HTTP 422 se divergir).
     */
    override suspend fun confirmUploaded(receipt: UploadReceipt): Result<RemoteFile> = runCatchingPrinter {
        var last: List<PrinterFile> = emptyList()
        repeat(confirmAttempts.coerceAtLeast(1)) { attempt ->
            if (attempt > 0) delay(confirmDelayMs)
            val r = http.get("/server/files/list", mapOf("root" to "gcodes"))
            checkOk(r, AppText.get("lista de arquivos"))
            last = parseFiles(r)
            val hit = last.firstOrNull { it.path == receipt.remotePath }
            if (hit != null) {
                if (receipt.sizeBytes > 0 && hit.sizeBytes != receipt.sizeBytes) throw PrinterError.Blocked(
                    AppText.get("A Q2 lista \"{0}\" com {1} bytes, mas o arquivo enviado tem {2}. ", receipt.remotePath, hit.sizeBytes, receipt.sizeBytes) +
                        AppText.get("O envio ficou incompleto; envie de novo. Nada foi iniciado."),
                )
                return@runCatchingPrinter hit
            }
        }
        val similar = last.firstOrNull { it.path.equals(receipt.remotePath, ignoreCase = true) || it.path.substringAfterLast('/') == receipt.remotePath.substringAfterLast('/') }
        throw PrinterError.Blocked(
            AppText.get("A Q2 recebeu o envio mas não lista o arquivo \"{0}\"", receipt.remotePath) +
                (similar?.let { AppText.get(" (há \"{0}\", com outro nome)", it.path) } ?: AppText.get(" ({0} arquivos na lista)", last.size)) +
                AppText.get(". Nada foi iniciado; confira o armazenamento da Q2 e envie de novo."),
        )
    }

    /**
     * Pede o início, como o QIDI Studio: `POST /printer/print/start?filename=<item.path do upload>` (o fork Q2
     * copia o .gcode para `.cache`/`.temp`, roda `M4050` e chama `SDCARD_PRINT_FILE`). Regras:
     * - uma aprovação vale UM início e dois starts nunca correm juntos;
     * - lê o estado ao vivo antes (impressora já ativa → recusa; o `start` do fork apaga `.cache`/`.temp` ANTES de checar);
     * - timeout longo (90 s) e NUNCA repetido: falha de rede/timeout = `UnknownOutcome`, e a UI chama [awaitPrintStart].
     */
    override suspend fun start(receipt: UploadReceipt, approval: UserApproval): Result<PrintJobId> = runCatchingPrinter {
        requireApproval(approval, PrinterAction.START, receipt.sha256)
        if (!startMutex.tryLock()) throw PrinterError.Blocked(AppText.get("Já existe um pedido de início em andamento. Aguarde."))
        try {
            if (!spentStartApprovals.add(approval.nonce)) throw PrinterError.Blocked(AppText.get("Esta confirmação já foi usada para um início. Confirme de novo se quiser iniciar."))
            // Estado ao vivo imediatamente antes do comando (só leitura; falha aqui = nada foi enviado).
            val live = http.queryJson("/printer/objects/query", SnapshotMapper.queryBody(cachedCaps?.klipperObjects?.takeIf { it.isNotEmpty() }))
            checkOk(live)
            val snap = live.result().obj()?.get("status").obj()?.let { SnapshotMapper.map(it, clock()) }
            if (snap != null) when {
                snap.klippyState != null && snap.klippyState != "ready" ->
                    throw PrinterError.Blocked(AppText.get("O Klipper da Q2 não está pronto ({0}). Nada foi iniciado.", snap.klippyState))
                snap.state == PrinterState.PRINTING || snap.state == PrinterState.HEATING || snap.state == PrinterState.PAUSED ->
                    throw PrinterError.Blocked(AppText.get("A Q2 já está {0}{1}. Nada foi iniciado.", snap.state.label.lowercase(), snap.filename?.let { " (\"$it\")" } ?: ""))
            }
            pendingStartFile = receipt.remotePath
            staleErrorBeforeStart = snap?.takeIf { it.state == PrinterState.ERROR }?.let { "${it.filename}|${it.stateMessage}" }
            val r = try {
                http.command("/printer/print/start", emptyForm(), mapOf("filename" to receipt.remotePath))
            } catch (e: PrinterError.Unreachable) {
                throw PrinterError.UnknownOutcome(AppText.get("iniciar impressão"))
            }
            if (!r.ok) throw startFailure(r, receipt.remotePath)
            PrintJobId(receipt.remotePath)
        } finally {
            startMutex.unlock()
        }
    }

    /** Erro do `/printer/print/start` em português curto, com o motivo real do Moonraker/Klipper. */
    private fun startFailure(r: HttpResult, name: String): PrinterError {
        val detail = r.errorMessage().orEmpty()
        val d = detail.lowercase()
        return when {
            r.code == 401 || (r.code == 403 && "loaded" !in d && AppText.get("in use") !in d) -> PrinterError.Unauthorized()
            "insufficient disk" in d || "disk space" in d || "no space" in d || "磁盘" in detail ->
                PrinterError.Remote(r.code, AppText.get("sem espaço na Q2 para preparar a impressão ({0}). Apague arquivos antigos na impressora e tente de novo.", detail))
            r.code == 404 || "does not exist" in d || "unable to open file" in d ->
                PrinterError.Remote(r.code, AppText.get("a Q2 não conseguiu abrir \"{0}\" para imprimir ({1}). Envie o arquivo de novo.", name, detail))
            r.code == 409 || "sd busy" in d || "already" in d || AppText.get("in use") in d || "loaded" in d ->
                PrinterError.Remote(r.code, AppText.get("a Q2 está ocupada ou já tem uma impressão carregada ({0}). Nada novo foi iniciado.", detail))
            r.code == 503 || "not ready" in d || "shutdown" in d || "klippy" in d ->
                PrinterError.Remote(r.code, AppText.get("o Klipper da Q2 não está pronto ({0}). Reinicie o firmware pela tela da impressora.", detail))
            "home" in d || "filament" in d || "m4050" in d ->
                PrinterError.Remote(r.code, AppText.get("a Q2 recusou iniciar: {0}", detail))
            else -> PrinterError.Remote(r.code, detail.ifBlank { AppText.get("sem detalhes") })
        }
    }

    /**
     * Observa a Q2 depois do start (só leitura, repetível): sucesso quando `print_stats` está ativo
     * (PRINTING/HEATING) com o arquivo pedido e nada de errado nos [startSettleMs] seguintes. Falha com a
     * mensagem real em erro/shutdown; no fim do prazo sem prova → `UnknownOutcome` (estado real desconhecido).
     */
    override suspend fun awaitPrintStart(timeoutMs: Long): Result<PrintStartObserved> = runCatchingPrinter {
        val wanted = pendingStartFile?.substringAfterLast('/')
        val deadline = clock() + timeoutMs
        var activeSince: Long? = null
        var seen: PrinterSnapshot? = null
        while (true) {
            val snap = snapshotOnce().getOrNull()
            val now = clock()
            if (snap != null) {
                seen = snap
                val fileMatches = wanted == null || snap.filename?.substringAfterLast('/') == wanted
                val klippyBad = snap.klippyState == "shutdown" || snap.klippyState == "error"
                when {
                    klippyBad -> throw PrinterError.Blocked(
                        AppText.get("O Klipper da Q2 parou ({0})", snap.klippyState) + (snap.stateMessage?.let { ": ${it.take(200)}" } ?: "") +
                            AppText.get(". Veja a tela da Q2 e reinicie o firmware."),
                    )
                    snap.state == PrinterState.ERROR && "${snap.filename}|${snap.stateMessage}" == staleErrorBeforeStart && activeSince == null -> Unit
                    snap.state == PrinterState.ERROR && (fileMatches || activeSince != null) -> throw PrinterError.Blocked(
                        AppText.get("A Q2 recusou ou interrompeu a impressão") + (snap.stateMessage?.takeIf { it.isNotBlank() }?.let { ": ${it.take(200)}" } ?: AppText.get(" (sem mensagem do Klipper)")) + ".",
                    )
                    (snap.state == PrinterState.PRINTING || snap.state == PrinterState.HEATING) && fileMatches -> {
                        if (activeSince == null) activeSince = now
                        if (now - activeSince >= startSettleMs) return@runCatchingPrinter PrintStartObserved(snap.state, snap.filename, snap.stateMessage)
                    }
                    (snap.state == PrinterState.PRINTING || snap.state == PrinterState.HEATING) && !fileMatches ->
                        throw PrinterError.Blocked(AppText.get("A Q2 está imprimindo outro arquivo (\"{0}\"), não \"{1}\". Confira a tela da Q2.", snap.filename, wanted))
                    snap.state == PrinterState.COMPLETED && activeSince != null || snap.state == PrinterState.CANCELLED && activeSince != null ->
                        return@runCatchingPrinter PrintStartObserved(snap.state, snap.filename, snap.stateMessage)
                }
            }
            if (now >= deadline) {
                // Já visto ativo e sem erro até aqui: conta como iniciado (settle maior que o prazo restante).
                if (activeSince != null && seen != null) return@runCatchingPrinter PrintStartObserved(seen.state, seen.filename, seen.stateMessage)
                throw PrinterError.UnknownOutcome(AppText.get("iniciar impressão"))
            }
            delay(startPollMs.coerceAtMost((deadline - now).coerceAtLeast(1)))
        }
        @Suppress("UNREACHABLE_CODE")
        throw IllegalStateException("unreachable")
    }

    override suspend fun pause(approval: UserApproval): Result<Unit> = command("/printer/print/pause", PrinterAction.PAUSE, approval)
    override suspend fun resume(approval: UserApproval): Result<Unit> = command("/printer/print/resume", PrinterAction.RESUME, approval)
    override suspend fun cancel(approval: UserApproval): Result<Unit> = command("/printer/print/cancel", PrinterAction.CANCEL, approval)

    private suspend fun command(path: String, action: PrinterAction, approval: UserApproval): Result<Unit> = runCatchingPrinter {
        requireApproval(approval, action, null)
        val r = try { http.command(path, emptyForm()) } catch (e: PrinterError.Unreachable) { throw PrinterError.UnknownOutcome(action.label) }
        checkOk(r, action.label)
    }

    private fun requireApproval(approval: UserApproval, action: PrinterAction, sha: String?) {
        val fp = fingerprint()
        when (val d = approval.validFor(action, fp, sha, clock())) {
            is Decision.Denied -> throw PrinterError.Blocked(d.reason)
            Decision.Allowed -> Unit
        }
    }

    /** Identidade usada nas aprovações: hostname quando conhecido, senão host:porta. */
    fun fingerprint(): String = hostname?.let { "moonraker:$it" } ?: "endpoint:$endpoint"

    private fun emptyForm() = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("source", "qiwi-q2").build()

    /**
     * Espaço livre na pasta gcodes (`disk_usage` do Moonraker), lido ANTES de mandar o arquivo:
     * sem espaço, o Moonraker só responderia "Unable to save file" (500) depois de receber tudo.
     * Leitura apenas; se a consulta falhar, segue para o envio (o erro do upload ainda é mapeado).
     */
    private suspend fun checkFreeSpace(size: Long) {
        val free = try {
            http.get("/server/files/directory", mapOf("path" to "gcodes", "extended" to "false"))
                .takeIf { it.ok }?.result().obj()?.get("disk_usage").obj()?.get("free").dbl()?.toLong()
        } catch (e: PrinterError) {
            null
        } ?: return
        val needed = size + FREE_SPACE_MARGIN
        if (free < needed) throw PrinterError.Blocked(
            AppText.get("Sem espaço na Q2: o arquivo tem {0} e há só {1} livres. Apague arquivos antigos na impressora e envie de novo.", mb(size), mb(free)),
        )
    }

    /** Erro do `/server/files/upload` em texto curto e real (o detalhe técnico fica na mensagem). */
    private fun uploadFailure(r: HttpResult, name: String): PrinterError {
        val detail = r.errorMessage().orEmpty()
        val d = detail.lowercase()
        return when {
            r.code == 422 -> PrinterError.Remote(422, AppText.get("o arquivo chegou corrompido (checksum não confere). Envie de novo."))
            (r.code == 403 || r.code == 409) && ("loaded" in d || AppText.get("in use") in d || "em uso" in d) ->
                PrinterError.Blocked(AppText.get("A Q2 está usando um arquivo com o mesmo nome (\"{0}\"). Espere a impressão terminar ou envie com outro nome.", name))
            r.code == 401 || r.code == 403 -> PrinterError.Unauthorized()
            r.code == 413 -> PrinterError.Remote(413, AppText.get("arquivo grande demais para a impressora aceitar (limite de envio do Moonraker)."))
            "write access" in d -> PrinterError.Remote(r.code, AppText.get("a gravação de arquivos está desativada no Moonraker da Q2."))
            "no space" in d || "disk" in d || "errno 28" in d || ("unable to save" in d) ->
                PrinterError.Remote(r.code, AppText.get("a Q2 não conseguiu gravar o arquivo (memória cheia?). Apague arquivos antigos e envie de novo."))
            r.code == 400 && ("filename" in d || "file name" in d || "path" in d || "nome" in d) ->
                PrinterError.Remote(400, AppText.get("a impressora recusou o nome do arquivo \"{0}\" ({1}).", name, detail))
            r.code == 404 -> PrinterError.NotSupported(AppText.get("envio de arquivos"))
            r.code == 503 -> PrinterError.Remote(503, AppText.get("a impressora está ocupada ou iniciando. Tente de novo em instantes."))
            else -> PrinterError.Remote(r.code, detail.ifBlank { AppText.get("sem detalhes") })
        }
    }

    private fun checkOk(r: HttpResult, what: String = "consulta") {
        if (r.ok) return
        throw when (r.code) {
            401, 403 -> if (r.code == 403 && r.errorMessage()?.contains("loaded", true) == true)
                PrinterError.Blocked(AppText.get("O arquivo está em uso pela impressora.")) else PrinterError.Unauthorized()
            404 -> PrinterError.NotSupported(what)
            else -> PrinterError.Remote(r.code, r.errorMessage() ?: AppText.get("sem detalhes"))
        }
    }

    private fun mb(bytes: Long) = String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f MB", bytes / 1_048_576.0)

    private inline fun <T> runCatchingPrinter(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: PrinterError) {
        Result.failure(e)
    } catch (e: Exception) {
        Result.failure(PrinterError.Protocol(e.message ?: e::class.simpleName.orEmpty()))
    }
}

private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()

/** Regras puras do intervalo de leitura (testadas). */
object PollTiming {
    const val MIN_POLL_MS = 500L
    const val MAX_POLL_MS = 60_000L
    const val WAIT_SLICE_MS = 250L

    fun clamp(ms: Long): Long = ms.coerceIn(MIN_POLL_MS, MAX_POLL_MS)

    /** Próxima fatia de espera (0 = já esperou o suficiente para o intervalo ATUAL). */
    fun nextSlice(waitedMs: Long, intervalMs: Long): Long = (intervalMs - waitedMs).coerceIn(0, WAIT_SLICE_MS)
}

/** Folga exigida além do tamanho do arquivo (metadados, miniaturas, arquivo temporário do Moonraker). */
private const val FREE_SPACE_MARGIN = 8L * 1024 * 1024
