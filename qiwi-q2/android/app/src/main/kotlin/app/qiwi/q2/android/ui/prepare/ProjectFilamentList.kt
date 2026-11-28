package app.qiwi.q2.android.ui.prepare

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxRules
import app.qiwi.q2.android.ui.components.PrintEstimateText
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText

internal object ProjectFilamentDisplay {
    fun forProject(s: PrepareUiState): List<ProjectFilament> {
        val configured = s.projectHints?.filaments.orEmpty()
        val fromPlates = s.plateInfos.flatMap { it.filaments }.distinctBy { it.id }
        val used = s.plateInfos.firstOrNull { it.id == s.selectedPlate }?.filaments.orEmpty().associateBy { it.id }
        val configuredById = configured.associateBy { it.id }
        return (configured + fromPlates).distinctBy { it.id }.sortedBy { it.id }.map { channel ->
            val plate = used[channel.id]
            val defaults = configuredById[channel.id]
            channel.copy(type = plate?.type ?: defaults?.type ?: channel.type,
                color = plate?.color ?: defaults?.color ?: channel.color, grams = plate?.grams)
        }
    }

    /** The app currently selects a single physical source. Match it at most once, based on reported data. */
    fun identified(filaments: List<ProjectFilament>, target: FilamentAdvice.Target?): Int? {
        val color = ProjectPrintMetadata.color(target?.colorHex) ?: return null
        val type = BoxRules.baseType(target?.type) ?: return null
        return filaments.singleOrNull { it.color == color && BoxRules.baseType(it.type) == type }?.id
    }
}

@Composable
internal fun ProjectFilamentList(state: PrepareUiState) {
    val channels = ProjectFilamentDisplay.forProject(state)
    if (channels.isEmpty()) return
    val box = state.box
    val externalMode = box != null &&
        (!box.hasBox || state.boxChoice is BoxChoice.External || (state.boxChoice == null && box.usesExternal))
    val target = if (externalMode) {
        val external = box?.external
        if (external != null) FilamentAdvice.Target(AppText.get("Bobina externa"), external.type, external.colorHex)
        else state.selectedSpool?.let {
            FilamentAdvice.Target(AppText.get("Bobina") + " · " + it.brand, it.material, it.colorHex)
        }
    } else FilamentAdvice.target(box, state.boxChoice)
    val identified = ProjectFilamentDisplay.identified(channels, target)
    val c = QiwiTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(AppText.get("Filamentos do projeto"), style = MaterialTheme.typography.titleMedium)
        channels.forEach { channel ->
            val matched = channel.id == identified
            Row(
                Modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surfaceRaised).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(20.dp).clip(CircleShape)
                    .background(FilamentAdvice.parseColor(channel.color) ?: c.surface)
                    .border(1.dp, c.textSecondary, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(AppText.get("Filamento {0}", channel.id) + (channel.type?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium)
                    Text(if (matched) target?.label.orEmpty() else AppText.get("Não identificado"),
                        style = MaterialTheme.typography.bodySmall, color = if (matched) c.accentText else c.textSecondary)
                }
                PrintEstimateText.filament(channel.grams)?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                }
            }
        }
    }
}
