package app.qiwi.q2.android

import app.qiwi.q2.android.library.PausableWork
import app.qiwi.q2.android.library.UserWorkRegistry
import app.qiwi.q2.android.data.repo.commitSecretBackedRecord
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ResetWorkTest {
    @Test fun eraseWaitsForAnImportCommitAndRejectsNewImportsUntilResumed() = runTest {
        val work = PausableWork(backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val records = mutableListOf<String>()
        work.launch {
            try { entered.complete(Unit); awaitCancellation() }
            finally { withContext(NonCancellable) { release.await(); records += "old commit" } }
        }
        entered.await()
        val wipe = async { work.pauseAndJoin(); records.clear() }
        runCurrent()
        assertFalse(wipe.isCompleted)
        assertNull(work.launch { records += "must not run" })
        release.complete(Unit)
        wipe.await()
        assertTrue(records.isEmpty())
        work.resume()
        work.launch { records += "new explicit import" }!!.join()
        assertEquals(listOf("new explicit import"), records)
    }

    @Test fun retainedViewModelsFinishCancellationBeforeEraseWhileTheResetCallerSurvives() = runTest {
        val uiOwner = SupervisorJob()
        val resetOwner = SupervisorJob()
        val uiScope = CoroutineScope(uiOwner + StandardTestDispatcher(testScheduler))
        val resetScope = CoroutineScope(resetOwner + StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<Unit>()
        var finished = false
        UserWorkRegistry.register(uiOwner)
        UserWorkRegistry.register(resetOwner)
        uiScope.launch { try { awaitCancellation() } finally { withContext(NonCancellable) { release.await(); finished = true } } }
        runCurrent()
        val reset = resetScope.async { UserWorkRegistry.pauseAndJoin(currentCoroutineContext()[Job]); assertTrue(finished) }
        runCurrent()
        assertFalse(reset.isCompleted)
        val rejected = SupervisorJob()
        UserWorkRegistry.register(rejected)
        assertTrue(rejected.isCancelled)
        release.complete(Unit)
        reset.await()
        assertTrue(resetOwner.isActive)
        UserWorkRegistry.resume()
        resetOwner.cancelAndJoin()
    }

    @Test fun databaseFailureRemovesTheNewSecret() = runBlocking<Unit> {
        var secret = false
        try {
            commitSecretBackedRecord({ secret = true }, { secret = false }) { throw IOException("database failure") }
            fail("Expected failure")
        } catch (_: IOException) { assertFalse(secret) }
    }

    @Test fun cancellationAfterSavingARowDoesNotDeleteItsCredential() = runBlocking<Unit> {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var secret = false
        var row = false
        val job = launch {
            commitSecretBackedRecord({ secret = true }, { secret = false }) {
                entered.complete(Unit)
                release.await()
                row = true
            }
        }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertTrue(row)
        assertTrue(secret)
    }
}
