package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.android.ui.components.PrintEstimateText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

data class ProjectFilament(val id: Int, val type: String?, val color: String?, val grams: Double? = null)

internal data class ProjectPlateEstimate(
    val seconds: Long?,
    val grams: Double?,
    val filaments: List<ProjectFilament>,
)

/** Display-only metadata from the original profile. It never supplies print settings or G-code. */
internal object ProjectPrintMetadata {
    private const val MAX_FILAMENTS = 32
    private val rgb = Regex("#?[0-9a-fA-F]{6}")

    fun color(raw: String?): String? = raw?.trim()?.takeIf(rgb::matches)?.let { "#" + it.removePrefix("#").uppercase() }
    private fun type(raw: String?): String? = raw?.trim()?.takeIf { it.length in 1..32 && it.all { c -> c.isLetterOrDigit() || c in " -_+" } }
    private fun grams(raw: String?): Double? = PrintEstimateText.validGrams(raw?.toDoubleOrNull())

    fun palette(config: JsonObject): List<ProjectFilament> {
        fun values(key: String): List<String?> = when (val entry = config[key]) {
            is JsonArray -> entry.take(MAX_FILAMENTS).map { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOf(entry.contentOrNull)
            else -> emptyList()
        }
        val colors = values("filament_colour").ifEmpty { values("filament_color") }
        val types = values("filament_type")
        return (0 until maxOf(colors.size, types.size)).mapNotNull { index ->
            val color = color(colors.getOrNull(index))
            val type = type(types.getOrNull(index))
            if (color == null && type == null) null else ProjectFilament(index + 1, type, color)
        }
    }

    fun plates(xml: String): Map<Int, ProjectPlateEstimate> {
        // The caller reads a bounded UTF-8 entry. Reject DTDs before invoking the XML parser.
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) return emptyMap()
        return runCatching {
            val result = linkedMapOf<Int, ProjectPlateEstimate>()
            val duplicates = mutableSetOf<Int>()
            val handler = object : DefaultHandler() {
                private var depth = 0
                private var inPlate = false
                private var index: Int? = null
                private var seconds: Long? = null
                private var weight: Double? = null
                private val filaments = linkedMapOf<Int, ProjectFilament>()

                override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                    depth++
                    when {
                        depth == 2 && qName == "plate" -> {
                            inPlate = true
                            index = null
                            seconds = null
                            weight = null
                            filaments.clear()
                        }
                        depth == 3 && inPlate && qName == "metadata" -> {
                            val value = attrs.getValue("value")
                            when (attrs.getValue("key")) {
                                "index", "plater_id" -> index = value?.toIntOrNull()?.takeIf { it > 0 }
                                "prediction" -> seconds = PrintEstimateText.validSeconds(value?.toLongOrNull())
                                "weight" -> weight = grams(value)
                            }
                        }
                        depth == 3 && inPlate && qName == "filament" -> {
                            val id = attrs.getValue("id")?.toIntOrNull()?.takeIf { it in 1..MAX_FILAMENTS } ?: return
                            filaments.putIfAbsent(id, ProjectFilament(
                                id, type(attrs.getValue("type")), color(attrs.getValue("color") ?: attrs.getValue("colour")),
                                grams(attrs.getValue("used_g")),
                            ))
                        }
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    if (depth == 2 && inPlate && qName == "plate") {
                        index?.let { id ->
                            if (id in result) duplicates += id
                            if (result.size < Default3mfInspector.MAX_PLATES) {
                                result.putIfAbsent(id, ProjectPlateEstimate(seconds, weight, filaments.values.toList()))
                            }
                        }
                        inPlate = false
                    }
                    depth--
                }
            }
            val reader = SAXParserFactory.newInstance().newSAXParser().xmlReader
            reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.parse(InputSource(StringReader(xml)))
            result - duplicates
        }.getOrDefault(emptyMap())
    }
}
