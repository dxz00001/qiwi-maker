package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogCommunityExtraction
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

/** Hostile public-page fixtures only. No live site, printer, credential or network access. */
class CommunityAdversarialTest {
    private val source = CatalogSource.PRINTABLES
    private val current = "https://www.printables.com/model/123-fixture"

    private fun extract(payload: String) = CatalogCommunityExtraction.extract(source, "123", "Fixture", listOf(payload))

    @Test fun anExplicitlyDifferentItemReviewedCannotBorrowTheParentIdentity() {
        val result = extract("""{"id":123,"title":"Fixture","reviews":[
            {"itemReviewed":{"@id":"https://www.printables.com/model/999-other"},"author":"Other maker","reviewBody":"Wrong model","reviewRating":{"ratingValue":5}},
            {"itemReviewed":{"url":"$current"},"author":"Current maker","reviewBody":"Correct model","reviewRating":{"ratingValue":4}}
        ]}""")
        assertEquals(listOf("Correct model"), result.reviews.map { it.text })
    }

    @Test fun stringItemReviewedAndItsExplicitModelIdAreCheckedAsWell() {
        val result = extract("""{"id":123,"title":"Fixture","comments":[
            {"itemReviewed":"https://www.printables.com/model/999-other","content":"Wrong linked model"},
            {"itemReviewed":{"modelId":999},"content":"Wrong explicit model"},
            {"itemReviewed":{"modelId":123},"content":"Correct explicit model"}
        ]}""")
        assertEquals(listOf("Correct explicit model"), result.reviews.map { it.text })
    }

    @Test fun aForeignExplicitModelUrlIsNotEquivalentToAnAbsentUrl() {
        for (urlKey in listOf("url", "@id", "canonicalUrl")) {
            val document = """{"id":123,"title":"Fixture","$urlKey":"https://evil.example/model/123-fixture",
                "aggregateRating":{"ratingValue":5,"ratingCount":100},"description":"Foreign description",
                "reviews":[{"content":"Foreign review","rating":5}]}"""
            val metadata = CatalogCommunityExtraction.metadata(source, "123", "Fixture", listOf(document))
            assertTrue(urlKey, metadata.community.reviews.isEmpty())
            assertNull(urlKey, metadata.community.rating)
            assertNull(urlKey, metadata.description)
        }
    }

    @Test fun crealityAliasCannotOverrideAnExplicitlyDifferentModelUrl() {
        val document = """{"urlAlias":"target-123","title":"Fixture",
            "url":"https://www.crealitycloud.com/model-detail/other-999",
            "review":[{"reviewBody":"Belongs to another model","reviewRating":{"ratingValue":5}}]}"""
        assertTrue(CatalogCommunityExtraction.extract(CatalogSource.CREALITY, "target-123", "Fixture", listOf(document)).reviews.isEmpty())
    }

    @Test fun negativeEpochsCannotOverflowIntoPlausiblePublicationDates() {
        for (epoch in listOf(Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MIN_VALUE + 31_536_000L)) {
            val review = extract("""{"id":123,"title":"Fixture","reviews":[{"content":"Invalid numeric date","createdAt":"$epoch"}]}""").reviews.single()
            assertNull("negative epoch $epoch", review.publishedAt)
        }
        val normal = extract("""{"id":123,"title":"Fixture","reviews":[{"content":"Valid seconds date","createdAt":1672531200}]}""").reviews.single()
        assertEquals(1_672_531_200_000L, normal.publishedAt)
    }

    @Test fun starOnlyReviewsForTheExactModelAreNotSilentlyDropped() {
        val result = extract("""{"id":123,"title":"Fixture","review":[{
            "modelId":123,"author":{"name":"Fixture maker"},"reviewRating":{"ratingValue":5}
        }]}""")
        val review = result.reviews.single()
        assertEquals("Fixture maker", review.author)
        assertEquals(5.0, review.rating!!, 0.0)
        assertEquals("", review.text)
        assertFalse(review.isComment)
    }

    @Test fun localCredentialedAndLookalikeImageHostsCannotBecomeReviewPhotos() {
        val candidates = listOf(
            "http://127.0.0.1/private.jpg", "https://127.0.0.1/private.jpg", "https://[::1]/private.jpg",
            "https://10.0.0.1/private.jpg", "https://localhost/private.jpg", "https://u:p@media.printables.com/private.jpg",
            "https://media.printables.com.evil.example/private.jpg", "file:///sdcard/private.jpg",
            "https://media.printables.com/media/prints/123/public-fixture.jpg",
        )
        val publicImage = candidates.last()
        candidates.dropLast(1).forEach { hostile ->
            val document = buildJsonObject {
                put("id", 123)
                put("title", "Fixture")
                put("reviews", buildJsonArray {
                    add(buildJsonObject {
                        put("content", "Public comment")
                        put("images", buildJsonArray {
                            add(kotlinx.serialization.json.JsonPrimitive(hostile))
                            add(kotlinx.serialization.json.JsonPrimitive(publicImage))
                        })
                    })
                })
            }.toString()
            assertEquals(hostile, listOf(publicImage), extract(document).reviews.single().images)
        }
    }

    @Test fun aReviewFloodIsBoundedWithoutImportingTheCanaryPastTheLimit() {
        val document = buildJsonObject {
            put("id", 123)
            put("title", "Fixture")
            put("reviews", buildJsonArray {
                repeat(500) { index -> add(buildJsonObject { put("content", "Fixture review $index"); put("modelId", 123) }) }
            })
        }.toString()
        val result = extract(document)
        assertEquals(50, result.reviews.size)
        assertEquals("Fixture review 0", result.reviews.first().text)
        assertEquals("Fixture review 49", result.reviews.last().text)
    }

    @Test fun oversizedOrMalformedDocumentsDoNotPoisonASeparateValidDocument() {
        val valid = """{"id":123,"title":"Fixture","review":[{"reviewBody":"Valid fixture","reviewRating":{"ratingValue":4}}]}"""
        val documents = listOf("{".repeat(CatalogExtraction.MAX_RAW_CHARS + 1), "not JSON", valid)
        val result = CatalogCommunityExtraction.extract(source, "123", "Fixture", documents)
        assertEquals(listOf("Valid fixture"), result.reviews.map { it.text })
    }
}
