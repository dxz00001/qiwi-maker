package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Sensor de filamento exposto pelo Klipper. */
data class FilamentSensor(val name: String, val kind: String, val detected: Boolean?, val enabled: Boolean?)

/** Filamento informado pelo arquivo (metadata do Moonraker). */
data class FileFilament(
    val type: String?,
    val name: String?,
    val colorHex: String?,
    val weightGrams: Double?,
    val lengthMm: Double?,
)

/** "Na impressora agora": tudo o que a Q2 expõe sobre o filamento, com a origem de cada dado. */
data class PrinterFilament(
    val sensors: List<FilamentSensor> = emptyList(),
    val boxObjects: List<String> = emptyList(),
    val boxVariables: List<Pair<String, String>> = emptyList(),
    val file: FileFilament? = null,
    val fileName: String? = null,
    val hasLoadMacro: Boolean = false,
    val hasUnloadMacro: Boolean = false,
) {
    val sourceLabel: String
        get() = when {
            boxVariables.isNotEmpty() -> "QIDI Box"
            file?.type != null || file?.colorHex != null -> AppText.get("informado pelo arquivo")
            sensors.isNotEmpty() -> "sensor"
            else -> AppText.get("sem dados da impressora")
        }

    /** "Filamento presente" / "Sem filamento" / null quando não há sensor lido. */
    val sensorLabel: String?
        get() {
            val s = sensors.firstOrNull { it.detected != null } ?: return null
            return if (s.detected == true) AppText.get("Filamento presente") else AppText.get("Sem filamento")
        }
}

/** Detecção pura do filamento a partir das respostas do Moonraker (testada). */
object FilamentDetect {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val BOX_WORDS = Regex("box|slot|rfid|hub|feeder", RegexOption.IGNORE_CASE)
    private val VAR_WORDS = Regex("slot|box|filament|colou?r|type|rfid|material|tool|extruder|vendor", RegexOption.IGNORE_CASE)

    fun sensorObjects(objects: Set<String>): List<String> =
        objects.filter { it.startsWith("filament_switch_sensor ") || it.startsWith("filament_motion_sensor ") }.sorted()

    fun boxObjects(objects: Set<String>): List<String> =
        objects.filter { o -> !o.startsWith("gcode_macro ") && BOX_WORDS.containsMatchIn(o) }.sorted()

    fun macros(objects: Set<String>): List<String> =
        objects.filter { it.startsWith("gcode_macro ") }.map { it.removePrefix("gcode_macro ") }

    /** Objetos a consultar em `printer/objects/query` (sensores + save_variables). */
    fun queryNames(objects: Set<String>): List<String> =
        sensorObjects(objects) + listOfNotNull("save_variables".takeIf { it in objects })

    fun sensors(queryText: String, names: List<String>): List<FilamentSensor> {
        val st = MoonrakerStatus.parse(queryText) ?: return names.map { FilamentSensor(it.substringAfter(' '), kindOf(it), null, null) }
        return names.filter { it.startsWith("filament_") }.map { n ->
            val o = st[n] as? JsonObject
            FilamentSensor(
                name = n.substringAfter(' '),
                kind = kindOf(n),
                detected = (o?.get("filament_detected") as? JsonPrimitive)?.booleanOrNull,
                enabled = (o?.get("enabled") as? JsonPrimitive)?.booleanOrNull,
            )
        }
    }

    private fun kindOf(n: String) = if (n.startsWith("filament_motion_sensor")) "movimento" else AppText.get("fim de filamento")

    /** Variáveis relevantes do `save_variables` (QIDI Box: tipo/cor por slot), em texto amigável. */
    fun boxVariables(queryText: String): List<Pair<String, String>> {
        val vars = ((MoonrakerStatus.parse(queryText)?.get("save_variables") as? JsonObject)?.get("variables") as? JsonObject) ?: return emptyList()
        return vars.entries.filter { VAR_WORDS.containsMatchIn(it.key) }
            .map { (k, v) -> friendlyKey(k) to friendlyValue(v) }
            .sortedBy { it.first }
            .take(40)
    }

    fun friendlyKey(k: String): String =
        k.replace('_', ' ').replace(Regex("(?i)slot ?(\\d+)"), "slot $1").replaceFirstChar { it.uppercase() }

    private fun friendlyValue(v: JsonElement): String = when (v) {
        is JsonPrimitive -> v.contentOrNull?.trim('"')?.take(60) ?: "–"
        is JsonNull -> "–"
        else -> v.toString().take(60)
    }

