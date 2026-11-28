package app.qiwi.q2.android.slicer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.slicer.remote.CapabilitiesDto
import app.qiwi.q2.slicer.remote.PresetCapabilityDto
import app.qiwi.q2.slicer.remote.ProfileCapabilityDto

/** Chaves de qualidade do contrato do servidor (profiles[].qualityPresets). */
enum class QualityKey(val key: String, private val labelSource: String, private val descriptionSource: String) {
    FAST("fast", "Rápida", "Camadas mais altas, menos tempo."),
    BALANCED("balanced", "Equilibrada", "Padrão para a maioria das peças."),
    DETAILED("detailed", "Detalhada", "Camadas finas, mais tempo."),
    STRONG("strong", "Resistente", "Mais paredes e preenchimento."),
;
    val label: String get() = AppText.get(labelSource)
    val description: String get() = AppText.get(descriptionSource)
}

data class QualityOption(val quality: QualityKey, val presetName: String?) {
    val available: Boolean get() = presetName != null
}

data class FilamentGroup(val type: String, val presets: List<String>)

/** Resumo do "Testar servidor" (Configurações → Servidor de fatiamento). */
data class ServerSummary(
    val serverVersion: String,
    val engineId: String,
    val engineVersion: String?,
    val engineAvailable: Boolean,
    val engineDetail: String,
    val isMock: Boolean,
    val profileFound: Boolean,
    val profileUsable: Boolean,
    val profileProblems: List<String>,
    val presetCount: Int,
    /** Perfil qidi-q2 ainda não comparado ao QIDI Studio. */
    val experimental: Boolean,
    val notes: List<String>,
) {
    val ready: Boolean get() = engineAvailable && !isMock && profileUsable
}

/**
 * Seleções do Preparar a partir das capacidades REAIS do servidor (nada inventado no app).
 * Funções puras, testadas em SlicerOptionsTest.
 */
object SlicerOptions {
    const val PROFILE_ID = "qidi-q2"
    const val DEFAULT_BED = "Textured PEI Plate"

    /** Valores aceitos pelo contrato (bedType do manifesto). */
    val BED_TYPES = listOf(
        "Textured PEI Plate", "Cool Plate", "Engineering Plate", "High Temp Plate", "Textured Cool Plate", "Supertack Plate",
    )

    /** Localized display text; selections continue to use the unmodified protocol identifier. */
    fun bedLabel(type: String): String = when (type) {
        "Textured PEI Plate" -> AppText.get("Mesa PEI texturizada")
        "Cool Plate" -> AppText.get("Mesa fria")
        "Engineering Plate" -> AppText.get("Mesa de engenharia")
        "High Temp Plate" -> AppText.get("Mesa de alta temperatura")
        "Textured Cool Plate" -> AppText.get("Mesa fria texturizada")
        "Supertack Plate" -> AppText.get("Mesa SuperTack")
        else -> type
    }

    private val MATERIAL_ORDER = listOf("PLA", "PETG", "ABS", "ASA", "TPU", "PA", "PC")
    private val MATERIAL_IN_NAME = Regex("""(?i)\b(PLA|PETG|ABS|ASA|TPU|PA\d*|PC|PET|PVA|HIPS)\b""")

    fun profile(caps: CapabilitiesDto?): ProfileCapabilityDto? = caps?.profiles?.firstOrNull { it.id == PROFILE_ID }

    fun summarize(caps: CapabilitiesDto): ServerSummary {
        val p = profile(caps)
        return ServerSummary(
            serverVersion = caps.serverVersion,
            engineId = caps.engine.id,
            engineVersion = caps.engine.version,
            engineAvailable = caps.engine.available,
            engineDetail = caps.engine.detail,
            isMock = caps.engine.isMock,
            profileFound = p != null,
            profileUsable = p?.usable == true,
            profileProblems = p?.problems.orEmpty(),
            presetCount = p?.presets?.size ?: 0,
            experimental = PROFILE_ID !in caps.validatedProfiles,
            notes = caps.notes,
        )
    }

    /** Tipo do filamento: campo do servidor ou, se faltar, inferido do nome. */
    fun filamentTypeOf(p: PresetCapabilityDto): String {
        p.filamentType?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.uppercase() }
        return MATERIAL_IN_NAME.find(p.name)?.groupValues?.get(1)?.uppercase() ?: AppText.get("Outros")
    }

    /** Presets de filamento sem problemas, agrupados por tipo (PLA primeiro). */
    fun filamentGroups(profile: ProfileCapabilityDto?): List<FilamentGroup> {
        val presets = profile?.presets.orEmpty().filter { it.kind.equals("filament", ignoreCase = true) && it.problems.isEmpty() }
        return presets.groupBy { filamentTypeOf(it) }
            .map { (type, list) -> FilamentGroup(type, list.map { it.name }.distinct().sorted()) }
            .sortedWith(compareBy<FilamentGroup>({ MATERIAL_ORDER.indexOf(it.type).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.type }))
    }

    /** Padrão: PLA genérico, senão QIDI PLA, senão o primeiro PLA, senão o primeiro da lista. */
    fun defaultFilament(groups: List<FilamentGroup>): String? {
        val pla = groups.firstOrNull { it.type == "PLA" }?.presets.orEmpty()
        return pla.firstOrNull { it.contains("generic pla", ignoreCase = true) }
            ?: pla.firstOrNull { it.contains("qidi pla", ignoreCase = true) && !it.contains("cf", ignoreCase = true) }
            ?: pla.firstOrNull()
            ?: groups.firstOrNull()?.presets?.firstOrNull()
    }

    fun qualityOptions(profile: ProfileCapabilityDto?): List<QualityOption> =
        QualityKey.entries.map { q -> QualityOption(q, profile?.qualityPresets?.get(q.key)?.takeIf { it.isNotBlank() }) }

    fun defaultQuality(options: List<QualityOption>): QualityKey? =
        options.firstOrNull { it.quality == QualityKey.BALANCED && it.available }?.quality
            ?: options.firstOrNull { it.available }?.quality

    fun defaultBed(): String = DEFAULT_BED

    /** Placas do modelo (inspeção do 3MF); STL tem uma placa. Padrão: a primeira. */
    fun plateOptions(plateIds: List<Int>?): List<Int> = plateIds.orEmpty().filter { it > 0 }.distinct().sorted().ifEmpty { listOf(1) }
}
