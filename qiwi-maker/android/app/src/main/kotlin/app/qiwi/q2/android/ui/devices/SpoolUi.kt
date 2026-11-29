package app.qiwi.q2.android.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.printer.FilamentNow
import app.qiwi.q2.android.printer.SpoolPrice
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.SpoolArt
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText

/**
 * "Bobina externa": carretel grande na cor do filamento, tipo e de onde veio o dado,
 * e o preço por kg em um bloco próprio (como nos apps oficiais, sem campo solto na tela).
 */
@Composable
internal fun ExternalSpoolCard(
    now: FilamentNow?,
    spool: SpoolEntity?,
    sensor: String?,
    loading: Boolean,
    pricePerKg: Double?,
    onRefresh: () -> Unit,
    onEditPrice: () -> Unit,
    onChooseSpool: () -> Unit,
) {
    val c = QiwiTheme.colors
    val argb = DesignMath.parseHex(now?.colorHex)
    QiwiCard(Modifier.testTag("external_spool_card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(now?.label ?: AppText.get("Bobina externa"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, contentDescription = AppText.get("Atualizar"), tint = c.textSecondary) }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpoolArt(
                argb, Modifier.size(132.dp).testTag("spool_art"),
                fill = spool?.let { SpoolRules.fraction(it) } ?: 1f,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    listOfNotNull(now?.type, now?.vendor).joinToString(" · ").ifBlank { AppText.get("Tipo não informado") },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (now?.colorHex != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(argb?.let { Color(it) } ?: c.neutralContainer).border(1.dp, c.border, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(now.colorHex.uppercase(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                }
                Text(
                    now?.sourceText ?: AppText.get("A Q2 ainda não informou o filamento. Defina tipo e cor na tela da impressora."),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                )
                sensor?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.accentText) }
                spool?.let {
                    Text(AppText.get("{0} restantes (estimativa)", SpoolRules.grams(it.remainingGrams)), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
        }
        SpoolPriceRow(pricePerKg, onEditPrice)
        Row(
            Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clip(QiwiShapes.tile).clickable(onClick = onChooseSpool).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(AppText.get("Carretel do inventário"), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                Text(spool?.let { "${it.material} ${it.brand}".trim() } ?: AppText.get("Nenhum (opcional)"), style = MaterialTheme.typography.bodyMedium)
            }
            Text(AppText.get("trocar"), color = c.accentText, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Bloco do preço: valor grande + custo por grama, ou um convite claro para informar. */
@Composable
private fun SpoolPriceRow(pricePerKg: Double?, onEdit: () -> Unit) {
    val c = QiwiTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surfaceRaised)
            .clickable(onClick = onEdit).heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("spool_price"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(AppText.get("Preço do carretel"), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
            if (pricePerKg != null) {
                Text(SpoolPrice.perKg(pricePerKg), style = MaterialTheme.typography.titleLarge)
                Text(AppText.get("≈ {0} · usado no custo de cada impressão", SpoolPrice.perGram(pricePerKg)),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            } else {
                Text(AppText.get("Não informado"), style = MaterialTheme.typography.titleMedium)
                Text(AppText.get("Informe para ver quanto custa cada impressão."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        Icon(Icons.Rounded.Edit, contentDescription = AppText.get("Editar preço"), tint = c.accentText)
    }
}

/** Diálogo do preço por kg: campo em R$ com sugestões rápidas; vazio remove. */
@Composable
internal fun SpoolPriceDialog(current: Double?, target: String?, onSave: (Double?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current?.let { String.format(AppText.locale(), "%.2f", it) }.orEmpty()) }
    val parsed = SpoolPrice.parse(text)
    val invalid = text.isNotBlank() && parsed == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppText.get("Preço do carretel")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    target?.let { AppText.get("Vale para o carretel {0}.", it) } ?: AppText.get("Vale para a bobina externa desta impressora."),
                    style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(10) },
                    label = { Text(AppText.get("Preço por kg")) },
                    prefix = { Text("R$ ") },
                    suffix = { Text("/kg") },
                    isError = invalid,
                    supportingText = { Text(if (invalid) AppText.get("Valor inválido.") else parsed?.let { SpoolPrice.perGram(it) } ?: "") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("spool_price_field"),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SpoolPrice.QUICK) { v ->
                        FilterChip(selected = parsed == v, onClick = { text = String.format(AppText.locale(), "%.2f", v) },
                            label = { Text(String.format(AppText.locale(), "R$ %.0f", v)) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(parsed) }, enabled = !invalid) { Text(AppText.get("Salvar")) }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }) { Text(AppText.get("Remover")) }
                TextButton(onClick = onDismiss) { Text(AppText.get("Cancelar")) }
            }
        },
    )
}
