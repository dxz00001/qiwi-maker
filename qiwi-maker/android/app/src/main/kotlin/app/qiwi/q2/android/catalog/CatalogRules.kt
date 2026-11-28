package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.library.ImportOrigin
import app.qiwi.q2.android.library.ShareIntakeParser
import app.qiwi.q2.android.printer.NetworkPolicy
import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import app.qiwi.q2.model.ModelSourceType
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Base64

/** Catálogos abertos dentro do app. */
@kotlinx.serialization.Serializable
enum class CatalogSource(val id: String, private val labelSource: String, val startUrl: String, val modelSource: ModelSourceType) {
    MAKERWORLD("makerworld", "MakerWorld", "https://makerworld.com/", ModelSourceType.MAKERWORLD),
    CREALITY("creality", "Creality Cloud", "https://www.crealitycloud.com/", ModelSourceType.CREALITY),
    PRINTABLES("printables", "Printables", "https://www.printables.com/", ModelSourceType.PRINTABLES),
    THINGIVERSE("thingiverse", "Thingiverse", "https://www.thingiverse.com/", ModelSourceType.THINGIVERSE);
    val label: String get() = AppText.get(labelSource)


    companion object {
        fun fromId(id: String?): CatalogSource? = entries.firstOrNull { it.id == id }
    }
}

/** O que fazer com uma navegação dentro do WebView. */
sealed class NavDecision {
    data object Allow : NavDecision()
    /** accounts.google.com: o Google bloqueia login em WebView. */
    data object GoogleLogin : NavDecision()
    /** Esquema "abrir no fatiador" com arquivo https: o QIWI é o fatiador, baixar o arquivo. */
    data class SlicerDownload(val fileUrl: String) : NavDecision()
    /** intent:// com S.browser_fallback_url https permitido: navegar para o fallback. */
    data class Redirect(val url: String) : NavDecision()
    data class Block(val reason: String) : NavDecision()
}

/** Regras puras do navegador de catálogos e do bridge de download (testadas em CatalogRulesTest). */
object CatalogRules {
    const val MAX_DOWNLOAD_BYTES = 300L * 1024 * 1024
    const val MAX_BLOB_BYTES = 20L * 1024 * 1024
    val LAN_BLOCKED_MESSAGE: String get() = AppText.get("O catálogo tentou acessar um endereço da sua rede local; bloqueado por segurança.")
    val HTTP_BLOCKED_MESSAGE: String get() = AppText.get("Página sem criptografia (http) bloqueada no navegador do QIWI Maker. Use \"Abrir no navegador\" se precisar.")
    val BLOCKED_DOWNLOAD_MESSAGE: String get() = AppText.get("Este site não permitiu o download aqui. Abra no navegador e use Compartilhar → QIWI Maker")
    val GOOGLE_LOGIN_MESSAGE: String get() = AppText.get("O Google não permite login dentro de apps. Entre com e-mail e senha, ou abra no navegador e use Compartilhar → QIWI Maker")

    val SLICER_SCHEMES = setOf("bambustudioopen", "bambustudio", "orcaslicer", "qidistudio")
    private val GOOGLE_LOGIN_HOSTS = setOf("accounts.google.com")
    private val FILE_PARAM_KEYS = listOf("file", "url")

    fun schemeOf(url: String): String? =
        Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(url.trim())?.groupValues?.get(1)?.lowercase()

    fun decide(url: String): NavDecision {
        val scheme = schemeOf(url) ?: return NavDecision.Block(AppText.get("Link inválido."))
        return when (scheme) {
            "http" -> NavDecision.Block(HTTP_BLOCKED_MESSAGE)
            "https" -> {
                val host = hostOf(url)
                when {
                    host == null -> NavDecision.Block(AppText.get("Link inválido."))
                    NetworkPolicy.isLanOrLoopback(host) -> NavDecision.Block(LAN_BLOCKED_MESSAGE)
                    host in GOOGLE_LOGIN_HOSTS -> NavDecision.GoogleLogin
                    else -> NavDecision.Allow
                }
            }
            "about" -> if (url.trim().equals("about:blank", ignoreCase = true)) NavDecision.Allow else NavDecision.Block(AppText.get("Endereço interno bloqueado."))
            in SLICER_SCHEMES -> {
                val file = extractFileParam(url)
                when {
                    file == null -> NavDecision.Block(AppText.get("O site pediu para abrir um fatiador sem informar o arquivo."))
                    !isAllowedDownloadUrl(file) -> NavDecision.Block(AppText.get("O site pediu para abrir um fatiador com um link inseguro (só https é aceito)."))
                    else -> NavDecision.SlicerDownload(file)
                }
            }
            "intent" -> {
                val fallback = intentFallback(url)
                if (fallback != null) NavDecision.Redirect(fallback)
                else NavDecision.Block(AppText.get("O site pediu para abrir outro app; bloqueado. Use \"Abrir no Chrome\" se precisar."))
            }
            "market" -> NavDecision.Block(AppText.get("O site pediu para abrir a loja de apps; bloqueado no navegador do QIWI Maker."))
            else -> NavDecision.Block(AppText.get("Link externo bloqueado ({0}:). Use \"Abrir no Chrome\" se precisar.", scheme))
        }
    }

