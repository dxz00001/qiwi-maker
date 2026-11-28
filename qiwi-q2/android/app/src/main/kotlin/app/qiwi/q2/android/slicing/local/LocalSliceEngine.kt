package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

import android.content.Context
import app.qiwi.q2.domain.gcode.sha256Of
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceEngine
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.domain.slicing.SlicedPlate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Motor "Este celular": Kiri:Moto (MIT) num WebView oculto, 100% offline.
 *
 * - sempre EXPERIMENTAL (`validatedProfiles` vazio, `Done.experimental = true`): o G-code pode ser
 *   enviado com a confirmação do usuário, mas nunca conta como motor validado (P0-03);
 * - só STL e 3MF (malhas + transformações dos itens de montagem), uma placa, uma cor;
 * - entrada até [MeshLimits.maxInputBytes]; G-code gravado em fluxo num `.part` e renomeado no fim;
 * - um trabalho por vez; prazos em [deadlines] (pronto ~30 s, silêncio 120 s, total 20 min): falha
 *   rápido com motivo e os últimos eventos, em vez de travar; [cancel] reinicia o worker e derruba o WebView;
 * - diagnóstico no logcat com a tag `QiwiLocalSlicer` (console do WebView + eventos da ponte).
 */
class LocalSliceEngine(
    private val context: Context,
    private val outputDir: File = File(context.filesDir, "gcode/sliced"),
    private val workDir: File = File(context.cacheDir, "slicer-local"),
    private val limits: MeshLimits = MeshLimits(),
    private val maxGcodeBytes: Long = 200L * 1024 * 1024,
    private val deadlines: SliceDeadlines = SliceDeadlines(),
) : SliceEngine {
    override val engineId: String = ENGINE_ID

    private val mutex = Mutex()
    private val active = ConcurrentHashMap<String, Active>()

    private class Active(val events: Channel<BridgeEvent>) {
        @Volatile var host: WebViewSliceHost? = null
    }

    override suspend fun capabilities(): SliceCapabilities {
        val status = withContext(Dispatchers.IO) { LocalSlicerAvailability.check(context) }
        return SliceCapabilities(
            engineId = engineId,
            engineVersion = ENGINE_VERSION,
            location = EngineLocation.PHONE,
            features = setOf(SliceFeature.STL, SliceFeature.THREE_MF),
            validatedProfiles = emptySet(), // nunca comparado ao QIDI Studio: sempre experimental
            available = status.available,
            unavailableReason = status.reason,
            requiresConsent = false,
            costNote = AppText.get("Offline, no próprio celular; qualidade básica (Kiri:Moto)"),
        )
    }

    override fun slice(request: SliceRequest): Flow<SliceProgress> = flow {
        val problem = LocalSliceRules.rejectReason(request)
        if (problem != null) { emit(SliceProgress.Failed(problem)); return@flow }
        val baseOptions = Q2LocalProfile.optionsFor(request.preset, request.filamentPresets, request.supports)
            .getOrElse { emit(SliceProgress.Failed(it.message ?: AppText.get("Opções inválidas."))); return@flow }
        val status = withContext(Dispatchers.IO) { LocalSlicerAvailability.check(context) }
        if (!status.available) { emit(SliceProgress.Failed(status.reason ?: AppText.get("Fatiador do celular indisponível."))); return@flow }
        val input = request.inputPath?.let(::File)
        if (input == null || !input.isFile) { emit(SliceProgress.Failed(AppText.get("Arquivo do modelo não encontrado no aparelho."))); return@flow }
        if (!mutex.tryLock()) { emit(SliceProgress.Failed(AppText.get("O fatiador do celular já está preparando outro modelo."))); return@flow }

        val safeJob = LocalSliceRules.safeName(request.jobId)
        val plateId = request.plateIds.firstOrNull() ?: 1
        val stl = File(workDir, "$safeJob.stl")
        val dest = File(outputDir, "${safeJob}_placa$plateId.gcode")
        val part = File(outputDir, "${dest.name}.part")
        val events = Channel<BridgeEvent>(Channel.UNLIMITED)
        val job = Active(events)
        active[request.jobId] = job
        try {
            emit(SliceProgress.Running(0, AppText.get("Lendo o modelo")))
            workDir.mkdirs(); outputDir.mkdirs()
            val mesh = try {
                withContext(Dispatchers.IO) { MeshInput.prepare(input, request.inputFileName, stl, limits, request.plateIds.firstOrNull()) }
            } catch (e: MeshInputException) {
                emit(SliceProgress.Failed(e.message ?: AppText.get("Modelo inválido."))); return@flow
            }
            val intent = if (request.preset == "profile") mesh.suggestion?.process else null
            if (mesh.excludedParts.any { part -> listOf(PartKind.NEGATIVE, PartKind.MODIFIER).any { part.startsWith(it.label + ":") } }) {
                emit(SliceProgress.Failed(AppText.get("Este projeto usa modificadores ou volumes negativos. Prepare-o no servidor ou no QIDI Studio para preservar a peça.")))
                return@flow
            }
            val options = baseOptions.copy(
                projectProcess = intent,
                supports = if (request.supports.isNullOrBlank() || request.supports == "profile") intent?.supports ?: baseOptions.supports else baseOptions.supports,
            )
            val b = mesh.bounds
            if (!Q2LocalProfile.fits(b.sizeX, b.sizeY, b.sizeZ)) {
                emit(SliceProgress.Failed(LocalSliceRules.tooBigMessage(b, mesh.objectCount, mesh.plateId, mesh.plateCount))); return@flow
            }
            LocalSliceRules.tooThinMessage(b, options.firstLayerMm)?.let { emit(SliceProgress.Failed(it)); return@flow }
            emit(SliceProgress.Running(2, AppText.get("Abrindo o motor (Kiri:Moto)")))
            val token = AssetRoutes.newToken()
            val settings = Q2LocalProfile.settingsJson(options)
            val trail = BridgeTrail()
            val host = withContext(Dispatchers.Main) {
                WebViewSliceHost(context, token, stl, trail, deadlines) { ev -> events.trySend(ev) }.also { it.start() }
            }
            job.host = host

            val sink = GcodeSink(part, maxGcodeBytes)
            val outcome: SliceProgress = try {
                val started = System.nanoTime()
                var lastEvent = started
                var sliceSent = false
                var result: SliceProgress? = null
                while (result == null) {
                    val now = System.nanoTime()
                    val waitMs = LocalSliceRules.waitBudgetMs(sliceSent, (now - started) / 1_000_000, (now - lastEvent) / 1_000_000, deadlines)
                    val ev = if (waitMs <= 0) null else withTimeoutOrNull(waitMs) { events.receive() }
                    if (ev == null) {
                        val elapsed = (System.nanoTime() - started) / 1_000_000
                        result = SliceProgress.Failed(LocalSliceRules.stallMessage(sliceSent, elapsed, deadlines, trail.last(6)))
                        break
                    }
                    lastEvent = System.nanoTime()
                    when (ev) {
                        is BridgeEvent.Ready -> if (!sliceSent) {
                            sliceSent = true
                            withContext(Dispatchers.Main) { host.send(BridgeProtocol.sliceMessage(request.jobId, token, settings, maxGcodeBytes)) }
                        }
                        is BridgeEvent.Progress -> if (ev.jobId == request.jobId) emit(SliceProgress.Running(ev.percent.coerceIn(3, 99), AppText.get(ev.stage)))
                        is BridgeEvent.Chunk -> if (ev.jobId == request.jobId) withContext(Dispatchers.IO) { sink.append(ev.seq, ev.data) }
                        is BridgeEvent.Error -> if (ev.jobId == null || ev.jobId == request.jobId) {
                            result = SliceProgress.Failed(BridgeProtocol.userMessage(ev) + LocalSliceRules.trailSuffix(trail.last(4)))
                        }
                        is BridgeEvent.Cancelled -> if (ev.jobId == request.jobId) result = SliceProgress.Cancelled
                        is BridgeEvent.Done -> if (ev.jobId == request.jobId) {
                            val sha = withContext(Dispatchers.IO) { sink.finish() }
                            result = finishPlate(ev, sha, part, dest, plateId, options, mesh, input)
                        }
                        is BridgeEvent.Boot, is BridgeEvent.Log, is BridgeEvent.Heartbeat -> Unit // só mantêm o watchdog vivo
                    }
                }
                result!!
            } catch (e: IllegalStateException) {
                SliceProgress.Failed(AppText.get("O fatiador do celular devolveu um G-code inválido: {0}", e.message))
            } finally {
                sink.close()
            }
            if (outcome is SliceProgress.Failed) android.util.Log.e(WebViewSliceHost.TAG, "falhou: ${outcome.reason}")
            else android.util.Log.i(WebViewSliceHost.TAG, "fim: ${outcome::class.simpleName}")
            emit(outcome)
        } finally {
            withContext(NonCancellable) {
                active.remove(request.jobId)
                events.close()
                job.host?.let { h -> withContext(Dispatchers.Main) { h.destroy() } }
                withContext(Dispatchers.IO) {
                    stl.delete()
                    part.delete()
                }
                mutex.unlock()
            }
        }
    }

    private suspend fun finishPlate(
        ev: BridgeEvent.Done, sha: String, part: File, dest: File, plateId: Int,
        options: LocalSliceOptions, mesh: PreparedMesh, original: File,
    ): SliceProgress = withContext(Dispatchers.IO) {
        if (part.length() == 0L) return@withContext SliceProgress.Failed(AppText.get("O fatiador do celular não gerou G-code."))
        dest.delete()
        if (!part.renameTo(dest)) return@withContext SliceProgress.Failed(AppText.get("Não foi possível salvar o G-code no aparelho."))
        // Miniatura para a tela da Q2 (o Kiri não gera). Reescreve o arquivo: o SHA-256 é o do arquivo FINAL, que é
        // o que o pré-voo verifica e o que o upload confere (checksum) — nunca o do arquivo antes da injeção.
        val thumbEmbedded = LocalGcodeThumbnail.embed(dest, original, plateId, mesh.stl)
        if (!thumbEmbedded) android.util.Log.w(WebViewSliceHost.TAG, "G-code sem miniatura (não foi possível gerar/injetar)")
        val finalSha = if (thumbEmbedded) sha256Of(dest) else sha
        val warnings = buildList {
            add(AppText.get("Experimental: fatiado no celular com Kiri:Moto {0}; não foi comparado ao QIDI Studio.", ENGINE_VERSION))
            if (options.projectProcess != null) add(AppText.get("Camada do projeto: {0} mm", java.lang.String.format(AppText.locale(), "%.2f", options.layerMm)))
            add(LocalSliceRules.placementNote(mesh))
            addAll(mesh.warnings)
            addAll(ev.warnings)
        }
        val plate = SlicedPlate(
            plateId = plateId,
            gcodePath = dest.absolutePath,
            sha256 = finalSha,
            estimatedTimeSec = ev.stats.timeSec,
            filamentGrams = ev.stats.filamentMm?.let { options.material.gramsFor(it) },
            layerCount = ev.stats.layers.takeIf { it > 0 },
            warnings = warnings,
        )
        SliceProgress.Done(
            gcodePath = dest.absolutePath,
            sha256 = finalSha,
            engineId = engineId,
            engineVersion = ENGINE_VERSION,
            plates = listOf(plate),
            experimental = true,
        )
    }

    /**
     * Para a UI, antes de fatiar: placas (nome, nº de objetos, miniatura, tamanho, se cabe na Q2),
     * produtor e sugestão de material/qualidade tirada do projeto. Não abre o WebView.
     */
    suspend fun inspect(inputPath: String, fileName: String?): Result<ModelInspection> = withContext(Dispatchers.IO) {
        try {
            Result.success(MeshInput.inspect(File(inputPath), fileName, limits))
        } catch (e: MeshInputException) {
            Result.failure(e)
        }
    }

    /** Grava a miniatura PNG da placa (de [inspect]) em [dest]; false se o projeto não tiver. */
    suspend fun plateThumbnail(inputPath: String, plate: PlateInfo, dest: File): Boolean =
        withContext(Dispatchers.IO) { MeshInput.extractThumbnail(File(inputPath), plate, dest) }

    override suspend fun cancel(jobId: String) {
        val job = active[jobId] ?: return
        job.host?.let { h -> withContext(Dispatchers.Main) { h.send(BridgeProtocol.cancelMessage(jobId)) } }
        job.events.trySend(BridgeEvent.Cancelled(jobId))
    }

    companion object {
        const val ENGINE_ID = "phone-kiri-moto"
        /** Versão do grid-apps empacotada em assets/slicer-local (ver LICENSE-NOTICE.txt). */
        const val ENGINE_VERSION = Q2LocalProfile.KIRI_VERSION
    }
}
