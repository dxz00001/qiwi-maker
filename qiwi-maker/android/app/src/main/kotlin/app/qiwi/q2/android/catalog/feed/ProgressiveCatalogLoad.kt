package app.qiwi.q2.android.catalog.feed

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.selects.select

/** HTTP gets a short head start so sufficient SSR cards never initialize Chromium. */
internal suspend fun loadProgressively(
    quickLoad: suspend () -> CatalogPage?,
    webLoad: suspend () -> CatalogPage,
    onPartial: ((CatalogPage) -> Unit)? = null,
): Pair<CatalogPage, Boolean> = supervisorScope {
    val quick = async {
        try { quickLoad() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    // Waiting only joins this child: expiry does not cancel the HTTP request. A null,
    // partial or failed HTTP result starts the browser immediately, without a fixed delay.
    val quickReady = withTimeoutOrNull(300L) { quick.join(); true } == true
    val initialPartial = if (quickReady) quick.await() else null
    if (initialPartial != null) {
        if (initialPartial.items.size >= FastPathPolicy.ENOUGH_ITEMS)
            return@supervisorScope initialPartial to false
        onPartial?.invoke(initialPartial)
    }
    val web = async {
        try { Result.success(webLoad()) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }
    // Previously quickLoad was awaited first even when the WebView had already finished.
    val firstWeb = select<Boolean> { web.onAwait { true }; quick.onAwait { false } }
    if (firstWeb) {
        val result = web.await()
        if (result.isSuccess) { quick.cancel(); return@supervisorScope result.getOrThrow() to false }
        val failure = result.exceptionOrNull()
        if (failure is CatalogSourceException && failure.kind in setOf(FailureKind.LOGIN, FailureKind.CHALLENGE)) {
            quick.cancel(); throw failure
        }
    }
    val partial = quick.await()
    if (partial != null) {
        if (partial.items.size >= FastPathPolicy.ENOUGH_ITEMS) {
            web.cancel()
            return@supervisorScope partial to false
        }
        if (!quickReady) onPartial?.invoke(partial)
    }
    try {
        web.await().getOrThrow() to false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is CatalogSourceException && e.kind in setOf(FailureKind.LOGIN, FailureKind.CHALLENGE)) throw e
        if (partial != null) partial to true else throw e
    }
}
