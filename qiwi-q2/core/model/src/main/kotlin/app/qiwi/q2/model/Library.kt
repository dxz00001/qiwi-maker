package app.qiwi.q2.model

import app.qiwi.q2.model.AppText

import kotlinx.serialization.Serializable

@Serializable
enum class ModelSourceType(private val labelSource: String) {
    LOCAL("Arquivo local"),
    MAKERWORLD("MakerWorld"),
    CREALITY("Creality Cloud"),
    PRINTABLES("Printables"),
    THINGIVERSE("Thingiverse"),
    GENERIC("Link"),
    DEMO("Demonstração"),
;
    val label: String get() = AppText.get(labelSource)
}

@Serializable
enum class ModelFormat { STL, THREE_MF, OBJ, STEP, GCODE, LINK_ONLY, UNKNOWN }

/** Link reconhecido de catálogo. Um link não é um objeto imprimível (Plano §34). */
@Serializable
data class CatalogLink(
    val source: ModelSourceType,
    val canonicalUrl: String,
    val externalId: String?,
    val profileId: String?,
    val slugTitle: String?,
)

/** Estados do trabalho (Plano §15 e §39.2). */
enum class JobState {
    DRAFT, VALIDATING, INCOMPATIBLE, READY_TO_SLICE, SLICING, STALLED, PREVIEW_READY, APPROVED,
    UPLOADING, UPLOADED, START_CONFIRMATION, PRINTING, PAUSED,
    COMPLETED, CANCELLED, ERROR, INTERRUPTED, UNKNOWN_REMOTE;

    val isTerminal: Boolean get() = this in setOf(COMPLETED, CANCELLED, ERROR, INTERRUPTED, INCOMPATIBLE)
}
