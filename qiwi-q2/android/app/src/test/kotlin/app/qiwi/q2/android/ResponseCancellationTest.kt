package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.readResponse
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ResponseCancellationTest {
    @Test fun cancellingAfterHeadersInterruptsASlowBodyInsteadOfWaitingForReadTimeout() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("a".repeat(1000)).throttleBody(1, 2, TimeUnit.SECONDS))
            val client = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
            val call = client.newCall(Request.Builder().url(server.url("/slow-public-page")).build())
            val reading = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.IO) {
                call.readResponse { response -> reading.complete(Unit); response.body!!.bytes() }
            }
            withTimeout(5000) { reading.await() }
            val started = System.nanoTime()
            job.cancelAndJoin()
            assertTrue(call.isCanceled())
            assertTrue("Cancelled response waited for slow network", (System.nanoTime() - started) / 1_000_000 < 1500)
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }
}
