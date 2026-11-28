package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import org.junit.Assert.*
import org.junit.Test

class CatalogDetailMergeTest {
    private val model = CatalogDetail(CatalogSource.MAKERWORLD, "123", "https://makerworld.com/en/models/123", "Model")

    @Test fun browserReviewsDoNotEraseTheGalleryAndCompatibleProfilesAlreadyShown() {
        val known = model.copy(images = listOf("https://cdn.example/photo.jpg"), variants = listOf(CatalogVariant("a", "Profile")))
        val full = model.copy(community = CatalogCommunity(reviews = listOf(CatalogReview("Maker", "Good result", 5.0))))
        val merged = mergeCatalogDetails(known, full)
        assertEquals(known.images, merged.images)
        assertEquals(known.variants, merged.variants)
        assertEquals(full.community.reviews, merged.community.reviews)
    }

    @Test fun aLateFastResponseDoesNotEraseReviewsAlreadyLoaded() {
        val full = model.copy(community = CatalogCommunity(rating = 4.8, reviews = listOf(CatalogReview("Maker", "Good result", 5.0))))
        val late = model.copy(images = listOf("https://cdn.example/photo.jpg"))
        assertEquals(full.community, mergeCatalogDetails(full, late).community)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unrelatedModelsCannotBeMixed() {
        mergeCatalogDetails(model, model.copy(url = "https://makerworld.com/en/models/other"))
    }
    @Test fun poorerLatePartialPreservesPreviouslyDisplayedAuthorDescriptionAndProfiles() {
        val browser = model.copy(author = "Maker", description = "Complete model description", images = listOf("one", "two"),
            variants = listOf(CatalogVariant("profile", "Original profile")))
        val merged = mergeCatalogDetails(browser, model.copy(images = listOf("one")))
        assertEquals(browser.author, merged.author)
        assertEquals(browser.description, merged.description)
        assertEquals(browser.variants, merged.variants)
        assertEquals(browser.images, merged.images)
    }

}
