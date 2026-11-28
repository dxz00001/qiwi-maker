package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.readResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Lê o HTML que o servidor já entrega (sem executar JavaScript) e monta o MESMO "RawPage" que o extract.js
 * monta no WebView, para o [CatalogExtraction] decidir tudo (puro, testado). Não resolve nem contorna
 * nenhum desafio: se a página for desafio/login, o [CatalogExtraction] diz isso e a fonte vai para o WebView.
 */
object HtmlCards {
    private const val MAX_EMBED = 1_500_000
    private const val MAX_ANCHORS = 300
    private val MODEL = Regex("/models/\\d+|/model/\\d+|/model-detail/[A-Za-z0-9_-]+|/thing:\\d+")
    private val ANCHOR = Regex("<a\\b([^>]*)>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val IMG = Regex("<(?:img|source)\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val HEAD = Regex("<h[1-4]\\b[^>]*>(.*?)</h[1-4]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val SCRIPT_JSON = Regex(
        "<script\\b[^>]*(?:id=\"__NEXT_DATA__\"|id=\"__NUXT_DATA__\"|type=\"application/ld\\+json\")[^>]*>(.*?)</script>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private fun attr(attrs: String, name: String): String? =
        Regex("(?:^|\\s)" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
            .find(attrs)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    private fun unescape(s: String): String = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

    private fun text(html: String): String = unescape(html.replace(Regex("<[^>]*>"), " ")).replace(Regex("\\s+"), " ").trim()

    private fun srcset(v: String?): List<Pair<String, Int>> = v.orEmpty().split(',').mapNotNull { part ->
        val bits = part.trim().split(Regex("\\s+"))
        bits.firstOrNull()?.takeIf { it.isNotBlank() }?.let { it to (bits.getOrNull(1)?.removeSuffix("w")?.removeSuffix("x")?.toIntOrNull() ?: 0) }
    }

    /** JSON no formato do extract.js (entrada de [CatalogExtraction.normalize]). */
    fun rawJson(url: String, html: String): String {
        val markers = ArrayList<String>()
        if (html.contains("cdn-cgi/challenge-platform") || html.contains("id=\"challenge-form\"") || html.contains("cf-challenge-running")) markers += "cf-chl"
        val embedded = ArrayList<String>()
        var budget = MAX_EMBED
        for (m in SCRIPT_JSON.findAll(html)) {
            val original = m.groupValues[1].trim()
            // MakerWorld's pt page includes ~1.6 MB of translations/session in __NEXT_DATA__.
            // Dropping the whole script leaves every lazy card without its cover URL.
            val body = if (MakerWorldPageState.isMakerWorld(url) && m.value.substringBefore('>').contains("__NEXT_DATA__"))
                MakerWorldPageState.compact(original) ?: original else original
            if (body.isNotEmpty() && body.length <= budget) { embedded += body; budget -= body.length }
        }
        val seen = HashSet<String>()
        val anchors = ArrayList<kotlinx.serialization.json.JsonElement>()
        for (m in ANCHOR.findAll(html)) {
            if (anchors.size >= MAX_ANCHORS) break
            val attrs = m.groupValues[1]
            val href = attr(attrs, "href")?.let(::unescape) ?: continue
            if (!MODEL.containsMatchIn(href) || !seen.add(href)) continue
            val inner = m.groupValues[2]
            val imgs = ArrayList<kotlinx.serialization.json.JsonElement>()
            var alt: String? = null
            for (im in IMG.findAll(inner).take(10)) {
                val a = im.groupValues[1]
                if (alt == null) alt = attr(a, "alt")?.let(::unescape)?.takeIf { it.isNotBlank() }
                fun push(src: String?, w: Int) {
                    val s = src?.trim()?.let(::unescape) ?: return
                    if (s.isEmpty() || s.startsWith("data:")) return
                    imgs += JsonObject(mapOf("src" to JsonPrimitive(s), "w" to JsonPrimitive(w)))
                }
                srcset(attr(a, "srcset")).forEach { (s, w) -> push(s, w) }
                srcset(attr(a, "data-srcset")).forEach { (s, w) -> push(s, w) }
                for (k in listOf("data-src", "data-original", "data-lazy-src", "src")) push(attr(a, k), attr(a, "width")?.toIntOrNull() ?: 0)
            }
            val title = attr(attrs, "title")?.let(::unescape)?.takeIf { it.isNotBlank() }
                ?: attr(attrs, "aria-label")?.let(::unescape)?.takeIf { it.isNotBlank() }
                ?: HEAD.find(inner)?.let { text(it.groupValues[1]) }?.takeIf { it.isNotBlank() }
                ?: text(inner).takeIf { it.isNotBlank() }
                ?: alt.orEmpty()
            anchors += JsonObject(
                mapOf(
                    "href" to JsonPrimitive(href),
                    "title" to JsonPrimitive((if (Regex("^[0-9\\s.,]+[kKmM]?\\+?$").matches(title)) alt?.takeIf { it.isNotBlank() } ?: title else title).take(200)),
                    "imgs" to JsonArray(imgs),
                    "author" to kotlinx.serialization.json.JsonNull,
                    "nums" to JsonArray(emptyList()),
                ),
            )
        }
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(1), "mode" to JsonPrimitive("feed"), "url" to JsonPrimitive(url),
                "title" to JsonPrimitive(TITLE.find(html)?.let { text(it.groupValues[1]) }.orEmpty()),
                "markers" to JsonArray(markers.map(::JsonPrimitive)),
                "loginForm" to JsonPrimitive(Regex("type\\s*=\\s*\"password\"", RegexOption.IGNORE_CASE).containsMatchIn(html)),
                "embedded" to JsonArray(embedded.map(::JsonPrimitive)),
                "anchors" to JsonArray(anchors),
            ),
        ).toString()
    }
}

/** Decisão do caminho rápido (puro, testado). */
sealed class FastOutcome {
    data class Items(val items: List<CatalogItem>) : FastOutcome()
    /** Desafio, login, 403/429/5xx, vazio ou ilegível: NÃO insiste; a fonte usa o WebView por [FastPathPolicy.BLOCK_MS]. */
    data class NeedsWebView(val reason: String) : FastOutcome()
}

object FastPathPolicy {
    const val BLOCK_MS = 24L * 3_600_000
    /** Poucos cartões no HTML (a página monta o resto com JavaScript): mostra já, mas ainda carrega a lista completa. */
    const val MIN_ITEMS = 3
    /** Com isto o HTML já basta: o WebView nem é aberto. */
    const val ENOUGH_ITEMS = 24
    const val MAX_HTML_BYTES = 3 * 1024 * 1024

