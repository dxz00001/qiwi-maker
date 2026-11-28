package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.library.InspectionSummary
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.TargetPrinterProfile

val FOREIGN_PROFILE_MESSAGE: String get() = AppText.get("Este projeto foi configurado para outra impressora. Vamos preparar um novo arquivo para sua QIDI Q2.")

/** Relatório de inspeção legível (Plano §14.2 / §20). Só mostra o que foi medido. */
@Composable
fun InspectionReport(summary: InspectionSummary?, modifier: Modifier = Modifier) {
    SectionCard(modifier) {
        SectionTitle(AppText.get("Relatório de inspeção"))
        if (summary == null) {
            Text(AppText.get("Relatório indisponível para este item."), style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
        } else {
            SummaryBody(summary)
        }
    }
}

@Composable
private fun SummaryBody(summary: InspectionSummary) {
    val target = TargetPrinterProfile.QIDI_Q2
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        KeyValueRow(AppText.get("Formato"), summary.kind.uppercase())
        summary.binaryStl?.let { KeyValueRow(AppText.get("Tipo de STL"), if (it) AppText.get("Binário") else "ASCII") }
        summary.triangles?.let { KeyValueRow(AppText.get("Triângulos"), String.format(Formatters.locale, "%,d", it)) }
        if (summary.hasDimensions) {
            KeyValueRow(AppText.get("Dimensões"), Formatters.dimensions(summary.sizeXmm ?: 0.0, summary.sizeYmm ?: 0.0, summary.sizeZmm ?: 0.0))
        }
        if (summary.kind == "stl") {
            val fits = when (summary.fitsTarget) {
                true -> AppText.get("Sim (volume {0} × {1} × {2} mm)", target.bedXmm.toInt(), target.bedYmm.toInt(), target.maxZmm.toInt())
                false -> AppText.get("Não — excede o volume da {0}", target.displayName)
                null -> AppText.get("Desconhecido")
            }
            KeyValueRow(AppText.get("Cabe na {0}?", target.displayName), fits)
        }
        if (summary.kind == "3mf") {
            KeyValueRow(AppText.get("Placas"), if (summary.plateIds.isEmpty()) "—" else "${summary.plateIds.size} (${summary.plateIds.joinToString()})")
            summary.objectCount?.let { KeyValueRow(AppText.get("Objetos"), it.toString()) }
            summary.application?.let { KeyValueRow(AppText.get("Criado com"), it) }
            KeyValueRow(AppText.get("Impressora de origem"), summary.sourcePrinterModel ?: AppText.get("Não declarada"))
            summary.sourceNozzleMm?.let { KeyValueRow(AppText.get("Bico de origem"), Formatters.nozzle(it)) }
            if (summary.distinctColorCount > 0) KeyValueRow(AppText.get("Cores do projeto"), summary.distinctColorCount.toString())
        }
        if (summary.isForeignPrinter) {
            WarningBanner(FOREIGN_PROFILE_MESSAGE)
        }
        if (summary.embeddedGcodePlates.isNotEmpty()) {
            WarningBanner(
                AppText.get("G-code embutido ignorado (placas {0}): o QIWI Maker nunca envia G-code pronto de outra máquina.", summary.embeddedGcodePlates.joinToString()),
            )
        }
        if (summary.parametersToReplace.isNotEmpty()) {
            Text(AppText.get("Parâmetros que serão substituídos para a Q2"), style = MaterialTheme.typography.titleSmall)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                summary.parametersToReplace.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        val otherWarnings = summary.warnings.filterNot {
            AppText.original(it).startsWith("Este projeto foi configurado") || AppText.original(it).startsWith("O 3MF contém G-code pronto")
        }
        if (otherWarnings.isNotEmpty()) {
            Text(AppText.get("Avisos"), style = MaterialTheme.typography.titleSmall)
            otherWarnings.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        }
        summary.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary) }
        Formatters.dateTime(summary.inspectedAtMillis.takeIf { it > 0 })?.let {
            Text(AppText.get("Inspecionado em {0}", it), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
        }
    }
}
