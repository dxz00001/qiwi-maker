package app.qiwi.q2.android.printer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Read-only status envelope shared by filament and QIDI Box responses. */
internal object MoonrakerStatus {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): JsonObject? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val result = (root["result"] as? JsonObject) ?: root
        return (result["status"] as? JsonObject) ?: result
    }
}
