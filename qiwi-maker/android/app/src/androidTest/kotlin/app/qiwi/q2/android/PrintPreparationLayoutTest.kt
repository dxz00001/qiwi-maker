package app.qiwi.q2.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.catalog.feed.CatalogVariant
import app.qiwi.q2.android.ui.models.PrintProfileSheet
import app.qiwi.q2.android.ui.prepare.PrintWorkspace
import app.qiwi.q2.android.ui.theme.QiwiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class PrintPreparationLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectingAProfileDoesNotContinueUntilTheButtonIsPressed() {
        val continued = mutableListOf<String?>()
        compose.setContent {
            QiwiTheme {
                PrintProfileSheet(
                    listOf(CatalogVariant("one", "First profile", filamentGrams = 18.0), CatalogVariant("two", "Second profile")),
                    "one", "Test model", null, "", false, {}, { continued.add(it) },
                )
            }
        }
        compose.onNodeWithText("18 g", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("prepare_profile_two").performClick()
        compose.runOnIdle { assertEquals(emptyList<String?>(), continued) }
        compose.onNodeWithTag("print_profile_continue").performClick()
        compose.runOnIdle { assertEquals(listOf("two"), continued) }
    }

    @Test fun waitingForTheProfileListDoesNotStartDownload() {
        var continued = false
        compose.setContent {
            QiwiTheme {
                PrintProfileSheet(emptyList(), null, "Test model", null, "", true, {}, { continued = true })
            }
        }
        compose.onNodeWithTag("print_profile_continue").assertIsNotEnabled()
        compose.runOnIdle { assertFalse(continued) }
    }

    @Test fun theWorkspaceActionStaysVisibleWhenTheConfigurationScrolls() {
        compose.setContent {
            QiwiTheme {
                PrintWorkspace({}, footer = { Text("Confirm", Modifier.testTag("fixture_action")) }) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        repeat(25) { index -> Text("Option $index", Modifier.height(55.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithTag("fixture_action").assertIsDisplayed()
        compose.onNodeWithText("Option 24").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("fixture_action").assertIsDisplayed()
    }
}
