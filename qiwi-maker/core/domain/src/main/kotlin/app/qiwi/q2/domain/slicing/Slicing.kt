package app.qiwi.q2.domain.slicing

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.flow.Flow

enum class EngineLocation(private val labelSource: String) { PHONE("Neste celular"), HOME_SERVER("Meu servidor"), CLOUD("Nuvem") ;
    val label: String get() = AppText.get(labelSource)
}

enum class SliceFeature(private val labelSource: String) {
    STL("STL"), THREE_MF("3MF"), OBJ("OBJ"),
    MULTI_PLATE("Várias placas"), MULTI_COLOR("Multicor"), PAINTED_SUPPORTS("Suportes pintados"),
    TREE_SUPPORTS("Suporte em árvore"), MODIFIERS("Modificadores"),
;
    val label: String get() = AppText.get(labelSource)
}

data class SliceCapabilities(
    val engineId: String,
    val engineVersion: String?,
    val location: EngineLocation,
    val features: Set<SliceFeature>,
    /** Combinações (perfil-alvo) cuja saída foi comparada com o QIDI Studio (Plano §37). */
    val validatedProfiles: Set<String>,
    val available: Boolean,
    val unavailableReason: String? = null,
    val requiresConsent: Boolean = false,
    val costNote: String? = null,
    /** Motor de demonstração: nunca gera G-code enviável. */
    val isMock: Boolean = false,
)

data class SliceRequest(
    val jobId: String,
    val modelSha256: String,
    val targetProfileId: String,
    val requiredFeatures: Set<SliceFeature>,
    val plateIds: List<Int>,
    /** Preset de processo (nome do motor) ou chave de qualidade (fast|balanced|detailed|strong). */
    val preset: String,
    /** Arquivo local do modelo (STL/3MF) a fatiar. */
    val inputPath: String? = null,
    val inputFileName: String? = null,
    val filamentPresets: List<String> = emptyList(),
    val bedType: String? = null,
    /** Suportes: profile|off|auto|painted (null = do perfil). */
    val supports: String? = null,
    /** O usuário consentiu enviar o modelo a este motor (obrigatório para servidor/nuvem). */
    val consent: Boolean = false,
)

/** Um G-code produzido para uma placa. */
data class SlicedPlate(
    val plateId: Int,
    val gcodePath: String,
    val sha256: String,
    val estimatedTimeSec: Long? = null,
    val filamentGrams: Double? = null,
    val layerCount: Int? = null,
    val warnings: List<String> = emptyList(),
)

sealed class SliceProgress {
    data class Running(val percent: Int, val stage: String) : SliceProgress()
    data class Done(
        val gcodePath: String,
        val sha256: String,
        val engineId: String,
        val engineVersion: String?,
        val plates: List<SlicedPlate> = emptyList(),
        val experimental: Boolean = false,
    ) : SliceProgress()
    data class Failed(val reason: String) : SliceProgress()
    data object Cancelled : SliceProgress()
}

interface SliceEngine {
    val engineId: String
    suspend fun capabilities(): SliceCapabilities
    fun slice(request: SliceRequest): Flow<SliceProgress>
    suspend fun cancel(jobId: String)
}

enum class RouteMode(private val labelSource: String) { AUTO("Automático"), PHONE("Neste celular"), HOME_SERVER("Meu servidor"), CLOUD("Nuvem") ;
    val label: String get() = AppText.get(labelSource)
}

sealed class RouteDecision {
    /**
     * [experimental] = o motor não foi comparado ao QIDI Studio para este perfil; o G-code pode ser
     * enviado à impressora (sem iniciar), mas o início continua exigindo motor validado (P0-03).
     */
    data class Use(
        val engine: SliceCapabilities,
        val reason: String,
        val alternatives: List<SliceCapabilities>,
        val experimental: Boolean = false,
    ) : RouteDecision()
    data class NoEngine(val reasons: List<String>, val suggestions: List<String>) : RouteDecision()
}

/**
 * Slice Router determinístico (Plano §7 e §19). Só escolhe motores disponíveis, que suportam
 * TODAS as funções pedidas e que foram validados para o perfil-alvo. Nunca improvisa G-code.
 */
