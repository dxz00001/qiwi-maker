package app.qiwi.q2.android

import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.ExtractResult
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/** The production extraction script runs in real Chromium, against offline synthetic documents. */
@RunWith(AndroidJUnit4::class)
class CatalogDomIntegrationTest {
    private val source = CatalogSource.MAKERWORLD
    private val modelUrl = "https://makerworld.com/en/models/123-fixture"

    private suspend fun extract(html: String, mode: String): String? = withTimeout(60_000) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val finished = CompletableDeferred<Unit>()
        val view = withContext(Dispatchers.Main) {
            assertNotNull("A working provider is required for DOM integration", WebView.getCurrentWebViewPackage())
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                settings.loadsImagesAutomatically = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY))
                layout(0, 0, 720, 1280)
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) { finished.complete(Unit) }
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?) =
                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(byteArrayOf()))
                }
                loadDataWithBaseURL(modelUrl, html, "text/html", "utf-8", null)
            }
        }
        try {
            finished.await()
            val script = ctx.assets.open("catalog/extract.js").bufferedReader().use { it.readText() }
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { continuation ->
                    view.evaluateJavascript("window.__qiwiMode='$mode';\n$script") { raw ->
                        if (continuation.isActive) continuation.resume(raw)
                    }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { view.stopLoading(); view.destroy() }
        }
    }

    @Test fun lazyCoverIsExtractedWithoutDownloadingOrScrolling() = runBlocking<Unit> {
        val raw = extract("""<html><head><title>Fixture</title></head><body>
            <a href="/en/models/123-fixture"><h3>Suporte da fixture</h3>
            <img data-src="https://makerworld.bblmw.com/fixture-cover.jpg" width="400" height="400"></a>
            </body></html>""", "feed")
        val result = CatalogExtraction.normalize(source, raw)
        assertTrue("Expected the rendered anchor and lazy image: $result", result is ExtractResult.Items)
        val item = (result as ExtractResult.Items).items.single()
        assertEquals("123", item.id)
        assertEquals("https://makerworld.bblmw.com/fixture-cover.jpg", item.imageUrl)
    }

    @Test fun largeLocalizedStateSuppliesCoverBeforeAnyImageOrScroll() = runBlocking<Unit> {
        val raw = extract("""<html><head><title>Fixture</title>
            <script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{
              "v2Props":{"foryouData":{"hits":[{"design":{"id":123,"title":"Fixture model","cover":"https://makerworld.bblmw.com/fixture-cover.jpg"}}]}},
              "_nextI18Next":{"translation":"${"x".repeat(1_602_227)}"},"session":{"token":"fixture-token-not-for-parser"}
            }}}</script></head><body><a href="/en/models/123-fixture" title="Fixture model">
            <img alt="Fixture model" data-lazyed="0"></a></body></html>""", "feed")
        val result = CatalogExtraction.normalize(source, raw)
        assertTrue("Expected the cover from compact model state: $result", result is ExtractResult.Items)
        assertEquals("https://makerworld.bblmw.com/fixture-cover.jpg", (result as ExtractResult.Items).items.single().imageUrl)
        assertFalse(raw.orEmpty().contains("fixture-token-not-for-parser"))
        assertFalse(raw.orEmpty().contains("_nextI18Next"))
    }

    @Test fun detailKeepsItsOwnPhotosAndPublicFeedbackButExcludesRecommendations() = runBlocking<Unit> {
        val raw = extract("""<html><head><title>Modelo da fixture</title>
            <meta property="og:title" content="Modelo da fixture">
            <meta property="og:image" content="https://makerworld.bblmw.com/own-cover.jpg">
            <script type="application/ld+json">{
              "@context":"https://schema.org","@type":"Product","url":"$modelUrl","name":"Modelo da fixture",
              "aggregateRating":{"@type":"AggregateRating","ratingValue":4.5,"reviewCount":2},
              "review":[{"@type":"Review","author":{"@type":"Person","name":"Fixture reviewer"},
                "reviewBody":"Avaliação sintética","reviewRating":{"@type":"Rating","ratingValue":5}}]
            }</script></head><body><main>
            <a href="/en/models/123-fixture"><img src="https://makerworld.bblmw.com/own-second.jpg" width="500" height="500"></a>
            <a href="/en/models/999-related"><img src="https://makerworld.bblmw.com/recommendation.jpg" width="500" height="500"></a>
            </main></body></html>""", "detail")
        val result = CatalogExtraction.normalizeDetail(source, raw, modelUrl)
        assertTrue("Expected detail from the rendered document: $result", result is CatalogExtraction.DetailResult.Ok)
        val detail = (result as CatalogExtraction.DetailResult.Ok).detail
        assertTrue(detail.images.any { it.contains("own-cover") })
        assertFalse(detail.images.any { it.contains("recommendation") })
        assertEquals("Fixture reviewer", detail.community.reviews.single().author)
    }

    @Test fun browserChallengeIsRecognizedRatherThanPresentedAsAnEmptyCatalog() = runBlocking<Unit> {
        val raw = extract("""<html><head><title>Just a moment...</title></head>
            <body><form id="challenge-form">Verify you are human</form></body></html>""", "detail")
        assertTrue(CatalogExtraction.normalizeDetail(source, raw, modelUrl) is CatalogExtraction.DetailResult.Challenge)
    }
}
