package app.qiwi.q2.android

import app.qiwi.q2.android.printer.TrustedLocalHttp
import okhttp3.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class TrustedLocalHttpTest {
    @Test fun selectedLocalOriginKeepsHostHeadersUrlAndCommandRetryPolicy() {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setBody("fixture"))
            val base = OkHttpClient.Builder().dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) }).retryOnConnectionFailure(false).build()
            val origin = "http://printer-fixture.local:${server.port}"
            val client = TrustedLocalHttp.clientFor(origin, base)
            assertFalse(client.retryOnConnectionFailure)
            assertSame(base.connectionPool, client.connectionPool)
            client.newCall(Request.Builder().url("$origin/fixture/status").header("X-Api-Key", "synthetic-key").build()).execute().use { response ->
                assertEquals("printer-fixture.local", response.request.url.host)
                assertEquals("fixture", response.body!!.string())
            }
            val request = server.takeRequest()
            assertEquals("printer-fixture.local:${server.port}", request.getHeader("Host"))
            assertEquals("synthetic-key", request.getHeader("X-Api-Key"))
        }
    }

    @Test fun publicDnsAnswersAreNeverCleartextTargets() {
        val base = OkHttpClient.Builder().dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) }).build()
        val client = TrustedLocalHttp.clientFor("http://fixture.example", base)
        assertThrows(UnknownHostException::class.java) { client.dns.lookup(TrustedLocalHttp.ROUTING_HOST) }
        assertThrows(UnknownHostException::class.java) { client.dns.lookup("another.example") }
    }

    @Test fun redirectAndChangedOriginCannotCarryPrivateHeadersElsewhere() {
        MockWebServer().use { first -> MockWebServer().use { other ->
            first.start(InetAddress.getByName("127.0.0.1"), 0)
            other.start(InetAddress.getByName("127.0.0.1"), 0)
            first.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/wrong")))
            val client = TrustedLocalHttp.clientFor(first.url("/").toString(), OkHttpClient())
            client.newCall(Request.Builder().url(first.url("/fixture")).header("Authorization", "Bearer synthetic").build()).execute().use { assertEquals(302, it.code) }
            assertNull(other.takeRequest(150, TimeUnit.MILLISECONDS))
            assertThrows(java.io.IOException::class.java) { client.newCall(Request.Builder().url(other.url("/changed")).build()).execute() }
            assertNull(other.takeRequest(150, TimeUnit.MILLISECONDS))
        } }
    }

    @Test fun httpsKeepsItsOriginalTrustDnsAndPinningClient() {
        val original = OkHttpClient()
        assertSame(original, TrustedLocalHttp.clientFor("https://fixture.example", original))
    }
}
