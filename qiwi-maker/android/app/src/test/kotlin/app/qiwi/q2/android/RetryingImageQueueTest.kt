package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.RetryingImageQueue
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RetryingImageQueueTest {
    @Test fun aMissingCoverRecoversWithoutAnotherScrollOrEnqueue() = runTest {
        var calls = 0
        val received = mutableListOf<String>()
        val queue = RetryingImageQueue<String, String>(backgroundScope, { it },
            recover = { calls++; if (calls == 1) null else "cover" },
            onRecovered = { _, value -> received += value }, retryDelayMs = { 100 })
        queue.enqueue("model")
        runCurrent()
        assertTrue(received.isEmpty())
        advanceTimeBy(100); runCurrent()
        assertEquals(listOf("cover"), received)
        assertEquals(2, calls)
    }

    @Test fun retryBackoffDoesNotOccupyTheOnlyWorker() = runTest {
        val received = mutableListOf<String>()
        var firstCalls = 0
        val queue = RetryingImageQueue<String, String>(backgroundScope, { it },
            recover = { if (it == "first" && ++firstCalls == 1) null else it },
            onRecovered = { _, value -> received += value }, maxConcurrent = 1, retryDelayMs = { 100 })
        queue.enqueue("first"); queue.enqueue("second")
        runCurrent()
        assertEquals(listOf("second"), received)
        advanceTimeBy(100); runCurrent()
        assertEquals(listOf("second", "first"), received)
    }

    @Test fun persistentFailuresAreFiniteAndExplicitRefreshCanTryAgain() = runTest {
        var calls = 0
        val queue = RetryingImageQueue<String, String>(backgroundScope, { it },
            recover = { calls++; null }, onRecovered = { _, _ -> fail("No cover exists") }, retryDelayMs = { 100 })
        repeat(20) { queue.enqueue("model") }
        advanceTimeBy(500); runCurrent()
        assertEquals(3, calls)
        repeat(20) { queue.enqueue("model") }
        advanceTimeBy(500); runCurrent()
        assertEquals(3, calls)
        queue.retryFailed()
        advanceTimeBy(500); runCurrent()
        assertEquals(6, calls)
    }

    @Test fun changingTheSearchDiscardsEvenANonCooperativeOldResult() = runTest {
        val oldGate = CompletableDeferred<String>()
        val received = mutableListOf<String>()
        val queue = RetryingImageQueue<String, String>(backgroundScope, { it },
            recover = { if (it == "old") withContext(NonCancellable) { oldGate.await() } else "new cover" },
            onRecovered = { _, value -> received += value })
        queue.enqueue("old"); runCurrent()
        queue.clear()
        queue.enqueue("new"); runCurrent()
        oldGate.complete("stale cover"); runCurrent()
        assertEquals(listOf("new cover"), received)
    }

    @Test fun manyCardsRespectTheConcurrencyLimitAndNoCoverIsDropped() = runTest {
        val gate = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        val received = mutableSetOf<Int>()
        val queue = RetryingImageQueue<Int, Int>(backgroundScope, { it.toString() },
            recover = { active++; peak = maxOf(peak, active); gate.await(); active--; it },
            onRecovered = { _, value -> received += value }, maxConcurrent = 3)
        repeat(30) { queue.enqueue(it) }
        runCurrent()
        assertEquals(3, peak)
        gate.complete(Unit); runCurrent()
        assertEquals((0 until 30).toSet(), received)
        assertEquals(3, peak)
    }

    @Test fun clearingCancelsScheduledRetriesAndPermitsTheSameModelAgain() = runTest {
        var calls = 0
        val queue = RetryingImageQueue<String, String>(backgroundScope, { it },
            recover = { calls++; null }, onRecovered = { _, _ -> }, retryDelayMs = { 100 })
        queue.enqueue("model"); runCurrent()
        queue.clear()
        advanceTimeBy(500); runCurrent()
        assertEquals(1, calls)
        queue.enqueue("model"); runCurrent()
        assertEquals(2, calls)
    }
}
