package app.qiwi.q2.android.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Main-thread queue: transient failures retry without requiring a card to leave/re-enter composition. */
internal class RetryingImageQueue<T, V : Any>(
    private val scope: CoroutineScope,
    private val keyOf: (T) -> String,
    private val recover: suspend (T) -> V?,
    private val onRecovered: (T, V) -> Unit,
    private val maxConcurrent: Int = 3,
    private val maxAttempts: Int = 3,
    private val retryDelayMs: (Int) -> Long = { attempt -> attempt * 1_500L },
) {
    private data class Pending<T>(val item: T, val attempt: Int)
    private val pending = ArrayDeque<Pending<T>>()
    private val requested = HashSet<String>()
    private val exhausted = LinkedHashMap<String, T>()
    private val workers = HashSet<Job>()
    private val retries = HashSet<Job>()
    private var active = 0
    private var generation = 0

    init { require(maxConcurrent > 0 && maxAttempts > 0) }

    fun enqueue(item: T) {
        if (!requested.add(keyOf(item))) return
        pending.addLast(Pending(item, 1))
        pump()
    }

    /** Invalidates late callbacks as well as pending work when the user changes their search. */
    fun clear() {
        generation++
        pending.clear()
        requested.clear()
        exhausted.clear()
        workers.toList().forEach { it.cancel() }
        retries.toList().forEach { it.cancel() }
        workers.clear()
        retries.clear()
        active = 0
    }

    /** An explicit pull-to-refresh can retry exhausted covers without cancelling healthy transfers. */
    fun retryFailed() {
        val items = exhausted.values.toList()
        exhausted.clear()
        items.forEach { requested.remove(keyOf(it)); enqueue(it) }
    }

    private fun pump() {
        while (active < maxConcurrent && pending.isNotEmpty()) {
            val entry = pending.removeFirst()
            val version = generation
            active++
            val job = scope.launch {
                try {
                    val value = try { recover(entry.item) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (version != generation) return@launch
                    if (value != null) onRecovered(entry.item, value)
                    else if (entry.attempt < maxAttempts) scheduleRetry(entry, version)
                    else exhausted[keyOf(entry.item)] = entry.item
                    // Keep exhausted/successful keys deduplicated until explicit refresh/new query.
                } finally {
                    if (version == generation) { active--; pump() }
                }
            }
            if (job.isActive) {
                workers.add(job)
                job.invokeOnCompletion { workers.remove(job) }
            }
        }
    }

    private fun scheduleRetry(entry: Pending<T>, version: Int) {
        val job = scope.launch {
            delay(retryDelayMs(entry.attempt))
            if (version == generation) {
                pending.addLast(entry.copy(attempt = entry.attempt + 1))
                pump()
            }
        }
        if (job.isActive) {
            retries.add(job)
            job.invokeOnCompletion { retries.remove(job) }
        }
    }
}
