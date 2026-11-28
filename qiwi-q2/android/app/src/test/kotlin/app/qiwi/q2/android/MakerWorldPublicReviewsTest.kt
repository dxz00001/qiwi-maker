package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.feed.*
import org.junit.Assert.*
import org.junit.Test

class MakerWorldPublicReviewsTest {
    @Test fun publicRecordsIncludeStarsOnlyReviewsAndPhotoReplies() {
        val result = MakerWorldPublicReviews.parse("123", """{"total":2,"commentCount":3,"ratingCount":1,"hits":[
          {"type":1,"comment":{"id":1,"designId":123,"content":"Parent","createTime":"2026-11-10T12:00:00Z","user":{"name":"Ana"},"commentReply":[{"id":2,"designId":123,"content":"My print","user":{"name":"Bia"},"images":["https://makerworld.bblmw.com/fixture.jpg"]}]}},
          {"type":2,"ratingItem":{"id":3,"designId":123,"score":5,"creator":{"name":"Cris"}}}
        ]}""")
        assertEquals(2, result.reviews.size)
        assertEquals("Bia", result.reviews[0].replies.single().author)
        assertEquals(1, result.reviews[0].replies.single().images.size)
        assertEquals(5.0, result.reviews[1].rating!!, 0.0)
        assertNull("Never derive a global average from a page", result.rating)
        assertNull(result.nextOffset)
    }

    @Test fun foreignModelsRepliesAndPrivatePhotosAreRejected() {
        val result = MakerWorldPublicReviews.parse("123", """{"total":2,"hits":[
          {"comment":{"id":1,"designId":999,"content":"Other model"}},
          {"comment":{"id":2,"designId":123,"content":"Current model","images":["https://127.0.0.1/private.jpg"],"commentReply":[{"designId":999,"content":"Other reply"}]}}
        ]}""")
        assertEquals(listOf("Current model"), result.reviews.map { it.text })
        assertTrue(result.reviews.single().images.isEmpty())
        assertTrue(result.reviews.single().replies.isEmpty())
    }

    @Test fun paginationPreservesPageZeroCountsAndStableRecords() {
        val first = MakerWorldPublicReviews.parse("123", """{"total":4,"commentCount":8,"ratingCount":2,"hits":[{"comment":{"id":1,"designId":123,"content":"First"}}]}""")
        assertEquals(1, first.nextOffset)
        val next = MakerWorldPublicReviews.parse("123", """{"total":4,"commentCount":0,"ratingCount":0,"hits":[{"comment":{"id":2,"designId":123,"content":"Next"}}]}""", 1)
        val merged = mergeCommunityPages(first, next)
        assertEquals(8, merged.commentCount)
        assertEquals(2, merged.ratingCount)
        assertEquals(2, merged.reviews.size)
        assertEquals(2, merged.nextOffset)
    }

    @Test fun invalidResponsesAreNotPresentedAsAnEmptyPublicPage() {
        for (text in listOf("not json", "{}", "[]")) {
            assertThrows(CatalogSourceException::class.java) { MakerWorldPublicReviews.parse("123", text) }
        }
        assertThrows(IllegalArgumentException::class.java) { MakerWorldPublicReviews.parse("123&designId=999", "{}") }
    }

    @Test fun descriptionsDecodeEntitiesWithoutExecutingMarkup() {
        assertEquals("Title\nText with space × 😀", CatalogText.plain("<p>Title</p><p>Text with&amp;nbsp;space &times; &#x1F600;</p><script>ignore()</script>"))
    }
}
