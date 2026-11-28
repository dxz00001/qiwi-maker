package app.qiwi.q2.android

import android.graphics.Bitmap
import app.qiwi.q2.android.catalog.ThumbnailLoader
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/** Real transfer/decode/memory-cache path; an interceptor supplies bytes without opening a socket. */
class ThumbnailTransferRegressionTest {
    @Test fun aColdDecodeBecomesTheWarmBitmapWithoutAnotherTransfer() = runBlocking<Unit> {
        withTransport { requests, status ->
            val first = requireNotNull(ThumbnailLoader.load(URL, maxDim = 32))
            assertEquals(32, first.width)
            assertEquals(1, requests.get())
            assertSame(first, ThumbnailLoader.load(URL, maxDim = 32))
            assertEquals("Warm memory cache must not transfer again", 1, requests.get())
            status.set(403)
            assertNull(ThumbnailLoader.load(URL, maxDim = 64))
            assertSame("A refused high-resolution request must preserve the cached preview", first,
                ThumbnailLoader.load(URL, maxDim = 32))
            assertEquals(2, requests.get())
        }
    }

    @Test fun aRefusedPhotoIsNotRequestedFourTimesAndAnExplicitRetryCanRecover() = runBlocking<Unit> {
        withTransport { requests, status ->
            status.set(403)
            repeat(4) { assertNull(ThumbnailLoader.load(URL, maxDim = 32)) }
            assertEquals("Known refusal must not repeat either retry layer", 1, requests.get())
            status.set(200)
            ThumbnailLoader.allowRetry(URL, 32)
            assertNotNull(ThumbnailLoader.load(URL, maxDim = 32))
            assertEquals(2, requests.get())
        }
    }

    @Test fun aTransientServerFailureStillRetriesAndDecodesThePhoto() = runBlocking<Unit> {
        withTransport(failFirst = true) { requests, _ ->
            assertNotNull(ThumbnailLoader.load(URL, maxDim = 32))
            assertEquals("A transient HTTP503 retains the normal retry", 2, requests.get())
        }
    }

    private suspend fun withTransport(
        failFirst: Boolean = false,
        verify: suspend (AtomicInteger, AtomicInteger) -> Unit,
    ) {
        val requests = AtomicInteger()
        val status = AtomicInteger(200)
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        }
        bitmap.recycle()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            // Never proceed(): this verifies production loading behavior, not public CDN latency.
            check(chain.request().url.toString() == URL)
            val code = if (requests.incrementAndGet() == 1 && failFirst) 503 else status.get()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("Synthetic image transport")
                .body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        // Keep transport injection inside the test; production has no endpoint/security override.
        val transport = ThumbnailLoader::class.java.getDeclaredField("clientRef").apply { isAccessible = true }
        ThumbnailLoader.clear()
        transport.set(null, client)
        try { verify(requests, status) }
        finally {
            ThumbnailLoader.clear()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private companion object {
        const val URL = "https://makerworld.com/qiwi-test-public-image.png"
    }
}
