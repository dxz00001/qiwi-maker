package app.qiwi.q2.domain

import app.qiwi.q2.model.Endpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EndpointTest {
    @Test fun `parses ip host and ports with moonraker default`() {
        assertEquals(Endpoint("192.168.0.10", 7125), Endpoint.parse("192.168.0.10"))
        assertEquals(Endpoint("192.168.0.10", 80), Endpoint.parse("http://192.168.0.10:80/"))
        assertEquals(Endpoint("q2.local", 7125, true), Endpoint.parse("https://q2.local"))
        assertEquals(Endpoint("fe80::1", 7125), Endpoint.parse("[fe80::1]"))
        assertEquals("http://[fe80::1]:7125", Endpoint.parse("[fe80::1]").baseUrl)
        assertEquals("http://10.0.0.5", Endpoint.parse("10.0.0.5").webUiBaseUrl)
    }

    @Test fun `rejects credentials paths and bad ports`() {
        assertFailsWith<IllegalArgumentException> { Endpoint.parse("user:pw@10.0.0.1") }
        assertFailsWith<IllegalArgumentException> { Endpoint.parse("10.0.0.1/server/info") }
        assertFailsWith<IllegalArgumentException> { Endpoint.parse("10.0.0.1:99999") }
        assertFailsWith<IllegalArgumentException> { Endpoint.parse("   ") }
    }
}
