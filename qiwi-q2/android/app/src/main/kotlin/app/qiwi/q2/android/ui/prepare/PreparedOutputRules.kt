package app.qiwi.q2.android.ui.prepare

/** Result validity follows effective slice inputs, not the visibility of the options panel. */
internal object PreparedOutputRules {
    private fun inputs(s: PrepareUiState): List<Any?> = listOf(
        s.model?.id, s.model?.localPath, s.model?.sha256, s.model?.format,
        s.selectedPlate, s.selectedFilament, s.bedType, s.routeMode,
        if (s.supportsTouched) s.supportsAuto else null,
    )

    fun needsInvalidation(before: PrepareUiState, after: PrepareUiState): Boolean =
        (before.slicing is SlicingState.Done || before.gcode?.sliced != null) && inputs(before) != inputs(after)

    fun clear(s: PrepareUiState): PrepareUiState = s.copy(
        slicing = SlicingState.Idle, selectedResultPlate = null,
        gcode = null, gcodeBusy = false, gcodeError = null, report = null, verified = null,
        userConfirmedProfile = false, trustExperimental = false,
        receipt = null, receiptPrinterId = null, remoteThumb = null,
        uploadError = null, uploadErrorDetails = null, startMessage = null, startFlow = StartFlowState(),
        deducted = false, deductMessage = null,
    )
}

internal val PrepareUiState.canEditSliceOptions: Boolean
    get() = !isSlicing && !uploading && !starting && !startFlow.active
