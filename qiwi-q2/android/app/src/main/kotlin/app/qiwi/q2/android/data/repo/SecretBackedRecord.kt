package app.qiwi.q2.android.data.repo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Cancellation may drop the returned value, but must not split a secret from its saved row. */
internal suspend fun <T> commitSecretBackedRecord(
    saveSecret: () -> Unit,
    removeSecret: () -> Unit,
    saveRecord: suspend () -> T,
): T {
    currentCoroutineContext().ensureActive()
    return withContext(NonCancellable + Dispatchers.IO) {
        try {
            saveSecret()
            saveRecord()
        } catch (error: Throwable) {
            runCatching(removeSecret)
            throw error
        }
    }
}
