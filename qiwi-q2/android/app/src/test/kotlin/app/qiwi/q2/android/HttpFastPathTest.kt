package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.FastOutcome
import app.qiwi.q2.android.catalog.feed.FastPathPolicy
import app.qiwi.q2.android.catalog.feed.HtmlCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** HTML SINTÉTICO (formato parecido com o SSR da Creality): prova o caminho rápido sem rede. */
class HttpFastPathTest {
    private fun card(slug: String, title: String) =
        """<a href="/model-detail/$slug" class="c"><div></div><img class="cover" src="https://pic2-cdn.creality.com/x/$slug.webp?x=1" alt="$title"><div><h3>$title</h3></div></a>"""

    private val page = "<html><head><title>Creality Cloud</title></head><body>" +
        listOf("a-one" to "Um &amp; Dois", "b-two" to "Dois", "c-three" to "Três", "d-four" to "Quatro").joinToString("") { card(it.first, it.second) } +
        "</body></html>"

    @Test
    fun syntheticHtmlYieldsItemsWithImagesAndTitles() {
        val out = FastPathPolicy.classify(CatalogSource.CREALITY, 200, "text/html; charset=utf-8", false, "https://www.crealitycloud.com/", page)
        out as FastOutcome.Items
        assertEquals(4, out.items.size)
        assertEquals("Um & Dois", out.items[0].title)
        assertTrue(out.items.all { it.imageUrl != null && it.url.startsWith("https://www.crealitycloud.com/model-detail/") })
    }

    @Test
    fun challengesLoginsErrorsAndEmptyNeverInsist() {
        fun c(status: Int = 200, mitigated: Boolean = false, html: String? = page, ct: String? = "text/html") =
            FastPathPolicy.classify(CatalogSource.CREALITY, status, ct, mitigated, "https://www.crealitycloud.com/", html)
        assertTrue(c(status = 403) is FastOutcome.NeedsWebView)
        assertTrue(c(status = 429) is FastOutcome.NeedsWebView)
        assertTrue(c(mitigated = true) is FastOutcome.NeedsWebView)
        assertTrue(c(html = "") is FastOutcome.NeedsWebView)
        assertTrue(c(ct = "application/json") is FastOutcome.NeedsWebView)
        assertTrue(c(html = "<html><title>Just a moment...</title><script src=\"/cdn-cgi/challenge-platform/x.js\"></script></html>") is FastOutcome.NeedsWebView)
        assertTrue(c(html = "<html><title>App</title><div id=app></div></html>") is FastOutcome.NeedsWebView) // SPA vazia
        assertTrue(c(html = "<html>" + card("a-one", "Só um") + "</html>") is FastOutcome.NeedsWebView) // poucos cartões
    }

    @Test
    fun otherSitesLinksAreIgnored() {
        val html = "<html><body>" + (1..5).joinToString("") { """<a href="https://evil.example/model-detail/x$it"><img src="https://evil.example/i.png" alt="x"></a>""" } + "</body></html>"
        assertTrue(FastPathPolicy.classify(CatalogSource.CREALITY, 200, "text/html", false, "https://www.crealitycloud.com/", html) is FastOutcome.NeedsWebView)
    }

    /** Evidência real (se o arquivo salvo existir na máquina de desenvolvimento): home da Creality baixada por HTTP. */
    @Test
    fun realCrealityHomeHtmlWhenAvailable() {
        val f = File(System.getenv("QIWI_CREALITY_HTML") ?: "/nonexistent")
        assumeTrue(f.isFile)
        val out = FastPathPolicy.classify(CatalogSource.CREALITY, 200, "text/html", false, "https://www.crealitycloud.com/", f.readText())
        println("REAL creality fast items=" + ((out as? FastOutcome.Items)?.items?.size ?: out))
        assertTrue(out is FastOutcome.Items)
        assertTrue(HtmlCards.rawJson("https://x/", "<html></html>").contains("anchors"))
    }
}
