package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

/** Registro do "Diagnóstico da página": últimas requisições BLOQUEADAS e erros de console. */
class BlockLog(private val capacity: Int = 50) {
    enum class Kind(private val labelSource: String) { BLOCKED_REQUEST("Bloqueado"), BLOCKED_NAVIGATION("Navegação bloqueada"), CONSOLE_ERROR("Erro de console"), RENDERER("Navegador reiniciado") ;
    val label: String get() = AppText.get(labelSource)
}

    data class Entry(val atMillis: Long, val kind: Kind, val detail: String, val reason: String?)

    private val items = ArrayDeque<Entry>()

    @Synchronized
    fun add(kind: Kind, detail: String, reason: String? = null, atMillis: Long = System.currentTimeMillis()) {
        // Nunca guardar query strings longas (podem ter tokens de sessão do site).
        val clean = if (kind == Kind.CONSOLE_ERROR) detail.take(300) else sanitize(detail)
        items.addLast(Entry(atMillis, kind, clean, reason?.take(300)))
        while (items.size > capacity) items.removeFirst()
    }

    /** Mais recente primeiro. */
    @Synchronized
    fun snapshot(): List<Entry> = items.toList().asReversed()

    @Synchronized
    fun clear() = items.clear()

    companion object {
        fun sanitize(detail: String): String {
            val noQuery = detail.substringBefore('?').substringBefore('#')
            val cut = if (noQuery.length < detail.length) "$noQuery?…" else noQuery
            return cut.take(300)
        }
    }
}
