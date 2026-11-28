package app.qiwi.q2.android

import android.graphics.Bitmap
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.i18n.MessageCatalog
import app.qiwi.q2.model.AppText
import app.qiwi.q2.android.catalog.feed.CatalogVariant
import app.qiwi.q2.android.ui.models.ModelPhotoGallery
import app.qiwi.q2.android.ui.models.ModelVariants
import app.qiwi.q2.android.ui.theme.QiwiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.Before
import org.junit.After

class ModelGalleryUiTest {
    @get:Rule val compose = createComposeRule()
    private var restoreCatalog: (() -> Unit)? = null

    @Before fun installPortugueseFixture() {
        // createComposeRule uses a test activity, not MainActivity's locale-wrapped context.
        // Keep this Portuguese layout fixture independent of the device and preceding tests.
        val resolve = AppText.resolve
        val original = AppText.original
        val locale = AppText.locale
        val quantity = AppText.quantity
        restoreCatalog = { AppText.resolve = resolve; AppText.original = original; AppText.locale = locale; AppText.quantity = quantity }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocales(LocaleList.forLanguageTags("pt-BR")) }
        MessageCatalog(context.createConfigurationContext(config)).install()
    }

    @After fun restoreApplicationCatalog() { restoreCatalog?.invoke() }

    @Test fun photoOpensSwipesInBothDirectionsAndClosesOnTheSelectedPage() {
        // Invalid URLs avoid external network; gestures and paging are independent of the server.
        compose.setContent { QiwiTheme { ModelPhotoGallery(listOf("invalid-one", "invalid-two", "invalid-three"), "", Modifier.fillMaxWidth().height(280.dp)) } }
        compose.onNodeWithTag("model_photo_0").performClick()
        compose.onNodeWithTag("model_photo_viewer").assertIsDisplayed()
        compose.onNodeWithTag("model_photo_pager").performTouchInput { swipeLeft() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("2 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("model_photo_pager").performTouchInput { swipeRight() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("1 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("next_model_photo").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("2 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("close_model_photo").performClick()
        compose.onNodeWithTag("model_photo_viewer").assertDoesNotExist()
        compose.onNodeWithText("2 / 3").assertIsDisplayed()
    }

    @Test fun longVariantNamesWrapAndSelectTheStableIdOnANarrowScreen() {
        var selected: String? = null
        compose.setContent { QiwiTheme { Box(Modifier.width(280.dp)) {
            var choice by remember { mutableStateOf<String?>(null) }
            ModelVariants(listOf(CatalogVariant("left-456", "Variação esquerda com nome muito longo para a tela pequena", plates = 2, printer = "Creality Hi")), choice,
                { choice = it; selected = it }, "")
        } } }
        compose.onNodeWithTag("model_variant_left-456").assertIsDisplayed().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals("left-456", selected) }
        compose.onNodeWithTag("model_variant_left-456").performClick().assertIsSelected()
        captureUiLayoutEvidence(compose, "variant_info_before_assert", hasText("Creality Hi · 2 placas"))
        compose.onNodeWithText("Creality Hi · 2 placas").assertIsDisplayed()
    }

    @Test fun duplicateCdnSizesAndARefreshingPhotoListKeepTheViewerUsable() {
        // HTTP is rejected by the image loader. The CDN identities still represent the same photo.
        val small = "http://makerworld.bblmw.com/model/photo.jpg?x-oss-process=image/resize,w_120"
        val large = "http://makerworld.bblmw.com/model/photo.jpg?x-oss-process=image/resize,w_1200"
        var photos by mutableStateOf(listOf(small, large, "invalid-two", "invalid-three"))
        compose.setContent { QiwiTheme { ModelPhotoGallery(photos, "", Modifier.fillMaxWidth().height(280.dp)) } }
        compose.onNodeWithText("1 / 3").assertIsDisplayed()
        compose.onNodeWithTag("expand_model_photo").performClick()
        compose.onNodeWithTag("next_model_photo").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("2 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("next_model_photo").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("3 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { photos = listOf(small) }
        compose.waitUntil(5000) { compose.onAllNodesWithText("1 / 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("next_model_photo").assertIsNotEnabled()
        compose.onNodeWithTag("previous_model_photo").assertIsNotEnabled()
        compose.onNodeWithTag("close_model_photo").performClick()
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
    }
}
