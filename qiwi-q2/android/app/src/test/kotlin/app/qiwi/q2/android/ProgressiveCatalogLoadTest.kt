package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProgressiveCatalogLoadTest {
    @Test fun readyWebResultsNeverWaitForASlowHttpRequest() = runTest {
        var httpCancelled = false
        val result = loadProgressively(
            quickLoad = { try { delay(10_000); page(30) } finally { httpCancelled = true } },
            webLoad = { delay(100); page(12) },
        )
        assertEquals(12, result.first.items.size)
        assertEquals(400L, testScheduler.currentTime)
        assertTrue(httpCancelled)
    }
    private fun page(count: Int) = CatalogPage((1..count).map {
        CatalogItem(CatalogSource.PRINTABLES, "$it", "Fixture $it", "https://www.printables.com/model/$it")
    }, 2)

    @Test fun sufficientHttpBeforeTheDeadlineNeverInvokesBrowser() = runTest {
        var browserCalls = 0
        val cards = page(FastPathPolicy.ENOUGH_ITEMS)
        assertEquals(cards to false, loadProgressively(
            quickLoad = { delay(250); cards },
            webLoad = { browserCalls++; error("Browser must remain uninitialized") },
        ))
        assertEquals(0, browserCalls)
        assertEquals(250L, testScheduler.currentTime)
    }

    @Test fun nullHttpStartsBrowserAsSoonAsItCompletes() = runTest {
        var browserStartedAt = -1L
        val cards = page(9)
        assertEquals(cards to false, loadProgressively(
            quickLoad = { delay(20); null },
            webLoad = { browserStartedAt = testScheduler.currentTime; cards },
        ))
        assertEquals(20L, browserStartedAt)
    }

    @Test fun partialHttpPublishesOnceBeforeStartingBrowser() = runTest {
        val partial = page(3)
        val published = mutableListOf<CatalogPage>()
        val full = page(9)
        assertEquals(full to false, loadProgressively(
            quickLoad = { delay(20); partial },
            webLoad = {
                assertEquals(20L, testScheduler.currentTime)
                assertEquals(listOf(partial), published)
                delay(50)
                full
            },
            onPartial = { published += it },
        ))
        assertEquals(listOf(partial), published)
    }

    @Test fun failedHttpStartsBrowserWithoutWaitingOutTheHeadStart() = runTest {
        val cards = page(9)
        var browserStartedAt = -1L
        assertEquals(cards to false, loadProgressively(
            quickLoad = { delay(15); throw java.io.IOException("fixture") },
            webLoad = { browserStartedAt = testScheduler.currentTime; cards },
        ))
        assertEquals(15L, browserStartedAt)
    }

    @Test fun cancellationDuringHeadStartNeverInvokesBrowser() = runTest {
        var browserCalls = 0
        var httpCancelled = false
        val started = CompletableDeferred<Unit>()
        val job = launch {
            loadProgressively(
                quickLoad = {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { httpCancelled = true }
                },
                webLoad = { browserCalls++; page(9) },
            )
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(httpCancelled)
        assertEquals(0, browserCalls)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun earlyWebFailureDoesNotCancelSlowerHttpCards() = runTest {
        val cards = page(3)
        val failureStarted = CompletableDeferred<Unit>()
        var partial: CatalogPage? = null
        val result = loadProgressively(
            quickLoad = { failureStarted.await(); delay(20); cards },
            webLoad = { failureStarted.complete(Unit); throw CatalogSourceException(FailureKind.PARSE, "fixture") },
            onPartial = { partial = it },
        )
        assertEquals(cards to true, result)
        assertEquals(cards, partial)
    }

    @Test fun enoughHttpCardsCancelUnneededWebLoad() = runTest {
        val cards = page(FastPathPolicy.ENOUGH_ITEMS)
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val result = loadProgressively(
            quickLoad = { started.await(); cards },
            webLoad = { started.complete(Unit); try { awaitCancellation() } finally { cancelled = true } },
        )
        assertEquals(cards to false, result)
        assertTrue(cancelled)
    }

    @Test fun failedHttpStillAllowsWebResults() = runTest {
        val cards = page(7)
        assertEquals(cards to false, loadProgressively(
            quickLoad = { throw java.io.IOException("fixture") }, webLoad = { cards },
        ))
    }

    @Test fun fullWebPageReplacesPartialCards() = runTest {
        val full = page(9)
        assertEquals(full to false, loadProgressively(quickLoad = { page(2) }, webLoad = { full }))
    }

    @Test fun challengesAndLoginAreNeverHiddenByPartialResults() = runTest {
        for (kind in listOf(FailureKind.CHALLENGE, FailureKind.LOGIN)) {
            try {
                loadProgressively(quickLoad = { page(2) }, webLoad = { throw CatalogSourceException(kind, "fixture") })
                fail("Expected $kind")
            } catch (e: CatalogSourceException) { assertEquals(kind, e.kind) }
        }
    }

    @Test fun browserNetworkFailureRetainsUsableHttpPartial() = runTest {
        val cards = page(3)
        assertEquals(cards to true, loadProgressively(
            quickLoad = { cards },
            webLoad = { throw java.io.IOException("fixture") },
        ))
    }

    @Test fun browserNetworkFailureWithoutHttpCardsRemainsAFailure() = runTest {
        val error = java.io.IOException("fixture")
        try {
            loadProgressively(quickLoad = { null }, webLoad = { throw error })
            fail("Expected the browser error when no usable cards exist")
        } catch (observed: java.io.IOException) {
            // Coroutine stack-trace recovery may copy an exception and retain it as cause.
            assertEquals(error.javaClass, observed.javaClass)
            assertEquals(error.message, observed.message)
            assertTrue(generateSequence<Throwable>(observed) { it.cause }.any { it === error })
        }
    }

    @Test fun cancellationIsNotTurnedIntoFallbackSuccess() = runTest {
        var webCancelled = false
        val started = CompletableDeferred<Unit>()
        val job = launch {
            loadProgressively(
                quickLoad = { started.await(); awaitCancellation() },
                webLoad = { started.complete(Unit); try { awaitCancellation() } finally { webCancelled = true } },
            )
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(webCancelled)
    }
}
