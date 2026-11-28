package app.qiwi.q2.android.printer

import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.ProbeStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Serialização do último ProbeResult (PrinterEntity.lastProbeJson). Sem segredos: o probe não carrega chave. */
object ProbeJson {
    fun encode(r: ProbeResult): String = buildJsonObject {
        put("schema", 1)
        put("host", r.endpoint.host)
        put("port", r.endpoint.port)
        put("useTls", r.endpoint.useTls)
        put("reachable", r.reachable)
        put("moonrakerVersion", r.moonrakerVersion)
        put("apiVersion", r.apiVersion)
        put("klippyState", r.klippyState)
        put("klipperVersion", r.klipperVersion)
        put("hostname", r.hostname)
        put("probedAtMillis", r.probedAtMillis)
        put("capabilities", buildJsonObject {
            val c = r.capabilities
            put("klipperObjects", buildJsonArray { c.klipperObjects.sorted().forEach { add(JsonPrimitive(it)) } })
            put("moonrakerComponents", buildJsonArray { c.moonrakerComponents.sorted().forEach { add(JsonPrimitive(it)) } })
            put("hasFileManager", c.hasFileManager)
            put("hasHistory", c.hasHistory)
            put("hasWebcamApi", c.hasWebcamApi)
            put("hasChamberSensor", c.hasChamberSensor)
            put("qidiBoxDetected", c.qidiBoxDetected)
            put("authRequired", c.authRequired)
        })
        put("steps", buildJsonArray {
            r.steps.forEach { s ->
                add(buildJsonObject {
                    put("name", s.name)
                    put("method", s.method)
                    put("path", s.path)
                    put("httpStatus", s.httpStatus)
                    put("latencyMillis", s.latencyMillis)
                    put("supported", s.supported)
                    put("note", s.note)
                })
            }
        })
    }.toString()

    fun decode(text: String?): ProbeResult? {
        if (text.isNullOrBlank()) return null
        return runCatching {
            val o = Json.parseToJsonElement(text) as JsonObject
            val caps = o["capabilities"] as? JsonObject
            ProbeResult(
                endpoint = Endpoint(o.s("host") ?: return null, o.p("port")?.intOrNull ?: Endpoint.DEFAULT_MOONRAKER_PORT, o.p("useTls")?.booleanOrNull ?: false),
                reachable = o.p("reachable")?.booleanOrNull ?: false,
                moonrakerVersion = o.s("moonrakerVersion"),
                apiVersion = o.s("apiVersion"),
                klippyState = o.s("klippyState"),
                klipperVersion = o.s("klipperVersion"),
                hostname = o.s("hostname"),
                capabilities = if (caps == null) PrinterCapabilities.NONE else PrinterCapabilities(
                    klipperObjects = caps.strings("klipperObjects").toSet(),
                    moonrakerComponents = caps.strings("moonrakerComponents").toSet(),
                    hasFileManager = caps.p("hasFileManager")?.booleanOrNull ?: false,
                    hasHistory = caps.p("hasHistory")?.booleanOrNull ?: false,
                    hasWebcamApi = caps.p("hasWebcamApi")?.booleanOrNull ?: false,
                    hasChamberSensor = caps.p("hasChamberSensor")?.booleanOrNull ?: false,
                    qidiBoxDetected = caps.p("qidiBoxDetected")?.booleanOrNull,
                    authRequired = caps.p("authRequired")?.booleanOrNull ?: false,
                ),
                steps = (o["steps"] as? JsonArray)?.mapNotNull { el ->
                    val so = el as? JsonObject ?: return@mapNotNull null
                    ProbeStep(
                        name = so.s("name") ?: "?",
                        method = so.s("method") ?: "GET",
                        path = so.s("path") ?: "",
                        httpStatus = so.p("httpStatus")?.intOrNull,
                        latencyMillis = so.p("latencyMillis")?.longOrNull,
                        supported = so.p("supported")?.booleanOrNull ?: false,
                        note = so.s("note"),
                    )
                } ?: emptyList(),
                probedAtMillis = o.p("probedAtMillis")?.longOrNull ?: 0L,
            )
        }.getOrNull()
    }

    private fun JsonObject.p(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.s(key: String): String? = p(key)?.contentOrNull
    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull } ?: emptyList()

    /** "Moonraker v0.8.0 · Klipper v0.12" para exibição. */
    fun firmwareLabel(r: ProbeResult): String? {
        val parts = listOfNotNull(
            r.moonrakerVersion?.let { "Moonraker $it" },
            r.klipperVersion?.let { "Klipper $it" },
        )
        return parts.joinToString(" · ").ifEmpty { null }
    }
}
