package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressiveDetailLoadTest {
    private val model = CatalogDetail(CatalogSource.MAKERWORLD, "123", "https://makerworld.com/en/models/123", "Model", images = listOf("one", "two"))
    @Test fun slowHttpDoesNotDelayTheBrowserFallback() = runTest {
        var cancelled = false
        val result = loadDetailProgressively(
            quickLoad = { try { delay(1800); null } finally { cancelled = true } },
            webLoad = { delay(100); model },
        )
        assertEquals(model, result)
        assertEquals(400L, testScheduler.currentTime)
        assertTrue(cancelled)
    }
    @Test fun fastHttpAvoidsOpeningTheBrowser() = runTest {
        var opened = false
        assertEquals(model, loadDetailProgressively({ delay(100); model }, { opened = true; model }))
        assertFalse(opened)
    }
    @Test fun partialMetadataSurvivesANetworkFailure() = runTest {
        assertEquals(model.copy(images = listOf("one")), loadDetailProgressively({ model.copy(images = listOf("one")) }, { throw java.io.IOException("fixture") }))
    }
    @Test fun aBrowserChallengeIsNotHiddenByLateHttp() = runTest {
        try {
            loadDetailProgressively({ delay(1500); model }, { throw CatalogSourceException(FailureKind.CHALLENGE, "fixture") })
            fail("Expected challenge")
        } catch (e: CatalogSourceException) { assertEquals(FailureKind.CHALLENGE, e.kind) }
    }
    @Test fun ogDescriptionIsOnlyAPartialAndCannotReplaceTheProfileLoad() = runTest {
        val og = model.copy(images = listOf("one"), description = "OG summary")
        val published = CompletableDeferred<CatalogDetail>()
        val result = async {
            loadDetailProgressively({ delay(20); og }, { delay(30000); model.copy(variants = listOf(CatalogVariant("profile", "Original profile"))) },
                onPartial = { published.complete(it) })
        }
        assertEquals(og, published.await())
        assertEquals(20L, testScheduler.currentTime)
        assertFalse(result.isCompleted)
        assertEquals("profile", result.await().variants.single().id)
    }

}
