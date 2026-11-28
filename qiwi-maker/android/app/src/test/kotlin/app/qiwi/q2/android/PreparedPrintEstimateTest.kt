package app.qiwi.q2.android

import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.ui.components.PrintEstimateText
import app.qiwi.q2.android.ui.prepare.GcodeSelection
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.SlicingState
import app.qiwi.q2.android.ui.prepare.printEstimate
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SlicedPlate
import app.qiwi.q2.model.TargetPrinterProfile
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Locale

class PreparedPrintEstimateTest {
    private fun file() = GcodeSelection(File("/fixture/current.gcode"), "current.gcode", "current.gcode", null, false)
    private fun report(comments: String) = GCodePreflight(TargetPrinterProfile.QIDI_Q2)
        .analyze(comments.byteInputStream(), GCodeProvenance("qidistudio", null, true))

    @Test fun importedFileDisplaysItsOwnDeclaredTimeAndWeightWithoutSliceResult() {
        val state = PrepareUiState(gcode = file(), report = report("; estimated printing time (normal mode) = 4h 6m\n; filament used [g] = 181\n"))
        assertEquals(14760L, state.printEstimate.seconds)
        assertEquals(181.0, state.printEstimate.grams!!, 0.0)
    }
    @Test fun lengthOnlyIsDisplayedInMetresAndNeverAssumedGrams() {
        val state = PrepareUiState(gcode = file(), report = report("; filament used [mm] = 12345"))
        assertNull(state.printEstimate.grams)
        assertEquals(12.345, state.printEstimate.metres!!, 0.000001)
        assertEquals("12.35 m", PrintEstimateText.filament(null, state.printEstimate.metres, Locale.ROOT))
    }
    @Test fun unknownMetadataAndBusySelectionDoNotRetainAnOldFilesEstimate() {
        assertNull(PrepareUiState(gcode = file(), report = report("G90")).printEstimate.seconds)
        val busy = PrepareUiState(gcode = file(), gcodeBusy = true, report = report("; filament used [g] = 181"))
        assertNull(busy.printEstimate.grams)
        assertNull(busy.copy(gcode = null, gcodeBusy = false).printEstimate.grams)
    }
    @Test fun slicerStatsAreFallbackOnlyForTheMatchingSelectedResultFile() {
        val first = SlicedPlate(1, "/fixture/current.gcode", "a", 3600, 50.0)
        val second = SlicedPlate(2, "/fixture/second.gcode", "b", 7200, 90.0)
        val done = SliceProgress.Done(first.gcodePath, "a", "local", null, listOf(first, second))
        val state = PrepareUiState(gcode = file().copy(sliced = SlicedSource("local", null, true)),
            slicing = SlicingState.Done(done), selectedResultPlate = 1)
        assertEquals(3600L, state.printEstimate.seconds)
        assertEquals(50.0, state.printEstimate.grams!!, 0.0)
        val mismatched = state.copy(selectedResultPlate = 2)
        assertNull(mismatched.printEstimate.seconds)
        assertNull(mismatched.printEstimate.grams)
        val selected = mismatched.copy(gcode = state.gcode!!.copy(file = File(second.gcodePath)))
        assertEquals(7200L, selected.printEstimate.seconds)
        assertEquals(90.0, selected.printEstimate.grams!!, 0.0)
        assertNull(state.copy(gcode = file()).printEstimate.grams)
    }
    @Test fun fileMetadataTakesPrecedenceOverOlderSlicerStats() {
        val plate = SlicedPlate(1, "/fixture/current.gcode", "a", 3600, 50.0)
        val state = PrepareUiState(gcode = file().copy(sliced = SlicedSource("local", null, true)), selectedResultPlate = 1,
            slicing = SlicingState.Done(SliceProgress.Done(plate.gcodePath, "a", "local", null, listOf(plate))),
            report = report("; estimated printing time (normal mode) = 2h\n; filament used [g] = 60"))
        assertEquals(7200L, state.printEstimate.seconds)
        assertEquals(60.0, state.printEstimate.grams!!, 0.0)
    }
    @Test fun displayRejectsInvalidValuesAndUsesLocaleWithoutFakeZero() {
        assertNull(PrintEstimateText.filament(Double.NaN, Double.POSITIVE_INFINITY, Locale.ROOT))
        assertNull(PrintEstimateText.filament(-1.0, -1.0, Locale.ROOT))
        assertEquals("181 g", PrintEstimateText.filament(181.0, locale = Locale.ROOT))
        assertEquals("12,5 g", PrintEstimateText.filament(12.5, locale = Locale.forLanguageTag("pt-BR")))
        assertNull(PrintEstimateText.filament(null, null, Locale.ROOT))
    }
}
