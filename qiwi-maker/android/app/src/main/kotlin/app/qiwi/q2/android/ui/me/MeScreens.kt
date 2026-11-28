package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.rounded.Lock
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.HairlineDivider
import app.qiwi.q2.android.ui.components.ListGroupRow
import app.qiwi.q2.android.ui.components.ListGroup
import app.qiwi.q2.android.ui.components.StatChip
import app.qiwi.q2.android.ui.components.ProfilePhotoStore
import app.qiwi.q2.android.ui.components.ProfileAvatar
import app.qiwi.q2.android.util.PtText
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.BuildConfig
import app.qiwi.q2.android.R
import app.qiwi.q2.android.data.db.CollectionWithCount
import app.qiwi.q2.android.data.db.PrintHistoryEntity
import app.qiwi.q2.android.data.repo.HistoryDetails
import app.qiwi.q2.android.data.repo.HistoryFilter
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.data.repo.jobStateLabel
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.EmptyAction
import app.qiwi.q2.android.ui.components.EmptyArt
import app.qiwi.q2.android.ui.components.IllustratedEmptyState
import app.qiwi.q2.android.ui.components.ImageTag
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.InitialsAvatar
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.PlaceholderArt
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionHeader
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.TabChips
import app.qiwi.q2.android.ui.models.ModelCard
import app.qiwi.q2.android.ui.models.ModelThumb
import app.qiwi.q2.android.ui.models.NameDialog
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.ui.theme.TabularNumbers
import app.qiwi.q2.android.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ------------------------------------------------------------------ helpers

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeepScreen(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                colors = app.qiwi.q2.android.ui.components.qiwiTopBarColors(),
                title = { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = { actions() },
            )
        },
        content = content,
    )
}

