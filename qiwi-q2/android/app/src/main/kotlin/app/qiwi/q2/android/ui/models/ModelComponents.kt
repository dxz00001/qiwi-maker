package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.PillTone
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.label
import app.qiwi.q2.android.ui.components.ImageCard
import androidx.compose.material.icons.automirrored.rounded.List
import app.qiwi.q2.android.ui.navigation.ExternalLinks
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme

/** Chip de estado do modelo local sobre a imagem: "Pronto", "Preparado" ou "Só link". */
fun modelStateLabel(m: LibraryModel): String? = when {
    m.isGcode -> AppText.get("Preparado")
    m.hasGeometry -> AppText.get("Pronto")
    m.isLinkOnly -> AppText.get("Só link")
    else -> null
}

/**
 * Card de modelo local: imagem 1:1 (cantos de 20 dp), título limpo em 2 linhas, autor, chip de estado,
 * coração discreto no canto superior e ▶ "Imprimir" no canto inferior da imagem.
 */
@Composable
fun ModelCard(
    model: LibraryModel,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 1f,
    onPrint: (() -> Unit)? = null,
) {
    val c = QiwiTheme.colors
    ImageCard(
        title = CleanTitle.of(model.title, model.author),
        onClick = onClick,
        modifier = modifier,
        aspectRatio = aspectRatio,
        // Arquivo do aparelho: "No celular" (o rótulo "Arquivo local" ficava cortado no cartão).
        author = model.author ?: if (model.source == app.qiwi.q2.model.ModelSourceType.LOCAL) AppText.get("No celular") else model.source.label,
        overlay = {
            val src = app.qiwi.q2.android.catalog.CatalogSource.entries.firstOrNull { it.modelSource == model.source }
            if (src != null) SourceDotTag(src, Modifier.padding(start = 8.dp, top = 10.dp, end = 8.dp))
        },
        topEnd = {
            Box(
                Modifier.size(MinTouchTarget).clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onToggleFavorite)
                    .semantics { contentDescription = if (isFavorite) AppText.get("Remover dos favoritos") else AppText.get("Adicionar aos favoritos") },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.scrim), contentAlignment = Alignment.Center) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isFavorite) c.accent else Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        },
        bottomStart = { modelStateLabel(model)?.let { Pill(it, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp), tone = PillTone.GLASS, dot = if (AppText.original(it) == "Só link") null else c.accent) } },
        imageAction = if (onPrint != null) ({ PrintCircleButton(onPrint) }) else null,
    ) { ModelThumb(model, showLabel = false) }
}

/** Opções de importação (folha inferior). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSheet(
    onDismiss: () -> Unit,
    onPickFiles: () -> Unit,
    onPasteLink: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(AppText.get("Importar modelo"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
            ImportOption(AppText.get("Importar STL/3MF/OBJ/G-code"), AppText.get("Escolher arquivo no aparelho"), Icons.Rounded.UploadFile) { onDismiss(); onPickFiles() }
            ImportOption(AppText.get("Colar link"), "MakerWorld, Creality Cloud, Printables…", Icons.Rounded.Link) { onDismiss(); onPasteLink() }
            ImportOption(AppText.get("Abrir MakerWorld"), ExternalLinks.DOWNLOAD_HINT, Icons.Rounded.OpenInBrowser) {
                onDismiss(); ExternalLinks.open(context, ExternalLinks.MAKERWORLD)
            }
            ImportOption(AppText.get("Abrir Creality Cloud"), ExternalLinks.DOWNLOAD_HINT, Icons.Rounded.OpenInBrowser) {
                onDismiss(); ExternalLinks.open(context, ExternalLinks.CREALITY_CLOUD)
            }
        }
    }
}

@Composable
private fun ImportOption(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable(onClick = onClick),
    )
}

/** Diálogo "Colar link": mesma lógica do Compartilhar (CatalogLinkParser). */
@Composable
fun PasteLinkDialog(onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppText.get("Colar link do modelo")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    AppText.get("Links salvos são referências: para imprimir, baixe o arquivo no site e importe-o."),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(AppText.get("Link (https://…)")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(text) }, enabled = text.isNotBlank()) { Text(AppText.get("Salvar link")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppText.get("Cancelar")) } },
    )
}

/**
 * Estado e lançadores das ações de importação, reutilizados em Modelos e Detalhe.
 * O SAF usa OpenMultipleDocuments com "*&#47;*" e filtra a extensão depois.
 */
class ImportActions(
    val pickFiles: () -> Unit,
    val openSheet: () -> Unit,
    val openPasteDialog: () -> Unit,
)

@Composable
fun rememberImportActions(attachToModelId: String? = null): ImportActions {
    val container = LocalAppContainer.current
    var sheet by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) container.intake.importFiles(uris, attachToModelId)
    }
    val actions = remember(launcher) {
        ImportActions(
            pickFiles = { launcher.launch(arrayOf("*/*")) },
            openSheet = { sheet = true },
            openPasteDialog = { paste = true },
        )
    }
    if (sheet) {
        ImportSheet(onDismiss = { sheet = false }, onPickFiles = actions.pickFiles, onPasteLink = actions.openPasteDialog)
    }
    if (paste) {
        PasteLinkDialog(
            onDismiss = { paste = false },
            onSubmit = { t ->
                paste = false
                container.intake.handleText(t)
            },
        )
    }
    return actions
}
