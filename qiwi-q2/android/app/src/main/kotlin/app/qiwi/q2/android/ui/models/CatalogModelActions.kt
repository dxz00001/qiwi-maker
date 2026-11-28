package app.qiwi.q2.android.ui.models

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import app.qiwi.q2.model.AppText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@Composable
internal fun CatalogModelActions(source: CatalogSource, url: String, title: String) {
    val link = remember(source, url) {
        (CatalogLinkParser.parse(url) as? LinkParseResult.Recognized)?.link?.takeIf { it.source == source.modelSource }
    } ?: return
    val container = LocalAppContainer.current
    val library = container.library
    val scope = rememberCoroutineScope()
    val modelId by remember(library, link.canonicalUrl) {
        library.observeModelIdByUrl(link.canonicalUrl)
    }.collectAsStateWithLifecycle(initialValue = null)
    val favorite by remember(library, modelId) {
        modelId?.let(library::observeIsFavorite) ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    var collectionsOpen by rememberSaveable(url) { mutableStateOf(false) }
    var creating by rememberSaveable(url) { mutableStateOf(false) }
    var saving by remember(url) { mutableStateOf(false) }

    fun save(action: suspend (String) -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                action(library.saveLink(link, title).modelId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                container.intake.post(AppText.get("Não foi possível salvar o modelo."), isError = true)
            } finally {
                saving = false
            }
        }
    }

    IconButton(onClick = { save(library::toggleFavorite) }, enabled = !saving,
        modifier = Modifier.testTag("catalog_favorite")) {
        Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            AppText.get(if (favorite) "Remover dos favoritos" else "Adicionar aos favoritos"),
            tint = if (favorite) QiwiTheme.colors.accentText else QiwiTheme.colors.textSecondary)
    }
    IconButton(onClick = { collectionsOpen = true }, enabled = !saving,
        modifier = Modifier.testTag("catalog_collections")) {
        Icon(Icons.Rounded.Folder, AppText.get("Coleções"))
    }

    if (collectionsOpen) {
        val collections by remember(library) { library.observeCollections() }.collectAsStateWithLifecycle(emptyList())
        val members by remember(library, modelId) {
            modelId?.let(library::observeCollectionIdsForModel) ?: flowOf(emptySet())
        }.collectAsStateWithLifecycle(emptySet())
        AlertDialog(
            onDismissRequest = { collectionsOpen = false },
            title = { Text(AppText.get("Coleções")) },
            text = {
                Column {
                    if (collections.isEmpty()) Text(AppText.get("Você ainda não tem coleções."))
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(collections, key = { it.id }) { collection ->
                            val selected = collection.id in members
                            FilterChip(selected, { save { library.setInCollection(collection.id, it, !selected) } },
                                label = { Text(collection.name) }, enabled = !saving)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { collectionsOpen = false }) { Text(AppText.get("Feito")) } },
            dismissButton = {
                TextButton(onClick = { collectionsOpen = false; creating = true }, enabled = !saving) {
                    Text(AppText.get("Nova coleção"))
                }
            },
        )
    }
    if (creating) {
        NameDialog(AppText.get("Nova coleção"), "", AppText.get("Criar e adicionar"), { creating = false }) { name ->
            creating = false
            collectionsOpen = true
            save { library.createCollectionWithModel(name, it) }
        }
    }
}

@Composable
internal fun ModelShareButton(url: String?, title: String, modifier: Modifier = Modifier) {
    if (url == null) return
    val context = LocalContext.current
    IconButton(onClick = { shareModelLink(context, url, title) }, modifier = modifier.testTag("model_share")) {
        Icon(Icons.Rounded.Share, AppText.get("Compartilhar"))
    }
}

private fun shareModelLink(context: Context, url: String, title: String) {
    val link = (CatalogLinkParser.parse(url) as? LinkParseResult.Recognized)?.link ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, link.canonicalUrl)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, AppText.get("Não foi possível abrir o destino."), Toast.LENGTH_SHORT).show()
    }
}
