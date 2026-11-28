package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.FeedMix
import org.junit.Assert.*
import org.junit.Test

class CatalogImageRetentionTest {
    private val old = CatalogItem(CatalogSource.PRINTABLES, "123", "Old title", "https://www.printables.com/model/123", "https://media.printables.com/cover.webp", likes = 1)

    @Test fun refreshKeepsThePhotoWhileUpdatingOtherMetadata() {
        val fresh = old.copy(title = "Fresh title", imageUrl = null, likes = 9)
        val result = FeedMix.withKnownImages(listOf(fresh), listOf(old)).single()
        assertEquals(old.imageUrl, result.imageUrl)
        assertEquals("Fresh title", result.title)
        assertEquals(9, result.likes)
    }

    @Test fun aFreshCoverOverridesTheOldOneAndDeletedModelsStayDeleted() {
        val fresh = old.copy(imageUrl = "https://media.printables.com/new.webp")
        assertEquals(listOf(fresh), FeedMix.withKnownImages(listOf(fresh), listOf(old, old.copy(id = "999"))))
    }

    @Test fun aNewSearchCanReuseTheKnownCoverWithoutBorrowingFromAnotherSite() {
        val missing = old.copy(imageUrl = null)
        val differentSite = old.copy(source = CatalogSource.MAKERWORLD)
        assertNull(FeedMix.withKnownImages(listOf(missing), listOf(differentSite)).single().imageUrl)
        val result = FeedMix.withKnownImages(listOf(missing), emptyList()) { old.imageUrl }.single()
        assertEquals(old.imageUrl, result.imageUrl)
    }
}
