package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.ExtractResult
import app.qiwi.q2.android.catalog.feed.HtmlCards
import app.qiwi.q2.android.catalog.feed.MakerWorldPageState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic fields and IDs; shape observed on MakerWorld /pt, whose state exceeded 1.5M chars. */
class MakerWorldLargePageTest {
    private fun state(padding: Int = 1_602_227): String = """{"props":{"pageProps":{
        "v2Props":{"foryouData":{"hits":[{"design":{"id":123,"title":"Fixture model","cover":"https://makerworld.bblmw.com/fixture-model.jpg","likeCount":8}}]}},
        "design":{"id":123,"title":"Fixture model","images":["https://makerworld.bblmw.com/fixture-model.jpg"]},
        "_nextI18Next":{"initialI18nStore":{"pt":{"common":"${"x".repeat(padding)}"}}},
        "session":{"token":"fixture-session-must-not-leave-page"},"config":{"private":"fixture-config"},
        "userAgent":"fixture-agent","x-nonce":"fixture-nonce","pathname":"/pt","abTestInfo":{},"forceDisableTranslated":false
    }}}"""

    @Test fun oversizedLocalizedStateStillSuppliesTheLazyCardsCover() {
        val html = """<title>MakerWorld</title>
            <a href="/pt/models/123-fixture" title="Fixture model"><img alt="Fixture model" data-lazyed="0"></a>
            <script id="__NEXT_DATA__" type="application/json">${state()}</script>"""
        val raw = HtmlCards.rawJson("https://makerworld.com/pt", html)
        assertTrue("Only model payload should cross the extraction bridge", raw.length < 10_000)
        val result = CatalogExtraction.normalize(CatalogSource.MAKERWORLD, raw) as ExtractResult.Items
        assertEquals("123", result.items.single().id)
        assertEquals("https://makerworld.bblmw.com/fixture-model.jpg", result.items.single().imageUrl)
        assertEquals(8, result.items.single().likes)
        assertFalse(raw.contains("fixture-session-must-not-leave-page"))
        assertFalse(raw.contains("fixture-config"))
    }

    @Test fun compactionKeepsModelAndListDataButOmitsSessionAndTranslations() {
        val compact = MakerWorldPageState.compact(state(100))!!
        val root = Json.parseToJsonElement(compact) as JsonObject
        val page = (root["props"] as JsonObject)["pageProps"] as JsonObject
        assertEquals(setOf("v2Props", "design"), page.keys)
        assertTrue(compact.contains("fixture-model.jpg"))
        assertFalse(compact.contains("initialI18nStore"))
    }

    @Test fun invalidOrExcessiveInputIsNotPromotedToModelState() {
        assertNull(MakerWorldPageState.compact("{"))
        assertNull(MakerWorldPageState.compact("[]"))
        assertNull(MakerWorldPageState.compact("x".repeat(MakerWorldPageState.MAX_INPUT_CHARS + 1)))
        assertNull(MakerWorldPageState.compact("""{"props":{"pageProps":[]}}"""))
        assertFalse(MakerWorldPageState.isMakerWorld("https://makerworld.com.evil.example/pt"))
    }
}
