package app.qiwi.q2.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.repo.LibraryRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class LibraryActionsUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private lateinit var library: LibraryRepository
    private val modelId = "library-action-${UUID.randomUUID()}"
    private val modelTitle = "Fixture de ação da biblioteca"
    private val collectionTitle = "000 Fixture de coleção"
    private var collectionId: String? = null

    @Before fun seedOnlyThisTestsRows() = runBlocking<Unit> {
        library = (compose.activity.application as QiwiApp).container.library
        library.insert(ModelEntity(
            id = modelId, title = modelTitle, sourceType = "LOCAL", canonicalUrl = null,
            externalId = null, profileId = null, author = null, license = null, format = "LINK_ONLY",
            localPath = null, sha256 = null, sizeBytes = null, inspectionJson = null, isDemo = false,
            notes = "Synthetic UI fixture", createdAt = 1, lastAccessedAt = Long.MAX_VALUE - 1,
        ))
        collectionId = library.createCollection(collectionTitle)
        library.setInCollection(collectionId!!, modelId, true)
    }

    @After fun removeOnlyThisTestsRows() = runBlocking<Unit> {
        if (::library.isInitialized) {
            collectionId?.let { library.deleteCollection(it) }
            library.deleteModel(modelId)
        }
    }

    @Test fun collectionHeartChangesFavoriteWithoutOpeningTheModel() {
        compose.onNodeWithTag("nav_me").performClick()
        compose.onNodeWithText("Coleções").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText(collectionTitle).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(collectionTitle).performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Adicionar aos favoritos").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Adicionar aos favoritos").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Remover dos favoritos").fetchSemanticsNodes().isNotEmpty() }
        // The card remains in the collection; the old callback navigated to its model instead.
        compose.onNodeWithText("Remover da coleção").assertIsDisplayed()
        compose.onNodeWithContentDescription("Remover dos favoritos").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Adicionar aos favoritos").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Remover da coleção").assertIsDisplayed()
    }

    @Test fun profileRecentActionOpensTheChronologicalLibrary() {
        compose.onNodeWithTag("nav_me").performClick()
        compose.onNodeWithText("Vistos recentemente").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("recent_models_grid").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("recent_models_grid").assertIsDisplayed()
        compose.onNodeWithText(modelTitle).assertIsDisplayed()
        compose.onNodeWithTag("source_row").assertDoesNotExist()
    }
}
