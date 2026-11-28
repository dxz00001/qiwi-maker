package app.qiwi.q2.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Abre o app e navega pelas 3 abas fixas verificando título e seleção. */
@RunWith(AndroidJUnit4::class)
class NavigationTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test fun everyExploreTabKeepsItsContentVisible() {
        for (index in 0..6) {
            compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("source_row")))
                .performScrollToIndex(index)
            compose.onNodeWithTag("source_tab_$index").performClick()
            compose.waitForIdle()
            assertTrue("Source row must not fill the screen", compose.onNodeWithTag("source_row").fetchSemanticsNode().boundsInRoot.height <= with(compose.density) { 100.dp.toPx() })
            compose.onNodeWithTag("explore_content").assertHeightIsAtLeast(200.dp).assertIsDisplayed()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
                File(directory, "explore_tab_$index.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        compose.onNodeWithText("Tudo").assertIsDisplayed()
    }

    @Test
    fun bottomBarNavigatesBetweenThreeTabs() {
        compose.waitForIdle()
        compose.onNodeWithTag("nav_models").assertIsDisplayed().assertIsSelected()
        compose.onAllNodesWithText("Explorar")[0].assertIsDisplayed()

        compose.onNodeWithTag("nav_devices").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("nav_devices").assertIsSelected()
        compose.onAllNodesWithText("Impressora")[0].assertIsDisplayed()

        compose.onNodeWithTag("nav_me").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("nav_me").assertIsSelected()
        compose.onAllNodesWithText("Eu")[0].assertIsDisplayed()
        compose.onAllNodesWithText("Configurações")[0].performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("nav_models").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("nav_models").assertIsSelected()
    }
}
