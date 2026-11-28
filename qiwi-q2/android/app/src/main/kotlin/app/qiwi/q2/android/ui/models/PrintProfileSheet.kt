package app.qiwi.q2.android.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.catalog.CatalogImageUrls
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.android.catalog.feed.CatalogVariant
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.PrintEstimateDetails
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.PtText
import app.qiwi.q2.model.AppText

/** Profile selection is independent of download. The caller starts work after Continue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrintProfileSheet(
    profiles: List<CatalogVariant>,
    preferredId: String?,
    modelTitle: String,
    cover: String?,
    referer: String,
    loading: Boolean,
    onDismiss: () -> Unit,
    onContinue: (String?) -> Unit,
) {
    val c = QiwiTheme.colors
    var chosenId by rememberSaveable { mutableStateOf(preferredId) }
    val choices = remember(profiles) { profiles.distinctBy { it.id } }
    val selected = choices.firstOrNull { it.id == chosenId } ?: choices.firstOrNull()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface, dragHandle = null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp).testTag("print_profile_sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(AppText.get("Qual versão imprimir?"), style = MaterialTheme.typography.titleLarge)
                        Text(modelTitle, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, maxLines = 2)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = AppText.get("Fechar"))
                    }
                }
                if (choices.isEmpty() && loading) {
                    Text(AppText.get("Carregando…"), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (choices.isEmpty()) {
                    ProfileCard(modelTitle, cover, referer, null, true, {})
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        LazyColumn(Modifier.heightIn(max = (maxHeight * .58f).coerceIn(100.dp, 420.dp)),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(choices, key = { it.id }) { profile ->
                                ProfileCard(profile.title, profile.image ?: cover, referer, profile, selected?.id == profile.id) {
                                    chosenId = profile.id
                                }
                            }
                        }
                    }
                }
                PrimaryButton(AppText.get("Continuar"), { onContinue(selected?.id) },
                    Modifier.fillMaxWidth().testTag("print_profile_continue"), enabled = !loading || selected != null)
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ProfileCard(title: String, image: String?, referer: String, profile: CatalogVariant?,
    selected: Boolean, onSelect: () -> Unit) {
    val c = QiwiTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surfaceRaised)
            .border(1.dp, if (selected) c.accent else c.border, QiwiShapes.tile)
            .then(if (profile == null) Modifier else Modifier.testTag("prepare_profile_${profile.id}")
                .selectable(selected, role = Role.RadioButton, onClick = onSelect))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (image != null) RemoteThumbnail(CatalogImageUrls.sized(image, 320), null,
            Modifier.size(76.dp).clip(QiwiShapes.chip), referer, 320, ContentScale.Fit)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (profile != null) {
                val spec = listOfNotNull(profile.printer, profile.plates?.let { PtText.count(it, "placa", "placas") },
                    profile.layerHeight?.let { "$it mm" }).joinToString(" · ")
                if (spec.isNotEmpty()) Text(spec, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                PrintEstimateDetails(profile.estimatedTimeSec, profile.filamentGrams, originalProfile = true)
            }
        }
    }
}
