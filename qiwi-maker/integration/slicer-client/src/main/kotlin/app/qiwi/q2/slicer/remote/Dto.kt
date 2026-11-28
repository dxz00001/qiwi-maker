package app.qiwi.q2.slicer.remote

import kotlinx.serialization.Serializable

/** Contrato /v1 do slice-api (server/slicer-api/docs/openapi.json). Campos extras são ignorados. */
@Serializable
data class PresetSelectionDto(
    val machine: String? = null,
    val process: String? = null,
    val filaments: List<String>? = null,
    /** fast|balanced|detailed|strong (servidor ≥ 0.2.0); não combinar com [process]. */
    val quality: String? = null,
)

@Serializable
data class SliceManifestDto(
    val profileId: String,
    val targetPrinter: String = "qidi-q2",
    val requiredFeatures: List<String> = emptyList(),
    val plateIds: List<Int> = emptyList(),
    val preset: PresetSelectionDto? = null,
    val bedType: String? = null,
    /** profile|off|auto|painted (servidor ≥ 0.2.0). */
    val supports: String? = null,
    val idempotencyKey: String,
    val consent: Boolean,
    val engineVersion: String? = null,
    val printerFingerprint: String? = null,
    val preserveProjectProcess: Boolean? = null,
)

@Serializable
data class ErrorBodyDto(val code: String = "", val message: String = "")

@Serializable
data class ErrorResponseDto(val error: ErrorBodyDto? = null)

@Serializable
data class EngineRefDto(val id: String, val version: String? = null, val isMock: Boolean = false)

@Serializable
data class ValidationIssueDto(val code: String, val severity: String, val message: String)

@Serializable
data class GcodeValidationDto(
    val ok: Boolean = false,
    val isMock: Boolean = false,
    val sha256: String = "",
    val sizeBytes: Long = 0,
    val printerModel: String? = null,
    val generator: String? = null,
    val estimatedTime: String? = null,
    val filamentUsedG: String? = null,
    val layerCount: Int? = null,
    val toolChanges: Int? = null,
    val estimatedTimeSeconds: Long? = null,
    val filamentUsedGrams: Double? = null,
    val issues: List<ValidationIssueDto> = emptyList(),
)

@Serializable
data class ArtifactStatsDto(
    val estimatedTimeSeconds: Long? = null,
    val filamentUsedG: Double? = null,
    val filamentUsedMm: Double? = null,
    val layerCount: Int? = null,
    val maxZHeightMm: Double? = null,
)

@Serializable
data class ThumbnailDto(val url: String, val sha256: String = "", val sizeBytes: Long = 0, val width: Int? = null, val height: Int? = null, val mediaType: String = "image/png")

@Serializable
data class ArtifactDto(
    val id: String,
    val plateId: Int,
    val sha256: String,
    val sizeBytes: Long,
    val isMock: Boolean = false,
    val url: String,
    val validation: GcodeValidationDto? = null,
    val stats: ArtifactStatsDto? = null,
    val thumbnail: ThumbnailDto? = null,
) {
    val estimatedTimeSeconds: Long? get() = stats?.estimatedTimeSeconds ?: validation?.estimatedTimeSeconds
    val filamentGrams: Double? get() = stats?.filamentUsedG ?: validation?.filamentUsedGrams ?: validation?.filamentUsedG?.toDoubleOrNull()
    val layerCount: Int? get() = stats?.layerCount ?: validation?.layerCount
}

@Serializable
data class InputRefDto(val format: String = "", val sizeBytes: Long = 0, val sha256: String = "", val originalName: String = "", val sourcePrinterModel: String? = null)

@Serializable
data class SliceStatusDto(
    val id: String,
    val state: String,
    val progress: Double = 0.0,
    val plateIds: List<Int> = emptyList(),
    val engine: EngineRefDto? = null,
    val input: InputRefDto? = null,
    val warnings: List<String> = emptyList(),
    val error: ErrorBodyDto? = null,
    val artifacts: List<ArtifactDto> = emptyList(),
) {
    val isTerminal: Boolean get() = state in setOf("completed", "failed", "cancelled")
}

@Serializable
data class EngineCapabilityDto(val id: String, val version: String? = null, val isMock: Boolean = false, val available: Boolean = false, val detail: String = "")

@Serializable
data class PresetCapabilityDto(
    val kind: String,
    val name: String,
    val sha256: String = "",
    val printerModel: String? = null,
    val problems: List<String> = emptyList(),
    val layerHeightMm: Double? = null,
    val filamentType: String? = null,
    val filamentVendor: String? = null,
    val nozzleTemp: Double? = null,
    val bedTemp: Double? = null,
    val isDefault: Boolean = false,
    /** Preset criado pelo QIWI (não é da QIDI/Orca). */
    val derived: Boolean = false,
)

@Serializable
data class ProfileCapabilityDto(
    val id: String,
    val targetPrinter: String = "",
    val usable: Boolean = false,
    val validated: Boolean = false,
    val defaultBedType: String? = null,
    val problems: List<String> = emptyList(),
    val presets: List<PresetCapabilityDto> = emptyList(),
    val qualityPresets: Map<String, String?> = emptyMap(),
    val nozzleDiameterMm: Double? = null,
    val defaultProcess: String? = null,
    val defaultFilament: String? = null,
    val source: String? = null,
)

@Serializable
data class FeatureInfoDto(val id: String, val status: String, val note: String = "")

@Serializable
data class CapabilitiesDto(
    val apiVersion: String,
    val serverVersion: String = "",
    val engine: EngineCapabilityDto,
    val inputFormats: List<String> = emptyList(),
    val features: List<FeatureInfoDto> = emptyList(),
    val profiles: List<ProfileCapabilityDto> = emptyList(),
    val validatedProfiles: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
)

@Serializable
data class PairingExchangeDto(val token: String, val tokenType: String = "Bearer")
