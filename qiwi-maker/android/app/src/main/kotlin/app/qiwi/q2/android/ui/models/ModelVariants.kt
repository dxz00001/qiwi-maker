package app.qiwi.q2.android.ui.models

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.catalog.CatalogImageUrls
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.android.catalog.feed.CatalogVariant
import app.qiwi.q2.android.ui.components.PrintEstimateDetails
import app.qiwi.q2.model.AppText

@Composable
fun ModelVariants(variants: List<CatalogVariant>, selected: String?, onSelect: (String?) -> Unit, referer: String) {
    if (variants.isEmpty()) return
    var all by remember(variants) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("model_variants"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(AppText.get("Perfis"), style = MaterialTheme.typography.titleMedium)
        (if (all) variants else variants.take(3)).forEach { p ->
            OutlinedCard(Modifier.fillMaxWidth().testTag("model_variant_${p.id}").selectable(selected == p.id,
                role = Role.RadioButton, onClick = { onSelect(p.id) })) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    p.image?.let { RemoteThumbnail(CatalogImageUrls.sized(it, 240), p.title, Modifier.size(56.dp), referer, 240, ContentScale.Fit) }
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = MaterialTheme.typography.bodyMedium)
                        val info = listOfNotNull(p.printer, p.plates?.let { app.qiwi.q2.android.util.PtText.count(it, "placa", "placas") }, p.layerHeight?.let { "$it mm" })
                        if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        PrintEstimateDetails(p.estimatedTimeSec, p.filamentGrams, originalProfile = true)
                    }
                    RadioButton(selected == p.id, onClick = null)
                }
            }
        }
        if (variants.size > 3 && !all) TextButton(onClick = { all = true }) { Text(AppText.get("Ver tudo")) }
    }
}
