package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.SharedProgressiveRequests
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogPage
import app.qiwi.q2.android.catalog.feed.loadProgressively
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PagePrefetchSharingTest {
    private fun page(id: String) = CatalogPage(listOf(CatalogItem(
        CatalogSource.MAKERWORLD, id, "Fixture $id", "https://makerworld.com/en/models/$id",
        imageUrl = "https://makerworld.bblmw.com/fixture-$id.jpg",
    )), 2)

    @Test fun screenJoiningPrefetchReceivesHttpCardsBeforeTheSlowWebViewFinishes() = runTest {
        val shared = SharedProgressiveRequests<CatalogPage>(backgroundScope, cancelWhenUnobserved = true)
        val browser = CompletableDeferred<CatalogPage>()
        val partial = page("123")
        val complete = page("456")
        var loads = 0
        val prefetch = async {
            shared.get("makerworld|~feed|1", null) { publish ->
                loads++
                loadProgressively(
                    quickLoad = { delay(100); partial },
                    webLoad = { browser.await() },
                    onPartial = publish,
                ).first
            }
        }
        advanceTimeBy(200)
        val shown = mutableListOf<CatalogPage>()
        val screen = async { shared.get("makerworld|~feed|1", { shown += it }) { error("Duplicate request") } }
        runCurrent()
        assertEquals(listOf(partial), shown)
        assertEquals(200L, testScheduler.currentTime)
        assertFalse(screen.isCompleted)
        browser.complete(complete)
        assertEquals(complete, screen.await())
        assertEquals(complete, prefetch.await())
        assertEquals(1, loads)
    }

    @Test fun leavingTheOnlySearchWaiterCancelsTheBrowserAndDropsItsPartial() = runTest {
        val shared = SharedProgressiveRequests<CatalogPage>(backgroundScope, cancelWhenUnobserved = true)
        var browserCancelled = false
        val search = async {
            shared.get("search", null) { publish ->
                loadProgressively(
                    quickLoad = { page("123") },
                    webLoad = { try { awaitCancellation() } finally { browserCancelled = true } },
                    onPartial = publish,
                ).first
            }
        }
        runCurrent()
        search.cancelAndJoin()
        runCurrent()
        assertTrue(browserCancelled)
        val shown = mutableListOf<CatalogPage>()
        val fresh = page("456")
        assertEquals(fresh, shared.get("search", { shown += it }) { fresh })
        assertTrue(shown.isEmpty())
    }

    @Test fun leavingTheScreenDoesNotCancelAnActivePrefetchWaiter() = runTest {
        val shared = SharedProgressiveRequests<CatalogPage>(backgroundScope, cancelWhenUnobserved = true)
        val browser = CompletableDeferred<CatalogPage>()
        var cancelled = false
        val prefetch = async {
            shared.get("feed", null) { publish ->
                publish(page("123"))
                try { browser.await() } finally { cancelled = !currentCoroutineContext().isActive }
            }
        }
        runCurrent()
        val screen = async { shared.get("feed", {}) { error("Duplicate request") } }
        runCurrent()
        screen.cancelAndJoin()
        runCurrent()
        assertFalse(cancelled)
        assertFalse(prefetch.isCompleted)
        val complete = page("456")
        browser.complete(complete)
        assertEquals(complete, prefetch.await())
    }

    @Test fun cleanupOfAReplacedRequestDoesNotCancelItsReplacement() = runTest {
        val shared = SharedProgressiveRequests<CatalogPage>(backgroundScope, cancelWhenUnobserved = true)
        val first = async { shared.get("feed", null) { publish -> publish(page("123")); awaitCancellation() } }
        runCurrent()
        shared.cancel("feed")
        val gate = CompletableDeferred<CatalogPage>()
        val shown = mutableListOf<CatalogPage>()
        val replacement = async { shared.get("feed", { shown += it }) { gate.await() } }
        runCurrent()
        first.join()
        assertTrue(first.isCancelled)
        assertFalse(replacement.isCompleted)
        assertTrue(shown.isEmpty())
        val complete = page("456")
        gate.complete(complete)
        assertEquals(complete, replacement.await())
    }
}
