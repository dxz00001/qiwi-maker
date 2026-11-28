package app.qiwi.q2.android.library

import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll

/** UI mutation owners must stop before private files/rows are removed. The reset caller survives. */
object UserWorkRegistry {
    private val owners = LinkedHashSet<Job>()
    private var accepting = true

    fun register(job: Job) = synchronized(owners) {
        owners.add(job)
        job.invokeOnCompletion { synchronized(owners) { owners.remove(job) } }
        if (!accepting) job.cancel()
    }

    private fun contains(owner: Job, caller: Job?): Boolean =
        caller != null && (owner === caller || owner.children.any { contains(it, caller) })

    suspend fun pauseAndJoin(caller: Job?) {
        while (true) {
            val pending = synchronized(owners) {
                accepting = false
                owners.filterNot { contains(it, caller) }.also { jobs -> jobs.forEach { it.cancel() } }
            }
            if (pending.isEmpty()) return
            pending.joinAll()
        }
    }

    fun resume() = synchronized(owners) { accepting = true }
}
