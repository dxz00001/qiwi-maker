package app.qiwi.q2.android.catalog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll

/** One owner per image: leaving a card cancels its waiter, not the reusable download. */
internal class SharedImageRequests<T>(private val scope: CoroutineScope) {
    private val requests = HashMap<String, Deferred<Result<T>>>()

    suspend fun get(key: String, load: suspend () -> T): T {
        val request = synchronized(requests) {
            requests[key] ?: scope.async(start = CoroutineStart.LAZY) {
                // An individual image failure belongs to its waiters, not the owning scope.
                try { Result.success(load()) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Result.failure(e) }
            }.also { created ->
                requests[key] = created
                created.invokeOnCompletion {
                    synchronized(requests) { if (requests[key] === created) requests.remove(key) }
                }
            }
        }
        request.start()
        return request.await().getOrThrow()
    }

    fun cancel(key: String) = synchronized(requests) { requests.remove(key)?.cancel() }

    fun clear() = synchronized(requests) {
        val pending = requests.values.toList()
        requests.clear()
        pending.forEach { it.cancel() }
    }

    suspend fun clearAndJoin() {
        val pending = synchronized(requests) {
            requests.values.toList().also { jobs -> requests.clear(); jobs.forEach { it.cancel() } }
        }
        pending.joinAll()
    }
}
