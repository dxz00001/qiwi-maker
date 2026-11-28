package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource
import kotlinx.serialization.json.*

/** SSR metadata + bootstrap JSON. No scripts, downloads, login or interaction required. */
object HtmlModelDetails {
    private fun attr(text: String, key: String): String? = Regex("(?:^|\\s)" + Regex.escape(key) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
        .find(text)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
    private fun decode(s: String) = CatalogText.decode(s)

    fun parse(source: CatalogSource, url: String, html: String): CatalogExtraction.DetailResult {
        val raw = Json.parseToJsonElement(HtmlCards.rawJson(url, html)).jsonObject.toMutableMap()
        val meta = LinkedHashMap<String, JsonElement>()
        Regex("<meta\\b([^>]*)>", RegexOption.IGNORE_CASE).findAll(html).take(200).forEach { m ->
            val name = attr(m.groupValues[1], "property") ?: attr(m.groupValues[1], "name")
            if (name in setOf("og:title", "og:image", "og:description", "author", "description")) {
                attr(m.groupValues[1], "content")?.let { meta.putIfAbsent(name!!, JsonPrimitive(decode(it).take(1000))) }
            }
        }
        raw["mode"] = JsonPrimitive("detail")
        raw["meta"] = JsonObject(meta)
        return CatalogExtraction.normalizeDetail(source, JsonObject(raw).toString(), url)
    }
}
