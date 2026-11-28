package app.qiwi.q2.android

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.repo.SaveLinkResult
import app.qiwi.q2.android.i18n.AppLanguages
import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File

/** User journeys, rather than merely asserting that navigation chrome exists. */
class PublicExperienceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun languageIsDiscoverableFromTheProfileAndListsTheTopChoices() {
        val saved = AppLanguages.selected(compose.activity)
        try {
            compose.onNodeWithTag("nav_me").performClick()
            compose.onNodeWithTag("language_preference").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("language_option_system").assertIsDisplayed()
            compose.onNodeWithTag("language_option_en").assertIsDisplayed()
            compose.onNodeWithTag("language_option_pt-BR").assertIsDisplayed()
            shot("public_language_options")
            compose.onNodeWithTag("language_option_en").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Language").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("language_preference").assertIsDisplayed()
            compose.onNodeWithText("Help and about").assertExists()
            shot("public_language_english")
            compose.onNodeWithTag("language_preference").performClick()
            compose.onNodeWithTag("language_option_pt-BR").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Idioma").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            val activity = compose.activity
            if (AppLanguages.selected(activity) != saved) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    AppLanguages.select(activity, saved)
                    if (android.os.Build.VERSION.SDK_INT < 33) activity.recreate()
                }
                compose.waitForIdle()
            }
        }
    }

    @Test fun aNewlySavedModelRemainsVisibleInTheWholeLibrary() {
        val library = (compose.activity.application as QiwiApp).container.library
        val link = (CatalogLinkParser.parse("https://example.com/qiwi-test/${java.util.UUID.randomUUID()}") as LinkParseResult.Recognized).link
        val name = "Fixture biblioteca recente ${java.util.UUID.randomUUID()}"
        val saved = runBlocking { library.saveLink(link, name) }
        val id = saved.modelId
        try {
            compose.onNodeWithTag("nav_models").performClick()
            compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("source_row"))).performScrollToIndex(6)
            compose.onNodeWithTag("source_tab_6").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(name).performScrollTo().assertIsDisplayed()
            shot("public_recent_library")
        } finally {
            if (saved is SaveLinkResult.Created) runBlocking { library.deleteModel(id) }
        }
    }
}
