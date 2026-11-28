package app.qiwi.q2.domain

import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import app.qiwi.q2.model.ModelSourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CatalogLinkParserTest {
    private fun ok(s: String) = assertIs<LinkParseResult.Recognized>(CatalogLinkParser.parse(s)).link

    @Test fun `makerworld with profile id and tracking`() {
        val l = ok("https://makerworld.com/en/models/1234567-leaper-arc-raiders?from=search#profileId-987654")
        assertEquals(ModelSourceType.MAKERWORLD, l.source)
        assertEquals("1234567", l.externalId)
        assertEquals("987654", l.profileId)
        assertEquals("https://makerworld.com/en/models/1234567#profileId-987654", l.canonicalUrl)
        assertEquals("Leaper Arc Raiders", l.slugTitle)
    }

    @Test fun `shared text from app share sheet`() {
        val l = ok("Confira este modelo no MakerWorld: https://makerworld.com/pt/models/42 !")
        assertEquals("https://makerworld.com/pt/models/42", l.canonicalUrl)
    }

    @Test fun `creality printables thingiverse`() {
        assertEquals("https://www.crealitycloud.com/model-detail/abc123def456", ok("https://www.crealitycloud.com/model-detail/abc123def456?share=1").canonicalUrl)
        assertEquals("https://www.printables.com/model/123", ok("https://www.printables.com/pt/model/123-benchy").canonicalUrl)
        assertEquals("https://www.thingiverse.com/thing:763622", ok("https://www.thingiverse.com/thing:763622/files").canonicalUrl)
    }

    @Test fun `generic link strips tracking parameters`() {
        val l = ok("https://example.com/model?id=5&utm_source=x&fbclid=y")
        assertEquals(ModelSourceType.GENERIC, l.source)
        assertEquals("https://example.com/model?id=5", l.canonicalUrl)
    }

    @Test fun `rejects non http, credentials and empty`() {
        assertIs<LinkParseResult.Rejected>(CatalogLinkParser.parse("javascript:alert(1)"))
        assertIs<LinkParseResult.Rejected>(CatalogLinkParser.parse("https://user:pw@makerworld.com/en/models/1"))
        assertIs<LinkParseResult.Rejected>(CatalogLinkParser.parse("sem link aqui"))
    }
}
