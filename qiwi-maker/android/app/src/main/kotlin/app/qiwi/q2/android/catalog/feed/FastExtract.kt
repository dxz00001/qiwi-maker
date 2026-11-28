package app.qiwi.q2.android.catalog.feed

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import app.qiwi.q2.android.catalog.CatalogSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Leitura leve da página (sem o JSON gigante): quantos cartões de modelo há e se o documento terminou. */
data class Probe(val cards: Int, val complete: Boolean, val hasEmbedded: Boolean = false, val url: String? = null)

/**
 * Política de "extrair cedo" (pura, testada): em vez de esperar o onPageFinished + rolagens fixas, a
 * lista é lida assim que houver cartões suficientes e estáveis; o limite é ~7 s devolvendo o parcial.
 */
object ReadinessPolicy {
    const val POLL_MS = 200L
    const val MIN_CARDS = 6
    const val TARGET_CARDS = 24
    const val STABLE_POLLS = 2
    const val SOFT_MAX_MS = 5_000L
    const val HARD_MAX_MS = 10_000L
    const val SETTLE_AFTER_COMPLETE_MS = 1_000L
    const val MAX_IMAGE_SCROLLS = 4
    const val IMAGE_SCROLL_WAIT_MS = 250L
    const val GROW_WAIT_MS = 2_500L

    /** Script leve: conta âncoras de modelo (mesmo padrão do extract.js) sem serializar nada grande. */
    const val PROBE_SCRIPT = "(function(){var M=/\\/models\\/\\d+|\\/model\\/\\d+|\\/model-detail\\/[A-Za-z0-9_-]+|\\/thing:\\d+/;" +
        "var as=document.querySelectorAll('a[href]');var n=0,seen={};for(var i=0;i<as.length&&i<3000;i++){" +
        "var h=as[i].getAttribute('href')||'';if(M.test(h)&&!seen[h]){seen[h]=1;n++;}}" +
        "return JSON.stringify({n:n,c:document.readyState==='complete',u:String(location.href),e:!!(document.getElementById('__NEXT_DATA__')||window.__NUXT__)});})()"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseProbe(raw: String?): Probe? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return try {
            var el = json.parseToJsonElement(raw)
            if (el is JsonPrimitive && el.isString) el = json.parseToJsonElement(el.content)
            val o = el as? JsonObject ?: return null
            Probe(
                cards = (o["n"] as? JsonPrimitive)?.intOrNull ?: 0,
                complete = (o["c"] as? JsonPrimitive)?.booleanOrNull ?: false,
                hasEmbedded = (o["e"] as? JsonPrimitive)?.booleanOrNull ?: false,
                url = (o["u"] as? JsonPrimitive)?.contentOrNull,
            )
        } catch (e: Exception) {
            null
        }
    }

    /** A reused WebView can still contain the previous search while the new navigation is pending. */
    fun matchesRequest(source: CatalogSource, requested: String, document: String?): Boolean {
        val a = requested.toHttpUrlOrNull() ?: return false
        val b = document?.toHttpUrlOrNull() ?: return false
        if (!CatalogSites.hostAllowed(source, a.host) || !CatalogSites.hostAllowed(source, b.host)) return false
        fun path(p: String) = p.replace(Regex("^/(?:en|pt|es|fr|de|it|ja|ko|nl|pl|ru|sv|th|vi|zh|id|hu)(?:-[A-Za-z]{2})?(?=/|$)"), "").trimEnd('/').ifEmpty { "/" }
        if (path(a.encodedPath) != path(b.encodedPath)) return false
        return listOf("q", "keyword").all { k ->
            fun term(u: okhttp3.HttpUrl) = u.queryParameter(k)?.trim()?.lowercase()?.ifBlank { null }
            term(a) == term(b)
        }
    }

    /**
     * [history] = contagens de cartões a cada leitura (mais antiga primeiro); [elapsedMs] desde o início;
     * [completeForMs] = há quanto tempo o documento está "complete" (null se ainda não).
     */
    fun shouldExtract(history: List<Int>, elapsedMs: Long, completeForMs: Long?): Boolean {
        val n = history.lastOrNull() ?: 0
        if (n >= TARGET_CARDS) return true
        if (n >= MIN_CARDS && stable(history)) return true
        if (elapsedMs >= SOFT_MAX_MS && n > 0) return true
        if (completeForMs != null && completeForMs >= SETTLE_AFTER_COMPLETE_MS) return true
        return elapsedMs >= HARD_MAX_MS
    }

    /** Contagem igual nas últimas [STABLE_POLLS] leituras. */
    fun stable(history: List<Int>): Boolean {
        if (history.size < STABLE_POLLS + 1) return false
        val tail = history.takeLast(STABLE_POLLS + 1)
        return tail.all { it == tail.first() }
    }

    /**
     * Rolagem adaptativa para as fotos preguiçosas: continua só enquanto o número de itens com foto cresce
     * (e ainda faltam fotos) e até [MAX_IMAGE_SCROLLS] passos.
     */
    fun shouldScrollMore(withImages: List<Int>, total: Int, steps: Int): Boolean {
        if (steps >= MAX_IMAGE_SCROLLS || total == 0) return false
        val now = withImages.lastOrNull() ?: 0
        if (now >= total) return false
        if (withImages.size >= 3 && withImages.takeLast(3).distinct().size == 1) return false // parou de crescer
        return true
    }
}
