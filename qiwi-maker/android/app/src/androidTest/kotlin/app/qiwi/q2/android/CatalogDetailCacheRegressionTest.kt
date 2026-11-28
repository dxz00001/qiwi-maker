package app.qiwi.q2.android

import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogFeedRepository
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogScripts
import app.qiwi.q2.android.catalog.feed.HiddenPageLoader
import app.qiwi.q2.android.catalog.feed.HttpFastPath
import app.qiwi.q2.android.data.secret.SecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Real repository/fast parser; injected responses are in process and no model URL is opened. */
class CatalogDetailCacheRegressionTest {
    @Test fun incompletePrefetchDoesNotBlockEnrichmentAndForcedRefreshBypassesWarmCompleteCache() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = CatalogSource.MAKERWORLD
        val url = "https://makerworld.com/en/models/123"
        val item = CatalogItem(source, "123", "Fixture", url)
        val html = AtomicReference("<html><title>Fixture partial</title><meta property=\"og:description\" content=\"Description only\"></html>")
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            // Never call proceed(): fixtures cannot access a socket, source account or printer.
            check(chain.request().url.toString() == url)
            requests.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Synthetic fixture")
                .body(html.get().toResponseBody("text/html".toMediaType())).build()
        }.build()
        val dir = File(context.cacheDir, "detail-cache-regression-${System.nanoTime()}").apply { mkdirs() }
        val loader = HiddenPageLoader(context, maxSlots = 1)
        val repo = CatalogFeedRepository(loader, CatalogScripts(context), SecretStore(context), dir, { 1000L },
            HttpFastPath(client, { null }, { "synthetic-test" }, { 1000L }))
        val reserved = CompletableDeferred<Unit>()
        // Browser enrichment cannot open a model while this blank slot is reserved. This also
        // makes the regression safe when a broken parser would otherwise trigger fallback.
        val browser = launch(Dispatchers.Main) {
            loader.session(source) { reserved.complete(Unit); awaitCancellation() }
        }
        try {
            withTimeout(20_000) { reserved.await() }
            withTimeout(10_000) { repo.prefetchDetails(listOf(item)) }
            assertEquals(1, requests.get())
            assertNull("Description-only prefetch must remain partial", repo.cachedDetail(url))

            html.set(completeHtml("Fixture before refresh", "Original profile"))
            withTimeout(10_000) { repo.prefetchDetails(listOf(item)) }
            val warm = requireNotNull(repo.cachedDetail(url))
            assertEquals("Original profile", warm.variants.single().title)
            assertEquals(2, requests.get())
            assertEquals("Fixture before refresh", repo.detail(source, url).title)
            assertEquals("Opening a warm detail should reuse it", 2, requests.get())

            html.set(completeHtml("Fixture after refresh", "Updated profile"))
            val refreshed = withTimeout(10_000) { repo.detail(source, url, forceRefresh = true) }
            assertEquals("Forced refresh must make a fresh HTTP request", 3, requests.get())
            assertEquals("Fixture after refresh", refreshed.title)
            assertEquals("Updated profile", refreshed.variants.single().title)
        } finally {
            repo.pauseForWipe()
            browser.cancelAndJoin()
            loader.release()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            dir.deleteRecursively()
        }
    }

    private fun completeHtml(title: String, profile: String): String = """
        <html><title>$title</title><script id="__NEXT_DATA__" type="application/json">
        {"props":{"pageProps":{"design":{"id":123,"title":"$title","instances":[{"id":456,"title":"$profile"}]}}}}
        </script></html>
    """.trimIndent()
}