object SliceRouter {
    private val autoPreference = listOf(EngineLocation.PHONE, EngineLocation.HOME_SERVER, EngineLocation.CLOUD)

    fun route(
        mode: RouteMode,
        targetProfileId: String,
        required: Set<SliceFeature>,
        engines: List<SliceCapabilities>,
        cloudConsentGiven: Boolean = false,
        /** Aceitar motores ainda não validados contra o QIDI Studio (modo experimental, escolha do usuário). */
        allowUnvalidated: Boolean = false,
    ): RouteDecision {
        val reasons = mutableListOf<String>()
        val candidates = engines.sortedBy { it.engineId }.filter { e ->
            val why = rejectReason(e, targetProfileId, required, cloudConsentGiven, allowUnvalidated)
            if (why != null) reasons += "${e.location.label} (${e.engineId}): $why"
            why == null
        }
        val wanted = when (mode) {
            RouteMode.AUTO -> null
            RouteMode.PHONE -> EngineLocation.PHONE
            RouteMode.HOME_SERVER -> EngineLocation.HOME_SERVER
            RouteMode.CLOUD -> EngineLocation.CLOUD
        }
        fun byPreference(pool: List<SliceCapabilities>) =
            autoPreference.firstNotNullOfOrNull { loc -> pool.firstOrNull { it.location == loc } }
        val validated = candidates.filter { targetProfileId in it.validatedProfiles }
        // No automático, um motor validado sempre vence um experimental.
        val pick = if (wanted != null) {
            validated.firstOrNull { it.location == wanted } ?: candidates.firstOrNull { it.location == wanted }
        } else {
            byPreference(validated) ?: byPreference(candidates)
        }
        if (pick != null) {
            val experimental = targetProfileId !in pick.validatedProfiles
            val base = if (mode == RouteMode.AUTO) AppText.get("Escolhido automaticamente: {0}.", pick.location.label)
            else AppText.get("Escolhido por você: {0}.", pick.location.label)
            val why = if (experimental) AppText.get("{0} Experimental: este motor ainda não foi comparado ao QIDI Studio; o arquivo pode ser enviado, mas o início fica bloqueado.", base)
            else AppText.get("{0} Motor validado para este perfil.", base)
            return RouteDecision.Use(pick, why, candidates - pick, experimental)
        }
        if (engines.isEmpty()) reasons += AppText.get("Nenhum motor de fatiamento configurado.")
        if (wanted != null && candidates.isNotEmpty()) reasons += AppText.get("{0} não atende; há alternativa compatível.", wanted.label)
        val suggestions = buildList {
            if (candidates.isNotEmpty()) add(AppText.get("Use \"{0}\", que atende a este pedido.", candidates.first().location.label))
            if (SliceFeature.MULTI_COLOR in required) add(AppText.get("Ajuste o projeto para uma cor ou escolha um motor compatível com multicor."))
            if (engines.none { it.location == EngineLocation.HOME_SERVER && it.available }) add(AppText.get("Configure o servidor pessoal QIWI Maker (OrcaSlicer CLI) no seu computador."))
            add(AppText.get("Fatie no QIDI Studio e importe o G-code gerado para a Q2."))
        }
        return RouteDecision.NoEngine(reasons, suggestions)
    }

    private fun rejectReason(e: SliceCapabilities, target: String, required: Set<SliceFeature>, consent: Boolean, allowUnvalidated: Boolean): String? = when {
        e.isMock -> AppText.get("motor de demonstração não gera arquivo imprimível")
        !e.available -> e.unavailableReason ?: AppText.get("indisponível")
        target !in e.validatedProfiles && !allowUnvalidated -> AppText.get("ainda não validado para este perfil de impressora (ative o modo experimental para usar)")
        !e.features.containsAll(required) -> AppText.get("não suporta ") + (required - e.features).joinToString { it.label }
        e.location == EngineLocation.CLOUD && e.requiresConsent && !consent -> AppText.get("requer seu consentimento para enviar o modelo")
        else -> null
    }
}
