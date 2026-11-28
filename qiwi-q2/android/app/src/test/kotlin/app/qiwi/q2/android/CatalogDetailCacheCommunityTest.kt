package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import org.junit.Assert.*
import org.junit.Test

class CatalogDetailCacheCommunityTest {
    @Test fun publishedReviewDatesPhotosCommentsAndRepliesSurviveAProcessRestart() {
        val reply = CatalogReview("Reply author", "Reply", null, publishedAt = 1_770_000_002_000, isComment = true)
        val review = CatalogReview("Maker", "Good result", 5.0,
            publishedAt = 1_770_000_000_000, images = listOf("https://makerworld.com/photo.jpg"), replies = listOf(reply))
        val detail = CatalogDetail(CatalogSource.MAKERWORLD, "123", "https://makerworld.com/en/models/123", "Model",
            community = CatalogCommunity(rating = 5.0, ratingCount = 1, commentCount = 2, reviews = listOf(review)))
        val decoded = requireNotNull(CatalogDetailCache.decode(CatalogDetailCache.encode(detail, 1000), 2000)).second
        assertEquals(detail.community, decoded.community)
        assertEquals(reply, decoded.community.reviews.single().replies.single())
        assertEquals(review.images, decoded.community.reviews.single().images)
    }

    @Test fun olderCachesWithoutOptionalReviewFieldsRemainReadable() {
        val legacy = """{"at":1000,"detail":{"source":"MAKERWORLD","id":"123","url":"https://makerworld.com/en/models/123","title":"Model","community":{"reviews":[{"author":"Maker","text":"Good result","rating":5.0}]}}}"""
        val detail = requireNotNull(CatalogDetailCache.decode(legacy, 2000)).second
        val review = detail.community.reviews.single()
        assertNull(review.publishedAt)
        assertTrue(review.images.isEmpty())
        assertTrue(review.replies.isEmpty())
        assertFalse(review.isComment)
    }
}
