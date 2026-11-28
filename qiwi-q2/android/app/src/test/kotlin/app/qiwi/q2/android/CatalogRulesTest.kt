package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.NavDecision
import app.qiwi.q2.model.ModelSourceType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CatalogRulesTest {

    @Test
    fun httpNavigationAllowedAndGoogleLoginDetected() {
        assertEquals(NavDecision.Allow, CatalogRules.decide("https://makerworld.com/pt/models/1"))
        assertEquals(NavDecision.Allow, CatalogRules.decide("about:blank"))
        assertEquals(NavDecision.GoogleLogin, CatalogRules.decide("https://accounts.google.com/o/oauth2/auth?client_id=x"))
    }

    @Test
    fun slicerSchemesWithHttpsFileBecomeDownloads() {
        val enc = "bambustudioopen://open?file=https%3A%2F%2Fmakerworld.bblmw.com%2Fmakerworld%2Fmodel%2Fa.3mf%3Fexp%3D1%26sig%3Dx"
        assertEquals(
            NavDecision.SlicerDownload("https://makerworld.bblmw.com/makerworld/model/a.3mf?exp=1&sig=x"),
            CatalogRules.decide(enc),
        )
        assertEquals(
            NavDecision.SlicerDownload("https://files.example.com/m.3mf"),
            CatalogRules.decide("orcaslicer://open?url=https://files.example.com/m.3mf"),
        )
        // duplamente codificado
        assertEquals(
            NavDecision.SlicerDownload("https://x.com/a.3mf"),
            CatalogRules.decide("qidistudio://open?file=https%253A%252F%252Fx.com%252Fa.3mf"),
        )
        assertTrue(CatalogRules.decide("bambustudio://open") is NavDecision.Block)
        assertTrue("http em claro é recusado", CatalogRules.decide("bambustudioopen://open?file=http%3A%2F%2Fx.com%2Fa.3mf") is NavDecision.Block)
        assertTrue(CatalogRules.decide("bambustudioopen://open?file=file%3A%2F%2F%2Fsdcard%2Fa.3mf") is NavDecision.Block)
    }

    @Test
    fun otherSchemesAreBlocked() {
        listOf("intent://scan#Intent;scheme=zxing;end", "market://details?id=x", "file:///sdcard/x", "javascript:alert(1)",
            "content://x/y", "tel:123", "about:config").forEach {
            assertTrue(it, CatalogRules.decide(it) is NavDecision.Block)
        }
    }

    @Test
    fun extractFileParam() {
        assertEquals("https://a.com/b.3mf", CatalogRules.extractFileParam("bambustudioopen://open?name=x&file=https%3A%2F%2Fa.com%2Fb.3mf"))
        assertEquals("https://a.com/b.3mf", CatalogRules.extractFileParam("orcaslicer://open?URL=https://a.com/b.3mf"))
        assertNull(CatalogRules.extractFileParam("orcaslicer://open?name=x"))
        assertNull(CatalogRules.extractFileParam("orcaslicer://open?file=nao-e-url"))
    }

    @Test
    fun downloadsOnlyHttpsWithoutCredentials() {
        assertTrue(CatalogRules.isAllowedDownloadUrl("https://cdn.example.com/a.stl"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("http://cdn.example.com/a.stl"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("https://u:p@cdn.example.com/a.stl"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("blob:https://makerworld.com/123"))
        assertFalse(CatalogRules.isAllowedDownloadUrl("data:application/octet-stream;base64,AAA"))
        assertTrue(CatalogRules.sameHost("https://a.com/x", "https://A.com/y"))
        assertFalse(CatalogRules.sameHost("https://a.com/x", "https://cdn.a.com/y"))
    }

    @Test
    fun safeFileNames() {
        assertEquals("celular_.3mf", CatalogRules.safeFileName("Suporte/ celular!.3mf", "https://x.com/d"))
        assertEquals("Dragao articulado.stl", CatalogRules.safeFileName("Dragão articulado.stl", "https://x.com/d"))
        assertEquals("download.3mf", CatalogRules.safeFileName("download.bin", "https://x.com/files/model.3mf?sig=1"))
        assertEquals("passwd", CatalogRules.safeFileName("../../etc/passwd", "https://x.com/d"))
        assertEquals("modelo.stl", CatalogRules.safeFileName(null, "https://x.com/modelo.stl"))
        assertTrue(CatalogRules.safeFileName("a".repeat(500) + ".stl", "https://x.com/").length <= 120)
    }

    @Test
    fun originFromCatalogPage() {
        val o = CatalogRules.originOf("https://makerworld.com/pt/models/123456-dragao-articulado#profileId-9", CatalogSource.MAKERWORLD)
        assertEquals(ModelSourceType.MAKERWORLD, o.source)
        assertEquals("123456", o.externalId)
        assertEquals("9", o.profileId)
        assertEquals("Dragao Articulado", o.title)
        val home = CatalogRules.originOf("https://www.crealitycloud.com/", CatalogSource.CREALITY)
        assertEquals(ModelSourceType.CREALITY, home.source)
        assertNull(home.canonicalUrl)
    }

    @Test
    fun blobOnlyFromCurrentOrigin() {
        assertTrue(CatalogRules.blobOriginMatches("blob:https://makerworld.com/1234-abcd", "https://makerworld.com/pt/models/1"))
        assertFalse(CatalogRules.blobOriginMatches("blob:https://evil.com/1234", "https://makerworld.com/pt/models/1"))
        assertFalse(CatalogRules.blobOriginMatches("https://makerworld.com/x", "https://makerworld.com/"))
        assertFalse(CatalogRules.blobOriginMatches("blob:https://makerworld.com/1", null))
    }

    @Test
    fun blobScriptEscapesInputsAndHasLimit() {
        val js = CatalogRules.blobScript("blob:https://a.com/1", "n'\"1", "ar\"q'.3mf", 100)
        assertTrue(js.contains("\"n'\\\"1\""))
        assertTrue(js.contains("\"ar\\\"q'.3mf\""))
        assertTrue(js.contains("b.size>100"))
        assertTrue(js.contains("QiwiBlob.deliver"))
    }

    @Test
    fun dataUrlDecodingRespectsLimit() {
        val bytes = ByteArray(300) { it.toByte() }
        val url = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bytes)
        assertArrayEquals(bytes, CatalogRules.decodeDataUrl(url, 1000))
        assertNull(CatalogRules.decodeDataUrl(url, 100))
        assertNull(CatalogRules.decodeDataUrl("data:text/plain,abc", 1000))
        assertNull(CatalogRules.decodeDataUrl("https://x", 1000))
        assertNull(CatalogRules.decodeDataUrl("data:x;base64,@@@", 1000))
    }
}
