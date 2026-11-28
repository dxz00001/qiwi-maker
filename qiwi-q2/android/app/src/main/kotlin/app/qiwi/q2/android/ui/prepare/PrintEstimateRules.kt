package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.android.ui.components.PrintEstimateText

/** Display-only metadata: never used to grant approval or change the selected print settings. */
data class PreparedPrintEstimate(val seconds: Long?, val grams: Double?, val metres: Double?)

val PrepareUiState.printEstimate: PreparedPrintEstimate
    get() {
        val plate = chosenSlicedPlate
        val sameSlice = gcode?.sliced != null && plate?.gcodePath == gcode?.file?.absolutePath
        val file = report?.manifest?.takeIf { gcode != null && !gcodeBusy && (plate == null || sameSlice) }
        return PreparedPrintEstimate(
            seconds = PrintEstimateText.validSeconds(file?.estimatedTimeSec) ?: PrintEstimateText.validSeconds(plate?.estimatedTimeSec)?.takeIf { sameSlice },
            grams = PrintEstimateText.validGrams(file?.filamentGrams) ?: PrintEstimateText.validGrams(plate?.filamentGrams)?.takeIf { sameSlice },
            metres = PrintEstimateText.validMetres(file?.filamentUsedMm?.div(1000.0)),
        )
    }
