package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogCommunityExtraction
import org.junit.Assert.*
import org.junit.Test

class CatalogCommunityTest {
    private fun extract(json: String) = CatalogCommunityExtraction.extract(CatalogSource.PRINTABLES, "123", "Fixture", listOf(json))

    @Test fun modelRatingsCountsAndPublicReviewsArePreserved() {
        val c = extract("""{"@type":"Product","url":"https://www.printables.com/model/123-fixture","aggregateRating":{"ratingValue":"8.4","bestRating":"10","ratingCount":25},"commentCount":4,"review":[{"author":{"name":"Ana"},"reviewBody":"Good <b>print</b>","reviewRating":{"ratingValue":5}}]}""")
        assertEquals(4.2, c.rating!!, 0.001)
        assertEquals(25, c.ratingCount)
        assertEquals(4, c.commentCount)
        assertEquals("Ana", c.reviews.single().author)
        assertEquals("Good print", c.reviews.single().text)
    }

    @Test fun relatedModelsAndAuthorsCannotLendTheirScore() {
        val c = extract("""[{"@type":"Product","url":"https://www.printables.com/model/999-other","aggregateRating":{"ratingValue":5,"ratingCount":1000}},{"id":123,"name":"Another author","ratingCount":20,"rating":5}]""")
        assertNull(c.rating)
        assertNull(c.ratingCount)
    }

    @Test fun likesAreNotRatingsAndMissingDataDoesNotBecomeZeroStars() {
        val c = extract("""{"id":123,"name":"Fixture","likeCount":500,"downloadCount":99}""")
        assertNull(c.rating)
        assertNull(c.ratingCount)
        assertTrue(c.reviews.isEmpty())
    }

    @Test fun zeroReviewsAndInvalidScoresDoNotCreateRatings() {
        assertNull(extract("""{"id":123,"name":"Fixture","ratingCount":0,"rating":0}""").rating)
        assertNull(extract("""{"id":123,"name":"Fixture","ratingCount":2,"rating":99}""").rating)
        assertNull(extract("not JSON").rating)
    }

    @Test fun aTitleAloneCannotBindAProductToTheRequestedModel() {
        val c = extract("""{"@type":"Product","name":"Fixture","aggregateRating":{"ratingValue":4.5,"reviewCount":3}}""")
        assertNull(c.rating)
        assertNull(c.ratingCount)
    }

    @Test fun modelCommentsKeepPhotosDatesAndRepliesWithoutBecomingStarRatings() {
        val c = extract("""{"id":123,"title":"Fixture","comments":{"items":[{"modelId":123,"user":{"nickname":"Ana"},"content":"Printed in PLA","createdAt":"2026-11-10T10:00:00Z","rating":99,"images":["https://media.printables.com/media/prints/123/test.jpg","http://127.0.0.1/private.jpg"],"replies":[{"author":"Bia","text":"Thanks"}]}]}}""")
        val review = c.reviews.single()
        assertTrue(review.isComment)
        assertNull(review.rating)
        assertEquals("Ana", review.author)
        assertNotNull(review.publishedAt)
        assertEquals(1, review.images.size)
        assertEquals("Thanks", review.replies.single().text)
    }

    @Test fun reviewsReferencingAnotherModelAreRejectedEvenInsideCurrentModel() {
        val c = extract("""{"id":123,"title":"Fixture","reviews":[{"modelId":999,"content":"Wrong model","rating":5},{"modelId":123,"content":"Correct model","rating":4}] }""")
        assertEquals(listOf("Correct model"), c.reviews.map { it.text })
    }

    @Test fun fullDescriptionBelongsToExactModelAndPreservesParagraphs() {
        val data = """[{"id":999,"title":"Other","description":"Do not use"},{"id":123,"title":"Fixture","description":"<p>First paragraph.</p><p>Second paragraph.</p><script>ignore()</script>"}]"""
        val text = CatalogCommunityExtraction.description(CatalogSource.PRINTABLES, "123", "Fixture", listOf(data))
        assertEquals("First paragraph.\nSecond paragraph.", text)
    }

    @Test fun deeplyNestedReviewPhotosAreBoundedAndDoNotPreventReadingTheComment() {
        val nested = "[".repeat(80) + "\"https://media.printables.com/media/prints/123/test.jpg\"" + "]".repeat(80)
        val c = extract("""{"id":123,"title":"Fixture","comments":[{"content":"Readable comment","images":$nested}]}""")
        assertEquals("Readable comment", c.reviews.single().text)
        assertTrue(c.reviews.single().images.isEmpty())
    }
}
