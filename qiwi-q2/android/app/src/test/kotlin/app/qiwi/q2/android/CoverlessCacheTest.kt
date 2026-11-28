package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CachedFeed
import app.qiwi.q2.android.catalog.feed.CatalogCacheCodec
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogPage
import org.junit.Assert.*
import org.junit.Test

class CoverlessCacheTest {
    private val item = CatalogItem(CatalogSource.MAKERWORLD, "123", "Fixture model", "https://makerworld.com/en/models/123", null)

    @Test fun oldInstallationKeepsTitlesButRevalidatesAnEntirelyCoverlessPage() {
        val page = CatalogPage(listOf(item), 2)
        val cached = CatalogCacheCodec.decodeAged(CatalogCacheCodec.encode(page, 1_000), 1_001)!!
        assertEquals(page, cached.page)
        assertFalse("An upgrade must not wait out the old broken feed TTL", cached.fresh)
    }

    @Test fun aNormalFeedKeepsItsFastCacheEvenIfOneModelHasNoPhoto() {
        val page = CatalogPage(listOf(item, item.copy(id = "456", imageUrl = "https://makerworld.bblmw.com/fixture.jpg")), 2)
        assertTrue(CachedFeed(page, 1).fresh)
        assertFalse(CachedFeed(page, CatalogCacheCodec.TTL_MS + 1).fresh)
    }
}
