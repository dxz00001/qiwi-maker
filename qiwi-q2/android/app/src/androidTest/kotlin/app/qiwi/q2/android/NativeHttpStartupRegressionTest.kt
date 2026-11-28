package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.BrowserCookieAccess
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.FastOutcome
import app.qiwi.q2.android.catalog.feed.HttpFastPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class NativeHttpStartupRegressionTest {
    @Test fun publicHttpRunsBeforeAnyBrowserCookieReaderIsInitialized() = runBlocking<Unit> {
        val reads = AtomicInteger()
        val requests = AtomicInteger()
        val access = BrowserCookieAccess(Dispatchers.Main) {
            reads.incrementAndGet()
            error("CookieManager/WebView must not be touched by cold public HTTP")
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            assertNull(chain.request().header("Cookie"))
            // Never proceed: this exercises the production HTTP path without a socket or WebView.
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(404).message("Synthetic unavailable page").body("".toResponseBody()).build()
        }.build()
        try {
            val fast = HttpFastPath(client, access::forRequest, { "native-test" }, { 1000L })
            assertTrue(fast.fetch(CatalogSource.MAKERWORLD, "https://makerworld.com/en/models") is FastOutcome.NeedsWebView)
            assertEquals(1, requests.get())
            assertEquals(0, reads.get())
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }
}
