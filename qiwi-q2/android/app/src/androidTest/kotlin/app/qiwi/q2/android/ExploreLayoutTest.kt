package app.qiwi.q2.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.qiwi.q2.android.ui.models.SourceChips
import app.qiwi.q2.android.ui.components.SegmentedPills
import app.qiwi.q2.android.ui.theme.QiwiTheme
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Regression: an edge fade used to measure as tall as the screen, hiding all tab bodies. */
@RunWith(AndroidJUnit4::class)
class ExploreLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun contentRemainsVisible(fontScale: Float) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                QiwiTheme {
                    Column(Modifier.size(width = 320.dp, height = 480.dp)) {
                        SourceChips(
                            listOf("Para você", "Todos", "MakerWorld", "Printables", "Creality", "Thingiverse", "Minha biblioteca").map { it to null },
                            selectedIndex = 0, onSelect = {}, modifier = Modifier.fillMaxWidth().testTag("chips"),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth().testTag("body")) { Text("Conteúdo dos modelos") }
                    }
                }
            }
        }
        compose.waitForIdle() // canScrollForward must have become true, activating the edge fade.
        assertTrue("Chips must leave room for content", compose.onNodeWithTag("chips").fetchSemanticsNode().boundsInRoot.height <= with(compose.density) { 100.dp.toPx() })
        compose.onNodeWithTag("body").assertHeightIsAtLeast(300.dp)
        compose.onNodeWithText("Conteúdo dos modelos").assertIsDisplayed()
    }

    @Test fun narrowScreenKeepsContentBelowScrollableChips() = contentRemainsVisible(1f)
    @Test fun largeFontKeepsContentBelowScrollableChips() = contentRemainsVisible(1.6f)

    @Test fun printerSegmentIndicatorDoesNotConsumeTheScreen() {
        compose.setContent {
            QiwiTheme {
                Column(Modifier.size(width = 320.dp, height = 480.dp)) {
                    SegmentedPills(listOf("Status", "Filamento", "Mover", "Outros"), 0, {}, Modifier.testTag("segments"))
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("body")) { Text("Estado da impressora") }
                }
            }
        }
        assertTrue("Indicator must not expand the segments", compose.onNodeWithTag("segments").fetchSemanticsNode().boundsInRoot.height <= with(compose.density) { 100.dp.toPx() })
        compose.onNodeWithTag("body").assertHeightIsAtLeast(300.dp)
        compose.onNodeWithText("Estado da impressora").assertIsDisplayed()
    }
}