    /** `/server/files/metadata` → tipo, nome, cor, peso e comprimento do filamento. */
    fun fileFilament(metadataText: String): FileFilament? {
        val root = runCatching { json.parseToJsonElement(metadataText) as? JsonObject }.getOrNull() ?: return null
        val m = (root["result"] as? JsonObject) ?: root
        fun s(k: String) = (m[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        fun d(k: String) = (m[k] as? JsonPrimitive)?.doubleOrNull
        val colors = (m["filament_colors"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: (m["extruder_colors"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: s("filament_colour")?.split(';')
            ?: s("filament_color")?.split(';')
        val type = s("filament_type")?.split(';')?.firstOrNull { it.isNotBlank() }?.trim()
        val f = FileFilament(
            type = type,
            name = s("filament_name")?.split(';')?.firstOrNull()?.trim()?.take(60),
            colorHex = colors?.firstNotNullOfOrNull { normalizeHex(it) },
            weightGrams = d("filament_weight_total"),
            lengthMm = d("filament_total"),
        )
        return f.takeIf { it.type != null || it.name != null || it.colorHex != null || it.weightGrams != null || it.lengthMm != null }
    }

    fun normalizeHex(raw: String?): String? {
        val t = raw?.trim()?.removePrefix("#") ?: return null
        return when {
            t.matches(Regex("[0-9a-fA-F]{6}")) -> "#" + t.uppercase()
            t.matches(Regex("[0-9a-fA-F]{8}")) -> "#" + t.substring(0, 6).uppercase() // RRGGBBAA do Orca
            else -> null
        }
    }

    /** Carretel sugerido: mesmo material e a cor mais próxima (distância RGB); null se nenhum casa. */
    fun <T> suggest(items: List<T>, material: (T) -> String, colorHex: (T) -> String, type: String?, hex: String?): T? {
        if (type == null && hex == null) return null
        val sameType = if (type == null) items else items.filter { material(it).equals(type, ignoreCase = true) }
        if (sameType.isEmpty()) return null
        if (hex == null) return sameType.first()
        return sameType.minByOrNull { distance(colorHex(it), hex) }
    }

    fun distance(a: String, b: String): Int {
        fun rgb(h: String) = normalizeHex(h)?.let { Triple(it.substring(1, 3).toInt(16), it.substring(3, 5).toInt(16), it.substring(5, 7).toInt(16)) }
        val x = rgb(a) ?: return Int.MAX_VALUE
        val y = rgb(b) ?: return Int.MAX_VALUE
        return (x.first - y.first) * (x.first - y.first) + (x.second - y.second) * (x.second - y.second) + (x.third - y.third) * (x.third - y.third)
    }
}

/**
 * "Exportar diagnóstico": junta o que a Q2 expõe para descobrirmos o suporte a filamento, SEM dados
 * que identifiquem a máquina ou a rede — IP, chave de API, serial, hostname, MAC e e-mails são mascarados.
 */
object DiagnosticExport {
    const val MASK = "***"
    private val json = Json { prettyPrint = true }
    private val SENSITIVE_KEYS = Regex("(?i)^(hostname|host|ip|ip_address|address|addresses|mac|mac_address|serial|serial_number|cpu_serial|api_key|apikey|token|password|ssid|bssid|uuid|machine_id|instance_id|email|user|username)$")
    private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val IPV6 = Regex("\\b(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{1,4}\\b")
    private val MAC = Regex("\\b(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}\\b")
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    fun sanitizeText(s: String, secrets: Collection<String>): String {
        var out = s
        secrets.filter { it.length >= 3 }.sortedByDescending { it.length }.forEach { out = out.replace(it, MASK, ignoreCase = true) }
        out = EMAIL.replace(out, MASK)
        out = MAC.replace(out, MASK)
        out = IPV4.replace(out) { m -> if (m.value.split('.').all { (it.toIntOrNull() ?: 999) <= 255 }) MASK else m.value }
        out = IPV6.replace(out, MASK)
        return out
    }

    fun sanitize(e: JsonElement, secrets: Collection<String>, depth: Int = 0): JsonElement = when {
        depth > 40 -> JsonPrimitive(MASK)
        e is JsonObject -> JsonObject(e.mapValues { (k, v) -> if (SENSITIVE_KEYS.matches(k)) JsonPrimitive(MASK) else sanitize(v, secrets, depth + 1) })
        e is JsonArray -> JsonArray(e.map { sanitize(it, secrets, depth + 1) })
        e is JsonPrimitive && e.isString -> JsonPrimitive(sanitizeText(e.content, secrets))
        else -> e
    }

    /** Monta o JSON final. Partes que falharam viram {"erro": "..."} (também sanitizado). */
    fun build(appVersion: String, parts: Map<String, String?>, secrets: Collection<String>, maxChars: Int = 200_000): String {
        val obj = JsonObject(
            mapOf("qiwi_app" to JsonPrimitive(appVersion), "aviso" to JsonPrimitive(AppText.get("IP, chave de API, serial e hostname foram mascarados."))) +
                parts.mapValues { (_, text) ->
                    val parsed = text?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                    when {
                        text == null -> JsonObject(mapOf(AppText.get("erro") to JsonPrimitive("indisponível")))
                        parsed != null -> sanitize(parsed, secrets)
                        else -> JsonPrimitive(sanitizeText(text.take(5_000), secrets))
                    }
                },
        )
        return json.encodeToString(JsonElement.serializer(), obj).take(maxChars)
    }
}
