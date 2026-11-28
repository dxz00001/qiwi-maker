package app.qiwi.q2.android

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.ui.models.SourceDotTag
import app.qiwi.q2.android.ui.theme.QiwiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class SourceBadgeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun completeSourceNamesFitSmallCards() {
        compose.setContent { QiwiTheme { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) { Column(Modifier.width(130.dp)) {
            SourceDotTag(CatalogSource.MAKERWORLD)
            SourceDotTag(CatalogSource.THINGIVERSE)
        } } } }
        for (name in listOf("MakerWorld", "Thingiverse")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(name).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            // A wrapping Text can report paragraph.width=maxWidth while its measured box
            // hugs the glyphs. didOverflowWidth then flags unused paragraph space as clipping.
            // Check the rendered lines and complete character range instead.
            assertFalse("Vertically clipped $name", layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
                assertFalse("Ellipsized $name", layout.isLineEllipsized(line))
                assertTrue("Right edge clipped for $name", layout.getLineRight(line) <= layout.size.width + 1f)
                assertTrue("Left edge clipped for $name", layout.getLineLeft(line) >= -1f)
            }
            assertEquals("Missing characters in $name", name.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        }
    }
}
