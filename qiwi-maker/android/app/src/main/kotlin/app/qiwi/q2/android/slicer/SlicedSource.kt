package app.qiwi.q2.android.slicer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.gcode.GCodeProvenance

/** G-code vindo do servidor pareado. Experimental exige a confirmação explícita do usuário. */
data class SlicedSource(val engineId: String, val engineVersion: String?, val experimental: Boolean) {
    /** trustedEngine = motor validado OU (experimental E o usuário confirmou que confere com a Q2). */
    fun provenance(userConfirmed: Boolean): GCodeProvenance =
        GCodeProvenance(engineId = engineId, engineVersion = engineVersion, trustedEngine = !experimental || userConfirmed)

    companion object {
        val EXPERIMENTAL_CONFIRM_LABEL: String get() = AppText.get("Confio neste arquivo experimental")
    }
}
