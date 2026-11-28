package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.slicer.SlicerServerRepository
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceEngine
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.slicer.remote.CapabilitiesDto

/**
 * Motores de fatiamento conhecidos pelo app. "Meu servidor" vira o RemoteSliceEngine quando há
 * servidor pareado; celular e nuvem continuam indisponíveis com o motivo real.
 */
class EngineRegistry(private val server: SlicerServerRepository? = null) {

    /** Capacidades atuais: este celular (se o motor local existir), Meu PC (LAN) e Nuvem/remoto. */
    suspend fun engines(): List<SliceCapabilities> {
        val phone = runCatching { LocalEngineHook.provider?.invoke()?.capabilities() }.getOrNull()
            ?.copy(location = EngineLocation.PHONE) ?: PHONE_UNAVAILABLE
        val pc = server?.engine()?.capabilities() ?: SERVER_NOT_CONFIGURED
        val cloud = server?.remoteEngine()?.let { RelocatedEngine(it, EngineLocation.CLOUD).capabilities() } ?: CLOUD_UNAVAILABLE
        return listOf(phone, pc, cloud)
    }

    /** O motor do celular existe (o outro módulo registrou)? Quando não, a opção fica oculta. */
    val phoneEngineInstalled: Boolean get() = LocalEngineHook.provider != null

    /** Capacidades brutas do servidor (presets/qualidades) — consultadas se ainda não houver cache. */
    suspend fun serverCapabilities(): CapabilitiesDto? {
        val e = server?.engine() ?: server?.remoteEngine() ?: return null
        e.lastCapabilities?.let { return it }
        e.capabilities()
        return e.lastCapabilities
    }

    /** Motor executável para a capacidade escolhida pelo SliceRouter. */
    suspend fun engineFor(caps: SliceCapabilities): SliceEngine? = when (caps.location) {
        EngineLocation.HOME_SERVER -> server?.engine()?.takeIf { it.engineId == caps.engineId }
        EngineLocation.CLOUD -> server?.remoteEngine()?.takeIf { it.engineId == caps.engineId }?.let { RelocatedEngine(it, EngineLocation.CLOUD) }
        EngineLocation.PHONE -> LocalEngineHook.provider?.invoke()?.takeIf { it.engineId == caps.engineId }
        else -> null
    }

    companion object {
        val PHONE_UNAVAILABLE = SliceCapabilities(
            engineId = "phone-orca-core",
            engineVersion = null,
            location = EngineLocation.PHONE,
            features = setOf(SliceFeature.STL, SliceFeature.THREE_MF),
            validatedProfiles = emptySet(),
            available = false,
            unavailableReason = AppText.get("Em breve: preparar no próprio celular"),
        )
        val SERVER_NOT_CONFIGURED = SliceCapabilities(
            engineId = "home-orca-cli",
            engineVersion = null,
            location = EngineLocation.HOME_SERVER,
            features = setOf(SliceFeature.STL, SliceFeature.THREE_MF, SliceFeature.OBJ, SliceFeature.MULTI_PLATE, SliceFeature.TREE_SUPPORTS),
            validatedProfiles = emptySet(),
            available = false,
            unavailableReason = AppText.get("Servidor pessoal não configurado"),
        )
        val CLOUD_UNAVAILABLE = SliceCapabilities(
            engineId = "qiwi-cloud",
            engineVersion = null,
            location = EngineLocation.CLOUD,
            features = setOf(SliceFeature.STL, SliceFeature.THREE_MF, SliceFeature.OBJ, SliceFeature.MULTI_PLATE),
            validatedProfiles = emptySet(),
            available = false,
            unavailableReason = AppText.get("Nenhum servidor remoto pareado"),
            requiresConsent = true,
        )

        /** Lista sem servidor (estado inicial e testes). */
        fun unavailableEngines(): List<SliceCapabilities> = listOf(PHONE_UNAVAILABLE, SERVER_NOT_CONFIGURED, CLOUD_UNAVAILABLE)
    }
}

/**
 * Ponto de integração do motor de fatiamento NO CELULAR (entregue por outro módulo,
 * `app.qiwi.q2.android.slicing.local`). Ele registra aqui um provedor do seu `LocalSliceEngine`;
 * sem registro, a opção "Este celular" fica oculta e o roteador a trata como indisponível.
 */
