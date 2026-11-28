package app.qiwi.q2.android

import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.qiwi.q2.android.printer.TrustedLocalHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress

/** Exercises Android's real network security policy; the only server is a loopback fixture. */
@RunWith(AndroidJUnit4::class)
class TrustedLocalHttpPolicyTest {
    @Test fun arbitraryCleartextIsDeniedButExplicitLocalClientStillWorks() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertFalse(policy.isCleartextTrafficPermitted("public.example"))
        assertFalse(policy.isCleartextTrafficPermitted("127.0.0.1"))
        assertFalse(policy.isCleartextTrafficPermitted("other.qiwi-device.invalid"))
        assertTrue(policy.isCleartextTrafficPermitted(TrustedLocalHttp.ROUTING_HOST))
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setBody("synthetic local status"))
            val url = server.url("/fixture/status")
            val client = TrustedLocalHttp.clientFor(url.toString(), OkHttpClient())
            client.newCall(Request.Builder().url(url).build()).execute().use {
                assertEquals(200, it.code)
                assertEquals("synthetic local status", it.body!!.string())
                assertEquals(url, it.request.url)
            }
            assertEquals(url.toUri().rawAuthority, server.takeRequest().getHeader("Host"))
        }
    }
}
