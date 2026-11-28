package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.model.AppText
import kotlinx.coroutines.withTimeoutOrNull

/** A stalled JavaScript callback must not extend the deadline or discard validated partial data. */
internal suspend fun loadDetailWithinBudget(
    source: CatalogSource,
    url: String,
    budgetMs: Long,
    onPartial: ((CatalogDetail) -> Unit)? = null,
    load: suspend (recordPartial: (CatalogDetail) -> Unit) -> CatalogDetail,
): CatalogDetail {
    var partial: CatalogDetail? = null
    return withTimeoutOrNull(budgetMs) { load { partial = it; onPartial?.invoke(it) } }
        ?: partial
        ?: throw CatalogSourceException(FailureKind.TIMEOUT,
            AppText.get("{0} demorou demais para responder", source.label), url)
}
