package app.qiwi.q2.android

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.CatalogImageUrls
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.ThumbnailLoader
import app.qiwi.q2.android.ui.models.ModelPhotoGallery
import app.qiwi.q2.android.ui.models.ModelVariants
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Live public metadata/photo only. Never downloads model files or issues printer commands. */
class CatalogDetailDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun liveCrealityGalleryLoadsAndReusesItsPhotoAndMetadata() = runBlocking<Unit> {
        val inst = InstrumentationRegistry.getInstrumentation()
        val repo = (inst.targetContext.applicationContext as QiwiApp).container.catalogFeeds
        val url = "https://www.crealitycloud.com/model-detail/soda-cup-twisty"
        val started = SystemClock.elapsedRealtime()
        val detail = repo.detail(CatalogSource.CREALITY, url)
        val detailMs = SystemClock.elapsedRealtime() - started
        assertTrue("Public model has no gallery", detail.images.isNotEmpty())
        assertTrue("Public model has no print profiles", detail.variants.isNotEmpty())
        val imageUrl = CatalogImageUrls.sized(detail.images.first(), 1200)
        val imageStarted = SystemClock.elapsedRealtime()
        val image = requireNotNull(ThumbnailLoader.load(imageUrl, "https://www.crealitycloud.com/", 1200)) { "Public cover could not be decoded" }
        val imageMs = SystemClock.elapsedRealtime() - imageStarted
        assertTrue("The high-quality model photo is still only a tiny thumbnail", maxOf(image.width, image.height) >= 1000)
        val cachedAt = SystemClock.elapsedRealtime()
        assertSame(image, ThumbnailLoader.load(imageUrl, "https://www.crealitycloud.com/", 1200))
        assertEquals(detail, repo.detail(CatalogSource.CREALITY, url))
        val cachedMs = SystemClock.elapsedRealtime() - cachedAt
        assertTrue("Memory hits took $cachedMs ms", cachedMs < 1000)
        android.util.Log.i("ITEST", "PERF live_model detail_ms=$detailMs image_ms=$imageMs warm_metadata_and_photo_ms=$cachedMs photos=${detail.images.size} variants=${detail.variants.size} bitmap=${image.width}x${image.height}")
        compose.setContent { QiwiTheme { Column(Modifier.fillMaxWidth()) {
            ModelPhotoGallery(detail.images, "https://www.crealitycloud.com/", Modifier.fillMaxWidth().height(300.dp))
            ModelVariants(detail.variants.take(2), null, {}, "https://www.crealitycloud.com/")
        } } }
        compose.onNodeWithTag("expand_model_photo").performClick()
        compose.onNodeWithTag("model_photo_viewer").assertIsDisplayed()
        compose.waitForIdle()
        val dir = File(inst.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        inst.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(dir, "live_model_photo_fullscreen.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.onNodeWithTag("close_model_photo").performClick()
    }
}
