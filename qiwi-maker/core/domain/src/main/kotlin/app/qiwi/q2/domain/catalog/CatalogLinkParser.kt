package app.qiwi.q2.domain.catalog

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.CatalogLink
import app.qiwi.q2.model.ModelSourceType
import java.net.URI
import java.net.URLDecoder

sealed class LinkParseResult {
    data class Recognized(val link: CatalogLink) : LinkParseResult()
    data class Rejected(val reason: String) : LinkParseResult()
}

/**
 * Reconhece links de catálogos (Plano §23 Modo B) sem acessar a rede e sem adivinhar dados privados.
 * Um link reconhecido NÃO é arquivo imprimível: a UI deve oferecer "Abrir no site" + importar.
 */
object CatalogLinkParser {
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val TRACKING = Regex("""^(utm_.*|fbclid|gclid|si|ref|from|share_from|spm|shareId|share_id|_branch_.*)$""", RegexOption.IGNORE_CASE)

    /** Extrai o primeiro URL de um texto compartilhado (ACTION_SEND text/plain). */
    fun extractUrl(sharedText: String): String? =
        URL_IN_TEXT.find(sharedText)?.value?.trimEnd('.', ',', ')', ']', '!', '?', ';')

    fun parse(input: String): LinkParseResult {
        val raw = extractUrl(input) ?: return LinkParseResult.Rejected(AppText.get("Nenhum link http(s) encontrado."))
        val uri = try { URI(raw) } catch (e: Exception) { return LinkParseResult.Rejected(AppText.get("Link inválido.")) }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return LinkParseResult.Rejected(AppText.get("Só links http(s) são aceitos."))
        if (uri.rawUserInfo != null) return LinkParseResult.Rejected(AppText.get("Links com credenciais embutidas não são aceitos."))
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return LinkParseResult.Rejected(AppText.get("Link sem domínio."))
        val segments = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }.map { decode(it) }
        val fragment = uri.rawFragment?.let(::decode)

        return LinkParseResult.Recognized(
            when {
                host == "makerworld.com" || host.endsWith(".makerworld.com") || host == "makerworld.com.cn" -> makerWorld(host, segments, fragment)
                host == "crealitycloud.com" || host.endsWith(".crealitycloud.com") || host == "crealitycloud.cn" -> creality(segments)
                host == "printables.com" -> printables(segments)
                host == "thingiverse.com" -> thingiverse(segments)
                else -> null
            } ?: generic(uri, host)
        )
    }

    private fun makerWorld(host: String, seg: List<String>, fragment: String?): CatalogLink? {
        val i = seg.indexOf("models")
        if (i < 0 || i + 1 >= seg.size) return null
        val idSlug = seg[i + 1]
        val id = Regex("""^(\d+)""").find(idSlug)?.groupValues?.get(1) ?: return null
        val slug = idSlug.removePrefix(id).trimStart('-').ifEmpty { null }
        val profileId = fragment?.let { Regex("""profileId-(\d+)""").find(it)?.groupValues?.get(1) }
        val lang = seg.getOrNull(i - 1)?.takeIf { it.matches(Regex("[a-z]{2}(-[A-Za-z]{2})?")) } ?: "en"
        val base = if (host == "makerworld.com.cn") "https://makerworld.com.cn" else "https://makerworld.com"
        val canonical = "$base/$lang/models/$id" + (profileId?.let { "#profileId-$it" } ?: "")
        return CatalogLink(ModelSourceType.MAKERWORLD, canonical, id, profileId, slug?.toTitle())
    }

    private fun creality(seg: List<String>): CatalogLink? {
        val i = seg.indexOf("model-detail")
        if (i < 0 || i + 1 >= seg.size) return null
        val id = seg[i + 1].takeIf { it.matches(Regex("[A-Za-z0-9_-]{4,128}")) } ?: return null
        return CatalogLink(ModelSourceType.CREALITY, "https://www.crealitycloud.com/model-detail/$id", id, null, null)
    }

    private fun printables(seg: List<String>): CatalogLink? {
        val i = seg.indexOf("model")
        if (i < 0 || i + 1 >= seg.size) return null
        val idSlug = seg[i + 1]
        val id = Regex("""^(\d+)""").find(idSlug)?.groupValues?.get(1) ?: return null
        val slug = idSlug.removePrefix(id).trimStart('-').ifEmpty { null }
        return CatalogLink(ModelSourceType.PRINTABLES, "https://www.printables.com/model/$id", id, null, slug?.toTitle())
    }

    private fun thingiverse(seg: List<String>): CatalogLink? {
        val id = seg.firstOrNull()?.let { Regex("""^thing:(\d+)$""").find(it)?.groupValues?.get(1) } ?: return null
        return CatalogLink(ModelSourceType.THINGIVERSE, "https://www.thingiverse.com/thing:$id", id, null, null)
    }

    private fun generic(uri: URI, host: String): CatalogLink {
        val query = uri.rawQuery?.split('&')?.filter { p -> p.isNotEmpty() && !TRACKING.matches(decode(p.substringBefore('='))) }
            ?.joinToString("&")?.ifEmpty { null }
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val canonical = "${uri.scheme.lowercase()}://$host$port${uri.rawPath ?: ""}" + (query?.let { "?$it" } ?: "")
        return CatalogLink(ModelSourceType.GENERIC, canonical, null, null, null)
    }

    private fun decode(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }
    private fun String.toTitle() = split('-', '_').filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.take(120)
}
