package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailLoadBudgetTest {
    private val source = CatalogSource.MAKERWORLD
    private val url = "https://makerworld.com/en/models/123"
    private val partial = CatalogDetail(source, "123", url, "Model", images = listOf("photo"))

    @Test fun stalledJavascriptIsBoundedAndTheLastValidatedDetailSurvives() = runTest {
        val result = loadDetailWithinBudget(source, url, 12000) { record ->
            delay(100)
            record(partial)
            delay(1000)
            record(partial.copy(description = "complete description"))
            awaitCancellation()
        }
        assertEquals("complete description", result.description)
        assertEquals(12000L, testScheduler.currentTime)
    }

    @Test fun noUsableDetailAtTheDeadlineIsATimeout() = runTest {
        try {
            loadDetailWithinBudget(source, url, 12000) { awaitCancellation() }
            fail("Expected a bounded timeout")
        } catch (e: CatalogSourceException) {
            assertEquals(FailureKind.TIMEOUT, e.kind)
            assertEquals(12000L, testScheduler.currentTime)
        }
    }

    @Test fun aChallengeIsNotReplacedByPartialMetadata() = runTest {
        try {
            loadDetailWithinBudget(source, url, 12000) { record ->
                record(partial)
                throw CatalogSourceException(FailureKind.CHALLENGE, "challenge", url)
            }
            fail("Expected challenge")
        } catch (e: CatalogSourceException) { assertEquals(FailureKind.CHALLENGE, e.kind) }
    }

    @Test fun leavingTheScreenCancelsRatherThanReturningAPartial() = runTest {
        var returned = false
        val job = launch {
            loadDetailWithinBudget(source, url, 12000) { record ->
                record(partial)
                awaitCancellation()
            }
            returned = true
        }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertFalse(returned)
        assertEquals(0L, testScheduler.currentTime)
    }
    @Test fun partialIsPublishedBeforeTheFinalScriptFinishes() = runTest {
        val published = CompletableDeferred<CatalogDetail>()
        val result = async {
            loadDetailWithinBudget(source, url, 12000, onPartial = { published.complete(it) }) { record ->
                delay(20)
                record(partial)
                delay(30000)
                partial.copy(description = "late result")
            }
        }
        assertEquals(partial, published.await())
        assertEquals(20L, testScheduler.currentTime)
        assertFalse(result.isCompleted)
        assertEquals(partial, result.await())
        assertEquals(12000L, testScheduler.currentTime)
    }

    @Test fun waitingForASessionConsumesTheSameDeadline() = runTest {
        val session = kotlinx.coroutines.sync.Mutex(locked = true)
        try {
            loadDetailWithinBudget(source, url, 12000) {
                session.lock()
                partial
            }
            fail("A queued session must not wait indefinitely")
        } catch (e: CatalogSourceException) {
            assertEquals(FailureKind.TIMEOUT, e.kind)
            assertEquals(12000L, testScheduler.currentTime)
        }
    }

}
