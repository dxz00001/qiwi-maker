package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Keep model data before the shared extraction budget, without carrying page translations/session. */
internal object MakerWorldPageState {
    // The HTTP path already bounds the entire document to 3 MiB. Keep the DOM path bounded too.
    const val MAX_INPUT_CHARS = 3 * 1024 * 1024
    private val nonContent = setOf("_nextI18Next", "session", "config", "userAgent", "x-nonce", "pathname", "abTestInfo", "forceDisableTranslated")
    private val json = Json { ignoreUnknownKeys = true }

    fun isMakerWorld(url: String): Boolean = CatalogRules.hostOf(url)?.let { host ->
        listOf("makerworld.com", "makerworld.com.cn").any { host == it || host.endsWith(".$it") }
    } == true

    fun compact(text: String): String? {
        if (text.length > MAX_INPUT_CHARS) return null
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val props = root["props"] as? JsonObject ?: return null
        val pageProps = props["pageProps"] as? JsonObject ?: return null
        val content = JsonObject(pageProps.filterKeys { it !in nonContent })
        return JsonObject(mapOf("props" to JsonObject(mapOf("pageProps" to content)))).toString()
    }
}
