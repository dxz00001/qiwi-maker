package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.SharedImageRequests
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedImageRequestsTest {
    @Test fun explicitRefreshCancelsOldWorkBeforeStartingTheReplacement() = runTest {
        val requests = SharedImageRequests<Int>(backgroundScope)
        var staleStored = false
        val old = async { requests.get("model") { delay(10_000); staleStored = true; 1 } }
        runCurrent()
        requests.cancel("model")
        assertEquals(2, requests.get("model") { 2 })
        assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
        advanceUntilIdle()
        assertFalse(staleStored)
    }
    @Test fun twentyCardsShareOneDownload() = runTest {
        val requests = SharedImageRequests<Int>(backgroundScope)
        val gate = CompletableDeferred<Int>()
        var calls = 0
        val cards = (1..20).map { async { requests.get("same-image") { calls++; gate.await() } } }
        runCurrent()
        assertEquals(1, calls)
        gate.complete(42)
        assertEquals(List(20) { 42 }, cards.awaitAll())
    }

    @Test fun leavingOneCardDoesNotCancelTheReusableDownload() = runTest {
        val requests = SharedImageRequests<Int>(backgroundScope)
        val gate = CompletableDeferred<Int>()
        var calls = 0
        val first = async { requests.get("image") { calls++; gate.await() } }
        runCurrent()
        first.cancelAndJoin()
        val second = async { requests.get("image") { calls++; gate.await() } }
        runCurrent()
        gate.complete(7)
        assertEquals(7, second.await())
        assertEquals(1, calls)
    }

    @Test fun failedDownloadCanBeRetried() = runTest {
        val requests = SharedImageRequests<Int>(backgroundScope)
        try {
            requests.get("image") { throw java.io.IOException("offline fixture") }
            fail("Expected failure")
        } catch (_: java.io.IOException) { }
        assertEquals(8, requests.get("image") { 8 })
    }

    @Test fun clearingCancelsOldWorkAndAllowsFreshDownloads() = runTest {
        val requests = SharedImageRequests<Int>(backgroundScope)
        val old = async { requests.get("image") { awaitCancellation() } }
        runCurrent()
        requests.clear()
        old.join()
        assertTrue(old.isCancelled)
        assertEquals(9, requests.get("image") { 9 })
    }
}
