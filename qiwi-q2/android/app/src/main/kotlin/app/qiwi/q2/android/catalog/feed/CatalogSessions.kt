package app.qiwi.q2.android.catalog.feed

import android.webkit.CookieManager
import app.qiwi.q2.android.catalog.CatalogSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Regras puras para "Sair" de um catálogo: expira os cookies daquele site (testado). */
object CookieRules {
    private val NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,256}$")

    /** Nomes dos cookies de um cabeçalho "a=1; b=2" (valores nunca são lidos/guardados). */
    fun names(cookieHeader: String?): List<String> =
        cookieHeader.orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { NAME.matches(it) }.distinct()

    fun expiry(name: String, domain: String?): String =
        "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/" + (domain?.let { "; Domain=.$it" } ?: "")

    fun hostsFor(source: CatalogSource): List<String> =
        CatalogSites.allowedHostSuffixes(source).flatMap { listOf(it, "www.$it") }
}

/** Sessões dos catálogos no CookieManager do app (o mesmo do navegador embutido e do WebView oculto). */
object CatalogSessions {
    suspend fun logout(source: CatalogSource) = withContext(Dispatchers.Main) {
        val cm = CookieManager.getInstance()
        CookieRules.hostsFor(source).forEach { host ->
            val url = "https://$host"
            CookieRules.names(runCatching { cm.getCookie(url) }.getOrNull()).forEach { n ->
                cm.setCookie(url, CookieRules.expiry(n, null))
                cm.setCookie(url, CookieRules.expiry(n, host.removePrefix("www.")))
            }
        }
        cm.flush()
    }

    /** Há cookies do site (não prova login; só indica que existe sessão do navegador). */
    suspend fun hasCookies(source: CatalogSource): Boolean = withContext(Dispatchers.Main) {
        val cm = CookieManager.getInstance()
        CookieRules.hostsFor(source).any { CookieRules.names(runCatching { cm.getCookie("https://$it") }.getOrNull()).isNotEmpty() }
    }
}
