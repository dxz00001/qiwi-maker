package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.printer.EngineRegistry
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.ui.models.CleanTitle
import app.qiwi.q2.android.util.Perf
import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import app.qiwi.q2.domain.files.ModelFileInspector
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

/** Resultado de um site no teste de ponta a ponta. */
enum class SiteTestStatus(val label: String) {
    PENDING("Na fila"), RUNNING("Testando"), OK("OK"), LOGIN("Precisa login"), VERIFY("Verificação"),
    FAILED("Falhou"), CANCELLED("Cancelado"), SKIPPED("Desligado")
}

data class SiteTestRow(
    val source: CatalogSource,
    val status: SiteTestStatus = SiteTestStatus.PENDING,
    val stage: String? = null,
    val model: String? = null,
    val format: String? = null,
    val sizeBytes: Long? = null,
    val plates: Int? = null,
    val objects: Int? = null,
    val downloadMs: Long? = null,
    val prepareMs: Long? = null,
    /** Motivo curto (falha) ou resumo da verificação (OK). */
    val detail: String? = null,
)

/** Texto do "Copiar relatório" (puro, testado): sem URLs, cookies, endereços nem dados pessoais. */
object SiteTestReport {
    private val URLISH = Regex("""(?i)\b(https?://\S+|[a-z0-9.-]+\.(com|net|org|io|cloud|br)\S*)""")

    fun scrub(text: String?): String? = text?.replace(URLISH, "[link]")?.replace(Regex("\\s+"), " ")?.trim()?.take(120)

    fun line(r: SiteTestRow): String = listOf(
        r.source.label,
        r.model?.let { CleanTitle.of(it).take(40) } ?: "–",
        r.format ?: "–",
        r.sizeBytes?.let { String.format(app.qiwi.q2.model.AppText.locale(), "%.1f MB", it / 1_048_576.0) } ?: "–",
        listOfNotNull(r.plates?.let { "$it placa(s)" }, r.objects?.let { "$it objeto(s)" }).joinToString("/").ifBlank { "–" },
        "download ${Perf.label(r.downloadMs)}",
        AppText.get("preparo {0}", Perf.label(r.prepareMs)),
        r.status.label + (scrub(r.detail)?.let { ": $it" } ?: ""),
    ).joinToString(" · ")

    fun format(rows: List<SiteTestRow>, appVersion: String, whenLabel: String): String = buildString {
        appendLine(AppText.get("QIWI Maker {0} · teste de impressão nos sites · {1}", appVersion, whenLabel))
        appendLine(AppText.get("Perfil QIDI Q2 · PLA · Equilibrada · preparo neste celular · nada foi enviado à impressora"))
        rows.forEach { appendLine("• " + line(it)) }
    }.trimEnd()
}

/**
 * "Testar impressão em todos os sites" (Diagnóstico das fontes): para cada fonte ligada, pega o 1º modelo do
 * feed (ou o link colado), resolve e baixa pelo MESMO caminho do "Imprimir na Q2", valida, prepara NESTE
 * celular com o perfil da Q2 (PLA, Equilibrada) e roda a verificação de segurança. NÃO importa na biblioteca
 * e NÃO envia nada à impressora; os arquivos ficam numa pasta temporária apagada no fim.
 */
