package app.qiwi.q2.android.ui.models

/**
 * Nome LIMPO de um modelo para exibição: remove sufixos de site ("| Download Free 3D model…",
 * "- Printables", "by autor | …"), extensão de arquivo e espaços repetidos. Puro, testado.
 * Nunca devolve vazio: sem nada sobrando, devolve o texto original aparado.
 */
object CleanTitle {
    private val EXTENSION = Regex("""(?i)\.(stl|3mf|obj|gcode|gco|step|stp)$""")
    private val SEPARATORS = Regex("""\s+[|–—•·]\s+|\s+-\s+|\s*\|\s*""")
    private val NOISE = Regex(
        """(?i)^(.*\b(printables?|makerworld|thingiverse|creality(\s+cloud)?|cults3d|thangs|myminifactory|printables\.com|makerworld\.com)\b.*|""" +
            """.*\bdownload\b.*|.*\bfree\b.*\b(3d|stl|model|print)\b.*|.*\b3d\s*(print(ing)?\s*)?(model|file|stl)s?\b.*|""" +
            """.*\bstl\s+file\b.*|free\s+.*|by\s+\S.*)$""",
    )
    private val TRAILING_BY = Regex("""(?i)\s+by\s+\S.{0,40}$""")

    fun of(raw: String?, author: String? = null): String {
        val original = raw.orEmpty().trim()
        if (original.isEmpty()) return ""
        var text = original.replace(Regex("""\s+"""), " ").replace(EXTENSION, "").trim()
        val parts = text.split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isNotEmpty()) {
            val kept = parts.toMutableList()
            var dropped = false
            while (kept.size > 1 && NOISE.matches(kept.last())) { kept.removeAt(kept.lastIndex); dropped = true }
            // "Título by Autor | Download…": ao sobrar só o título decorado, tira o "by Autor".
            var head = kept.first()
            if (kept.size == 1 && (dropped || NOISE.matches(head).not() && author != null)) {
                val noAuthor = author?.takeIf { it.isNotBlank() }?.let { a ->
                    head.replace(Regex("""(?i)\s+by\s+""" + Regex.escape(a.trim()) + "$"), "")
                }
                head = noAuthor?.takeIf { it != head } ?: if (dropped) head.replace(TRAILING_BY, "") else head
            }
            text = kept.drop(1).fold(head) { acc, p -> "$acc - $p" }
            text = text.trim()
        }
        text = text.trim(' ', '-', '|', ':', '–', '—')
        return text.ifBlank { original }
    }
}
