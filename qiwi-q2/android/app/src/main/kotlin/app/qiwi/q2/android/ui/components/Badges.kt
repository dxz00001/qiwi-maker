package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.util.PtText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.ModelSourceType
import app.qiwi.q2.model.PrinterState

/** Selo textual (nunca só cor) — base de todos os badges. */
@Composable
fun QiwiBadge(
    text: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    border: Color? = null,
    accessibilityLabel: String? = null,
) {
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small,
        border = border?.let { BorderStroke(1.dp, it) },
        modifier = if (accessibilityLabel != null) modifier.semantics { contentDescription = accessibilityLabel } else modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun StatusBadge(state: PrinterState, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    val (bg, fg) = when (state) {
        PrinterState.READY, PrinterState.COMPLETED -> c.successContainer to c.success
        PrinterState.PRINTING, PrinterState.HEATING -> c.accent to c.onAccent
        PrinterState.PAUSED, PrinterState.CONNECTING -> c.warningContainer to c.warning
        PrinterState.ERROR -> c.errorContainer to c.error
        PrinterState.CANCELLED, PrinterState.OFFLINE, PrinterState.UNKNOWN -> c.neutralContainer to c.textPrimary
    }
    QiwiBadge(PtText.printerState(state), bg, fg, modifier, accessibilityLabel = AppText.get("Estado da impressora: {0}", PtText.printerState(state)))
}

@Composable
fun SourceBadge(source: ModelSourceType, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    QiwiBadge(
        text = source.label,
        container = c.surface,
        content = c.textSecondary,
        border = c.outline,
        modifier = modifier,
        accessibilityLabel = AppText.get("Origem: {0}", source.label),
    )
}

@Composable
fun FormatBadge(text: String, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    QiwiBadge(text, c.neutralContainer, c.textPrimary, modifier, accessibilityLabel = AppText.get("Formato: {0}", text))
}

@Composable
fun DemoBadge(modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    QiwiBadge(AppText.get("DEMONSTRAÇÃO"), c.warningContainer, c.warning, modifier, border = c.warning,
        accessibilityLabel = AppText.get("Dado de demonstração, não é real"))
}

@Composable
fun ExperimentalBadge(modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    QiwiBadge("EXPERIMENTAL", c.warningContainer, c.warning, modifier)
}

@Composable
fun UnavailableBadge(modifier: Modifier = Modifier, text: String = AppText.get("INDISPONÍVEL")) {
    val c = QiwiTheme.colors
    QiwiBadge(text, c.neutralContainer, c.textSecondary, modifier, border = c.outline)
}

/** Origem do dado exibido: sempre visível no card/detalhe da impressora. MOCK = DemoBadge. */
@Composable
fun OriginBadge(origin: DataOrigin, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    when (origin) {
        DataOrigin.LIVE -> QiwiBadge(AppText.get("AO VIVO"), c.successContainer, c.success, modifier,
            accessibilityLabel = AppText.get("Dados ao vivo da impressora"))
        DataOrigin.CACHED -> QiwiBadge(AppText.get("EM CACHE"), c.neutralContainer, c.textSecondary, modifier, border = c.outline,
            accessibilityLabel = AppText.get("Dados em cache, podem estar desatualizados"))
        DataOrigin.MOCK -> DemoBadge(modifier)
    }
}
