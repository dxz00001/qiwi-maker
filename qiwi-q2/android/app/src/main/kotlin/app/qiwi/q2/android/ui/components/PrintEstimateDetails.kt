package app.qiwi.q2.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.AppText
import java.util.Locale

/** A length is displayed as metres; grams are never inferred from an unknown material. */
object PrintEstimateText {
    fun validSeconds(value: Long?): Long? = value?.takeIf { it in 0L..31_622_400L }
    fun validGrams(value: Double?): Double? = value?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }
    fun validMetres(value: Double?): Double? = value?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }
    fun duration(value: Long?): String? = Formatters.duration(validSeconds(value))

    fun filament(grams: Double?, metres: Double? = null, locale: Locale = AppText.locale()): String? {
        validGrams(grams)?.let {
            return String.format(locale, if (it % 1.0 == 0.0) "%.0f g" else "%.1f g", it)
        }
        return validMetres(metres)?.let { String.format(locale, "%.2f m", it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrintEstimateDetails(
    seconds: Long?,
    grams: Double?,
    modifier: Modifier = Modifier,
    metres: Double? = null,
    originalProfile: Boolean = false,
) {
    Column(modifier.testTag("print_estimate_details"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(AppText.get("Tempo estimado: {0}", PrintEstimateText.duration(seconds) ?: AppText.get("Indisponível")),
                style = MaterialTheme.typography.bodySmall)
            Text(AppText.get("Filamento") + ": " + (PrintEstimateText.filament(grams, metres) ?: AppText.get("Indisponível")),
                style = MaterialTheme.typography.bodySmall)
        }
        if (originalProfile) Text(AppText.get("Estimativa do perfil original (todas as placas)"),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
