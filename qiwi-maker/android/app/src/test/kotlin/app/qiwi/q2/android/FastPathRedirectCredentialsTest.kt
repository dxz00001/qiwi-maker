package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.feed.originBoundFastPathClient
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Transport fixtures use only loopback sockets, reserved names and synthetic credentials. */
class FastPathRedirectCredentialsTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private fun baseClient() = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns { override fun lookup(hostname: String) = listOf(loopback) })
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun send(client: OkHttpClient, server: MockWebServer) {
        val url = server.url("/start").newBuilder().host("source.example").build()
        client.newCall(Request.Builder().url(url)
            .header("Cookie", "fixture_session=synthetic")
            .header("Authorization", "Bearer synthetic")
            .build()).execute().use { assertEquals(200, it.code) }
    }

    private fun take(server: MockWebServer): RecordedRequest =
        requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "Missing fixture request" }

    @Test fun baselineOkHttpLeaksManualCookieAcrossHosts() {
        MockWebServer().use { source -> MockWebServer().use { destination ->
            source.start(loopback, 0)
            destination.start(loopback, 0)
            val target = destination.url("/destination").newBuilder().host("destination.example").build()
            source.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
            destination.enqueue(MockResponse().setBody("fixture"))
            send(baseClient(), source)
            assertEquals("fixture_session=synthetic", take(source).getHeader("Cookie"))
            val leaked = take(destination)
            assertEquals("fixture_session=synthetic", leaked.getHeader("Cookie"))
            assertNull(leaked.getHeader("Authorization"))
        } }
    }

    @Test fun redirectedHostCannotReceiveInitialCredentials() {
        MockWebServer().use { server ->
            server.start(loopback, 0)
            val target = server.url("/destination").newBuilder().host("destination.example").build()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
            server.enqueue(MockResponse().setBody("fixture"))
            send(originBoundFastPathClient(baseClient()), server)
            assertEquals("fixture_session=synthetic", take(server).getHeader("Cookie"))
            val redirected = take(server)
            assertEquals("destination.example:${server.port}", redirected.getHeader("Host"))
            assertNull(redirected.getHeader("Cookie"))
            assertNull(redirected.getHeader("Authorization"))
        }
    }

    @Test fun redirectedPortCannotReceiveInitialCredentials() = assertCrossOriginStripped("source.example")

    private fun assertCrossOriginStripped(destinationHost: String) {
        MockWebServer().use { source -> MockWebServer().use { destination ->
            source.start(loopback, 0)
            destination.start(loopback, 0)
            val target = destination.url("/destination").newBuilder().host(destinationHost).build()
            source.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
            destination.enqueue(MockResponse().setBody("fixture"))
            send(originBoundFastPathClient(baseClient()), source)
            val initial = take(source)
            assertEquals("fixture_session=synthetic", initial.getHeader("Cookie"))
            assertEquals("Bearer synthetic", initial.getHeader("Authorization"))
            val redirected = take(destination)
            assertNull(redirected.getHeader("Cookie"))
            assertNull(redirected.getHeader("Authorization"))
        } }
    }

    @Test fun sameOriginRedirectRetainsCredentials() {
        MockWebServer().use { source ->
            source.start(loopback, 0)
            source.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next"))
            source.enqueue(MockResponse().setBody("fixture"))
            send(originBoundFastPathClient(baseClient()), source)
            repeat(2) {
                val request = take(source)
                assertEquals("fixture_session=synthetic", request.getHeader("Cookie"))
                assertEquals("Bearer synthetic", request.getHeader("Authorization"))
            }
        }
    }

    @Test fun wrappingPreservesTransportConfigurationAndExistingInterceptors() {
        val base = baseClient().newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .addInterceptor { chain -> chain.proceed(chain.request()) }
            .addNetworkInterceptor { chain -> chain.proceed(chain.request()) }
            .build()
        val guarded = originBoundFastPathClient(base)
        assertSame(base.dns, guarded.dns)
        assertSame(base.sslSocketFactory, guarded.sslSocketFactory)
        assertSame(base.hostnameVerifier, guarded.hostnameVerifier)
        assertSame(base.certificatePinner, guarded.certificatePinner)
        assertSame(base.proxy, guarded.proxy)
        assertSame(base.connectionPool, guarded.connectionPool)
        assertSame(base.dispatcher, guarded.dispatcher)
        assertEquals(base.interceptors, guarded.interceptors)
        assertEquals(base.networkInterceptors, guarded.networkInterceptors.dropLast(1))
        assertEquals(base.connectTimeoutMillis, guarded.connectTimeoutMillis)
        assertEquals(base.readTimeoutMillis, guarded.readTimeoutMillis)
        assertEquals(base.callTimeoutMillis, guarded.callTimeoutMillis)
        assertEquals(base.followRedirects, guarded.followRedirects)
        assertEquals(base.followSslRedirects, guarded.followSslRedirects)
    }
}
