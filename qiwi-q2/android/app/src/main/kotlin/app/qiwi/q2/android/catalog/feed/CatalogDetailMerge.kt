package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogImageUrls

/** A slower public page may add reviews without erasing the already displayed gallery/profile. */
internal fun mergeCatalogDetails(previous: CatalogDetail?, fresh: CatalogDetail): CatalogDetail {
    val freshKey = requireNotNull(catalogDetailKey(fresh.source, fresh.url)) { "Invalid model URL" }
    if (previous == null) return fresh.copy(url = freshKey)
    require(previous.source == fresh.source && catalogDetailKey(previous.source, previous.url) == freshKey) { "Cannot merge different models" }
    return fresh.copy(
        url = freshKey,
        title = fresh.title.ifBlank { previous.title },
        author = fresh.author ?: previous.author,
        description = fresh.description?.takeIf { it.isNotBlank() } ?: previous.description,
        images = CatalogImageUrls.gallery(fresh.images + previous.images, null),
        likes = fresh.likes ?: previous.likes,
        downloads = fresh.downloads ?: previous.downloads,
        license = fresh.license ?: previous.license,
        files = fresh.files.ifEmpty { previous.files },
        variants = fresh.variants.ifEmpty { previous.variants },
        community = if (fresh.community.totalRecords != null) fresh.community else fresh.community.copy(
            rating = fresh.community.rating ?: previous.community.rating,
            ratingCount = fresh.community.ratingCount ?: previous.community.ratingCount,
            commentCount = fresh.community.commentCount ?: previous.community.commentCount,
            reviews = fresh.community.reviews.ifEmpty { previous.community.reviews },
            totalRecords = previous.community.totalRecords,
            nextOffset = previous.community.nextOffset,
        ),
    )
}

/** Page-zero summary stays authoritative when later pages omit counts or send zero placeholders. */
internal fun mergeCommunityPages(previous: CatalogCommunity, page: CatalogCommunity): CatalogCommunity = page.copy(
    rating = previous.rating ?: page.rating,
    ratingCount = previous.ratingCount ?: page.ratingCount,
    commentCount = previous.commentCount ?: page.commentCount,
    totalRecords = page.totalRecords ?: previous.totalRecords,
    reviews = (previous.reviews + page.reviews).distinctBy { it.id ?: "${it.author}|${it.publishedAt}|${it.text}" },
)
