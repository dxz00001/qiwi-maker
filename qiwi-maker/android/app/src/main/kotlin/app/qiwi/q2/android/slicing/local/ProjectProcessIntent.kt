package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

/** Portable process intent. Machine macros, temperatures and motion limits always remain QIDI's. */
data class ProjectProcessIntent(
    val layerMm: Double? = null,
    val firstLayerMm: Double? = null,
    val walls: Int? = null,
    val topLayers: Int? = null,
    val bottomLayers: Int? = null,
    val infill: Double? = null,
    val supports: Boolean? = null,
    val infillType: String? = null,
    val topThicknessMm: Double? = null,
    val bottomThicknessMm: Double? = null,
) {
    companion object {
        fun parse(settings: Map<*, *>): ProjectProcessIntent {
            fun scalar(key: String): String? = when (val v = settings[key]) {
                is List<*> -> v.firstOrNull()?.toString()
                null -> null
                else -> v.toString()
            }?.trim()?.takeIf { it.isNotEmpty() }
            fun number(key: String, range: ClosedFloatingPointRange<Double>): Double? {
                val raw = scalar(key) ?: return null
                val value = raw.removeSuffix("%").replace(',', '.').toDoubleOrNull()
                require(value != null && value.isFinite() && value in range) { AppText.get("Configuração do projeto incompatível com a Q2: {0}", key) }
                return value
            }
            fun whole(key: String, range: IntRange): Int? = number(key, range.first.toDouble()..range.last.toDouble())?.let {
                require(it == it.toInt().toDouble()) { AppText.get("Configuração do projeto incompatível com a Q2: {0}", key) }; it.toInt()
            }
            val support = scalar("enable_support")?.let {
                require(it in setOf("0", "1", "0.0", "1.0", "true", "false")) { AppText.get("Configuração do projeto incompatível com a Q2: {0}", "enable_support") }
                it == "1" || it == "1.0" || it == "true"
            }
            val pattern = scalar("sparse_infill_pattern")?.let {
                when (it) {
                    "grid" -> "grid"
                    "gyroid" -> "gyroid"
                    "cubic" -> "cubic"
                    "triangles" -> "triangle"
                    "honeycomb" -> "hex"
                    "rectilinear", "line" -> "linear"
                    else -> throw IllegalArgumentException(AppText.get("O preenchimento do projeto requer o servidor ou o QIDI Studio."))
                }
            }
            return ProjectProcessIntent(
                number("layer_height", 0.04..0.32), number("initial_layer_print_height", 0.04..0.40),
                whole("wall_loops", 1..20), whole("top_shell_layers", 0..50), whole("bottom_shell_layers", 0..50),
                number("sparse_infill_density", 0.0..100.0)?.div(100), support, pattern,
                number("top_shell_thickness", 0.0..20.0), number("bottom_shell_thickness", 0.0..20.0),
            )
        }
    }
}
