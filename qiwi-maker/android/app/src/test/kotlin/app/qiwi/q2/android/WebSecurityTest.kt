package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.NavDecision
import app.qiwi.q2.android.printer.NetworkPolicy
import app.qiwi.q2.android.slicer.SlicedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regras da revisão de segurança das fases 1-2 (WebView sem acesso à LAN, downloads, servidor). */
class WebSecurityTest {

    @Test
    fun lanAndLoopbackHostsIpv4() {
        listOf(
            "127.0.0.1", "127.8.9.10", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.0.50", "100.64.0.1",
            "100.127.255.254", "169.254.1.1", "0.0.0.0",
        ).forEach { assertTrue(it, NetworkPolicy.isLanOrLoopback(it)) }
        listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1", "192.169.0.1", "1.1.1.1").forEach {
            assertFalse(it, NetworkPolicy.isLanOrLoopback(it))
        }
    }

    @Test
    fun oddNumericIpv4FormsAreRefused() {
        listOf("3232235521", "0x7f.0.0.1", "0x7f000001", "127.1", "999.1.1.1").forEach {
            assertTrue(it, NetworkPolicy.isLanOrLoopback(it))
        }
    }

    @Test
    fun lanAndLoopbackHostsIpv6() {
        listOf("::1", "[::1]", "::", "fe80::1", "FE80::abcd%wlan0", "febf::1", "fc00::1", "fd12:3456::1",
            "::ffff:192.168.0.1", "::ffff:127.0.0.1").forEach { assertTrue(it, NetworkPolicy.isLanOrLoopback(it)) }
        listOf("2001:db8::1", "2606:4700::1111", "::ffff:8.8.8.8", "fec0::1").forEach { assertFalse(it, NetworkPolicy.isLanOrLoopback(it)) }
    }

    @Test
    fun lanAndLoopbackNames() {
        listOf("localhost", "LOCALHOST", "foo.localhost", "q2.local", "pc.local.", "").forEach {
            assertTrue("'$it'", NetworkPolicy.isLanOrLoopback(it))
        }
        listOf("makerworld.com", "cdn.thingiverse.com", "local.example.com", "my.local.site.com").forEach {
            assertFalse(it, NetworkPolicy.isLanOrLoopback(it))
        }
    }

    @Test
    fun webViewRequestFilter() {
        assertTrue(CatalogRules.isWebRequestAllowed("https://makerworld.com/api/v1/x"))
        assertTrue(CatalogRules.isWebRequestAllowed("data:image/png;base64,AAAA"))
        assertTrue(CatalogRules.isWebRequestAllowed("blob:https://makerworld.com/1"))
        assertFalse(CatalogRules.isWebRequestAllowed("http://makerworld.com/x"))
        assertFalse(CatalogRules.isWebRequestAllowed("https://192.168.0.50:7125/printer/info"))
        assertFalse(CatalogRules.isWebRequestAllowed("http://192.168.0.50:7125/printer/print/start"))
        assertFalse(CatalogRules.isWebRequestAllowed("https://q2.local/x"))
        assertFalse(CatalogRules.isWebRequestAllowed("https://[fd00::5]/x"))
        assertFalse(CatalogRules.isWebRequestAllowed("https://127.0.0.1/x"))
        assertFalse(CatalogRules.isWebRequestAllowed("wss://makerworld.com/socket"))
        assertFalse(CatalogRules.isWebRequestAllowed("file:///sdcard/x"))
        // URL que java.net.URI recusa ainda tem o host extraído e conferido.
        assertFalse(CatalogRules.isWebRequestAllowed("https://192.168.0.1/a|b"))
        assertTrue(CatalogRules.isWebRequestAllowed("https://makerworld.com/a|b"))
    }

    @Test
    fun mainFrameNavigation() {
        assertTrue(CatalogRules.decide("http://makerworld.com/") is NavDecision.Block)
        assertTrue(CatalogRules.decide("https://192.168.0.50/") is NavDecision.Block)
        assertTrue(CatalogRules.decide("https://q2.local/") is NavDecision.Block)
        assertEquals(NavDecision.Allow, CatalogRules.decide("https://www.printables.com/"))
        assertTrue("arquivo na LAN pelo deep link", CatalogRules.decide("orcaslicer://open?file=https://192.168.0.9/a.3mf") is NavDecision.Block)
    }

    @Test
    fun downloadsNeverReachLan() {
        assertFalse(CatalogRules.isAllowedDownloadUrl("https://192.168.0.50/a.stl"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("https://localhost/a.stl"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("https://[::1]/a.stl"))
        assertTrue(CatalogRules.isAllowedDownloadUrl("https://files.printables.com/a.stl"))
        assertEquals(20L * 1024 * 1024, CatalogRules.MAX_BLOB_BYTES)
    }

    @Test
    fun contentDispositionNames() {
        assertEquals("modelo.3mf", CatalogRules.fileNameFromContentDisposition("attachment; filename=\"modelo.3mf\""))
        assertEquals("Dragão.3mf", CatalogRules.fileNameFromContentDisposition("attachment; filename=\"x.3mf\"; filename*=UTF-8''Drag%C3%A3o.3mf"))
        assertEquals("a.stl", CatalogRules.fileNameFromContentDisposition("attachment; filename=a.stl"))
        assertNull(CatalogRules.fileNameFromContentDisposition("inline"))
        assertNull(CatalogRules.fileNameFromContentDisposition(null))
        // O nome sempre passa por safeFileName antes de virar arquivo.
        assertEquals("passwd.stl", CatalogRules.safeFileName(CatalogRules.fileNameFromContentDisposition("attachment; filename=\"../../passwd.stl\""), "https://x.com/d"))
    }

    @Test
    fun slicerServerNeedsHttpsOutsideLan() {
        assertNull(NetworkPolicy.slicerUrlProblem("http", "192.168.0.20"))
        assertNull(NetworkPolicy.slicerUrlProblem("http", "meu-pc.local"))
        assertNull(NetworkPolicy.slicerUrlProblem("https", "slicer.example.com"))
        assertTrue(NetworkPolicy.slicerUrlProblem("http", "slicer.example.com") != null)
        assertTrue(NetworkPolicy.slicerUrlProblem("http", "8.8.8.8") != null)
        assertTrue("nome sem .local não prova que é LAN", NetworkPolicy.slicerUrlProblem("http", "meu-pc") != null)
    }

    @Test
    fun experimentalSliceNeedsUserConfirmation() {
        val exp = SlicedSource("orca-cli@pc", "2.3.0", experimental = true)
        assertFalse(exp.provenance(userConfirmed = false).trustedEngine)
        assertTrue(exp.provenance(userConfirmed = true).trustedEngine)
        assertTrue(SlicedSource("orca-cli@pc", null, experimental = false).provenance(false).trustedEngine)
        assertEquals("orca-cli@pc", exp.provenance(true).engineId)
    }
}
