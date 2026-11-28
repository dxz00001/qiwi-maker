package app.qiwi.q2.model

/** Offline source-key catalog. Protocol IDs and user content never pass through this API. */
object AppText {
    /** Portuguese by default for JVM tools/tests; Android installs its bundled locale resolver. */
    @Volatile var resolve: (String) -> String = { it }
    /** Source lookup is only for legacy text-based presentation rules, never printer authorization. */
    @Volatile var original: (String) -> String = { it }
    @Volatile var locale: () -> java.util.Locale = { java.util.Locale.forLanguageTag("pt-BR") }
    @Volatile var quantity: ((Int, String, String) -> String)? = null
    private val slot = Regex("\\{(\\d+)\\}")

    fun get(source: String, vararg values: Any?): String {
        val translated = resolve(source)
        if (values.isEmpty()) return translated
        return slot.replace(translated) { match ->
            val index = match.groupValues[1].toIntOrNull()
            if (index != null && index in values.indices) values[index].toString() else match.value
        }
    }
}
