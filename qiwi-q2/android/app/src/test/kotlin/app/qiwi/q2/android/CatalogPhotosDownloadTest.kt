package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.ButtonCandidate
import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.DownloadButtons
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.DownloadSteps
import app.qiwi.q2.android.catalog.feed.ExtractResult
import app.qiwi.q2.android.catalog.feed.HtmlRaw
import app.qiwi.q2.android.catalog.feed.OgImage
import app.qiwi.q2.android.catalog.feed.PageDriver
import app.qiwi.q2.android.catalog.feed.ProfileOption
import app.qiwi.q2.android.catalog.feed.ProfileRules
import app.qiwi.q2.android.catalog.feed.StepResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogPhotosDownloadTest {

    @Test
    fun makerWorldPhotoOnlyInJsonWins() {
        // DOM com imagem de espera (lazy-load) e a capa real só no __NEXT_DATA__ (bblmw.com).
        val html = """
            <title>MakerWorld</title>
            <a href="/pt/models/1554321-cubeme-the-mini-me" title="CubeMe - The Mini Me"><img src="data:image/gif;base64,R0lGOD" width="300"></a>
            <a href="/pt/models/2222-low-poly-cat" title="Low poly cat"><img src="https://makerworld.bblmw.com/makerworld/model/thumb_small.jpg" width="160"></a>
            <script id="__NEXT_DATA__">{"props":{"pageProps":{"list":[
              {"id":1554321,"title":"CubeMe - The Mini Me","coverUrl":"https://makerworld.bblmw.com/makerworld/model/US1554321/design/2025-cover.jpg","designCreator":{"name":"Joe"}},
              {"id":2222,"title":"Low poly cat","images":[{"url":"https://public-cdn.bblmw.com/model/2222/cover_big.webp"}]}
            ]}}}</script>
        """.trimIndent()
        val r = CatalogExtraction.normalize(CatalogSource.MAKERWORLD, HtmlRaw.toRaw(html, "https://makerworld.com/pt")) as ExtractResult.Items
        assertEquals("https://makerworld.bblmw.com/makerworld/model/US1554321/design/2025-cover.jpg", r.items.first { it.id == "1554321" }.imageUrl)
        // JSON vale mais que o DOM pequeno
        assertEquals("https://public-cdn.bblmw.com/model/2222/cover_big.webp", r.items.first { it.id == "2222" }.imageUrl)
    }

    @Test
    fun lazyDataSrcAndOgImage() {
        val html = """<title>MakerWorld</title><a href="/en/models/42-gear" title="Gear"><img src="data:image/png;base64,AAA" data-src="https://makerworld.bblmw.com/m/42.jpg"></a>"""
        val r = CatalogExtraction.normalize(CatalogSource.MAKERWORLD, HtmlRaw.toRaw(html, "https://makerworld.com/en")) as ExtractResult.Items
        assertEquals("https://makerworld.bblmw.com/m/42.jpg", r.items.single().imageUrl)

        val page = """<head><meta property="og:title" content="Gear"><meta content="https://makerworld.bblmw.com/d/og.jpg?x=1&amp;y=2" property="og:image"></head>"""
        assertEquals("https://makerworld.bblmw.com/d/og.jpg?x=1&y=2", OgImage.parse(page, CatalogSource.MAKERWORLD))
        assertNull(OgImage.parse("""<meta property="og:image" content="https://evil.example.com/a.jpg">""", CatalogSource.MAKERWORLD))
        assertEquals("https://cdn.thingiverse.com/assets/a.jpg", OgImage.parse("""<meta name="twitter:image" content="https://cdn.thingiverse.com/assets/a.jpg">""", CatalogSource.THINGIVERSE))
    }

    @Test
    fun labelsHandyIgnoredAnd3mfFirst() {
        assertEquals(DownloadKind.UNSUPPORTED, DownloadButtons.kindOf("Aberto em Bambu Handy", null))
        assertEquals(DownloadKind.UNSUPPORTED, DownloadButtons.kindOf("Open in Bambu Handy", null))
        assertEquals(DownloadKind.THREE_MF, DownloadButtons.kindOf("Baixar 3MF", null))
        assertEquals(DownloadKind.THREE_MF, DownloadButtons.kindOf("Descargar 3MF", null))
        assertEquals(DownloadKind.STL, DownloadButtons.kindOf("Baixar arquivos STL/CAD ⓘ", null))
        assertEquals(DownloadKind.SLICER_APP, DownloadButtons.kindOf("Open in Bambu Studio", null))
        val r = DownloadButtons.rank(listOf(ButtonCandidate(0, "Baixar arquivos STL/CAD", null, false), ButtonCandidate(1, "Baixar 3MF", null, false), ButtonCandidate(2, "Aberto em Bambu Handy", null, false)))
        assertEquals(listOf(1, 0), r.map { it.candidate.index })
    }

    @Test
    fun recommendedProfilePrefersQidiThenRating() {
        val ps = listOf(
            ProfileOption(0, "0.2mm A1", "0.2mm A1 1.3 h 4.9 (74)", 4.9, 74),
            ProfileOption(1, "0.2mm QIDI Q2", "0.2mm QIDI Q2 2 h 4.1 (3)", 4.1, 3),
        )
        assertEquals(1, ProfileRules.recommended(ps))
        assertEquals(0, ProfileRules.recommended(ps.take(1) + ProfileOption(2, "X1C", "X1C", 4.9, 10)))
        assertNull(ProfileRules.recommended(emptyList()))
    }

    /** Página falsa no formato do MakerWorld: botão dividido "Aberto em Bambu Handy" + seta que abre o menu. */
    private class FakeMakerWorld(val loggedIn: Boolean) : PageDriver {
        var menuOpen = false
        var clicked3mf = false
        val pending = ArrayDeque<Capture>()
        override val currentUrl = "https://makerworld.com/pt/models/1554321"
        override suspend fun eval(script: String): String? {
            val action = Regex("__qiwiDlAction=\"(\\w+)\"").find(script)?.groupValues?.get(1)
            return when (action) {
                "menu" -> { menuOpen = true; """{"ok":true}""" }
                "click" -> {
                    clicked3mf = true
                    if (loggedIn) pending += Capture.File("https://makerworld.bblmw.com/files/cubeme.3mf", null, null, null, currentUrl)
                    """{"ok":true}"""
                }
                else -> {
                    val buttons = if (menuOpen) """[{"i":0,"label":"Aberto em Bambu Handy"},{"i":1,"label":"Baixar 3MF"},{"i":2,"label":"Baixar arquivos STL/CAD"}]"""
                    else """[{"i":0,"label":"Aberto em Bambu Handy"}]"""
                    val markers = if (!loggedIn && clicked3mf) """["login-modal"]""" else "[]"
                    """{"url":"$currentUrl","title":"CubeMe","markers":$markers,"buttons":$buttons,
                        "menus":[{"i":0,"label":"arrow"}],"profiles":[],"loginVisible":${!loggedIn}}"""
                }
            }
        }
        override fun pollCapture(): Capture? = pending.removeFirstOrNull()
        override suspend fun awaitCapture(timeoutMs: Long): Capture? = pending.removeFirstOrNull()
    }

    @Test
    fun opensSplitMenuThenDownloads3mf() = runBlocking<Unit> {
        var now = 0L
        val steps = DownloadSteps("/*download.js*/", clock = { now += 100; now }, pollMs = 1)
        val r = steps.run(FakeMakerWorld(loggedIn = true), "MakerWorld", deadline = 100_000)
        assertTrue(r is StepResult.Got)
        assertEquals("https://makerworld.bblmw.com/files/cubeme.3mf", ((r as StepResult.Got).capture as Capture.File).url)
    }

    @Test
    fun loggedOutDownloadGoesToLogin() = runBlocking<Unit> {
        var now = 0L
        val steps = DownloadSteps("/*download.js*/", clock = { now += 100; now }, pollMs = 1)
        val r = steps.run(FakeMakerWorld(loggedIn = false), "MakerWorld", deadline = 100_000)
        assertTrue(r is StepResult.Login)
    }
}
