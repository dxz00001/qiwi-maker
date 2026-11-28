package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.retryVisibleImage
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VisibleImageRetryTest {
    @Test fun anImageCanAppearAfterATransientFailureWithoutLeavingComposition() = runTest {
        var calls = 0
        var misses = 0
        val result = retryVisibleImage(load = { if (++calls == 1) null else "bitmap" }, onMiss = { misses++ }, pauseMs = 100)
        assertEquals("bitmap", result)
        assertEquals(2, calls)
        assertEquals(1, misses)
        assertEquals(100L, currentTime)
    }

    @Test fun anUnreachableImageDoesNotRetryForever() = runTest {
        var calls = 0
        assertNull(retryVisibleImage<String>(load = { calls++; null }, onMiss = {}, pauseMs = 100))
        assertEquals(2, calls)
        assertEquals(100L, currentTime)
    }

    @Test fun leavingTheCardCancelsThePendingRetry() = runTest {
        var calls = 0
        val job = launch { retryVisibleImage<String>(load = { calls++; null }, onMiss = {}, pauseMs = 100) }
        runCurrent(); job.cancelAndJoin()
        advanceTimeBy(500); runCurrent()
        assertEquals(1, calls)
    }

    @Test fun transientRecoveryDoesNotStartSourcePageRepair() = runTest {
        var calls = 0
        var repairs = 0
        val result = retryVisibleImage(
            load = { if (++calls == 1) null else "bitmap" },
            onMiss = {}, pauseMs = 100, onExhausted = { repairs++ },
        )
        assertEquals("bitmap", result)
        assertEquals(2, calls)
        assertEquals(0, repairs)
    }

    @Test fun exhaustedRetriesRequestSourcePageRepairOnlyOnce() = runTest {
        var calls = 0
        var repairs = 0
        val result = retryVisibleImage<String>(
            load = { calls++; null }, onMiss = {}, pauseMs = 100,
            onExhausted = { repairs++ },
        )
        assertNull(result)
        assertEquals(2, calls)
        assertEquals(1, repairs)
    }

    @Test fun leavingDuringRetryDoesNotStartSourcePageRepair() = runTest {
        var repairs = 0
        val job = launch {
            retryVisibleImage<String>(
                load = { null }, onMiss = {}, pauseMs = 100,
                onExhausted = { repairs++ },
            )
        }
        runCurrent()
        job.cancelAndJoin()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(0, repairs)
    }
}
