package app.qiwi.q2.android.catalog.feed

/** Bounded HTML-to-text conversion. The output is plain Compose text, never executable HTML. */
object CatalogText {
    private val entities = mapOf("nbsp" to " ", "amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">",
        "ndash" to "–", "mdash" to "—", "rsquo" to "’", "lsquo" to "‘", "ldquo" to "“", "rdquo" to "”", "hellip" to "…", "times" to "×", "deg" to "°", "bull" to "•")
    fun decode(raw: String): String {
        var text = raw
        repeat(2) { text = Regex("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});").replace(text) { m ->
            val name = m.groupValues[1]
            if (!name.startsWith('#')) entities[name] ?: m.value else {
                val cp = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                cp?.takeIf { it in 1..0x10ffff && it !in 0xd800..0xdfff }?.let { String(Character.toChars(it)) } ?: m.value
            }
        } }
        return text
    }
    fun plain(raw: String, max: Int = 20_000): String? = decode(raw.take(60_000)
        .replace(Regex("<(script|style)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<br\\s*/?>|</(?:p|div|li|h[1-6])>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]*>"), " "))
        .replace(Regex("[\\t \\r]+"), " ").replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n")
        .trim().take(max).takeIf { it.isNotBlank() }
}
