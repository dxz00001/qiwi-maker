package app.qiwi.q2.android.library

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import app.qiwi.q2.model.CatalogLink
import app.qiwi.q2.model.ModelSourceType

/** Resultado de um texto recebido por Compartilhar ou colado pelo usuário. */
sealed class TextIntake {
    data class Link(val link: CatalogLink, val title: String) : TextIntake()
    data class Rejected(val reason: String) : TextIntake()
}

/**
 * Lógica pura do recebimento (ADR-04): decide o que fazer com texto/arquivos compartilhados.
 * A Activity só extrai os extras do Intent e chama estas funções.
 */
object ShareIntakeParser {
    val SUPPORTED_EXTENSIONS = setOf("stl", "3mf", "obj", "gcode")
    const val MAX_IMPORT_BYTES = 300L * 1024 * 1024

    fun parseText(text: String?, subject: String? = null): TextIntake {
        if (text.isNullOrBlank()) return TextIntake.Rejected(AppText.get("Nada foi compartilhado. Copie o link do modelo e tente de novo."))
        return when (val r = CatalogLinkParser.parse(text)) {
            is LinkParseResult.Rejected -> TextIntake.Rejected(r.reason)
            is LinkParseResult.Recognized -> TextIntake.Link(r.link, titleFor(r.link, subject, text))
        }
    }

    /** Título: slug do link, senão assunto do compartilhamento, senão texto antes do link, senão genérico. */
    fun titleFor(link: CatalogLink, subject: String?, sharedText: String? = null): String {
        link.slugTitle?.takeIf { it.isNotBlank() }?.let { return it }
        cleanTitle(subject)?.let { return it }
        val beforeUrl = sharedText?.let { t ->
            val url = CatalogLinkParser.extractUrl(t)
            if (url != null) t.substringBefore(url) else null
        }
        cleanTitle(beforeUrl)?.let { return it }
        return defaultTitle(link)
    }

    fun defaultTitle(link: CatalogLink): String = when (link.source) {
        ModelSourceType.GENERIC -> AppText.get("Link de ") + hostOf(link.canonicalUrl)
        else -> AppText.get("Modelo do {0}", link.source.label) + (link.externalId?.let { " #$it" } ?: "")
    }

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    fun isSupportedFileName(fileName: String): Boolean = extensionOf(fileName) in SUPPORTED_EXTENSIONS

    fun unsupportedMessage(fileName: String): String {
        val ext = extensionOf(fileName)
        return if (ext.isEmpty()) AppText.get("Não foi possível identificar o formato de \"{0}\". Use STL, 3MF, OBJ ou G-code.", fileName)
        else AppText.get("Formato .{0} não suportado. Use STL, 3MF, OBJ ou G-code.", ext)
    }

    fun titleFromFileName(fileName: String): String {
        val base = fileName.substringAfterLast('/').let { if (it.contains('.')) it.substringBeforeLast('.') else it }
        return base.replace('_', ' ').trim().ifEmpty { AppText.get("Modelo importado") }.take(120)
    }

    private fun cleanTitle(s: String?): String? {
        val t = s?.replace(Regex("https?://\\S+"), "")?.trim()?.trim('-', '|', ':', '"')?.trim() ?: return null
        return t.takeIf { it.length in 3..160 }?.take(120)
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore('?').ifEmpty { AppText.get("site externo") }
}
