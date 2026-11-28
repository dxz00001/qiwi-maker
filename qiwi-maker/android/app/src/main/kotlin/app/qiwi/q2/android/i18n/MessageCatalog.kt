package app.qiwi.q2.android.i18n

import android.content.Context
import app.qiwi.q2.model.AppText
import org.json.JSONObject
import java.util.Locale

/** Bundled catalogs only: language changes never require internet or send user content away. */
class MessageCatalog(private val context: Context) {
    private val cache = mutableMapOf<String, Map<String, String>>()
    private data class Template(val regex: Regex, val slots: List<String>)
    private val templates = mutableMapOf<String, Template>()
    private val originals = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 1024
    }

    fun install() {
        AppText.resolve = ::resolve
        AppText.original = ::original
        AppText.quantity = ::quantity
        AppText.locale = { context.resources.configuration.locales[0] }
    }

    internal fun quantity(n: Int, one: String, many: String): String {
        val id = when (one) {
            "rolo" -> app.qiwi.q2.android.R.plurals.count_spools
            "placa" -> app.qiwi.q2.android.R.plurals.count_plates
            "objeto" -> app.qiwi.q2.android.R.plurals.count_objects
            "ocorrência" -> app.qiwi.q2.android.R.plurals.count_occurrences
            else -> return "$n ${resolve(if (n == 1) one else many)}"
        }
        // Brazilian Portuguese uses the plural noun for zero, unlike the generic CLDR "one" bucket.
        val quantity = if (n == 0 && context.resources.configuration.locales[0].language == "pt") 2 else n
        return context.resources.getQuantityString(id, quantity, n)
    }

    private fun original(display: String): String = synchronized(cache) {
        originals[display]?.let { return@synchronized it }
        for (messages in cache.values) {
            messages.entries.firstOrNull { it.value == display }?.let {
                originals[display] = it.key
                return@synchronized it.key
            }
            for ((source, translated) in messages) {
                if (!translated.contains('{')) continue
                val template = templates.getOrPut(translated) {
                    val slots = Regex("\\{(\\d+)\\}").findAll(translated).toList()
                    var end = 0
                    val pattern = buildString {
                        append("^")
                        slots.forEach { slot ->
                            append(Regex.escape(translated.substring(end, slot.range.first)))
                            append("([\\s\\S]*?)")
                            end = slot.range.last + 1
                        }
                        append(Regex.escape(translated.substring(end)))
                        append("$")
                    }
                    Template(Regex(pattern), slots.map { it.groupValues[1] })
                }
                if (template.slots.isEmpty()) continue
                val match = template.regex.matchEntire(display) ?: continue
                val values = template.slots.mapIndexed { index, slot -> slot to match.groupValues[index + 1] }.toMap()
                val result = Regex("\\{(\\d+)\\}").replace(source) { values[it.groupValues[1]] ?: it.value }
                originals[display] = result
                return@synchronized result
            }
        }
        originals[display] = display
        display
    }

    fun resolve(source: String): String {
        val tag = catalogTag(context.resources.configuration.locales[0])
        if (tag == "pt-BR") return source
        val messages = synchronized(cache) {
            cache.getOrPut(tag) {
                originals.clear()
                val path = "i18n/$tag.json"
                if (context.assets.list("i18n")?.contains("$tag.json") != true) emptyMap()
                else context.assets.open(path).bufferedReader().use { reader ->
                    val json = JSONObject(reader.readText())
                    json.keys().asSequence().associateWith { json.getString(it) }
                }
            }
        }
        return messages[source] ?: source
    }

    companion object {
        fun catalogTag(locale: Locale): String = when (locale.language) {
            "pt" -> if (locale.country == "BR" || locale.country.isEmpty()) "pt-BR" else "pt-PT"
            "zh" -> if (locale.script == "Hant" || (locale.script != "Hans" && locale.country in setOf("TW", "HK", "MO"))) "zh-Hant" else "zh-Hans"
            "in", "id" -> "id"
            "en", "de", "es", "fr", "hu", "it", "ja", "ko", "nl", "pl", "ru", "sv", "th", "vi" -> locale.language
            else -> "pt-BR"
        }
    }
}