// ------------------------------------------------------------------ Eu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeScreen(
    onFavorites: () -> Unit,
    onCollections: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
    onFilaments: () -> Unit = {},
    onSlicerServer: () -> Unit = {},
    onSentQueue: () -> Unit = onHistory,
    onRecent: () -> Unit = {},
    onOpenModel: (String) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: MeViewModel = viewModel(factory = vmFactory { MeViewModel(container.library, container.history, container.printers, container.settings, container.spools) })
    val summary by vm.summary.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val c = QiwiTheme.colors
    var editName by rememberSaveable { mutableStateOf(false) }
    var photoMenu by rememberSaveable { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) { ProfilePhotoStore.save(container, uri) }
                if (saved != null) {
                    container.settings.setProfilePhoto(saved.absolutePath, System.currentTimeMillis())
                    photoError = null
                } else {
                    photoError = AppText.get("Não deu para usar esta foto.")
                }
            }
        }
    }
    val hasPhoto = settings?.profilePhotoPath != null
    val name = summary.nickname.ifBlank { "Maker QIWI" }


    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Cabeçalho: foto grande, nome editável e "Conta local"
        Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Box(
                    Modifier.size(116.dp).clip(CircleShape)
                        .clickable(onClickLabel = AppText.get("Trocar foto do perfil")) {
                            if (hasPhoto) photoMenu = true else pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        .testTag("profile_photo"),
                    contentAlignment = Alignment.Center,
                ) { ProfileAvatar(name, 112.dp, ring = true) }
                Box(
                    Modifier.align(Alignment.BottomEnd).size(36.dp).clip(CircleShape).background(c.accent).border(3.dp, c.background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Edit, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(16.dp)) }
                DropdownMenu(expanded = photoMenu, onDismissRequest = { photoMenu = false }) {
                    DropdownMenuItem(text = { Text(AppText.get("Escolher outra foto")) }, onClick = {
                        photoMenu = false
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    DropdownMenuItem(text = { Text(AppText.get("Remover foto"), color = c.error) }, onClick = {
                        photoMenu = false
                        scope.launch {
                            withContext(Dispatchers.IO) { ProfilePhotoStore.delete(container.filesDir) }
                            container.settings.setProfilePhoto(null, System.currentTimeMillis())
                        }
                    })
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.width(IntrinsicSize.Max).testTag("profile_name_row"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.size(48.dp))
                Text(name, style = MaterialTheme.typography.headlineMedium, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).testTag("profile_name").clickable(onClickLabel = AppText.get("Editar apelido")) { editName = true })
                IconButton(onClick = { editName = true }) { Icon(Icons.Rounded.Edit, contentDescription = AppText.get("Editar apelido"), tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
            }
            Pill(AppText.get("Conta local"), icon = Icons.Rounded.Lock)
            photoError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.error, modifier = Modifier.padding(top = 6.dp)) }
        }

        ListGroup(null) { LanguagePreference() }

        // Keep the complete labels readable instead of compressing four chips on a small phone.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 380.dp || LocalDensity.current.fontScale > 1.1f) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatChip(summary.models.toString(), AppText.get("Modelos"), Modifier.weight(1f))
                        StatChip(summary.sliced.toString(), AppText.get("Preparados"), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatChip(summary.sent.toString(), AppText.get("Envios"), Modifier.weight(1f))
                        StatChip(SpoolRules.grams(summary.filamentUsedGrams), AppText.get("Usado"), Modifier.weight(1f), accent = true)
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatChip(summary.models.toString(), AppText.get("Modelos"), Modifier.weight(1f))
                    StatChip(summary.sliced.toString(), AppText.get("Preparados"), Modifier.weight(1f))
                    StatChip(summary.sent.toString(), AppText.get("Envios"), Modifier.weight(1f))
                    StatChip(SpoolRules.grams(summary.filamentUsedGrams), AppText.get("Usado"), Modifier.weight(1f), accent = true)
                }
            }
        }

        ListGroup(AppText.get("Impressão")) {
            ListGroupRow(AppText.get("Histórico de impressão"), Icons.Rounded.History, onHistory, trailing = summary.history.takeIf { it > 0 }?.toString())
            HairlineDivider()
            ListGroupRow(AppText.get("Envios"), Icons.AutoMirrored.Rounded.Send, onSentQueue, trailing = summary.sent.takeIf { it > 0 }?.toString())
            HairlineDivider()
            ListGroupRow(AppText.get("Filamentos"), QiwiIcons.Spool, onFilaments, trailing = PtText.count(summary.spools, "rolo", "rolos"))
        }

        ListGroup(AppText.get("Biblioteca")) {
            ListGroupRow(AppText.get("Vistos recentemente"), Icons.Rounded.Schedule, onRecent)
            HairlineDivider()
            ListGroupRow(AppText.get("Favoritos"), Icons.Rounded.Favorite, onFavorites, trailing = summary.favorites.takeIf { it > 0 }?.toString())
            HairlineDivider()
            ListGroupRow(AppText.get("Coleções"), Icons.Rounded.Folder, onCollections, trailing = summary.collections.takeIf { it > 0 }?.toString())
            if (summary.favoriteModels.isNotEmpty() || summary.collectionCovers.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    if (summary.favorites > 0) {
                        item { CoverTile(AppText.get("Favoritos"), "${summary.favorites}", summary.favoriteModels.firstOrNull(), onFavorites) }
                    }
                    items(summary.collectionCovers, key = { it.first.id }) { (col, cover) ->
                        CoverTile(col.name, "${col.modelCount}", cover, onCollections)
                    }
                }
            }
        }

        ListGroup("App") {
            ListGroupRow(stringResource(R.string.title_settings), Icons.Rounded.Settings, onSettings, subtitle = AppText.get("Aparência, catálogos e segurança"))
            HairlineDivider()
            ListGroupRow(AppText.get("Ajuda e sobre"), Icons.Rounded.Info, onAbout)
        }

        Text(
            AppText.get("QIWI Maker · versão {0}", BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.labelSmall,
            color = c.textSecondary.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        )
    }

    if (editName) {
        NameDialog(AppText.get("Apelido"), summary.nickname, AppText.get("Salvar"), onDismiss = { editName = false }) { n ->
            editName = false
            vm.setNickname(n)
        }
    }
}

