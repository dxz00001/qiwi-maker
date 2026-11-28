package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.ButtonCandidate
import app.qiwi.q2.android.catalog.feed.CatalogCacheCodec
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogPage
import app.qiwi.q2.android.catalog.feed.CatalogSites
import app.qiwi.q2.android.catalog.feed.CookieRules
import app.qiwi.q2.android.catalog.feed.DownloadButtons
import app.qiwi.q2.android.catalog.feed.DownloadChoice
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.ExtractResult
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.FeedMix
import app.qiwi.q2.android.catalog.feed.HtmlRaw
import app.qiwi.q2.android.catalog.feed.SourceState
import app.qiwi.q2.android.catalog.feed.SourceStatusRules
import app.qiwi.q2.android.catalog.feed.ThingiverseApiSource
import app.qiwi.q2.android.data.settings.CatalogIdsCodec
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogExtractionTest {
    @Test fun counterOnlyLinkUsesTheModelImageTitle() {
        val html = """<a href="/thing:642"><img src="https://cdn.thingiverse.com/controller.jpg" alt="Controller stand">642</a>"""
        val result = CatalogExtraction.normalize(CatalogSource.THINGIVERSE,
            app.qiwi.q2.android.catalog.feed.HtmlCards.rawJson("https://www.thingiverse.com/", html)) as ExtractResult.Items
        assertEquals("Controller stand", result.items.single().title)
    }

    // Página plausível do MakerWorld: Next.js com a lista no __NEXT_DATA__ + cards com âncora.
    private val makerWorldHtml = """
        <html><head><title>MakerWorld: Download Free 3D Models</title></head><body>
        <a href="/en/models/123456-phone-stand"><img src="https://makerworld.bblmw.com/makerworld/model/US1/design/cover_s.jpg" width="200" alt="Phone stand"></a>
        <a href="/en/models/123456-phone-stand" title="Phone stand">Phone stand</a>
        <a href="/en/@ana"><img src="https://makerworld.bblmw.com/avatar/ana.png"></a>
        <a href="/en/models/777-gear-box"><img srcset="https://makerworld.bblmw.com/m/777_400.webp 400w, https://makerworld.bblmw.com/m/777_800.webp 800w">Gear box</a>
        <a href="https://ads.example.com/models/5555">anúncio</a>
        <script id="__NEXT_DATA__" type="application/json">
        {"props":{"pageProps":{"user":{"id":99,"name":"Ana","avatar":"https://makerworld.bblmw.com/avatar/ana.png"},
         "designs":[{"id":123456,"title":"Phone stand","cover":"https://makerworld.bblmw.com/makerworld/model/US1/design/cover.jpg",
                     "designCreator":{"name":"Ana"},"likeCount":1520,"downloadCount":8800},
                    {"id":777,"title":"Gear box","cover":"https://makerworld.bblmw.com/m/777_800.webp","likeCount":"3,4 mil"}]}}}
        </script></body></html>
    """.trimIndent()

    @Test
    fun makerWorldFeedMergesAnchorsAndNextData() {
        val raw = HtmlRaw.toRaw(makerWorldHtml, "https://makerworld.com/en")
        val r = CatalogExtraction.normalize(CatalogSource.MAKERWORLD, raw) as ExtractResult.Items
        assertEquals(listOf("123456", "777"), r.items.map { it.id })
        val stand = r.items.first()
        assertEquals("Phone stand", stand.title)
        assertEquals("https://makerworld.com/en/models/123456", stand.url)
        assertEquals("Ana", stand.author)
        assertEquals(1520, stand.likes)
        assertEquals(8800, stand.downloads)
        assertTrue(stand.imageUrl!!.startsWith("https://makerworld.bblmw.com/"))
        val gear = r.items[1]
        assertEquals("https://makerworld.bblmw.com/m/777_800.webp", gear.imageUrl) // maior do srcset
        assertEquals(3400, gear.likes)
        assertTrue(r.items.none { it.id == "99" || it.id == "5555" })
    }

    @Test
    fun printablesSrcsetAndRelativeMediaPaths() {
        val html = """
            <html><head><title>Printables</title></head><body>
            <a href="/model/556677-cable-clip" title="Cable clip"><img srcset="https://media.printables.com/media/prints/556677/images/x_300.jpg 300w, https://media.printables.com/media/prints/556677/images/x_700.jpg 700w"></a>
            <script type="application/ld+json">{"@type":"ItemList","itemListElement":[]}</script>
            <script id="__NEXT_DATA__">{"data":{"models":[{"id":"778899","name":"Wall hook","image":{"filePath":"media/prints/778899/images/a.jpg"},"likesCount":42,"user":{"publicUsername":"bob"}}]}}</script>
            </body></html>
        """.trimIndent()
        val r = CatalogExtraction.normalize(CatalogSource.PRINTABLES, HtmlRaw.toRaw(html, "https://www.printables.com/model")) as ExtractResult.Items
        val clip = r.items.first { it.id == "556677" }
        assertEquals("https://media.printables.com/media/prints/556677/images/x_700.jpg", clip.imageUrl)
        assertEquals("https://www.printables.com/model/556677", clip.url)
        val hook = r.items.first { it.id == "778899" }
        assertEquals("https://media.printables.com/media/prints/778899/images/a.jpg", hook.imageUrl)
        assertEquals("bob", hook.author)
        assertEquals(42, hook.likes)
    }

    @Test
    fun crealityRejectsForeignAndHttpImages() {
        val html = """
            <title>Creality Cloud</title>
            <a href="/model-detail/64ab12cd34ef56ab78cd90ef" title="Vase mode cup"><img src="https://file2-cdn.creality.com/model/cover/abc.jpg"></a>
            <a href="/model-detail/aaaabbbbccccdddd11112222" title="Box"><img src="https://evil.example.com/x.jpg"><img src="http://file2-cdn.creality.com/y.jpg"></a>
        """.trimIndent()
        val r = CatalogExtraction.normalize(CatalogSource.CREALITY, HtmlRaw.toRaw(html, "https://www.crealitycloud.com/")) as ExtractResult.Items
        assertEquals("https://file2-cdn.creality.com/model/cover/abc.jpg", r.items.first { it.id == "64ab12cd34ef56ab78cd90ef" }.imageUrl)
        assertNull(r.items.first { it.id == "aaaabbbbccccdddd11112222" }.imageUrl)
        assertEquals("https://www.crealitycloud.com/model-detail/64ab12cd34ef56ab78cd90ef", r.items.first().url)
    }

    @Test
    fun challengeEmptyLoginAndMalformedPages() {
        val challenge = HtmlRaw.toRaw("<title>Just a moment...</title><script src=\"/cdn-cgi/challenge-platform/h/b\"></script>", "https://makerworld.com/en")
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, challenge) is ExtractResult.Challenge)
        val turnstile = HtmlRaw.toRaw("<title>MakerWorld</title><div class=\"challenge-platform\"></div>", "https://makerworld.com/en")
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, turnstile) is ExtractResult.Challenge)
        val empty = HtmlRaw.toRaw("<title>Printables</title><p>nada</p>", "https://www.printables.com/model")
        assertTrue(CatalogExtraction.normalize(CatalogSource.PRINTABLES, empty) is ExtractResult.Empty)
        val login = HtmlRaw.toRaw("<title>Sign in</title><input type=\"password\">", "https://makerworld.com/en/sign-in")
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, login) is ExtractResult.Login)
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, "{não é json") is ExtractResult.Invalid)
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, null) is ExtractResult.Invalid)
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, "\"" + "x".repeat(CatalogExtraction.MAX_RAW_CHARS) + "\"") is ExtractResult.Invalid)
        // evaluateJavascript pode devolver o objeto como string JSON citada.
        val quoted = JsonPrimitive(HtmlRaw.toRaw(makerWorldHtml, "https://makerworld.com/en")).toString()
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, quoted) is ExtractResult.Items)
        // JSON embutido corrompido não derruba as âncoras.
        val broken = makerWorldHtml.replace("\"designs\":[", "\"designs\":[[[")
        assertTrue(CatalogExtraction.normalize(CatalogSource.MAKERWORLD, HtmlRaw.toRaw(broken, "https://makerworld.com/en")) is ExtractResult.Items)
    }

    @Test
    fun loginUrlsAndSiteRules() {
        assertTrue(CatalogSites.isLoginUrl("https://makerworld.com/en/sign-in?redirect=/en/models/1"))
        assertTrue(CatalogSites.isLoginUrl("https://bambulab.com/en/sign-in"))
        assertTrue(CatalogSites.isLoginUrl("https://account.prusa3d.com/login/"))
        assertTrue(CatalogSites.isLoginUrl("https://www.crealitycloud.com/login"))
        assertFalse(CatalogSites.isLoginUrl("https://makerworld.com/en/models/123456-login-box-holder"))
        assertFalse(CatalogSites.isLoginUrl("https://www.printables.com/model/1"))
        assertTrue(CatalogSites.searchUrl(CatalogSource.MAKERWORLD, "suporte celular").endsWith("keyword=suporte+celular"))
        assertTrue(CatalogSites.hostAllowed(CatalogSource.MAKERWORLD, "public-cdn.bblmw.com"))
        assertFalse(CatalogSites.hostAllowed(CatalogSource.MAKERWORLD, "bblmw.com.evil.io"))
        assertFalse(CatalogSites.isValidId(CatalogSource.PRINTABLES, "abc"))
        assertEquals(12345L, ThingiverseApiSource.idOf("https://www.thingiverse.com/thing:12345/files"))
    }

    @Test
    fun detailFromMetaGalleryAndFiles() {
        val raw = """
            {"url":"https://makerworld.com/en/models/123456-phone-stand","title":"Phone stand - MakerWorld",
             "meta":{"og:title":"Phone stand | MakerWorld","og:image":"https://makerworld.bblmw.com/d/cover.jpg","og:description":"  Suporte   articulado para celular. ","author":"Ana"},
             "gallery":[{"src":"https://makerworld.bblmw.com/d/2.jpg","w":1200},{"src":"https://makerworld.bblmw.com/avatar/ana.png","w":64},{"src":"https://cdn.other.com/z.jpg","w":900}],
             "files":["Download 3MF","Download STL","Buy now $3","Download 3MF"],"license":"CC BY 4.0",
             "embedded":["{\"design\":{\"id\":123456,\"title\":\"Phone stand\",\"cover\":\"https://makerworld.bblmw.com/d/cover.jpg\",\"likeCount\":10,\"downloadCount\":20}}"]}
        """.trimIndent()
        val d = (CatalogExtraction.normalizeDetail(CatalogSource.MAKERWORLD, raw, "https://makerworld.com/en/models/123456") as CatalogExtraction.DetailResult.Ok).detail
        assertEquals("Phone stand", d.title)
        assertEquals("Ana", d.author)
        assertEquals("Suporte articulado para celular.", d.description)
        assertEquals(listOf("https://makerworld.bblmw.com/d/cover.jpg", "https://makerworld.bblmw.com/d/2.jpg"), d.images)
        assertEquals(listOf(DownloadKind.THREE_MF, DownloadKind.STL), d.files.map { it.kind })
        assertEquals("CC BY 4.0", d.license)
        assertEquals(10, d.likes)
        assertEquals(20, d.downloads)
        val chall = """{"url":"https://makerworld.com/en/models/1","title":"Just a moment..."}"""
        assertTrue(CatalogExtraction.normalizeDetail(CatalogSource.MAKERWORLD, chall, "https://makerworld.com/en/models/1") is CatalogExtraction.DetailResult.Challenge)
        assertTrue(CatalogExtraction.normalizeDetail(CatalogSource.MAKERWORLD, "{}", "https://example.com/x") is CatalogExtraction.DetailResult.Invalid)
    }

    @Test
    fun downloadButtonChoicePrefers3mfAndNeverPaid() {
        fun b(i: Int, l: String, href: String? = null) = ButtonCandidate(i, l, href, false)
        val c1 = DownloadButtons.choose(listOf(b(0, "Download STL"), b(1, "Download 3MF")))
        assertEquals(1, (c1 as DownloadChoice.Click).button.candidate.index)
        val ask = DownloadButtons.choose(listOf(b(0, "Download 3MF — 0.2mm PLA (P1S)"), b(1, "Download 3MF — 0.16mm PETG (X1C)")))
        assertEquals(2, (ask as DownloadChoice.Ask).options.size)
        // Pago nunca; "Download all files" (ZIP) agora é aceito como último recurso (aberto com segurança).
        val zip = DownloadButtons.choose(listOf(b(0, "Buy now for $3"), b(1, "Download all files (.zip)")))
        assertTrue(zip is DownloadChoice.Click && zip.button.candidate.index == 1 && zip.button.kind == DownloadKind.ZIP)
        assertTrue(DownloadButtons.choose(listOf(b(0, "Buy now for $3"))) is DownloadChoice.None)
        val direct = DownloadButtons.choose(listOf(b(0, "suporte.stl", "https://files.printables.com/media/prints/1/stls/suporte.stl")))
        assertEquals("https://files.printables.com/media/prints/1/stls/suporte.stl", (direct as DownloadChoice.Direct).url)
        assertEquals(DownloadKind.SLICER_APP, DownloadButtons.kindOf("Open in Bambu Studio", null))
        val generic = DownloadButtons.choose(listOf(b(0, "Download")), exclude = setOf("download"))
        assertTrue(generic is DownloadChoice.None)
        assertTrue(DownloadButtons.choose(listOf(ButtonCandidate(0, "Download 3MF", null, disabled = true))) is DownloadChoice.None)
        val (_, parsed) = DownloadButtons.parse("""{"buttons":[{"i":0,"label":"Download 3MF","href":"","disabled":false}]}""")
        assertEquals(listOf("Download 3MF"), parsed.map { it.label })
    }

    @Test
    fun countsCacheMixAndCookies() {
        assertEquals(1200, CatalogExtraction.parseCount("1.2k"))
        assertEquals(3400, CatalogExtraction.parseCount("3,4 mil"))
        assertEquals(12000, CatalogExtraction.parseCount("12K"))
        assertEquals(1234, CatalogExtraction.parseCount("1 234"))
        assertEquals(2000000, CatalogExtraction.parseCount("2M"))
        assertNull(CatalogExtraction.parseCount("abc"))

        val a = CatalogItem(CatalogSource.MAKERWORLD, "1", "A", "https://makerworld.com/en/models/1", likes = 3)
        val b = CatalogItem(CatalogSource.PRINTABLES, "1", "B", "https://www.printables.com/model/1")
        val c = CatalogItem(CatalogSource.MAKERWORLD, "2", "C", "https://makerworld.com/en/models/2")
        assertEquals(listOf("A", "B", "C"), FeedMix.interleave(listOf(listOf(a, c), listOf(b))).map { it.title })
        assertEquals(1 to 1, FeedMix.append(listOf(a), listOf(a, c)).let { it.first.size - 1 to it.second })
        assertEquals("1,5 mil", FeedMix.compact(1500))
        assertEquals("850", FeedMix.compact(850))
        assertNull(FeedMix.compact(null))

        val text = CatalogCacheCodec.encode(CatalogPage(listOf(a, b), 2), at = 1_000)
        assertEquals(CatalogPage(listOf(a, b), 2), CatalogCacheCodec.decode(text, now = 1_000 + 60_000))
        assertNull(CatalogCacheCodec.decode(text, now = 1_000 + CatalogCacheCodec.TTL_MS + 1))
        assertNull(CatalogCacheCodec.decode("{lixo", now = 0))
        assertTrue(CatalogCacheCodec.fileName(CatalogCacheCodec.key(CatalogSource.MAKERWORLD, "Suporte", 1)).matches(Regex("[0-9a-f]{40}\\.json")))

        assertEquals(listOf("session", "_ga"), CookieRules.names("session=abc; _ga=1; bad name=2"))
        assertTrue(CookieRules.expiry("session", "makerworld.com").contains("Max-Age=0") && CookieRules.expiry("session", "makerworld.com").endsWith("Domain=.makerworld.com"))
        assertTrue("www.printables.com" in CookieRules.hostsFor(CatalogSource.PRINTABLES))

        assertEquals(setOf("makerworld", "printables"), CatalogIdsCodec.decode(CatalogIdsCodec.encode(setOf("printables", "makerworld", "bad id;"))))
        assertEquals(SourceState.VERIFY, SourceStatusRules.fromFailure(FailureKind.CHALLENGE, "x", 1).state)
        assertEquals(SourceState.LOGIN, SourceStatusRules.fromFailure(FailureKind.LOGIN, "x", 1).state)
        assertEquals("Erro: sem rede", SourceStatusRules.label(SourceStatusRules.fromFailure(FailureKind.NETWORK, "sem rede", 1)))
    }
}