class SiteTestController(
    private val scope: CoroutineScope,
    private val feeds: CatalogFeedRepository,
    private val autoPrint: AutoPrintController,
    private val engines: EngineRegistry,
    private val workDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _rows = MutableStateFlow<List<SiteTestRow>>(emptyList())
    val rows: StateFlow<List<SiteTestRow>> = _rows.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private var job: Job? = null

    fun start(enabled: List<CatalogSource>, pastedLink: String? = null) {
        if (job?.isActive == true) return
        val pasted = pastedLink?.trim()?.takeIf { it.startsWith("https://") }
        val pastedSource = pasted?.let { link ->
            (CatalogLinkParser.parse(link) as? LinkParseResult.Recognized)?.link?.source?.let { st -> CatalogSource.entries.firstOrNull { it.modelSource == st } }
        }
        _rows.value = CatalogSource.entries.map { s -> SiteTestRow(s, if (s in enabled || s == pastedSource) SiteTestStatus.PENDING else SiteTestStatus.SKIPPED) }
        _running.value = true
        job = scope.launch {
            try {
                for (s in CatalogSource.entries) {
                    if (s !in enabled && s != pastedSource) continue
                    set(s) { it.copy(status = SiteTestStatus.RUNNING, stage = "Lendo o feed…") }
                    val row = withTimeoutOrNull(PER_SITE_MS) { runOne(s, pasted?.takeIf { s == pastedSource }) }
                        ?: current(s).copy(status = SiteTestStatus.FAILED, detail = AppText.get("passou do limite de {0} min", PER_SITE_MS / 60_000))
                    set(s) { row.copy(stage = null) }
                    Perf.duration("site_test", (row.downloadMs ?: 0) + (row.prepareMs ?: 0), "${s.id} ${row.status}")
                }
            } catch (e: CancellationException) {
                _rows.update { list -> list.map { if (it.status == SiteTestStatus.RUNNING || it.status == SiteTestStatus.PENDING) it.copy(status = SiteTestStatus.CANCELLED, stage = null) else it } }
                throw e
            } finally {
                _running.value = false
                withContext(NonCancellable + Dispatchers.IO) { runCatching { workDir.deleteRecursively() } }
            }
        }
    }

    fun cancel() { job?.cancel() }

    private fun current(s: CatalogSource) = _rows.value.firstOrNull { it.source == s } ?: SiteTestRow(s)

    private fun set(s: CatalogSource, f: (SiteTestRow) -> SiteTestRow) =
        _rows.update { list -> list.map { if (it.source == s) f(it) else it } }

    private suspend fun runOne(s: CatalogSource, pasted: String?): SiteTestRow {
        var row = current(s)
        try {
            // 1) Modelo: o link colado ou o 1º do feed.
            val (url, title) = if (pasted != null) pasted to null else {
                val first = try {
                    feeds.page(s, null, 1).items.firstOrNull()
                } catch (e: CatalogSourceException) {
                    return row.copy(status = statusFor(e.kind), detail = e.message?.take(80))
                } ?: return row.copy(status = SiteTestStatus.FAILED, detail = AppText.get("feed vazio"))
                first.url to first.title
            }
            row = row.copy(model = title?.let { CleanTitle.of(it) } ?: "link colado")
            set(s) { row.copy(stage = AppText.get("Baixando…")) }
            // 2) Resolver + baixar + validar (o mesmo caminho do "Imprimir na Q2").
            val dir = File(workDir, s.id + "-" + UUID.randomUUID().toString().take(8))
            val t0 = clock()
            val fetched = autoPrint.fetchForTest(s, url, title, dir, DOWNLOAD_BUDGET_MS) { msg -> set(s) { it.copy(stage = msg.take(60)) } }
            val dlMs = clock() - t0
            row = row.copy(downloadMs = dlMs)
            val got = when (fetched) {
                is AutoPrintController.TestFetch.Got -> fetched
                is AutoPrintController.TestFetch.NeedsLogin -> return row.copy(status = SiteTestStatus.LOGIN, detail = fetched.reason)
                is AutoPrintController.TestFetch.NeedsVerification -> return row.copy(status = SiteTestStatus.VERIFY, detail = fetched.reason)
                is AutoPrintController.TestFetch.Failed -> return row.copy(status = SiteTestStatus.FAILED, detail = fetched.reason)
            }
            val ext = got.fileName.substringAfterLast('.', "").lowercase()
            row = row.copy(format = ext.uppercase(), sizeBytes = got.file.length())
            // 3) Placas/objetos (inspeção defensiva do próprio app).
            row = withContext(Dispatchers.IO) { inspect(row, got.file, ext) }
            set(s) { row.copy(stage = AppText.get("Preparando no celular…")) }
            // 4) Preparar NESTE celular com o perfil da Q2 e 5) verificação de segurança.
            return prepareAndVerify(s, row, got.file, got.fileName, ext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return row.copy(status = SiteTestStatus.FAILED, detail = e.message?.take(80) ?: AppText.get("erro"))
        }
    }

    private fun statusFor(k: FailureKind) = when (k) {
        FailureKind.LOGIN -> SiteTestStatus.LOGIN
        FailureKind.CHALLENGE -> SiteTestStatus.VERIFY
        else -> SiteTestStatus.FAILED
    }

    private fun inspect(row: SiteTestRow, file: File, ext: String): SiteTestRow = runCatching {
        val target = TargetPrinterProfile.QIDI_Q2
        when (ext) {
            "3mf" -> file.inputStream().use { ModelFileInspector.inspect3mf(it, file.length(), target) }.let {
                row.copy(plates = it.plateIds.size.coerceAtLeast(1), objects = it.objectCount)
            }
            "stl" -> file.inputStream().use { ModelFileInspector.inspectStl(it, file.length(), target) }.let { row.copy(plates = 1, objects = 1) }
            else -> row.copy(plates = 1)
        }
    }.getOrDefault(row)

    private suspend fun prepareAndVerify(s: CatalogSource, row: SiteTestRow, file: File, name: String, ext: String): SiteTestRow {
        val caps = runCatching { engines.engines() }.getOrDefault(emptyList()).firstOrNull { it.location == EngineLocation.PHONE }
        if (caps == null || !caps.available) return row.copy(status = SiteTestStatus.FAILED, detail = AppText.get("fatiador do celular indisponível") + (caps?.unavailableReason?.let { ": $it" } ?: ""))
        val engine = engines.engineFor(caps) ?: return row.copy(status = SiteTestStatus.FAILED, detail = AppText.get("fatiador do celular indisponível"))
        val feature = when (ext) { "3mf" -> SliceFeature.THREE_MF; "obj" -> SliceFeature.OBJ; else -> SliceFeature.STL }
        val request = SliceRequest(
            jobId = "site-test-" + UUID.randomUUID().toString().take(8),
            modelSha256 = "",
            targetProfileId = TargetPrinterProfile.QIDI_Q2.id,
            requiredFeatures = setOf(feature),
            plateIds = listOf(1),
            preset = "balanced",
            inputPath = file.absolutePath,
            inputFileName = name,
            filamentPresets = listOf("PLA"),
            consent = true,
        )
        val t0 = clock()
        var done: SliceProgress.Done? = null
        var failure: String? = null
        val finished = withTimeoutOrNull(SLICE_BUDGET_MS) {
            engine.slice(request).collect { p ->
                when (p) {
                    is SliceProgress.Running -> set(s) { it.copy(stage = AppText.get("Preparando no celular {0}%", p.percent)) }
                    is SliceProgress.Done -> done = p
                    is SliceProgress.Failed -> failure = p.reason
                    SliceProgress.Cancelled -> failure = "cancelado"
                }
            }
            true
        }
        val prepMs = clock() - t0
        val d = done
        if (finished == null) { runCatching { engine.cancel(request.jobId) }; return row.copy(prepareMs = prepMs, status = SiteTestStatus.FAILED, detail = AppText.get("preparo passou de {0} min", SLICE_BUDGET_MS / 60_000)) }
        if (d == null) return row.copy(prepareMs = prepMs, status = SiteTestStatus.FAILED, detail = AppText.get("preparo falhou: {0}", failure ?: AppText.get("sem resultado")))
        set(s) { row.copy(prepareMs = prepMs, stage = AppText.get("Verificação de segurança…")) }
        val gcode = File(d.gcodePath)
        try {
            // Mesma regra do app depois que o usuário marca "Confio neste arquivo experimental".
            val provenance = SlicedSource(d.engineId, d.engineVersion, d.experimental).provenance(userConfirmed = true)
            val report = withContext(Dispatchers.IO) { gcode.inputStream().use { GCodePreflight(TargetPrinterProfile.QIDI_Q2).analyze(it, provenance, gcode.length()) } }
            val time = d.plates.firstOrNull()?.estimatedTimeSec?.let { app.qiwi.q2.android.util.Formatters.duration(it) }
            return if (report.passed) {
                row.copy(prepareMs = prepMs, status = SiteTestStatus.OK, detail = listOfNotNull(AppText.get("verificação OK"), time?.let { "~$it" }, if (d.experimental) "experimental" else null).joinToString(", "))
            } else {
                row.copy(prepareMs = prepMs, status = SiteTestStatus.FAILED, detail = AppText.get("verificação recusou: ") + (report.blocking.firstOrNull()?.message ?: AppText.get("motivo não informado")))
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { gcode.delete() } }
        }
    }

    companion object {
        const val PER_SITE_MS = 7 * 60_000L
        const val DOWNLOAD_BUDGET_MS = 30_000L
        const val SLICE_BUDGET_MS = 5 * 60_000L
    }
}
