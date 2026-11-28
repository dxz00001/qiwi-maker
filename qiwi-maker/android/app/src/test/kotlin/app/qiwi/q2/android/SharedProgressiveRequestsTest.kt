package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.SharedProgressiveRequests
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedProgressiveRequestsTest {
    @Test fun reopeningReceivesTheUsefulPartialAlreadyLoadedByTheFirstScreen() = runTest {
        val requests = SharedProgressiveRequests<String>(backgroundScope)
        val gate = CompletableDeferred<String>()
        val firstParts = mutableListOf<String>()
        val secondParts = mutableListOf<String>()
        var loads = 0
        val first = async { requests.get("model", { firstParts += it }) { publish ->
            loads++; publish("photo and title"); gate.await()
        } }
        runCurrent()
        val second = async { requests.get("model", { secondParts += it }) { error("Duplicate load") } }
        runCurrent()
        assertEquals(listOf("photo and title"), firstParts)
        assertEquals(listOf("photo and title"), secondParts)
        assertFalse(second.isCompleted)
        gate.complete("complete model")
        assertEquals("complete model", first.await())
        assertEquals("complete model", second.await())
        assertEquals(1, loads)
    }

    @Test fun leavingTheFirstScreenDoesNotLoseTheTransferOrPartialForTheNextScreen() = runTest {
        val requests = SharedProgressiveRequests<String>(backgroundScope)
        val gate = CompletableDeferred<String>()
        val first = async { requests.get("model", null) { publish -> publish("preview"); gate.await() } }
        runCurrent(); first.cancelAndJoin()
        val partial = mutableListOf<String>()
        val reopened = async { requests.get("model", { partial += it }) { error("Duplicate load") } }
        runCurrent()
        assertEquals(listOf("preview"), partial)
        gate.complete("complete")
        assertEquals("complete", reopened.await())
    }

    @Test fun explicitRefreshDoesNotReplayTheCancelledRequestsPartial() = runTest {
        val requests = SharedProgressiveRequests<String>(backgroundScope)
        val first = async { requests.get("model", null) { publish -> publish("stale"); awaitCancellation() } }
        runCurrent(); requests.cancel("model")
        val partial = mutableListOf<String>()
        val fresh = requests.get("model", { partial += it }) { "fresh" }
        assertEquals("fresh", fresh)
        assertTrue(partial.isEmpty())
        first.join(); assertTrue(first.isCancelled)
    }
}
