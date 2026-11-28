package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.SharedProgressiveRequests
import app.qiwi.q2.android.catalog.feed.catalogDetailKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogDetailIdentityTest {
    @Test fun slugLocaleTrackingAndProfileShareTheModelsCacheKey() {
        val canonical = "https://makerworld.com/en/models/2810089"
        val shared = "https://makerworld.com/pt/models/2810089-amd-bc-250-case-with-fullatx-psu?utm_source=share#profileId-456"
        assertEquals(canonical, catalogDetailKey(CatalogSource.MAKERWORLD, shared))
        assertEquals(canonical, catalogDetailKey(shared))
        assertEquals(catalogDetailKey(canonical), catalogDetailKey(shared))
    }

    @Test fun canonicalAndSharedLinkJoinTheSameInFlightRequest() = runTest {
        val requests = SharedProgressiveRequests<String>(backgroundScope)
        val gate = CompletableDeferred<String>()
        var calls = 0
        val firstKey = requireNotNull(catalogDetailKey("https://makerworld.com/en/models/2810089-amd-case"))
        val secondKey = requireNotNull(catalogDetailKey("https://makerworld.com/en/models/2810089"))
        val first = async { requests.get(firstKey, null) { calls++; gate.await() } }
        runCurrent()
        val second = async { requests.get(secondKey, null) { calls++; "duplicate" } }
        runCurrent()
        gate.complete("model")
        assertEquals("model", first.await())
        assertEquals("model", second.await())
        assertEquals(1, calls)
    }

    @Test fun aForeignHostOrDifferentSourceCannotAliasTheSameId() {
        assertNull(catalogDetailKey(CatalogSource.MAKERWORLD, "https://makerworld.com.evil.example/en/models/2810089"))
        assertNull(catalogDetailKey(CatalogSource.CREALITY, "https://makerworld.com/en/models/2810089"))
        assertNotEquals(catalogDetailKey("https://makerworld.com/en/models/2810089"), catalogDetailKey("https://makerworld.com/en/models/2810090"))
    }
}
