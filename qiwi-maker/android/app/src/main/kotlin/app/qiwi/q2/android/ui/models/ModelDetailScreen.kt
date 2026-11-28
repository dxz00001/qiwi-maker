package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.util.PtText
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.label
import app.qiwi.q2.android.ui.components.BottomActionBar
import app.qiwi.q2.android.ui.components.EmptyState
import app.qiwi.q2.android.ui.components.ImageTag
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.InitialsAvatar
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.MetricTile
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.TabChips
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.ExternalLinks
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.CancellationException

private val DETAIL_TABS get() = listOf(AppText.get("Visão geral"), AppText.get("Placas"), AppText.get("Arquivo"), AppText.get("Notas"))

@Composable
fun ModelDetailScreen(
    modelId: String,
    onBack: () -> Unit,
    onPrepare: (String) -> Unit,
    onOpenCollections: () -> Unit,
) {
    val container = LocalAppContainer.current
    val vm: ModelDetailViewModel = viewModel(key = "model-$modelId", factory = vmFactory { ModelDetailViewModel(modelId, container.library) })
    val state by vm.state.collectAsStateWithLifecycle()
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(deleted) { if (deleted) onBack() }

    val model = state.model
    val importActions = rememberImportActions(attachToModelId = if (model?.isLinkOnly == true) model.id else null)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (model != null) {
                BottomActionBar {
                    val url = model.canonicalUrl
                    ModelShareButton(url, model.title)
                    when {
                        model.hasGeometry || model.isGcode -> PrimaryButton(
                            text = AppText.get("Imprimir na Q2"),
                            onClick = { container.intake.requestQuickPrint(model.id) },
                            modifier = Modifier.weight(1f),
                        )
                        // Link de catálogo conhecido: o QIWI baixa sozinho (sem abrir o site).
                        model.isLinkOnly && url != null && app.qiwi.q2.android.catalog.CatalogSource.entries.any { it.modelSource == model.source } -> PrimaryButton(
                            text = AppText.get("Imprimir na Q2"),
                            onClick = {
                                val src = app.qiwi.q2.android.catalog.CatalogSource.entries.first { it.modelSource == model.source }
                                container.autoPrint.start(app.qiwi.q2.android.catalog.feed.AutoPrintRequest(src, url, model.title, model.author, model.license))
                            },
                            modifier = Modifier.weight(1f),
                        )
                        model.isLinkOnly && url != null -> PrimaryButton(
                            text = AppText.get("Abrir no site"),
                            onClick = { ExternalLinks.open(context, url) },
                            modifier = Modifier.weight(1f),
                        )
                        else -> PrimaryButton(AppText.get("Importar arquivo"), importActions.pickFiles, Modifier.weight(1f))
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(modifier = Modifier.padding(padding))
            model == null -> EmptyState(AppText.get("Modelo não encontrado"), AppText.get("Ele pode ter sido apagado."), emptyList(), modifier = Modifier.padding(padding))
            else -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                Hero(model, onBack, state.isFavorite, vm::toggleFavorite)
                DetailBody(model, state, vm, onOpenCollections, importActions, onDelete = { confirmDelete = true })
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(AppText.get("Apagar da biblioteca?")) },
            text = { Text(AppText.get("O item e o arquivo copiado para o QIWI Maker serão apagados deste aparelho. O arquivo original não é afetado.")) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(AppText.get("Apagar")) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
private fun Hero(model: LibraryModel, onBack: () -> Unit, isFavorite: Boolean, onToggleFavorite: () -> Unit) {
    val repo = LocalAppContainer.current.thumbnails
    val plates by produceState<List<Pair<Int, ImageBitmap>>>(initialValue = emptyList(), model.sha256, model.localPath) {
        value = try {
            repo.plateThumbnails(model.localPath, model.sha256).map { (id, b) -> id to b.asImageBitmap() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }
    val pageCount = 1 + plates.size
    val pager = rememberPagerState(pageCount = { pageCount })
    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(QiwiTheme.colors.surfaceRaised)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (page == 0) {
                ModelThumb(model)
            } else {
                val (id, img) = plates[page - 1]
                Box(Modifier.fillMaxSize()) {
                    Image(img, contentDescription = AppText.get("Placa {0}", id), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    ImageTag(AppText.get("Placa {0}", id), Modifier.align(Alignment.BottomStart).padding(12.dp))
                }
            }
        }
        IconButton(
            onClick = onBack,
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0x99000000), contentColor = Color.White),
            modifier = Modifier.statusBarsPadding().padding(8.dp),
        ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        IconButton(
            onClick = onToggleFavorite,
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0x99000000), contentColor = Color.White),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
        ) {
            Icon(
                if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (isFavorite) AppText.get("Remover dos favoritos") else AppText.get("Adicionar aos favoritos"),
                tint = if (isFavorite) QiwiTheme.colors.accent else Color.White,
            )
        }
        if (pageCount > 1) {
            Row(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(pageCount) { i ->
                    Box(
                        Modifier.size(if (i == pager.currentPage) 10.dp else 7.dp).clip(CircleShape)
                            .background(if (i == pager.currentPage) Color.White else Color(0x88FFFFFF)),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailBody(
    model: LibraryModel,
    state: ModelDetailUiState,
    vm: ModelDetailViewModel,
    onOpenCollections: () -> Unit,
    importActions: ImportActions,
    onDelete: () -> Unit,
) {
    val c = QiwiTheme.colors
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val insp = model.inspection
    val target = TargetPrinterProfile.QIDI_Q2

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(CleanTitle.of(model.title, model.author), style = MaterialTheme.typography.headlineMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            InitialsAvatar(model.author ?: model.source.label, size = 28.dp)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(model.author ?: AppText.get("Autor desconhecido"), style = MaterialTheme.typography.titleSmall)
                Text(
                    model.source.label + (model.license?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InfoChip(model.format.label())
            if (model.isDemo) InfoChip(AppText.get("Demonstração"))
            insp?.plateIds?.takeIf { it.isNotEmpty() }?.let { InfoChip(PtText.count(it.size, "placa", "placas")) }
            if (insp?.hasDimensions == true) {
                InfoChip(Formatters.dimensions(insp.sizeXmm ?: 0.0, insp.sizeYmm ?: 0.0, insp.sizeZmm ?: 0.0))
            }
            when (insp?.fitsTarget) {
                true -> InfoChip(AppText.get("Cabe na {0} ✓", target.displayName), positive = true)
                false -> InfoChip(AppText.get("Não cabe na {0} ✗", target.displayName), negative = true)
                null -> Unit
            }
        }
        TabChips(DETAIL_TABS, tab, { tab = it })

        when (tab) {
            0 -> Overview(model, state, vm, onOpenCollections, importActions, onDelete)
            1 -> PlatesTab(model)
            2 -> {
                if (model.localPath != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MetricTile(Formatters.bytes(model.sizeBytes) ?: "—", AppText.get("Tamanho"), Modifier.weight(1f))
                        MetricTile(model.format.label(), AppText.get("Formato"), Modifier.weight(1f))
                    }
                    model.sha256?.let { QiwiCard { KeyValueRow("SHA-256", it) } }
                    InspectionReport(insp)
                } else {
                    InfoBanner(AppText.get("Sem arquivo neste aparelho."))
                }
            }
            else -> NotesTab(model, vm)
        }
    }
}

@Composable
private fun InfoChip(text: String, positive: Boolean = false, negative: Boolean = false) {
    val c = QiwiTheme.colors
    app.qiwi.q2.android.ui.components.Pill(
        text,
        tone = when {
            positive -> app.qiwi.q2.android.ui.components.PillTone.ACCENT
            negative -> app.qiwi.q2.android.ui.components.PillTone.ERROR
            else -> app.qiwi.q2.android.ui.components.PillTone.NEUTRAL
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Overview(
    model: LibraryModel,
    state: ModelDetailUiState,
    vm: ModelDetailViewModel,
    onOpenCollections: () -> Unit,
    importActions: ImportActions,
    onDelete: () -> Unit,
) {
    val c = QiwiTheme.colors
    val context = LocalContext.current
    var newCollection by rememberSaveable { mutableStateOf(false) }

    if (model.isDemo) InfoBanner(model.notes.ifBlank { AppText.get("Modelo de demonstração (fictício).") })
    if (model.inspection?.isForeignPrinter == true) WarningBanner(FOREIGN_PROFILE_MESSAGE)
    when {
        model.isLinkOnly -> {
            WarningBanner(AppText.get("Este item é só um link: o arquivo ainda não está no QIWI Maker. {0}, ou importe o arquivo baixado.", ExternalLinks.DOWNLOAD_HINT))
            SecondaryButton(AppText.get("Importar arquivo"), importActions.pickFiles, Modifier.fillMaxWidth())
        }
        model.localPath == null -> {
            InfoBanner(AppText.get("Arquivo não disponível neste aparelho. Importe um STL/3MF para preparar a impressão."))
            SecondaryButton(AppText.get("Importar arquivo"), importActions.pickFiles, Modifier.fillMaxWidth())
        }
    }
    QiwiCard {
        SectionTitle(AppText.get("Origem"))
        KeyValueRow(AppText.get("Fonte"), model.source.label)
        KeyValueRow(AppText.get("Autor"), model.author ?: AppText.get("Desconhecido"))
        KeyValueRow(AppText.get("Licença"), model.license ?: AppText.get("Não informada — confira no site de origem"))
        model.profileId?.let { KeyValueRow(AppText.get("Perfil publicado"), AppText.get("#{0} (do autor; não validado para a Q2)", it)) }
        Formatters.dateTime(model.createdAt)?.let { KeyValueRow(AppText.get("Adicionado em"), it) }
        val url = model.canonicalUrl
        if (url != null) SecondaryButton(AppText.get("Abrir link original"), { ExternalLinks.open(context, url) }, Modifier.fillMaxWidth())
    }
    QiwiCard {
        SectionTitle(AppText.get("Coleções"))
        if (state.collections.isEmpty()) {
            Text(AppText.get("Você ainda não tem coleções."), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.collections.forEach { col ->
                val member = col.id in state.memberOf
                FilterChip(selected = member, onClick = { vm.setInCollection(col.id, !member) }, label = { Text(col.name) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { newCollection = true }, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Text(AppText.get("Nova coleção"))
            }
            TextButton(onClick = onOpenCollections, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Gerenciar coleções")) }
        }
    }
    TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = MinTouchTarget)) {
        Icon(Icons.Rounded.Delete, contentDescription = null, tint = c.error)
        Spacer(Modifier.width(6.dp))
        Text(AppText.get("Apagar da biblioteca"), color = c.error)
    }
    if (newCollection) {
        NameDialog(
            title = AppText.get("Nova coleção"),
            initial = "",
            confirmLabel = AppText.get("Criar e adicionar"),
            onDismiss = { newCollection = false },
            onConfirm = { name ->
                newCollection = false
                vm.createCollectionWithModel(name)
            },
        )
    }
}

@Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
private fun PlatesTab(model: LibraryModel) {
    val repo = LocalAppContainer.current.thumbnails
    val plates by produceState<List<Pair<Int, ImageBitmap>>>(initialValue = emptyList(), model.sha256) {
        value = try {
            repo.plateThumbnails(model.localPath, model.sha256).map { (id, b) -> id to b.asImageBitmap() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }
    val ids = model.inspection?.plateIds.orEmpty().ifEmpty { listOf(1) }
    ids.forEach { id ->
        val img = plates.firstOrNull { it.first == id }?.second
        QiwiCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(84.dp).clip(QiwiShapes.tile).background(QiwiTheme.colors.surfaceRaised)) {
                    if (img != null) Image(img, contentDescription = AppText.get("Placa {0}", id), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else ModelThumb(model)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(AppText.get("Placa {0}", id), style = MaterialTheme.typography.titleMedium)
                    val insp = model.inspection
                    if (ids.size == 1 && insp?.hasDimensions == true) {
                        Text(
                            Formatters.dimensions(insp.sizeXmm ?: 0.0, insp.sizeYmm ?: 0.0, insp.sizeZmm ?: 0.0),
                            style = MaterialTheme.typography.bodySmall,
                            color = QiwiTheme.colors.textSecondary,
                        )
                    }
                    insp?.objectCount?.takeIf { ids.size == 1 }?.let {
                        Text(PtText.count(it, "objeto", "objetos"), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                    }
                    if (id in insp?.embeddedGcodePlates.orEmpty()) {
                        Text(AppText.get("Arquivo G-code embutido de outra máquina: será ignorado"), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.warning)
                    }
                }
            }
        }
    }
}

@Composable
private fun NotesTab(model: LibraryModel, vm: ModelDetailViewModel) {
    var notes by rememberSaveable(model.id) { mutableStateOf(model.notes) }
    val notesSaved by vm.notesSaved.collectAsStateWithLifecycle()
    QiwiCard {
        SectionTitle(AppText.get("Notas pessoais"))
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it; vm.notesEdited() },
            label = { Text(AppText.get("Notas (só neste aparelho)")) },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        SecondaryButton(
            text = if (notesSaved && notes == model.notes) AppText.get("Notas salvas") else AppText.get("Salvar notas"),
            onClick = { vm.saveNotes(notes) },
            enabled = notes != model.notes,
        )
    }
}

/** Diálogo com um campo de nome (coleções). */
@Composable
fun NameDialog(title: String, initial: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                label = { Text(AppText.get("Nome")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppText.get("Cancelar")) } },
    )
}
