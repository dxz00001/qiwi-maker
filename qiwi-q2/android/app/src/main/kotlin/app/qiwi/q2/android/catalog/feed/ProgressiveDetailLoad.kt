package app.qiwi.q2.android.catalog.feed

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

/** A slow/blocked HTML request must not postpone starting the browser fallback. */
internal suspend fun loadDetailProgressively(
    quickLoad: suspend () -> CatalogDetail?, webLoad: suspend () -> CatalogDetail,
    onPartial: ((CatalogDetail) -> Unit)? = null,
): CatalogDetail = supervisorScope {
    val quick = async { try { quickLoad() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
    val web = async { delay(300); try { Result.success(webLoad()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
    val browserFirst = select<Boolean> { web.onAwait { true }; quick.onAwait { false } }
    if (browserFirst && web.await().isSuccess) { quick.cancel(); return@supervisorScope web.await().getOrThrow() }
    if (browserFirst) {
        val error = web.await().exceptionOrNull()
        if (error is CatalogSourceException && error.kind in setOf(FailureKind.CHALLENGE, FailureKind.LOGIN)) {
            quick.cancel(); throw error
        }
    }
    val early = quick.await()
    if (early != null) {
        onPartial?.invoke(early)
        if (early.variants.isNotEmpty() || early.images.size > 1) { web.cancel(); return@supervisorScope early }
    }
    web.await().getOrElse { error ->
        if (error is CatalogSourceException && error.kind in setOf(FailureKind.CHALLENGE, FailureKind.LOGIN)) throw error
        early ?: throw error
    }
}
