package app.qiwi.q2.android

import androidx.compose.ui.test.junit4.createComposeRule
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.ui.models.CatalogItemCard
import app.qiwi.q2.android.ui.theme.QiwiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class BrokenCoverUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun aPresentButInvalidCoverRequestsAReplacement() {
        val model = CatalogItem(CatalogSource.MAKERWORLD, "123", "Fixture", "https://makerworld.com/en/models/123", "http://127.0.0.1/forbidden.jpg")
        var requested: CatalogItem? = null
        compose.setContent { QiwiTheme { CatalogItemCard(model, onClick = {}, onNeedImage = { requested = it }) } }
        compose.waitUntil(5000) { requested != null }
        compose.runOnIdle { assertEquals(model, requested) }
    }
}
