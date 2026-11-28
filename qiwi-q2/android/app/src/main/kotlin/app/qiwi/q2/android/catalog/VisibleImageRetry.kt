package app.qiwi.q2.android.catalog

import kotlinx.coroutines.delay

/** One bounded retry while a failed card is still on screen; scrolling is not a retry mechanism. */
internal suspend fun <T : Any> retryVisibleImage(
    load: suspend () -> T?,
    onMiss: () -> Unit,
    attempts: Int = 2,
    pauseMs: Long = 1_500L,
    onExhausted: () -> Unit = {},
): T? {
    require(attempts > 0 && pauseMs >= 0)
    repeat(attempts) { index ->
        load()?.let { return it }
        onMiss()
        if (index + 1 < attempts) delay(pauseMs)
    }
    // Repairing a source page can open a browser: only request it after local retries fail.
    onExhausted()
    return null
}
