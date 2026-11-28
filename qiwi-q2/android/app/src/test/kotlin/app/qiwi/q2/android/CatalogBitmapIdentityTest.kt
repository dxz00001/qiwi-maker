package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogImageUrls
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CatalogBitmapIdentityTest {
    private val original = "https://makerworld.bblmw.com/model/photo.jpg"
    private fun processed(operations: String) = original.toHttpUrl().newBuilder()
        .addQueryParameter("x-oss-process", "image/$operations").build().toString()

    @Test fun aCropAndItsOriginalAreOneGalleryPageButDifferentPixels() {
        val cropped = processed("crop,w_1000,h_1000,x_200,y_50")
        assertEquals(CatalogImageUrls.identity(original), CatalogImageUrls.identity(cropped))
        assertNotEquals(CatalogImageUrls.bitmapIdentity(original), CatalogImageUrls.bitmapIdentity(cropped))
        assertEquals(1, CatalogImageUrls.gallery(listOf(original, cropped), null).size)
    }

    @Test fun fillAndPaddingCannotSatisfyARequestForTheCompletePhoto() {
        val originalKey = CatalogImageUrls.bitmapIdentity(original)
        for (mode in listOf("m_fill", "m_pad", "m_fixed", "m_mfit")) {
            assertNotEquals(mode, originalKey, CatalogImageUrls.bitmapIdentity(processed("resize,$mode,w_1200,h_1200")))
        }
    }

    @Test fun aspectPreservingSizesCanReuseEnoughDecodedPixels() {
        val small = CatalogImageUrls.sized(original, 480)
        val large = CatalogImageUrls.sized(original, 2048)
        assertEquals(CatalogImageUrls.bitmapIdentity(small), CatalogImageUrls.bitmapIdentity(large))
        // The explicit fit mode and the CDN's default fit mode are equivalent.
        assertEquals(CatalogImageUrls.bitmapIdentity(original), CatalogImageUrls.bitmapIdentity(processed("resize,w_600,h_800,limit_1")))
    }

    @Test fun resizeDependentCropAndWatermarkPipelinesStayDistinct() {
        val resized = processed("resize,m_lfit,w_800,h_800/crop,w_300,h_200/watermark,text_aGVsbG8")
        val kept = processed("crop,w_300,h_200/watermark,text_aGVsbG8")
        assertNotEquals(CatalogImageUrls.bitmapIdentity(kept), CatalogImageUrls.bitmapIdentity(resized))
        assertNotEquals(CatalogImageUrls.bitmapIdentity(original), CatalogImageUrls.bitmapIdentity(resized))
    }

    @Test fun qualityFormatAndUnknownResizeOptionsStayDistinct() {
        val originalKey = CatalogImageUrls.bitmapIdentity(original)
        for (ops in listOf("quality,q_20", "format,jpg", "resize,m_lfit,w_480,h_480,foo_1")) {
            assertNotEquals(ops, originalKey, CatalogImageUrls.bitmapIdentity(processed(ops)))
        }
    }

    @Test fun signedUnknownAndAmbiguousRequestsAreUntouched() {
        val signed = processed("resize,m_lfit,w_480,h_480") + "&Signature=secret-fixture"
        val unknown = "https://other.example/photo.jpg?x-oss-process=image/resize,w_480,h_480"
        val ambiguous = processed("resize,w_480,h_480") + "&x-oss-process=image/crop,w_100,h_100"
        for (url in listOf(signed, unknown, ambiguous)) assertEquals(url, CatalogImageUrls.bitmapIdentity(url))
    }
}
