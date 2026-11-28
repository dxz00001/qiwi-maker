package app.qiwi.q2.android.catalog

/** Brief, bounded negative cache for an explicit refusal or missing public image/page. */
internal class ImageRequestBackoff(
    private val clock: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = 60_000L,
    private val capacity: Int = 256,
    private val statuses: Set<Int> = setOf(401, 402, 403, 404, 410),
) {
    private val until = LinkedHashMap<String, Long>()

    init { require(cooldownMs > 0 && capacity > 0) }

    @Synchronized fun blocked(url: String): Boolean {
        val deadline = until[url] ?: return false
        if (deadline > clock()) return true
        until.remove(url)
        return false
    }

    /** Timeouts, rate limiting and server errors retain the normal transient retry path. */
    @Synchronized fun remember(url: String, status: Int): Boolean {
        if (status !in statuses) return false
        until.remove(url)
        until[url] = clock() + cooldownMs
        while (until.size > capacity) until.remove(until.keys.first())
        return true
    }

    @Synchronized fun allowRetry(url: String) { until.remove(url) }
    @Synchronized fun clear() { until.clear() }
}
