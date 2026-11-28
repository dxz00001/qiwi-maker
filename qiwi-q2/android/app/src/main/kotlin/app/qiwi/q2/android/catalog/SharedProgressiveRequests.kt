package app.qiwi.q2.android.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll

/** A reopening screen shares both the transfer and the latest useful partial result. */
internal class SharedProgressiveRequests<T : Any>(
    private val scope: CoroutineScope,
    private val cancelWhenUnobserved: Boolean = false,
) {
    private data class Entry<T>(
        val request: Deferred<Result<T>>,
        val partial: MutableStateFlow<T?>,
        var waiters: Int = 0,
    )
    private val entries = HashMap<String, Entry<T>>()

    suspend fun get(key: String, onPartial: ((T) -> Unit)?, load: suspend ((T) -> Unit) -> T): T = coroutineScope {
        val entry = synchronized(entries) {
            (entries[key] ?: run {
                val partial = MutableStateFlow<T?>(null)
                val request = scope.async(start = CoroutineStart.LAZY) {
                    try { Result.success(load { partial.value = it }) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                }
                Entry(request, partial).also { created ->
                    entries[key] = created
                    request.invokeOnCompletion { synchronized(entries) { if (entries[key] === created) entries.remove(key) } }
                }
            }).also { it.waiters++ }
        }
        val observer = onPartial?.let { callback -> launch(start = CoroutineStart.UNDISPATCHED) {
            entry.partial.filterNotNull().collect { callback(it) }
        } }
        try { entry.request.start(); entry.request.await().getOrThrow() }
        finally {
            observer?.cancel()
            synchronized(entries) {
                entry.waiters--
                if (cancelWhenUnobserved && entry.waiters == 0 && !entry.request.isCompleted && entries[key] === entry) {
                    entries.remove(key)
                    entry.request.cancel()
                }
            }
        }
    }

    fun cancel(key: String) = synchronized(entries) { entries.remove(key)?.request?.cancel() }

    fun clear() = synchronized(entries) {
        val pending = entries.values.toList()
        entries.clear()
        pending.forEach { it.request.cancel() }
    }

    suspend fun clearAndJoin() {
        val pending = synchronized(entries) {
            entries.values.map { it.request }.also { jobs -> entries.clear(); jobs.forEach { it.cancel() } }
        }
        pending.joinAll()
    }
}