    /**
     * Fallback de "intent://…#Intent;…;S.browser_fallback_url=<url codificada>;end" — usado por avisos de
     * consentimento e "abrir no app". Só devolve se for https público (mesmas regras da navegação).
     */
    fun intentFallback(url: String): String? {
        val fragment = url.substringAfter("#Intent;", "")
        if (fragment.isEmpty()) return null
        val raw = fragment.split(';').firstOrNull { it.startsWith("S.browser_fallback_url=") }
            ?.substringAfter('=') ?: return null
        val decoded = try { URLDecoder.decode(raw, "UTF-8") } catch (e: Exception) { return null }
        return decoded.takeIf { decide(it) == NavDecision.Allow }
    }

    /** A página atual é de um modelo reconhecido (mostra o botão "Imprimir na Q2"). */
    fun isModelPage(url: String?): Boolean {
        if (url == null) return false
        val r = CatalogLinkParser.parse(url) as? LinkParseResult.Recognized ?: return false
        return r.link.source != ModelSourceType.GENERIC && r.link.externalId != null
    }

    /** Extrai file= (ou url=) de "bambustudioopen://open?file=https%3A%2F%2F…", decodificando até virar URL. */
    fun extractFileParam(url: String): String? {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        val params = query.split('&').mapNotNull { part ->
            val k = part.substringBefore('=', "")
            if (k.isEmpty()) null else k.lowercase() to part.substringAfter('=', "")
        }
        val raw = FILE_PARAM_KEYS.firstNotNullOfOrNull { key -> params.firstOrNull { it.first == key }?.second } ?: return null
        var v = raw
        repeat(3) {
            if (v.startsWith("http://", true) || v.startsWith("https://", true)) return v
            v = try { URLDecoder.decode(v, "UTF-8") } catch (e: Exception) { return null }
        }
        return v.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    /** Download só por https, para host público e sem credenciais na URL. */
    fun isAllowedDownloadUrl(url: String): Boolean {
        val u = try { URI(url.trim()) } catch (e: Exception) { return false }
        val host = u.host
        return u.scheme.equals("https", ignoreCase = true) && !host.isNullOrBlank() && u.rawUserInfo == null &&
            !NetworkPolicy.isLanOrLoopback(host)
    }

    /**
     * Filtro de TODA requisição do WebView (inclusive sub-recursos, fetch e XHR): http e endereços
     * da LAN/loopback são recusados. Esquemas internos (data:, blob:, about:) seguem o navegador.
     */
    fun isWebRequestAllowed(url: String): Boolean = when (schemeOf(url)) {
        "https" -> hostOf(url)?.let { !NetworkPolicy.isLanOrLoopback(it) } ?: false
        "data", "blob", "about" -> true
        else -> false
    }

    /**
     * Host da URL. Tenta java.net.URI e, se ela recusar a URL (caracteres que navegadores aceitam),
     * extrai manualmente — nunca devolve host vazio como válido.
     */
    fun hostOf(url: String): String? {
        val viaUri = try { URI(url.trim()).host } catch (e: Exception) { null }
        if (!viaUri.isNullOrBlank()) return viaUri.lowercase()
        val afterScheme = url.trim().substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        return host.lowercase().ifBlank { null }
    }

    /** Nome vindo do Content-Disposition (filename*=charset''... tem prioridade sobre filename="..."). */
    fun fileNameFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        CD_EXTENDED.find(header)?.let { m ->
            val charset = m.groupValues[1].ifBlank { "UTF-8" }
            val decoded = try { URLDecoder.decode(m.groupValues[2].trim(), charset) } catch (e: Exception) { null }
            if (!decoded.isNullOrBlank()) return decoded
        }
        CD_QUOTED.find(header)?.let { m -> m.groupValues[1].takeIf { it.isNotBlank() }?.let { return it } }
        CD_PLAIN.find(header)?.let { m -> m.groupValues[1].trim().takeIf { it.isNotBlank() }?.let { return it } }
        return null
    }

