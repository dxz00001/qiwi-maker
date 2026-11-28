package app.qiwi.q2.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.catalog.feed.CatalogVariant
import app.qiwi.q2.android.ui.components.PrintEstimateDetails
import app.qiwi.q2.android.ui.models.ModelVariants
import app.qiwi.q2.android.ui.prepare.GcodeSelection
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.PrintConfirmDialog
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.model.AppText
import app.qiwi.q2.model.TargetPrinterProfile
import org.junit.Rule
import org.junit.Test
import java.io.File

class PrintEstimateUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun profileShowsTimeAndGramsAtNarrowWidthWithLargeTextAndSelection() {
        compose.setContent {
            var selected by remember { mutableStateOf<String?>("one") }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                QiwiTheme {
                    Box(Modifier.width(280.dp)) {
                        ModelVariants(listOf(
                            CatalogVariant("one", "Original profile", estimatedTimeSec = 14760, filamentGrams = 181.0),
                            CatalogVariant("two", "Second profile", estimatedTimeSec = 7200, filamentGrams = 42.0),
                        ), selected, { selected = it }, "https://makerworld.com/")
                    }
                }
            }
        }
        compose.onNodeWithText("4 h 06 min", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("181 g", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("model_variant_two").performClick().assertIsSelected()
        compose.onNodeWithText("42 g", substring = true, useUnmergedTree = true).assertIsDisplayed()
        val image = compose.onNodeWithTag("model_variant_one").captureToImage().asAndroidBitmap()
        try {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            File(ctx.cacheDir, "profile-estimates-028.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally { image.recycle() }
    }

    @Test fun confirmationShowsImportedFileEstimatesWithoutASliceResult() {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "estimate-ui-fixture.gcode")
        file.writeText("; estimated printing time (normal mode) = 4h 6m\n; filament used [g] = 181\n")
        try {
            val report = file.inputStream().use { GCodePreflight(TargetPrinterProfile.QIDI_Q2).analyze(it, GCodeProvenance("qidistudio", null, true)) }
            compose.setContent {
                QiwiTheme {
                    PrintConfirmDialog(PrepareUiState(gcode = GcodeSelection(file, file.name, file.name, null, true), report = report), {}, {})
                }
            }
            compose.onNodeWithText("4 h 06 min", substring = true).assertIsDisplayed()
            compose.onNodeWithText("181 g", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("print_confirm").assertIsDisplayed()
        } finally { file.delete() }
    }

    @Test fun absentMetadataShowsUnavailableInsteadOfInventedZeroes() {
        compose.setContent { QiwiTheme { PrintEstimateDetails(null, null) } }
        compose.onAllNodesWithText(AppText.get("Indisponível"), substring = true).assertCountEquals(2)
        compose.onNodeWithText("0 g", substring = true).assertDoesNotExist()
        compose.onNodeWithText("0 s", substring = true).assertDoesNotExist()
    }
}
