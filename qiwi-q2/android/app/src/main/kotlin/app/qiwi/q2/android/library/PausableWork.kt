package app.qiwi.q2.android.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** Owns mutations that must finish cancellation before private data can be erased. */
class PausableWork(parent: CoroutineScope) {
    private val lock = Any()
    private val owner = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + owner)
    private var accepting = true
    val isAccepting: Boolean get() = synchronized(lock) { accepting && owner.isActive }

    fun launch(block: suspend CoroutineScope.() -> Unit): Job? = synchronized(lock) {
        if (!accepting || !owner.isActive) null else scope.launch(block = block)
    }

    fun ifAccepting(block: () -> Unit) = synchronized(lock) {
        if (accepting && owner.isActive) block()
    }

    suspend fun pauseAndJoin() {
        val children = synchronized(lock) {
            accepting = false
            owner.children.toList().also { jobs -> jobs.forEach { it.cancel() } }
        }
        children.joinAll()
    }

    fun resume() = synchronized(lock) { accepting = true }
}