@Composable
private fun CoverTile(title: String, count: String, cover: LibraryModel?, onClick: () -> Unit) {
    Column(Modifier.width(112.dp).clip(QiwiShapes.tile).clickable(onClick = onClick)) {
        Box(Modifier.size(112.dp).clip(QiwiShapes.tile)) {
            if (cover != null) ModelThumb(cover) else PlaceholderArt(title, app.qiwi.q2.android.ui.components.DomainIcons.Cube, null)
            ImageTag(count, Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
        Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
    }
}

// ------------------------------------------------------------------ Favoritos

@Composable
fun FavoritesScreen(onBack: () -> Unit, onOpenModel: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: FavoritesViewModel = viewModel(factory = vmFactory { FavoritesViewModel(container.library, container.settings) })
    val items by vm.items.collectAsStateWithLifecycle()
    DeepScreen(stringResource(R.string.title_favorites), onBack) { padding ->
        val list = items
        when {
            list == null -> LoadingState(modifier = Modifier.padding(padding))
            list.isEmpty() -> IllustratedEmptyState(
                AppText.get("Nenhum favorito ainda"),
                AppText.get("Toque no coração de um modelo para guardá-lo aqui."),
                EmptyArt.FAVORITES,
                modifier = Modifier.padding(padding),
            )
            else -> LazyVerticalGrid(
                columns = savedModelsColumns(),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list.size, key = { list[it].id }) { i ->
                    val m = list[i]
                    ModelCard(m, isFavorite = true, onClick = { onOpenModel(m.id) }, onToggleFavorite = { vm.unfavorite(m.id) })
                }
            }
        }
    }
}

/** Same local library as Recentes, with an explicit destination and chronological order. */
@Composable
fun RecentModelsScreen(onBack: () -> Unit, onOpenModel: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: RecentModelsViewModel = viewModel(factory = vmFactory { RecentModelsViewModel(container.library) })
    val models by vm.models.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    DeepScreen(AppText.get("Vistos recentemente"), onBack) { padding ->
        val list = models
        when {
            list == null -> LoadingState(modifier = Modifier.padding(padding))
            list.isEmpty() -> IllustratedEmptyState(
                AppText.get("Nada por aqui"), AppText.get("Esta lista ainda está vazia."), EmptyArt.FAVORITES,
                modifier = Modifier.padding(padding),
            )
            else -> LazyVerticalGrid(
                columns = savedModelsColumns(),
                modifier = Modifier.fillMaxSize().padding(padding).testTag("recent_models_grid"),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list.size, key = { list[it].id }) { i ->
                    val m = list[i]
                    val favorite = m.id in favorites
                    ModelCard(m, favorite, onClick = { onOpenModel(m.id) }, onToggleFavorite = { vm.setFavorite(m.id, !favorite) })
                }
            }
        }
    }
}

@Composable
private fun savedModelsColumns(): GridCells =
    GridCells.Adaptive(if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 200.dp else 144.dp)

// ------------------------------------------------------------------ Coleções