    private val CD_EXTENDED = Regex("(?i)filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)")
    private val CD_QUOTED = Regex("(?i)filename\\s*=\\s*\"([^\"]*)\"")
    private val CD_PLAIN = Regex("(?i)filename\\s*=\\s*([^;\"]+)")

    /** Cookie/autorização só seguem para o MESMO host da requisição original. */
    fun sameHost(a: String, b: String): Boolean {
        val ha = hostOf(a)
        return ha != null && ha == hostOf(b)
    }

    /**
     * Nome de arquivo seguro a partir do nome sugerido (Content-Disposition/URL): sem caminho,
     * sem caracteres estranhos e com extensão suportada quando ela aparece na URL.
     */
    fun safeFileName(guessed: String?, url: String): String {
        val fromUrl = try { URI(url).path?.substringAfterLast('/') } catch (e: Exception) { null }
        val base = (guessed?.takeIf { it.isNotBlank() } ?: fromUrl ?: AppText.get("modelo"))
            .substringAfterLast('/').substringAfterLast('\\')
        val ascii = Normalizer.normalize(base, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        var clean = ascii.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().trim('.').take(120).ifEmpty { AppText.get("modelo") }
        if (!ShareIntakeParser.isSupportedFileName(clean)) {
            val urlExt = fromUrl?.let { ShareIntakeParser.extensionOf(it) }
            if (urlExt != null && urlExt in ShareIntakeParser.SUPPORTED_EXTENSIONS) {
                clean = clean.substringBeforeLast('.').ifEmpty { AppText.get("modelo") } + "." + urlExt
            }
        }
        return clean
    }

    /** Fonte/link do modelo a partir da página atual (para registrar a origem do arquivo). */
    fun originOf(pageUrl: String?, source: CatalogSource, title: String? = null): ImportOrigin {
        val recognized = pageUrl?.let { CatalogLinkParser.parse(it) as? LinkParseResult.Recognized }?.link
        return if (recognized != null && recognized.source != ModelSourceType.GENERIC) {
            ImportOrigin(
                source = recognized.source,
                canonicalUrl = recognized.canonicalUrl,
                externalId = recognized.externalId,
                profileId = recognized.profileId,
                title = recognized.slugTitle ?: title,
            )
        } else {
            ImportOrigin(source = source.modelSource, title = null)
        }
    }

    /** Blob só é aceito se pertencer à mesma origem da página atual. */
    fun blobOriginMatches(blobUrl: String, pageUrl: String?): Boolean {
        if (!blobUrl.startsWith("blob:", ignoreCase = true) || pageUrl == null) return false
        val inner = blobUrl.substring(5)
        return originOf(inner) != null && originOf(inner) == originOf(pageUrl)
    }

    private fun originOf(url: String): String? = try {
        val u = URI(url)
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host?.lowercase() ?: return null
        val port = if (u.port == -1) (if (scheme == "https") 443 else 80) else u.port
        "$scheme://$host:$port"
    } catch (e: Exception) {
        null
    }

    /** JS que lê o blob e entrega em base64 pelo bridge "QiwiBlob", com limite de tamanho. */
    fun blobScript(blobUrl: String, nonce: String, fileName: String, maxBytes: Long = MAX_BLOB_BYTES): String {
        val u = JsonPrimitive(blobUrl).toString()
        val n = JsonPrimitive(nonce).toString()
        val f = JsonPrimitive(fileName).toString()
        return "(function(){try{fetch($u).then(function(r){return r.blob();}).then(function(b){" +
            "if(b.size>$maxBytes){QiwiBlob.fail($n,'grande');return;}" +
            "var fr=new FileReader();fr.onloadend=function(){QiwiBlob.deliver($n,$f,b.type||'',String(fr.result));};" +
            "fr.onerror=function(){QiwiBlob.fail($n,'leitura');};fr.readAsDataURL(b);" +
            "}).catch(function(e){QiwiBlob.fail($n,String(e));});}catch(e){QiwiBlob.fail($n,String(e));}})();"
    }

    /** Decodifica "data:...;base64,XXXX" com limite. null = inválido ou grande demais. */
    fun decodeDataUrl(dataUrl: String, maxBytes: Long = MAX_BLOB_BYTES): ByteArray? {
        val comma = dataUrl.indexOf(',')
        if (!dataUrl.startsWith("data:", ignoreCase = true) || comma < 0) return null
        val meta = dataUrl.substring(5, comma)
        if (!meta.endsWith(";base64", ignoreCase = true)) return null
        val payload = dataUrl.substring(comma + 1)
        if (payload.length.toLong() * 3 / 4 > maxBytes + 3) return null
        return try { Base64.getDecoder().decode(payload) } catch (e: IllegalArgumentException) { null }
            ?.takeIf { it.size.toLong() <= maxBytes }
    }
}
