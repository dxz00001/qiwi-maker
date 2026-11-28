package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource

/** Slugs, tracking parameters, locale and profile selection do not change the model's gallery. */
internal fun catalogDetailKey(source: CatalogSource, url: String): String? =
    CatalogExtraction.idAndUrl(source, url)?.second

internal fun catalogDetailKey(url: String): String? =
    CatalogSource.entries.firstNotNullOfOrNull { catalogDetailKey(it, url) }