@Composable
fun CollectionsScreen(onBack: () -> Unit, onOpenCollection: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: CollectionsViewModel = viewModel(factory = vmFactory { CollectionsViewModel(container.library) })
    val cols by vm.collections.collectAsStateWithLifecycle()
    val models by container.library.observeModels().collectAsStateWithLifecycle(initialValue = emptyList())
    val byId = models.associateBy { it.id }
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    DeepScreen(
        stringResource(R.string.title_collections),
        onBack,
        actions = { IconButton(onClick = { creating = true }) { Icon(Icons.Rounded.Add, contentDescription = AppText.get("Nova coleção")) } },
    ) { padding ->
        val list = cols
        when {
            list == null -> LoadingState(modifier = Modifier.padding(padding))
            list.isEmpty() -> IllustratedEmptyState(
                AppText.get("Nenhuma coleção"),
                AppText.get("Agrupe modelos por projeto, material ou ocasião."),
                EmptyArt.BOX,
                actions = listOf(EmptyAction(AppText.get("Criar coleção")) { creating = true }),
                modifier = Modifier.padding(padding),
            )
            else -> LazyVerticalGrid(
                columns = savedModelsColumns(),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list.size, key = { list[it].id }) { i ->
                    val col = list[i]
                    CollectionCard(col, col.coverModelId?.let { byId[it] }, { onOpenCollection(col.id) }, { renaming = col.id }, { deleting = col.id })
                }
            }
        }
    }

    if (creating) {
        NameDialog(AppText.get("Nova coleção"), "", AppText.get("Criar"), onDismiss = { creating = false }) { name ->
            creating = false
            vm.create(name)
        }
    }
    val renameId = renaming
    if (renameId != null) {
        val current = cols?.firstOrNull { it.id == renameId }?.name.orEmpty()
        NameDialog(AppText.get("Renomear coleção"), current, AppText.get("Salvar"), onDismiss = { renaming = null }) { name ->
            renaming = null
            vm.rename(renameId, name)
        }
    }
    val deleteId = deleting
    if (deleteId != null) {
        val name = cols?.firstOrNull { it.id == deleteId }?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(AppText.get("Apagar coleção?")) },
            text = { Text(AppText.get("A coleção \"{0}\" será apagada. Os modelos continuam na biblioteca.", name)) },
            confirmButton = { TextButton(onClick = { deleting = null; vm.delete(deleteId) }) { Text(AppText.get("Apagar")) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun CollectionCard(c: CollectionWithCount, cover: LibraryModel?, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val colors = QiwiTheme.colors
    Column(Modifier.clip(QiwiShapes.card).background(colors.surface).border(1.dp, colors.glow, QiwiShapes.card).clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            if (cover != null) ModelThumb(cover) else PlaceholderArt(c.name, Icons.Rounded.Folder, AppText.get("Coleção vazia"))
            ImageTag("${c.modelCount}", Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = onRename) { Icon(Icons.Rounded.Edit, contentDescription = AppText.get("Renomear {0}", c.name), tint = colors.textSecondary) }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, contentDescription = AppText.get("Apagar {0}", c.name), tint = colors.textSecondary) }
        }
    }
}

