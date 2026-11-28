package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.ImageRequestBackoff
import org.junit.Assert.*
import org.junit.Test

class ImageRequestBackoffTest {
    @Test fun explicitRefusalsExpireAndAnExplicitRetryIsImmediate() {
        var now = 1000L
        val backoff = ImageRequestBackoff({ now })
        for (status in listOf(401, 402, 403, 404, 410)) {
            assertTrue(backoff.remember("photo", status))
            assertTrue(backoff.blocked("photo"))
            backoff.allowRetry("photo")
            assertFalse(backoff.blocked("photo"))
        }
        backoff.remember("photo", 403)
        now += 60_000L
        assertFalse(backoff.blocked("photo"))
    }

    @Test fun transientFailuresRemainRetryableAndTheCacheIsBounded() {
        val backoff = ImageRequestBackoff({ 1000L }, capacity = 2)
        for (status in listOf(200, 408, 429, 500, 502, 503, 504)) {
            assertFalse(backoff.remember("transient", status))
            assertFalse(backoff.blocked("transient"))
        }
        listOf("old", "recent", "new").forEach { backoff.remember(it, 404) }
        assertFalse(backoff.blocked("old"))
        assertTrue(backoff.blocked("recent"))
        assertTrue(backoff.blocked("new"))
        backoff.clear()
        assertFalse(backoff.blocked("new"))
    }

    @Test fun ogPagesKeepBrowserContextFallbackForUnauthorizedOrForbiddenHttpResponses() {
        val pages = ImageRequestBackoff({ 1000L }, statuses = setOf(402, 404, 410))
        for (status in listOf(401, 403)) {
            assertFalse(pages.remember("page", status))
            assertFalse(pages.blocked("page"))
        }
        for (status in listOf(402, 404, 410)) {
            assertTrue(pages.remember("page", status))
            assertTrue(pages.blocked("page"))
            pages.allowRetry("page")
        }
        val images = ImageRequestBackoff({ 1000L })
        assertTrue(images.remember("photo", 403))
        assertTrue(images.blocked("photo"))
    }
}
