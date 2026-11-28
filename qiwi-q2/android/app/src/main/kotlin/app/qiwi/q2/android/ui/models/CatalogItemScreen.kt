package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.android.catalog.feed.AutoPrintOption
import app.qiwi.q2.android.ui.components.PrintEstimateDetails
import app.qiwi.q2.android.catalog.feed.AutoPrintRequest
import app.qiwi.q2.android.catalog.feed.AutoPrintState
import app.qiwi.q2.android.catalog.feed.CatalogDetail
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.FeedMix
import app.qiwi.q2.android.ui.components.BottomActionBar
import app.qiwi.q2.android.ui.components.PrimaryButton
import androidx.compose.runtime.LaunchedEffect
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.SkeletonBox
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme

/** Modos do navegador visível aberto a partir do feed/impressão. */
object BrowserMode {
    const val BROWSE = "browse"
    const val LOGIN = "login"
    const val VERIFY = "verify"
    const val PRINT = "print"
}

/**
 * Detalhe NATIVO de um modelo de catálogo (antes de baixar): galeria, título, autor, descrição curta,
 * curtidas/downloads, licença, "Ver no site" discreto e o botão grande "Imprimir na Q2".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CatalogItemScreen(
    sourceId: String,
    url: String,
    fallbackTitle: String?,
    fallbackImage: String?,
    onBack: () -> Unit,
    onOpenSite: (source: String, url: String, mode: String) -> Unit,
) {
    val source = CatalogSource.fromId(sourceId) ?: CatalogSource.MAKERWORLD
    val container = LocalAppContainer.current
    val vm: CatalogItemViewModel = viewModel(key = "catalog-item-$url", factory = vmFactory { CatalogItemViewModel(container.catalogFeeds, source, url) })
    val state by vm.state.collectAsStateWithLifecycle()
    val community by vm.community.collectAsStateWithLifecycle()
    val communityLoading by vm.communityLoading.collectAsStateWithLifecycle()
    val communityError by vm.communityError.collectAsStateWithLifecycle()
    val auto by container.autoPrint.state.collectAsStateWithLifecycle()
    val c = QiwiTheme.colors
    val detail = (state as? DetailUi.Loaded)?.detail ?: (state as? DetailUi.Failed)?.previous
    val images = app.qiwi.q2.android.catalog.CatalogImageUrls.gallery(detail?.images.orEmpty(), fallbackImage)
    var selectedVariant by rememberSaveable(url) { mutableStateOf<String?>(null) }
    val title = detail?.title ?: fallbackTitle ?: AppText.get("Modelo do {0}", source.label)
    val working = auto is AutoPrintState.Working
    var choosingProfile by rememberSaveable(url) { mutableStateOf(false) }
    if (choosingProfile) {
        PrintProfileSheet(detail?.variants.orEmpty(), selectedVariant, title, images.firstOrNull(),
            app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(source) + "/",
            loading = state is DetailUi.Loading,
            onDismiss = { choosingProfile = false },
            onContinue = { profile ->
                choosingProfile = false
                selectedVariant = profile
                container.autoPrint.start(AutoPrintRequest(source, url, title, detail?.author, detail?.license, profileId = profile))
            },
        )
    }

    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), bottomBar = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            BottomActionBar(Modifier.widthIn(max = 960.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val print: @Composable (Modifier) -> Unit = { modifier ->
                        PrimaryButton(
                            text = AppText.get("Preparar para imprimir"),
                            onClick = { choosingProfile = true },
                            enabled = !working,
                            modifier = modifier,
                        )
                    }
                    val buttonWidth = 208.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                    if (maxWidth >= 108.dp + buttonWidth) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Row { CatalogModelActions(source, url, title) }
                            print(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                CatalogModelActions(source, url, title)
                            }
                            print(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }) { contentPadding ->
    BoxWithConstraints(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.TopCenter) {
        val heroHeight = minOf(maxWidth, maxHeight * 0.6f, 520.dp).coerceAtLeast(160.dp)
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Box(Modifier.fillMaxWidth().height(heroHeight).background(c.surfaceRaised)) {
                if (images.isEmpty()) {
                    if (state is DetailUi.Loading) SkeletonBox(Modifier.fillMaxSize())
                } else {
                    ModelPhotoGallery(images, app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(source) + "/", Modifier.fillMaxSize(), previewUrl = fallbackImage)
                }
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.statusBarsPadding().padding(8.dp).clip(CircleShape).background(c.surface.copy(alpha = 0.8f)),
                ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Voltar")) }
                Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ModelShareButton(url, title, Modifier.clip(CircleShape).background(c.surface.copy(alpha = 0.8f)))
                    Box {
                        var more by remember { mutableStateOf(false) }
                        IconButton(onClick = { more = true }, modifier = Modifier.clip(CircleShape).background(c.surface.copy(alpha = 0.8f))) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = AppText.get("Mais opções"))
                        }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text(AppText.get("Ver no site")) }, onClick = { more = false; onOpenSite(source.id, url, BrowserMode.BROWSE) })
                            DropdownMenuItem(text = { Text(AppText.get("Atualizar detalhes")) }, onClick = { more = false; vm.load() })
                        }
                    }
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(source.label, style = MaterialTheme.typography.labelLarge, color = c.accentText)
                Text(title, style = MaterialTheme.typography.headlineSmall)
                detail?.author?.let { Text(AppText.get("por {0}", it), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
                if (detail != null) {
                    Metrics(detail)
                    ModelVariants(detail.variants, selectedVariant, { selectedVariant = it }, app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(source) + "/")
                }
                when (val s = state) {
                    DetailUi.Loading -> {
                        Text(AppText.get("Carregando…"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is DetailUi.Failed -> when (s.kind) {
                        FailureKind.CHALLENGE -> WarningBanner(AppText.get("{0} pede verificação. Abra o site, resolva e volte.", source.label))
                        FailureKind.LOGIN -> WarningBanner(AppText.get("{0} pediu login para mostrar este modelo.", source.label))
                        else -> WarningBanner(AppText.get("Não deu para carregar os detalhes. Você ainda pode imprimir."))
                    }
                    is DetailUi.Loaded -> Unit
                }
                detail?.description?.let { ModelDescription(it) }
                detail?.license?.let { Text(AppText.get("Licença: {0}", it), style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
                if (detail != null || community != null || communityLoading) ModelCommunitySection(community ?: detail?.community ?: app.qiwi.q2.android.catalog.feed.CatalogCommunity(), source.label,
                    onLoadReviews = vm::loadCommunity, loading = communityLoading, error = communityError,
                    onLoadMoreReviews = vm::loadMoreCommunity,
                    referer = app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(source) + "/",
                ) { onOpenSite(source.id, url, BrowserMode.BROWSE) }
                if (state is DetailUi.Failed) TextButton(onClick = vm::load) { Text(AppText.get("Tentar de novo")) }
            }
        }
    }
    }
}

@Composable
internal fun ModelDescription(description: String) {
    var expanded by rememberSaveable(description) { mutableStateOf(false) }
    var overflow by remember(description) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("model_description"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(AppText.get("Descrição"), style = MaterialTheme.typography.titleMedium)
        Text(description, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
        if (expanded || overflow) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("toggle_model_description")) {
            Text(if (expanded) AppText.get("Mostrar menos") else AppText.get("Mais"))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Metrics(d: CatalogDetail) {
    val c = QiwiTheme.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FeedMix.compact(d.likes)?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Favorite, contentDescription = AppText.get("Curtidas"), tint = c.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp)); Text(it, style = MaterialTheme.typography.labelLarge)
            }
        }
        FeedMix.compact(d.downloads)?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(QiwiIcons.Download, contentDescription = "Downloads", tint = c.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp)); Text(it, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Sobreposição global do "Imprimir na Q2" automático: progresso, escolha de arquivo, pedido de login,
 * verificação e plano B (página visível com a dica). Montada em QiwiRoot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoPrintOverlay(onOpenSite: (source: String, url: String, mode: String) -> Unit) {
    val container = LocalAppContainer.current
    val state by container.autoPrint.state.collectAsStateWithLifecycle()
    val ctl = container.autoPrint
    // Android 13+: pede a permissão de notificação na 1ª impressão (progresso em segundo plano).
    var askedNotif by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val notifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(state is AutoPrintState.Working) {
        if (state is AutoPrintState.Working && !askedNotif && android.os.Build.VERSION.SDK_INT >= 33) {
            askedNotif = true
            runCatching { notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    // Login/verificação: segue a preferência (perguntar / no app / no meu navegador). Plano B vai DIRETO ao site visível.
    val loginPref = app.qiwi.q2.android.catalog.feed.LoginPref.of(container.settings.settings.collectAsStateWithLifecycle(initialValue = null).value?.loginMode)
    val appContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(state, loginPref) {
        when (val s = state) {
            is AutoPrintState.NeedsLogin -> when (app.qiwi.q2.android.catalog.feed.LoginChoice.route(loginPref)) {
                app.qiwi.q2.android.catalog.feed.LoginRoute.InApp -> { ctl.dismiss(); onOpenSite(s.request.source.id, s.loginUrl, BrowserMode.LOGIN) }
                app.qiwi.q2.android.catalog.feed.LoginRoute.InBrowser -> {
                    ctl.dismiss()
                    if (PhoneBrowser.open(appContext, app.qiwi.q2.android.catalog.feed.LoginChoice.browserUrl(s.request.source, s.request.pageUrl))) container.externalBrowse.opened()
                }
                app.qiwi.q2.android.catalog.feed.LoginRoute.Ask -> Unit // o diálogo abaixo pergunta
            }
            is AutoPrintState.NeedsVerification -> when (app.qiwi.q2.android.catalog.feed.LoginChoice.route(loginPref)) {
                app.qiwi.q2.android.catalog.feed.LoginRoute.InApp -> { ctl.dismiss(); onOpenSite(s.request.source.id, s.pageUrl, BrowserMode.VERIFY) }
                app.qiwi.q2.android.catalog.feed.LoginRoute.InBrowser -> {
                    ctl.dismiss()
                    if (PhoneBrowser.open(appContext, app.qiwi.q2.android.catalog.feed.LoginChoice.browserUrl(s.request.source, s.request.pageUrl))) container.externalBrowse.opened()
                }
                app.qiwi.q2.android.catalog.feed.LoginRoute.Ask -> Unit
            }
            is AutoPrintState.Fallback -> { ctl.dismiss(); onOpenSite(s.request.source.id, s.request.pageUrl, BrowserMode.PRINT) }
            else -> Unit
        }
    }
    when (val s = state) {
        is AutoPrintState.Working -> {
            app.qiwi.q2.android.ui.prepare.PrintWorkspace(
                onBack = ctl::dismiss,
                footer = { TextButton(onClick = ctl::dismiss) { Text(AppText.get("Cancelar")) } },
            ) {
                Column(
                    Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    s.request.title?.let { Text(it, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    Text(s.step.label, style = MaterialTheme.typography.labelLarge, color = QiwiTheme.colors.accentText)
                    if (s.fraction != null) {
                        app.qiwi.q2.android.ui.components.ProgressBar(s.fraction)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(s.message, style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
                }
            }
        }
        is AutoPrintState.Choose -> {
            var selected by remember(s) { mutableStateOf(s.options.firstOrNull { it.recommended } ?: s.options.firstOrNull()) }
            val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = ctl::dismiss, sheetState = sheet, containerColor = QiwiTheme.colors.surface) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AppText.get("Qual versão imprimir?"), style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        s.options.forEach { o ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .selectable(selected = selected == o, onClick = { selected = o }, role = Role.RadioButton),
                            ) {
                                RadioButton(selected = selected == o, onClick = null)
                                Column(Modifier.padding(start = 8.dp).weight(1f)) {
                                    Text(o.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    o.detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = QiwiTheme.colors.textSecondary) }
                                    if (o.profileIndex != null || o.estimatedTimeSec != null || o.filamentGrams != null) {
                                        PrintEstimateDetails(o.estimatedTimeSec, o.filamentGrams, originalProfile = true)
                                    }
                                }
                                if (o.recommended) {
                                    Text(
                                        AppText.get("Recomendado"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = QiwiTheme.colors.onAccent,
                                        modifier = Modifier.clip(CircleShape).background(QiwiTheme.colors.accent).padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    PrimaryButton(AppText.get("Continuar"), onClick = { selected?.let(ctl::choose) }, enabled = selected != null, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = ctl::dismiss, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Cancelar")) }
                }
            }
        }
        is AutoPrintState.NeedsLogin, is AutoPrintState.NeedsVerification -> if (loginPref == app.qiwi.q2.android.catalog.feed.LoginPref.ASK) {
            val req = (s as? AutoPrintState.NeedsLogin)?.request ?: (s as AutoPrintState.NeedsVerification).request
            val login = s is AutoPrintState.NeedsLogin
            val url = (s as? AutoPrintState.NeedsLogin)?.loginUrl ?: (s as AutoPrintState.NeedsVerification).pageUrl
            AlertDialog(
                onDismissRequest = ctl::dismiss,
                title = { Text(if (login) AppText.get("{0}: precisa entrar", req.source.label) else AppText.get("{0}: verificação anti-robô", req.source.label)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(AppText.get("Onde você prefere continuar?"))
                        Text(app.qiwi.q2.android.catalog.feed.LoginChoice.BROWSER_NOTE, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                        PrimaryButton(AppText.get("Entrar aqui (no app)"), { ctl.dismiss(); onOpenSite(req.source.id, url, if (login) BrowserMode.LOGIN else BrowserMode.VERIFY) }, Modifier.fillMaxWidth().testTag("login_here"))
                        app.qiwi.q2.android.ui.components.SecondaryButton(AppText.get("Abrir no meu navegador"), {
                            ctl.dismiss()
                            if (PhoneBrowser.open(appContext, app.qiwi.q2.android.catalog.feed.LoginChoice.browserUrl(req.source, req.pageUrl))) container.externalBrowse.opened()
                        }, Modifier.fillMaxWidth().testTag("login_browser"))
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = ctl::dismiss) { Text(AppText.get("Cancelar")) } },
            )
        }
        is AutoPrintState.Failed -> AlertDialog(
            onDismissRequest = ctl::dismiss,
            title = { Text(AppText.get("Não deu para baixar")) },
            text = { Text(s.message) },
            confirmButton = {
                Row {
                    if (s.canOpenPage) TextButton(onClick = { ctl.dismiss(); onOpenSite(s.request.source.id, s.request.pageUrl, BrowserMode.PRINT) }) { Text(AppText.get("Abrir página")) }
                    TextButton(onClick = ctl::retry) { Text(AppText.get("Tentar de novo")) }
                }
            },
            dismissButton = { TextButton(onClick = ctl::dismiss) { Text(AppText.get("Fechar")) } },
        )
        else -> Unit
    }
}