@Composable
fun CollectionDetailScreen(collectionId: String, onBack: () -> Unit, onOpenModel: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: CollectionDetailViewModel = viewModel(
        key = "collection-$collectionId",
        factory = vmFactory { CollectionDetailViewModel(collectionId, container.library) },
    )
    val col by vm.collection.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    DeepScreen(col?.name ?: stringResource(R.string.title_collection), onBack) { padding ->
        val list = models
        when {
            list == null -> LoadingState(modifier = Modifier.padding(padding))
            list.isEmpty() -> IllustratedEmptyState(
                AppText.get("Coleção vazia"),
                AppText.get("Adicione modelos pelo botão \"Coleções\" no detalhe."),
                EmptyArt.BOX,
                modifier = Modifier.padding(padding),
            )
            else -> LazyVerticalGrid(
                columns = savedModelsColumns(),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list.size, key = { list[it].id }) { i ->
                    val m = list[i]
                    Column {
                        val favorite = m.id in favorites
                        ModelCard(m, isFavorite = favorite, onClick = { onOpenModel(m.id) }, onToggleFavorite = { vm.setFavorite(m.id, !favorite) })
                        TextButton(onClick = { vm.remove(m.id) }) { Text(AppText.get("Remover da coleção")) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Histórico

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit, onPrepareAgain: (String) -> Unit = {}, initialFilter: HistoryFilter = HistoryFilter.ALL) {
    val container = LocalAppContainer.current
    val vm: HistoryViewModel = viewModel(factory = vmFactory { HistoryViewModel(
            container.history, container.printers, container.library, container.importer, container.intake,
            java.io.File(container.filesDir, "gcode/sliced"),
        ) })
    val state by vm.state.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var applied by rememberSaveable { mutableStateOf(false) }
    val reprintMsg by vm.reprintMessage.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(reprintMsg) {
        reprintMsg?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show(); vm.consumeReprintMessage() }
    }
    if (!applied) {
        applied = true
        if (initialFilter != HistoryFilter.ALL) vm.setFilter(initialFilter)
    }
    DeepScreen(stringResource(R.string.title_history), onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabChips(
                HistoryFilter.entries.map { it.label },
                HistoryFilter.entries.indexOf(state.filter),
                { vm.setFilter(HistoryFilter.entries[it]) },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            when {
                state.loading -> LoadingState()
                state.total == 0 -> IllustratedEmptyState(
                    AppText.get("Nenhum registro ainda"),
                    AppText.get("Preparos e envios feitos pelo QIWI Maker aparecem aqui."),
                    EmptyArt.HISTORY,
                )
                state.entries.isEmpty() -> IllustratedEmptyState(AppText.get("Nada com este filtro"), null, EmptyArt.HISTORY)
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.entries, key = { it.id }) { h ->
                        HistoryRow(h, h.modelId?.let { state.models[it] }, printerName(h, state.printerNames)) { selected = h.id }
                    }
                }
            }
        }
    }
    val entry = state.entries.firstOrNull { it.id == selected }
    if (entry != null) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = sheet, containerColor = QiwiTheme.colors.surface) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(entry.filename, style = MaterialTheme.typography.titleLarge)
                KeyValueRow(AppText.get("Estado"), jobStateLabel(entry.state))
                KeyValueRow(AppText.get("Impressora"), printerName(entry, state.printerNames))
                Formatters.dateTime(entry.createdAt)?.let { KeyValueRow(AppText.get("Data"), it) }
                entry.gcodeSha256?.let { KeyValueRow("SHA-256", it) }
                SectionTitle(AppText.get("Parâmetros"))
                HistoryDetails.parse(entry.provenance).forEach { (k, v) -> KeyValueRow(k, v) }
                val modelId = entry.modelId
                if (entry.gcodeSha256 != null) {
                    PrimaryButton(AppText.get("Imprimir de novo"), {
                        selected = null
                        vm.reprint(entry) { if (modelId != null && state.models.containsKey(modelId)) onPrepareAgain(modelId) }
                    }, Modifier.fillMaxWidth())
                }
                if (modelId != null && state.models.containsKey(modelId)) {
                    SecondaryButton(AppText.get("Preparar de novo"), { selected = null; onPrepareAgain(modelId) }, Modifier.fillMaxWidth())
                    Text(
                        AppText.get("Nada é reimpresso sozinho: impressora e arquivo são conferidos de novo."),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private fun printerName(h: PrintHistoryEntity, names: Map<String, String>): String =
    if (h.printerId.isBlank()) AppText.get("Sem impressora") else names[h.printerId] ?: AppText.get("Impressora removida")

@Composable
private fun HistoryRow(h: PrintHistoryEntity, model: LibraryModel?, printer: String, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    QiwiCard(onClick = onClick, contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(QiwiShapes.tile)) {
                if (model != null) ModelThumb(model) else PlaceholderArt(h.filename, app.qiwi.q2.android.ui.components.DomainIcons.Layers, null)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(model?.let { app.qiwi.q2.android.ui.models.CleanTitle.of(it.title, it.author) } ?: h.filename, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(jobStateLabel(h.state), printer, Formatters.dateTime(h.createdAt)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                    maxLines = 2,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.textSecondary)
        }
    }
}

// ------------------------------------------------------------------ Sobre/Legal

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var notices by remember { mutableStateOf<String?>(null) }
    var showNotices by remember { mutableStateOf(false) }
    LaunchedEffect(showNotices) {
        if (showNotices) notices = withContext(Dispatchers.IO) {
            context.assets.open("project-license.txt").bufferedReader().use { it.readText() } + "\n\n" +
                context.assets.open("slicer-local/LICENSE-NOTICE.txt").bufferedReader().use { it.readText() } + "\n\n" +
                context.assets.open("qidi-artwork/NOTICE.txt").bufferedReader().use { it.readText() } + "\n\n" +
                context.assets.open("qidi-artwork/LICENSE-AGPL-3.0.txt").bufferedReader().use { it.readText() } + "\n\n" +
                listOf("NOTICE.txt", "LICENSE-APACHE-2.0.txt", "LICENSE-MPL-2.0.txt", "SLICER-SUPPLEMENT.txt")
                    .joinToString("\n\n") { name -> context.assets.open("third-party/$name").bufferedReader().use { it.readText() } }
        }
    }
    DeepScreen(stringResource(R.string.title_about), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                SectionTitle(stringResource(R.string.app_name))
                KeyValueRow(AppText.get("Versão"), "${BuildConfig.VERSION_NAME} · ${BuildConfig.SOURCE_REVISION}")
                app.qiwi.q2.android.update.UpdateControls()
                KeyValueRow(AppText.get("Desenvolvedor"), "Rahdixz")
                KeyValueRow(AppText.get("Foto da impressora"), "QIDIStudio · github.com/QIDITECH")
                Text(
                    AppText.get("QIWI Maker é um projeto independente, sem afiliação com QIDI Tech, Bambu Lab, MakerWorld ou Creality."),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    AppText.get("Nomes de marcas pertencem aos seus donos e aparecem apenas para identificar compatibilidade e origem de links."),
                    style = MaterialTheme.typography.bodySmall,
                    color = QiwiTheme.colors.textSecondary,
                )
            }
            SectionCard {
                SectionTitle(AppText.get("Segurança"))
                Text(
                    AppText.get("Leituras são somente leitura por padrão. Ações físicas exigem a trava de segurança liberada, ") +
                        AppText.get("status recente e confirmação explícita. Upload nunca inicia a impressão."),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            SectionCard {
                SectionTitle(AppText.get("Privacidade"))
                Text(AppText.get("Sua biblioteca, preferências e chaves ficam neste aparelho."))
                Text(AppText.get("Ao abrir catálogos, o app se conecta aos sites de origem e aos servidores de imagens."))
                Text(AppText.get("O envio a um servidor de fatiamento exige sua configuração e autorização."))
                Text(AppText.get("Você pode exportar ou apagar seus dados em Configurações › Privacidade."))
            }
            SectionCard {
                SectionTitle(AppText.get("Comunidade"))
                Text(AppText.get("Projeto de código aberto, fornecido sem garantias. Confira os arquivos e acompanhe sua impressora."))
                TextButton(onClick = { app.qiwi.q2.android.ui.navigation.ExternalLinks.open(context, "https://github.com/dxz00001/qiwi-maker/issues") }) {
                    Text(AppText.get("Ajuda da comunidade no GitHub"))
                }
            }
            SectionCard {
                SectionTitle(AppText.get("Licenças de terceiros"))
                LICENSES.forEach { (name, license) -> KeyValueRow(name, license) }
                KeyValueRow("Kiri:Moto / GridSpace", "MIT")
                TextButton(onClick = { showNotices = true }) { Text(AppText.get("Ver licenças completas")) }
            }
        }
    }
    if (showNotices) AlertDialog(
        onDismissRequest = { showNotices = false },
        title = { Text(AppText.get("Licenças de terceiros")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            androidx.compose.foundation.text.selection.SelectionContainer { Text(notices ?: AppText.get("Carregando…"), style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { TextButton(onClick = { showNotices = false }) { Text(AppText.get("Fechar")) } },
    )
}

private val LICENSES = listOf(
    "AndroidX (Core, Activity, Lifecycle, Navigation, Room, DataStore, Browser, SplashScreen)" to "Apache-2.0",
    "Jetpack Compose e Material 3" to "Apache-2.0",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache-2.0",
    "OkHttp e Okio" to "Apache-2.0",
)
