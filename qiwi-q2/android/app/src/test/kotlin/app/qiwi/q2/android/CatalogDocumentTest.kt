package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.ReadinessPolicy
import org.junit.Assert.*
import org.junit.Test

class CatalogDocumentTest {
    @Test fun anOldDocumentCannotSatisfyANewSearch() {
        val request = "https://makerworld.com/en/search/models?keyword=benchy"
        assertFalse(ReadinessPolicy.matchesRequest(CatalogSource.MAKERWORLD, request, "https://makerworld.com/en/search/models?keyword=vase"))
        assertFalse(ReadinessPolicy.matchesRequest(CatalogSource.MAKERWORLD, request, "https://makerworld.com/en"))
        assertFalse(ReadinessPolicy.matchesRequest(CatalogSource.MAKERWORLD, request, null))
        assertFalse(ReadinessPolicy.matchesRequest(CatalogSource.MAKERWORLD, request, "https://evil.example/en/search/models?keyword=benchy"))
    }

    @Test fun languageRedirectsAndTrackingDoNotInvalidateTheCorrectSearch() {
        assertTrue(ReadinessPolicy.matchesRequest(CatalogSource.MAKERWORLD,
            "https://makerworld.com/en/search/models?keyword=BenchY", "https://makerworld.com/pt/search/models/?keyword=benchy&from=app"))
        assertTrue(ReadinessPolicy.matchesRequest(CatalogSource.CREALITY,
            "https://www.crealitycloud.com/", "https://www.crealitycloud.com/?source=1"))
        assertTrue(ReadinessPolicy.matchesRequest(CatalogSource.THINGIVERSE,
            "https://www.thingiverse.com/search?q=phone+stand&type=things", "https://www.thingiverse.com/search?q=phone%20stand"))
    }
}