    fun classify(source: CatalogSource, status: Int, contentType: String?, mitigated: Boolean, url: String, html: String?): FastOutcome {
        if (mitigated) return FastOutcome.NeedsWebView("desafio")
        if (status != 200) return FastOutcome.NeedsWebView("HTTP $status")
        if (html.isNullOrBlank()) return FastOutcome.NeedsWebView("vazio")
        if (contentType != null && !contentType.contains("html", ignoreCase = true)) return FastOutcome.NeedsWebView(AppText.get("não é HTML"))
        return when (val r = CatalogExtraction.normalize(source, HtmlCards.rawJson(url, html))) {
            is ExtractResult.Items -> if (r.items.size >= MIN_ITEMS) FastOutcome.Items(r.items) else FastOutcome.NeedsWebView(AppText.get("poucos cartões ({0})", r.items.size))
            is ExtractResult.Challenge -> FastOutcome.NeedsWebView("desafio")
            is ExtractResult.Login -> FastOutcome.NeedsWebView("login")
            is ExtractResult.Empty -> FastOutcome.NeedsWebView(AppText.get("sem cartões no HTML"))
            is ExtractResult.Invalid -> FastOutcome.NeedsWebView(AppText.get("ilegível"))
        }
    }
}

/**
 * Busca o HTML da lista por HTTP (OkHttp) com cabeçalhos de navegador e os cookies que o próprio usuário já
 * tem no CookieManager para o domínio. Só https, só os domínios da fonte, sem LAN. Nunca tenta resolver
 * desafio anti-robô: qualquer sinal disso marca a fonte como "precisa de WebView" por 24 h.
 */
class HttpFastPath(
    client: okhttp3.OkHttpClient,
    private val cookies: suspend (String) -> String?,
    private val userAgent: () -> String,
    private val clock: () -> Long,
) {
    private val client = originBoundFastPathClient(client)

    /** Public model SSR; caller bounds the wait and retains WebView as fallback. */
    suspend fun detail(source: CatalogSource, url: String): CatalogDetail? {
        if ((detailBlockedUntil[source.id] ?: 0L) > clock() || CatalogRules.decide(url) != app.qiwi.q2.android.catalog.NavDecision.Allow ||
            !CatalogSites.hostAllowed(source, CatalogRules.hostOf(url))) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder().url(url).header("User-Agent", userAgent()).header("Accept", "text/html")
                    .apply { cookies(url)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) } }.build()
                client.newCall(req).apply { timeout().timeout(1800, java.util.concurrent.TimeUnit.MILLISECONDS) }.readResponse { r ->
                    if (!CatalogSites.hostAllowed(source, r.request.url.host)) return@readResponse null
                    if (r.code in listOf(401, 403, 429) || r.header("cf-mitigated") != null) { block(source); return@readResponse null }
                    if (!r.isSuccessful) return@readResponse null
                    val html = r.body?.byteStream()?.use { app.qiwi.q2.android.printer.CameraSnapshotFetcher.readBounded(it, FastPathPolicy.MAX_HTML_BYTES) }
                        ?.toString(Charsets.UTF_8) ?: return@readResponse null
                    (HtmlModelDetails.parse(source, r.request.url.toString(), html) as? CatalogExtraction.DetailResult.Ok)?.detail
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { null }
        }
    }
    private val blockedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val detailBlockedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun blocked(source: CatalogSource): Boolean = (blockedUntil[source.id] ?: 0L) > clock()
    fun block(source: CatalogSource) {
        blockedUntil[source.id] = clock() + FastPathPolicy.BLOCK_MS
        detailBlockedUntil[source.id] = clock() + FastPathPolicy.BLOCK_MS
    }
    fun unblock(source: CatalogSource?) {
        if (source == null) { blockedUntil.clear(); detailBlockedUntil.clear() }
        else { blockedUntil.remove(source.id); detailBlockedUntil.remove(source.id) }
    }

    /** null = nem tentou (fonte bloqueada, endereço recusado). */
    suspend fun fetch(source: CatalogSource, url: String): FastOutcome? {
        if (blocked(source) || CatalogRules.decide(url) != app.qiwi.q2.android.catalog.NavDecision.Allow) return null
        if (!CatalogSites.hostAllowed(source, CatalogRules.hostOf(url))) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val outcome = try {
                val req = okhttp3.Request.Builder().url(url)
                    .header("User-Agent", userAgent())
                    .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
                    .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
                    .apply { cookies(url)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) } }
                    .get().build()
                client.newCall(req).readResponse { r ->
                    val finalHost = r.request.url.host
                    if (!CatalogSites.hostAllowed(source, finalHost)) return@readResponse FastOutcome.NeedsWebView(AppText.get("redirecionou para outro site"))
                    val html = r.body?.byteStream()?.use { s ->
                        val buf = java.io.ByteArrayOutputStream()
                        val tmp = ByteArray(16 * 1024)
                        while (buf.size() < FastPathPolicy.MAX_HTML_BYTES) { val n = s.read(tmp); if (n < 0) break; buf.write(tmp, 0, n) }
                        String(buf.toByteArray(), Charsets.UTF_8)
                    }
                    FastPathPolicy.classify(source, r.code, r.header("Content-Type"), r.header("cf-mitigated") != null, r.request.url.toString(), html)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Falha de rede não é "o site bloqueia": só deixa o WebView tentar desta vez.
                return@withContext null
            }
            if (outcome is FastOutcome.NeedsWebView) {
                val reason = AppText.original(outcome.reason)
                if (reason == "desafio" || reason == "login" || Regex("HTTP (401|403|429)").matches(reason)) block(source)
                else if (!reason.startsWith("poucos")) blockedUntil[source.id] = clock() + FastPathPolicy.BLOCK_MS
                // A JS-only listing does not prove that model detail pages lack server-rendered data.
            }
            outcome
        }
    }
}
