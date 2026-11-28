package app.qiwi.q2.android.library

import app.qiwi.q2.domain.files.StlReport
import app.qiwi.q2.domain.files.ThreeMfReport
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Relatório de inspeção legível, persistido como texto JSON em ModelEntity.inspectionJson.
 * Nada aqui é inventado: campos ausentes ficam nulos e a UI não os mostra.
 */
data class InspectionSummary(
    /** "stl", "3mf", "obj", "gcode". */
    val kind: String,
    val targetProfileId: String,
    val binaryStl: Boolean? = null,
    val triangles: Long? = null,
    val sizeXmm: Double? = null,
    val sizeYmm: Double? = null,
    val sizeZmm: Double? = null,
    val fitsTarget: Boolean? = null,
    val plateIds: List<Int> = emptyList(),
    val objectCount: Int? = null,
    val application: String? = null,
    val sourcePrinterModel: String? = null,
    val sourceNozzleMm: Double? = null,
    val isForeignPrinter: Boolean = false,
    val embeddedGcodePlates: List<Int> = emptyList(),
    val parametersToReplace: List<String> = emptyList(),
    val filamentColors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val note: String? = null,
    val inspectedAtMillis: Long,
) {
    val hasDimensions: Boolean get() = sizeXmm != null && sizeYmm != null && sizeZmm != null
    val distinctColorCount: Int get() = filamentColors.distinct().size
}

object InspectionJson {
    const val SCHEMA = 1

    fun fromStl(r: StlReport, target: TargetPrinterProfile, nowMillis: Long): InspectionSummary = InspectionSummary(
        kind = "stl",
        targetProfileId = target.id,
        binaryStl = r.binary,
        triangles = r.triangles,
        sizeXmm = r.bbox?.sizeX?.toDouble(),
        sizeYmm = r.bbox?.sizeY?.toDouble(),
        sizeZmm = r.bbox?.sizeZ?.toDouble(),
        fitsTarget = r.fitsTarget,
        warnings = r.warnings,
        inspectedAtMillis = nowMillis,
    )

    fun fromThreeMf(r: ThreeMfReport, target: TargetPrinterProfile, nowMillis: Long): InspectionSummary = InspectionSummary(
        kind = "3mf",
        targetProfileId = target.id,
        plateIds = r.plateIds,
        objectCount = r.objectCount,
        application = r.application,
        sourcePrinterModel = r.sourcePrinterModel,
        sourceNozzleMm = r.sourceNozzleMm,
        isForeignPrinter = r.isForeignPrinter,
        embeddedGcodePlates = r.embeddedGcodePlates,
        parametersToReplace = r.parametersToReplace,
        filamentColors = r.filamentColors,
        warnings = r.warnings,
        inspectedAtMillis = nowMillis,
    )

    fun noteOnly(kind: String, target: TargetPrinterProfile, note: String, nowMillis: Long): InspectionSummary =
        InspectionSummary(kind = kind, targetProfileId = target.id, note = note, inspectedAtMillis = nowMillis)

    fun encode(s: InspectionSummary): String = toJson(s).toString()

    fun toJson(s: InspectionSummary): JsonObject = buildJsonObject {
        put("schema", SCHEMA)
        put("kind", s.kind)
        put("targetProfileId", s.targetProfileId)
        put("binaryStl", s.binaryStl)
        put("triangles", s.triangles)
        put("sizeXmm", s.sizeXmm)
        put("sizeYmm", s.sizeYmm)
        put("sizeZmm", s.sizeZmm)
        put("fitsTarget", s.fitsTarget)
        put("plateIds", buildJsonArray { s.plateIds.forEach { add(JsonPrimitive(it)) } })
        put("objectCount", s.objectCount)
        put("application", s.application)
        put("sourcePrinterModel", s.sourcePrinterModel)
        put("sourceNozzleMm", s.sourceNozzleMm)
        put("isForeignPrinter", s.isForeignPrinter)
        put("embeddedGcodePlates", buildJsonArray { s.embeddedGcodePlates.forEach { add(JsonPrimitive(it)) } })
        put("parametersToReplace", buildJsonArray { s.parametersToReplace.forEach { add(JsonPrimitive(it)) } })
        put("filamentColors", buildJsonArray { s.filamentColors.forEach { add(JsonPrimitive(it)) } })
        put("warnings", buildJsonArray { s.warnings.forEach { add(JsonPrimitive(it)) } })
        put("note", s.note)
        put("inspectedAtMillis", s.inspectedAtMillis)
    }

    /** Leitura defensiva: texto inválido → null (a UI mostra "Relatório indisponível"). */
    fun decode(text: String?): InspectionSummary? {
        if (text.isNullOrBlank()) return null
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val kind = o.str("kind") ?: return null
        return InspectionSummary(
            kind = kind,
            targetProfileId = o.str("targetProfileId") ?: TargetPrinterProfile.QIDI_Q2.id,
            binaryStl = o.prim("binaryStl")?.booleanOrNull,
            triangles = o.prim("triangles")?.longOrNull,
            sizeXmm = o.prim("sizeXmm")?.doubleOrNull,
            sizeYmm = o.prim("sizeYmm")?.doubleOrNull,
            sizeZmm = o.prim("sizeZmm")?.doubleOrNull,
            fitsTarget = o.prim("fitsTarget")?.booleanOrNull,
            plateIds = o.ints("plateIds"),
            objectCount = o.prim("objectCount")?.intOrNull,
            application = o.str("application"),
            sourcePrinterModel = o.str("sourcePrinterModel"),
            sourceNozzleMm = o.prim("sourceNozzleMm")?.doubleOrNull,
            isForeignPrinter = o.prim("isForeignPrinter")?.booleanOrNull ?: false,
            embeddedGcodePlates = o.ints("embeddedGcodePlates"),
            parametersToReplace = o.strings("parametersToReplace"),
            filamentColors = o.strings("filamentColors"),
            warnings = o.strings("warnings"),
            note = o.str("note"),
            inspectedAtMillis = o.prim("inspectedAtMillis")?.longOrNull ?: 0L,
        )
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? {
        val e: JsonElement? = this[key]
        return if (e is JsonPrimitive && e !is JsonNull) e else null
    }

    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull

    private fun JsonObject.ints(key: String): List<Int> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: emptyList()

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { el -> (el as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull } ?: emptyList()
}
