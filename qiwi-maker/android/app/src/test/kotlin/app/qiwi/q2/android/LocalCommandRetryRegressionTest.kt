package app.qiwi.q2.android

import app.qiwi.q2.android.printer.PrinterExtrasClient
import app.qiwi.q2.model.Endpoint
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class LocalCommandRetryRegressionTest {
    @Test fun commandThroughScopedTransportIsNeverRetriedAfter503RetryAfterZero() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
            val result = PrinterExtrasClient(Endpoint("127.0.0.1", server.port), "synthetic-key")
                .gcodeScript("; synthetic fixture, no physical operation")
            assertTrue(result.isFailure)
            val request = server.takeRequest(1, TimeUnit.SECONDS)
            assertNotNull(request)
            assertTrue(request!!.path!!.startsWith("/printer/gcode/script"))
            assertEquals("synthetic-key", request.getHeader("X-Api-Key"))
            assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
            assertEquals(1, server.requestCount)
        }
    }
}
