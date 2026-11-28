package app.qiwi.q2.android

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.printer.BoxState
import app.qiwi.q2.android.printer.ExternalSpool
import app.qiwi.q2.android.ui.models.CatalogModelActions
import app.qiwi.q2.android.ui.models.ModelShareButton
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.prepare.LocalPlateInfo
import app.qiwi.q2.android.ui.prepare.PlatePicker
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.ProjectFilament
import app.qiwi.q2.android.ui.prepare.ProjectFilamentList
import app.qiwi.q2.android.ui.prepare.ProjectHints
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class ProjectCatalogActionsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun favoriteCollectionAndShareAreAvailableBeforeDownloading() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as QiwiApp
        val library = app.container.library
        val url = "https://www.thingiverse.com/thing:${System.currentTimeMillis()}"
        val collectionTitle = "Fixture folders"
        val folder = runBlocking { library.createCollection(collectionTitle) }
        try {
            compose.setContent {
                QiwiTheme {
                    CompositionLocalProvider(LocalAppContainer provides app.container) {
                        Row {
                            CatalogModelActions(CatalogSource.THINGIVERSE, url, "Fixture project")
                            ModelShareButton(url, "Fixture project")
                        }
                    }
                }
            }
            compose.onNodeWithTag("model_share").assertIsDisplayed()
            compose.onNodeWithTag("catalog_favorite").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("Remover dos favoritos").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("catalog_collections").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithText(collectionTitle).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(collectionTitle).performClick()
            compose.waitUntil(15_000) {
                runCatching { compose.onNodeWithText(collectionTitle).assertIsSelected() }.isSuccess
            }
        } finally {
            runBlocking {
                library.deleteCollection(folder)
                library.findEntityByCanonicalUrl(url)?.let { library.deleteModel(it.id) }
            }
        }
    }

    @Test fun plateCardsShowIndividualEstimatesAndSelectByProjectId() {
        var picked: Int? = null
        compose.setContent {
            QiwiTheme {
                PlatePicker(listOf(
                    LocalPlateInfo(2, null, null, seconds = 19_080, grams = 266.0),
                    LocalPlateInfo(5, null, null, seconds = 1_440, grams = 6.0),
                ), selected = 2, enabled = true) { picked = it }
            }
        }
        compose.onNodeWithText("266 g", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("24 min", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Placa 5").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(5, picked) }
    }

    @Test fun aSingleExternalSpoolLeavesOtherProjectColorsUnidentified() {
        val hints = ProjectHints("PLA", 0.2, filaments = listOf(
            ProjectFilament(1, "PLA", "#FFFFFF"),
            ProjectFilament(2, "PLA", "#0011FF"),
            ProjectFilament(3, "PLA", "#000000"),
        ))
        val state = PrepareUiState(projectHints = hints,
            box = BoxState(supported = false, external = ExternalSpool("PLA", "#FFFFFF", null)))
        compose.setContent { QiwiTheme { ProjectFilamentList(state) } }
        compose.onNodeWithText("Bobina externa").assertIsDisplayed()
        org.junit.Assert.assertEquals(2, compose.onAllNodesWithText("Não identificado").fetchSemanticsNodes().size)
        compose.onNodeWithText("Filamento 3 · PLA").assertIsDisplayed()
    }
}
