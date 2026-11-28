package app.qiwi.q2.slicer.remote

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceEngine
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.domain.slicing.SlicedPlate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Motor "Meu servidor": fatia no servidor pessoal QIWI (OrcaSlicer CLI) pela LAN.
 * Nunca envia nada à impressora; o G-code baixado ainda passa pelo pré-voo no app.
 */
class RemoteSliceEngine(
    private val client: QiwiSlicerClient,
    private val outputDir: File,
    private val profileId: String = "qidi-q2",
    private val pollIntervalMs: Long = 1_000,
    private val maxWaitMs: Long = 30 * 60_000,
    /**
     * Motores ("orca-cli@<versão>") que o PRÓPRIO APP considera validados para [profileId] após
     * paridade com o QIDI Studio. O que o servidor declara em `validatedProfiles` é ignorado:
     * a validação não pode depender de algo que o servidor afirma sobre si mesmo.
     */
    private val appValidatedEngines: Set<String> = emptySet(),
) : SliceEngine {
    override val engineId: String = "orca-cli@" + client.base.host

    private val remoteIds = ConcurrentHashMap<String, String>()
    @Volatile var lastCapabilities: CapabilitiesDto? = null
        private set

    override suspend fun capabilities(): SliceCapabilities = try {
        val caps = client.capabilities().also { lastCapabilities = it }
        val profile = caps.profiles.firstOrNull { it.id == profileId }
        val implemented = caps.features.filter { it.status == "implemented" }.map { it.id }.toSet()
        val features = buildSet {
            if ("stl-input" in implemented || "stl" in caps.inputFormats) add(SliceFeature.STL)
            if ("3mf-input" in implemented || "3mf" in caps.inputFormats) add(SliceFeature.THREE_MF)
            if ("plate-selection" in implemented) add(SliceFeature.MULTI_PLATE)
            if ("painted-supports" in implemented) add(SliceFeature.PAINTED_SUPPORTS)
            if ("multicolor-qidi-box" in implemented) add(SliceFeature.MULTI_COLOR)
            add(SliceFeature.TREE_SUPPORTS) // suporte do próprio OrcaSlicer
        }
        val unavailable = when {
            caps.engine.isMock -> AppText.get("servidor em modo demonstração (motor falso)")
            !caps.engine.available -> AppText.get("OrcaSlicer indisponível no servidor: {0}", caps.engine.detail)
            profile == null -> AppText.get("perfil {0} não encontrado no servidor", profileId)
            !profile.usable -> AppText.get("perfil {0} com problemas: {1}", profileId, profile.problems.joinToString())
            else -> null
        }
        SliceCapabilities(
            engineId = engineId,
            engineVersion = caps.engine.version,
            location = EngineLocation.HOME_SERVER,
            features = features,
            validatedProfiles = if (isAppValidated(caps.engine.version)) setOf(profileId) else emptySet(),
            available = unavailable == null,
            unavailableReason = unavailable,
            requiresConsent = false,
            costNote = AppText.get("Seu PC; sem custo"),
            isMock = caps.engine.isMock,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SliceCapabilities(engineId, null, EngineLocation.HOME_SERVER, emptySet(), emptySet(), false,
            (e as? SlicerException)?.message ?: AppText.get("servidor de fatiamento inacessível"))
    }

    private fun isAppValidated(version: String?) = version != null && "orca-cli@$version" in appValidatedEngines

    /** Resolve "fast|balanced|detailed|strong" para o nome do preset do servidor, se houver mapa. */
    private fun processPresetFor(key: String): String? {
        val q = lastCapabilities?.profiles?.firstOrNull { it.id == profileId }?.qualityPresets.orEmpty()
        return q[key] ?: key.takeIf { k -> lastCapabilities?.profiles?.any { p -> p.presets.any { it.kind == "process" && it.name == k } } == true }
    }

    override fun slice(request: SliceRequest): Flow<SliceProgress> = flow {
        val input = request.inputPath?.let(::File)
        if (input == null || !input.isFile) { emit(SliceProgress.Failed(AppText.get("Arquivo do modelo não encontrado no aparelho."))); return@flow }
        if (!request.consent) { emit(SliceProgress.Failed(AppText.get("É preciso confirmar o envio do modelo ao seu servidor."))); return@flow }
        if (lastCapabilities == null) capabilities()
        val preserveProject = request.preset == "profile" && (SliceFeature.THREE_MF in request.requiredFeatures || input.extension.equals("3mf", ignoreCase = true))
        if (preserveProject && lastCapabilities?.features?.none { it.id == "project-process-intent" && it.status == "implemented" } != false) {
            emit(SliceProgress.Failed(AppText.get("Atualize o servidor para preservar as configurações do projeto 3MF.")))
            return@flow
        }
        outputDir.mkdirs()
        var remoteId: String? = null
        try {
            emit(SliceProgress.Running(0, AppText.get("Enviando modelo ao servidor")))
            val manifest = SliceManifestDto(
                profileId = profileId,
                plateIds = request.plateIds,
                preset = PresetSelectionDto(
                    process = processPresetFor(request.preset),
                    filaments = request.filamentPresets.ifEmpty { null },
                ).takeIf { it.process != null || it.filaments != null },
                bedType = request.bedType,
                supports = request.supports,
                idempotencyKey = "qiwi-" + request.jobId.filter { it.isLetterOrDigit() || it == '-' }.take(100).padEnd(8, '0'),
                consent = true,
                preserveProjectProcess = true.takeIf { preserveProject },
            )
            var st = checked(client.createSlice(input, request.inputFileName ?: input.name, manifest))
            remoteId = st.id
            remoteIds[request.jobId] = st.id
            val started = System.currentTimeMillis()
            while (!st.isTerminal) {
                emit(SliceProgress.Running((st.progress * 100).toInt().coerceIn(1, 99), if (st.state == "queued") AppText.get("Na fila do servidor") else AppText.get("Fatiando com OrcaSlicer")))
                if (System.currentTimeMillis() - started > maxWaitMs) {
                    withContext(NonCancellable) { runCatching { client.cancel(st.id) } }
                    emit(SliceProgress.Failed(AppText.get("O fatiamento demorou demais e foi cancelado."))); return@flow
                }
                delay(pollIntervalMs)
                st = checked(client.status(st.id), expectedId = remoteId)
            }
            when (st.state) {
                "cancelled" -> emit(SliceProgress.Cancelled)
                "failed" -> emit(SliceProgress.Failed(st.error?.message?.let { AppText.get("O OrcaSlicer não conseguiu fatiar: {0}", it) } ?: AppText.get("Falha no fatiamento.")))
                else -> {
                    if (st.engine?.isMock == true || st.artifacts.any { it.isMock }) {
                        emit(SliceProgress.Failed(AppText.get("O servidor está em modo demonstração; o G-code não é imprimível."))); return@flow
                    }
                    if (st.artifacts.isEmpty()) { emit(SliceProgress.Failed(AppText.get("O servidor não devolveu G-code."))); return@flow }
                    val ids = st.artifacts.map { it.plateId }
                    if (ids.size != ids.toSet().size || (request.plateIds.isNotEmpty() && ids.toSet() != request.plateIds.toSet())) {
                        emit(SliceProgress.Failed("O servidor devolveu placas inesperadas; resultado descartado.")); return@flow
                    }
                    emit(SliceProgress.Running(99, AppText.get("Baixando G-code")))
                    val plates = st.artifacts.sortedBy { it.plateId }.map { a ->
                        // Nome a partir do id LOCAL do pedido: nunca de dados do servidor (path traversal).
                        val safeJob = request.jobId.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "job" }
                        val dest = File(outputDir, "${safeJob}_placa${a.plateId}.gcode")
                        check(dest.canonicalFile.parentFile == outputDir.canonicalFile) { AppText.get("destino fora da pasta de saída") }
                        client.downloadArtifact(a, dest)
                        SlicedPlate(
                            plateId = a.plateId,
                            gcodePath = dest.absolutePath,
                            sha256 = a.sha256,
                            estimatedTimeSec = a.estimatedTimeSeconds,
                            filamentGrams = a.filamentGrams,
                            layerCount = a.layerCount,
                            warnings = st.warnings + a.validation?.issues.orEmpty().map { it.message },
                        )
                    }
                    emit(SliceProgress.Done(
                        gcodePath = plates.first().gcodePath,
                        sha256 = plates.first().sha256,
                        engineId = engineId,
                        engineVersion = st.engine?.version,
                        plates = plates,
                        experimental = !isAppValidated(st.engine?.version),
                    ))
                }
            }
        } catch (e: CancellationException) {
            remoteId?.let { id -> withContext(NonCancellable) { runCatching { client.cancel(id) } } }
            throw e
        } catch (e: SlicerException) {
            remoteId?.let { id -> withContext(NonCancellable) { runCatching { client.cancel(id) } } }
            emit(SliceProgress.Failed(e.message ?: AppText.get("Falha no servidor de fatiamento.")))
        } catch (e: IllegalStateException) {
            remoteId?.let { id -> withContext(NonCancellable) { runCatching { client.cancel(id) } } }
            emit(SliceProgress.Failed(AppText.get("Resposta inválida do servidor: {0}", e.message)))
        } finally {
            remoteIds.remove(request.jobId)
        }
    }

    /** Valida dados vindos do servidor antes de usar (id usado em URLs; estado conhecido). */
    private fun checked(st: SliceStatusDto, expectedId: String? = null): SliceStatusDto {
        check(SAFE_ID.matches(st.id)) { AppText.get("identificador de job inválido") }
        check(expectedId == null || st.id == expectedId) { AppText.get("identificador de job inválido") }
        check(st.state in setOf("queued", "running", "completed", "failed", "cancelled")) { AppText.get("estado desconhecido: {0}", st.state) }
        return st
    }

    override suspend fun cancel(jobId: String) {
        remoteIds[jobId]?.let { runCatching { client.cancel(it) } }
    }

    private companion object {
        val SAFE_ID = Regex("^[0-9a-fA-F-]{8,64}$")
    }
}