object LocalEngineHook {
    @Volatile var provider: (suspend () -> SliceEngine?)? = null
}

/** O mesmo servidor rodando fora da LAN aparece como "Nuvem / remoto" (exige o consentimento do pareamento). */
class RelocatedEngine(private val delegate: SliceEngine, private val location: EngineLocation) : SliceEngine {
    override val engineId: String get() = delegate.engineId
    override suspend fun capabilities(): SliceCapabilities = delegate.capabilities().copy(location = location, requiresConsent = location == EngineLocation.CLOUD)
    override fun slice(request: app.qiwi.q2.domain.slicing.SliceRequest) = delegate.slice(request)
    override suspend fun cancel(jobId: String) = delegate.cancel(jobId)
}

/**
 * "Automático" do QIWI: Meu PC na LAN → Nuvem/remoto → Este celular, preferindo sempre um motor
 * validado. Usa o SliceRouter do core para cada local (mesmas regras e allowlist). Puro, testado.
 *
 * Sem PC nem nuvem disponíveis, o Automático usa "Este celular" sem perguntar ([phoneFallback]):
 * o resultado continua marcado como experimental (o arquivo pode ser enviado sem iniciar; o início
 * segue bloqueado pela OperationPolicy até haver motor validado, e o envio exige a confirmação do perfil).
 */
object AppRouting {
    val AUTO_ORDER = listOf(
        app.qiwi.q2.domain.slicing.RouteMode.HOME_SERVER,
        app.qiwi.q2.domain.slicing.RouteMode.CLOUD,
        app.qiwi.q2.domain.slicing.RouteMode.PHONE,
    )

    fun route(
        mode: app.qiwi.q2.domain.slicing.RouteMode,
        targetProfileId: String,
        required: Set<SliceFeature>,
        engines: List<SliceCapabilities>,
        cloudConsentGiven: Boolean,
        allowUnvalidated: Boolean,
        phoneFallback: Boolean = true,
    ): app.qiwi.q2.domain.slicing.RouteDecision {
        val router = app.qiwi.q2.domain.slicing.SliceRouter
        if (mode == app.qiwi.q2.domain.slicing.RouteMode.PHONE && phoneFallback) {
            // Escolher "Este celular" no seletor já é a escolha consciente do motor experimental do aparelho.
            return router.route(mode, targetProfileId, required, engines, cloudConsentGiven, allowUnvalidated = true)
        }
        if (mode != app.qiwi.q2.domain.slicing.RouteMode.AUTO) {
            return router.route(mode, targetProfileId, required, engines, cloudConsentGiven, allowUnvalidated)
        }
        val tries = AUTO_ORDER.map { router.route(it, targetProfileId, required, engines, cloudConsentGiven, allowUnvalidated) }
        val uses = tries.filterIsInstance<app.qiwi.q2.domain.slicing.RouteDecision.Use>()
        val pick = uses.firstOrNull { !it.experimental } ?: uses.firstOrNull()
            ?: return phoneOnly(targetProfileId, required, engines, cloudConsentGiven, phoneFallback)
                ?: router.route(mode, targetProfileId, required, engines, cloudConsentGiven, allowUnvalidated)
        return pick.copy(reason = AppText.get("Automático: {0}. ", pick.engine.location.label) + pick.reason.substringAfter(". ", ""))
    }

    /** Celular como único lugar disponível (nenhum PC/nuvem respondendo): usa-o, marcado experimental. */
    private fun phoneOnly(
        targetProfileId: String,
        required: Set<SliceFeature>,
        engines: List<SliceCapabilities>,
        cloudConsentGiven: Boolean,
        enabled: Boolean,
    ): app.qiwi.q2.domain.slicing.RouteDecision.Use? {
        if (!enabled) return null
        if (engines.any { it.available && !it.isMock && it.location != EngineLocation.PHONE }) return null
        val d = app.qiwi.q2.domain.slicing.SliceRouter.route(
            app.qiwi.q2.domain.slicing.RouteMode.PHONE, targetProfileId, required, engines, cloudConsentGiven, allowUnvalidated = true,
        ) as? app.qiwi.q2.domain.slicing.RouteDecision.Use ?: return null
        return d.copy(reason = AppText.get("Automático: {0} (não há PC nem nuvem configurados). ", EngineLocation.PHONE.label) + d.reason.substringAfter(". ", ""))
    }
}
