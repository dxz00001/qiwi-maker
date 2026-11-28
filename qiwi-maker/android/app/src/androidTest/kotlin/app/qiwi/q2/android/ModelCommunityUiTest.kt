package app.qiwi.q2.android

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.feed.CatalogCommunity
import app.qiwi.q2.android.catalog.feed.CatalogReview
import app.qiwi.q2.android.i18n.MessageCatalog
import app.qiwi.q2.android.ui.models.ModelCommunitySection
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText
import org.junit.Assert.*
import org.junit.*

class ModelCommunityUiTest {
    @get:Rule val compose = createComposeRule()
    private var restore: (() -> Unit)? = null
    @Before fun localizedFixture() {
        val resolve = AppText.resolve; val original = AppText.original
        val locale = AppText.locale; val quantity = AppText.quantity
        restore = { AppText.resolve = resolve; AppText.original = original; AppText.locale = locale; AppText.quantity = quantity }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocales(LocaleList.forLanguageTags("pt-BR")) }
        MessageCatalog(context.createConfigurationContext(config)).install()
    }
    @After fun restoreCatalog() { restore?.invoke() }

    @Test fun reviewsAppearInlineAndPhotoFilterIncludesReplyPhotosOnNarrowLargeTextScreen() {
        var opened = false
        compose.setContent { QiwiTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    ModelCommunitySection(CatalogCommunity(4.5, 12, 3, listOf(
                        CatalogReview("Ana", "Boa impressão", 5.0, id = "one"),
                        CatalogReview("Bruno", "Uma pergunta", null, replies = listOf(CatalogReview("Carla", "Minha foto", null, images = listOf("invalid-fixture-image"))), id = "two")
                    )), "MakerWorld") { opened = true }
                }
            }
        } }
        compose.onNodeWithTag("model_reviews_list").assertIsDisplayed()
        compose.onNodeWithText("Boa impressão").assertIsDisplayed()
        compose.onNodeWithTag("open_model_reviews").assertDoesNotExist()
        compose.onNodeWithTag("open_source_reviews").assertDoesNotExist()
        val rendered = compose.onNodeWithTag("model_community").captureToImage().asAndroidBitmap()
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            java.io.File(context.cacheDir, "reviews-inline-narrow-fixture.png").outputStream().use {
                rendered.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { rendered.recycle() }
        compose.runOnIdle { assertFalse(opened) }
        compose.onNodeWithTag("review_filter_photos").performScrollTo().performClick()
        compose.onNodeWithText("Boa impressão").assertDoesNotExist()
        compose.onNodeWithText("Minha foto").assertIsDisplayed()
        compose.onNodeWithTag("review_filter_low").performScrollTo().performClick()
        compose.onNodeWithText("Nenhuma avaliação com este filtro.").assertIsDisplayed()
        captureUiLayoutEvidence(compose, "reviews_inline_filter", hasText("Nenhuma avaliação com este filtro."))
    }

    @Test fun noInventedZeroRatingAndRetryRemainsExplicit() {
        var requested = false
        compose.setContent { QiwiTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            ModelCommunitySection(CatalogCommunity(), "MakerWorld", onLoadReviews = { requested = true }) {}
        } } }
        compose.runOnIdle { assertFalse("Loading belongs to the view model, not composition", requested) }
        compose.onNodeWithText("0 avaliações").assertDoesNotExist()
        compose.onNodeWithText("★ 0.0 / 5").assertDoesNotExist()
        compose.onNodeWithTag("retry_model_reviews").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(requested) }
    }

    @Test fun starsOnlyRecordsAndPaginationAreVisibleWithoutOpeningAnotherScreen() {
        var more = false
        compose.setContent { QiwiTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            ModelCommunitySection(CatalogCommunity(reviews = listOf(CatalogReview("Ana", "", 5.0, id = "rating")), totalRecords = 21, nextOffset = 20),
                "MakerWorld", onLoadMoreReviews = { more = true }) {}
        } } }
        compose.onNodeWithText("Ana").assertIsDisplayed()
        compose.onNodeWithText("★ 5,0 / 5").assertIsDisplayed()
        compose.onNodeWithText("Mostrando 1 de 21 avaliações").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("load_more_reviews").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(more) }
    }
    @Test fun failedPaginationKeepsExistingReviewsAndShowsTheErrorInline() {
        compose.setContent { QiwiTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            ModelCommunitySection(CatalogCommunity(reviews = listOf(CatalogReview("Ana", "Existing review", 5.0)), totalRecords = 21, nextOffset = 20),
                "MakerWorld", error = "Falha na próxima página", onLoadMoreReviews = {}) {}
        } } }
        compose.onNodeWithText("Existing review").assertIsDisplayed()
        compose.onNodeWithText("Falha na próxima página").assertIsDisplayed()
        compose.onNodeWithTag("load_more_reviews").performScrollTo().assertIsEnabled()
    }

    @Test fun confirmedZeroRecordsIsDifferentFromUnavailablePublicReviews() {
        compose.setContent { QiwiTheme {
            ModelCommunitySection(CatalogCommunity(totalRecords = 0), "MakerWorld", onLoadReviews = {}) {}
        } }
        compose.onNodeWithText("Nenhuma avaliação ainda.").assertIsDisplayed()
        compose.onNodeWithTag("retry_model_reviews").assertDoesNotExist()
    }

}
