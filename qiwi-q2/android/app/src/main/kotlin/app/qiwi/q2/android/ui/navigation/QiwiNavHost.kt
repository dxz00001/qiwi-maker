package app.qiwi.q2.android.ui.navigation

import app.qiwi.q2.model.AppText

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.library.NoticeRules
import app.qiwi.q2.android.ui.components.KiwiBackdrop
import kotlinx.coroutines.withTimeoutOrNull
import app.qiwi.q2.android.ui.components.NavGlyph
import app.qiwi.q2.android.ui.components.NavGlyphIcon
import app.qiwi.q2.android.ui.prepare.QuickPrintSheet
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.qiwi.q2.android.R
import app.qiwi.q2.android.catalog.CatalogBrowserScreen
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.ThingDetailScreen
import app.qiwi.q2.android.catalog.ThingiverseSearchScreen
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.ui.components.OfflineBanner
import app.qiwi.q2.android.ui.me.SlicerServerScreen
import app.qiwi.q2.android.ui.devices.AddPrinterScreen
import app.qiwi.q2.android.ui.devices.DevicesScreen
import app.qiwi.q2.android.ui.devices.PrinterDetailScreen
import app.qiwi.q2.android.ui.me.AboutScreen
import app.qiwi.q2.android.ui.me.CollectionDetailScreen
import app.qiwi.q2.android.ui.me.CollectionsScreen
import app.qiwi.q2.android.ui.me.FavoritesScreen
import app.qiwi.q2.android.ui.me.RecentModelsScreen
import app.qiwi.q2.android.ui.me.HistoryScreen
import app.qiwi.q2.android.ui.me.MeScreen
import app.qiwi.q2.android.ui.me.FilamentsScreen
import app.qiwi.q2.android.data.repo.HistoryFilter
import app.qiwi.q2.android.ui.me.SettingsScreen
import app.qiwi.q2.android.ui.models.ModelDetailScreen
import app.qiwi.q2.android.ui.models.ModelsScreen
import app.qiwi.q2.android.ui.models.AutoPrintOverlay
import app.qiwi.q2.android.ui.models.BrowserMode
import app.qiwi.q2.android.ui.models.CatalogItemScreen
import app.qiwi.q2.android.ui.preview.PreviewScreen

/** Rotas STRING (sem kotlinx-serialization no app). */
object Routes {
    const val MODELS = "models"
    const val DEVICES = "devices"
    const val ME = "me"
    const val MODEL_DETAIL = "model/{modelId}"
    const val ADD_PRINTER = "add_printer"
    const val PRINTER_DETAIL = "printer/{printerId}"
    const val FAVORITES = "favorites"
    const val RECENT_MODELS = "recent_models"
    const val COLLECTIONS = "collections"
    const val COLLECTION_DETAIL = "collection/{collectionId}"
    const val HISTORY = "history?filter={filter}"
    const val FILAMENTS = "filaments"
    const val SETTINGS = "settings"
    const val ABOUT = "about"
    const val PREVIEW = "preview?path={path}"
    const val SLICER_SERVER = "slicer_server"
    const val REMOTE_SLICER = "remote_slicer"
    const val CATALOG = "catalog/{source}?url={url}&mode={mode}"
    const val CATALOG_ITEM = "catalog_item?source={source}&url={url}&title={title}&image={image}"
    const val THINGIVERSE = "thingiverse"
    const val THING_DETAIL = "thing/{thingId}"

    fun modelDetail(id: String) = "model/$id"
    fun printerDetail(id: String) = "printer/$id"
    fun collectionDetail(id: String) = "collection/$id"
    fun history(filter: String? = null) = if (filter == null) "history" else "history?filter=$filter"
    fun preview(path: String) = "preview?path=" + Uri.encode(path)
    fun catalog(source: String, url: String? = null, mode: String? = null): String =
        "catalog/$source" + "?url=" + Uri.encode(url.orEmpty()) + "&mode=" + Uri.encode(mode ?: "browse")
    fun catalogItem(source: String, url: String, title: String?, image: String?): String =
        "catalog_item?source=" + Uri.encode(source) + "&url=" + Uri.encode(url) +
            "&title=" + Uri.encode(title.orEmpty()) + "&image=" + Uri.encode(image.orEmpty())
    fun thingDetail(id: Long) = "thing/$id"

    val TOP_LEVEL = setOf(MODELS, DEVICES, ME)
}

private data class TopDestination(val route: String, val labelRes: Int, val glyph: NavGlyph, val testTag: String)

private val TOP_DESTINATIONS = listOf(
    TopDestination(Routes.MODELS, R.string.nav_models, NavGlyph.EXPLORE, "nav_models"),
    TopDestination(Routes.DEVICES, R.string.nav_devices, NavGlyph.DEVICES, "nav_devices"),
    TopDestination(Routes.ME, R.string.nav_me, NavGlyph.ME, "nav_me"),
)

@Composable
fun QiwiRoot() {
    val container = LocalAppContainer.current
    val navController = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val online by container.connectivity.isOnline.collectAsStateWithLifecycle()
    val notices by container.intake.notices.collectAsStateWithLifecycle()
    val quickPrint by container.intake.quickPrint.collectAsStateWithLifecycle()
    val backStack by navController.currentBackStackEntryAsState()
    val currentDestination = backStack?.destination
    val showBottomBar = currentDestination?.route in Routes.TOP_LEVEL

    val wiping by container.isWiping.collectAsStateWithLifecycle()
    if (wiping) androidx.compose.ui.window.Dialog(onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        androidx.compose.material3.CircularProgressIndicator()
    }
    val head = notices.firstOrNull()
    LaunchedEffect(head?.id) {
        if (head == null) return@LaunchedEffect
        try {
            if (NoticeRules.isStale(head, System.currentTimeMillis())) return@LaunchedEffect
            // Short/Long com teto explícito: com acessibilidade ligada o Material estende avisos com ação
            // indefinidamente; aqui ele sempre some sozinho.
            val result = withTimeoutOrNull(NoticeRules.visibleMillis(head)) {
                snackbar.showSnackbar(
                    message = head.message,
                    actionLabel = if (head.modelId != null) AppText.get("Abrir") else null,
                    withDismissAction = true,
                    duration = if (NoticeRules.visibleMillis(head) > NoticeRules.SHORT_MS) SnackbarDuration.Long else SnackbarDuration.Short,
                )
            }
            val target = head.modelId
            if (result == SnackbarResult.ActionPerformed && target != null) {
                navController.navigate(Routes.modelDetail(target))
            }
        } finally {
            // Mesmo se a tela for recriada no meio, o aviso não volta depois.
            container.intake.dismiss(head.id)
        }
    }
    // O aviso pertence à tela onde a ação aconteceu: trocar de tela/aba o fecha.
    val routeNow = currentDestination?.route
    LaunchedEffect(routeNow) { snackbar.currentSnackbarData?.dismiss() }
    app.qiwi.q2.android.update.UpdateNotice(
        online = online,
        canShow = !wiping && quickPrint == null && routeNow in setOf(Routes.MODELS, Routes.ME),
        snackbar = snackbar,
        onOpen = { navController.navigate(Routes.ABOUT) { launchSingleTop = true } },
    )


    Box(Modifier.fillMaxSize()) {
        KiwiBackdrop()
        app.qiwi.q2.android.ui.components.ShimmerClock()
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) { data -> QiwiSnackbar(data) } },
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column {
                    if (!online) {
                        OfflineBanner(if (showBottomBar) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                    }
                    if (showBottomBar) {
                        FloatingNavBar(
                            items = TOP_DESTINATIONS,
                            isSelected = { dest -> currentDestination?.hierarchy?.any { it.route == dest.route } == true },
                            onSelect = { dest -> navController.navigateToTopLevel(dest.route) },
                        )
                    }
                }
            },
        ) { padding ->
            QiwiNavHost(navController, Modifier.fillMaxSize().padding(padding))
        }
    }

    AutoPrintOverlay(onOpenSite = { source, url, mode -> navController.navigate(Routes.catalog(source, url, mode)) })

    val qp = quickPrint
    if (qp != null) {
        androidx.compose.runtime.DisposableEffect(qp) {
            container.intake.sheetShown(qp)
            onDispose { container.intake.sheetHidden(qp) }
        }
        QuickPrintSheet(
            modelId = qp,
            onDismiss = { container.intake.clearQuickPrint() },
            onOpenFilaments = {
                container.intake.clearQuickPrint()
                navController.navigate(Routes.FILAMENTS)
            },
            onConfigureServer = {
                container.intake.clearQuickPrint()
                navController.navigate(Routes.SETTINGS)
            },
            onOpenPrinter = { showFiles ->
                if (showFiles) app.qiwi.q2.android.ui.prepare.DeviceNavHints.openFiles = true
                container.intake.clearQuickPrint()
                navController.navigateToTopLevel(Routes.DEVICES)
            },
        )
    }
}

/** Snackbar no tema: superfície #272B2E, texto claro, ação em kiwi, borda luminosa. */
@Composable
private fun QiwiSnackbar(data: SnackbarData) {
    val c = QiwiTheme.colors
    Snackbar(
        snackbarData = data,
        modifier = Modifier.padding(horizontal = 12.dp).border(1.dp, c.border, QiwiShapes.tile),
        shape = QiwiShapes.tile,
        containerColor = c.neutralContainer,
        contentColor = c.textPrimary,
        actionColor = c.accentText,
        actionContentColor = c.accentText,
        dismissActionContentColor = c.textSecondary,
    )
}

/**
 * Barra inferior flutuante: pílula grafite translúcida com borda fina, 3 destinos (ícone + rótulo)
 * e um indicador em pílula que desliza até o destino ativo.
 */
@Composable
private fun FloatingNavBar(items: List<TopDestination>, isSelected: (TopDestination) -> Boolean, onSelect: (TopDestination) -> Unit) {
    val c = QiwiTheme.colors
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.widthIn(max = 480.dp).fillMaxWidth()
                .clip(QiwiShapes.tile).background(c.surface).border(1.dp, c.border, QiwiShapes.tile).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEach { dest ->
                val selected = isSelected(dest)
                val tint by androidx.compose.animation.animateColorAsState(
                    if (selected) c.accentText else c.textSecondary, label = "nav-tint",
                )
                val background by androidx.compose.animation.animateColorAsState(
                    if (selected) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent, label = "nav-background",
                )
                Column(
                    Modifier.weight(1f).heightIn(min = 52.dp)
                        .clip(QiwiShapes.chip).background(background)
                        .selectable(selected = selected, onClick = { onSelect(dest) }, role = Role.Tab)
                        .testTag(dest.testTag).padding(vertical = 6.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    NavGlyphIcon(dest.glyph, tint, selected = selected)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(dest.labelRes), style = MaterialTheme.typography.labelMedium,
                        color = if (selected) c.textPrimary else c.textSecondary,
                        maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun NavHostController.navigateToTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun QiwiNavHost(navController: NavHostController, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val back: () -> Unit = { navController.popBackStack() }
    NavHost(navController = navController, startDestination = Routes.MODELS, modifier = modifier) {
        composable(Routes.MODELS) {
            ModelsScreen(
                onOpenModel = { navController.navigate(Routes.modelDetail(it)) },
                onOpenCatalogItem = { item -> navController.navigate(Routes.catalogItem(item.source.id, item.url, item.title, item.imageUrl)) },
                onOpenSite = { source, url, mode -> navController.navigate(Routes.catalog(source, url, mode)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenHistory = { navController.navigate(Routes.history()) },
                onOpenDevices = { navController.navigateToTopLevel(Routes.DEVICES) },
                onOpenMe = { navController.navigateToTopLevel(Routes.ME) },
            )
        }
        composable(Routes.DEVICES) {
            DevicesScreen(
                onAddPrinter = { navController.navigate(Routes.ADD_PRINTER) },
                onOpenPrinter = { navController.navigate(Routes.printerDetail(it)) },
            )
        }
        composable(Routes.ME) {
            MeScreen(
                onFavorites = { navController.navigate(Routes.FAVORITES) },
                onCollections = { navController.navigate(Routes.COLLECTIONS) },
                onHistory = { navController.navigate(Routes.history()) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
                onAbout = { navController.navigate(Routes.ABOUT) },
                onFilaments = { navController.navigate(Routes.FILAMENTS) },
                onSlicerServer = { navController.navigate(Routes.SLICER_SERVER) },
                onSentQueue = { navController.navigate(Routes.history(HistoryFilter.SENT.name)) },
                onRecent = { navController.navigate(Routes.RECENT_MODELS) },
                onOpenModel = { navController.navigate(Routes.modelDetail(it)) },
            )
        }
        composable(
            Routes.MODEL_DETAIL,
            arguments = listOf(navArgument("modelId") { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("modelId").orEmpty()
            ModelDetailScreen(
                modelId = id,
                onBack = back,
                onPrepare = { container.intake.requestQuickPrint(it) },
                onOpenCollections = { navController.navigate(Routes.COLLECTIONS) },
            )
        }
        composable(Routes.ADD_PRINTER) {
            AddPrinterScreen(
                onBack = back,
                onSaved = { id ->
                    navController.navigate(Routes.printerDetail(id)) {
                        popUpTo(Routes.ADD_PRINTER) { inclusive = true }
                    }
                },
            )
        }
        composable(
            Routes.PRINTER_DETAIL,
            arguments = listOf(navArgument("printerId") { type = NavType.StringType }),
        ) { entry ->
            PrinterDetailScreen(printerId = entry.arguments?.getString("printerId").orEmpty(), onBack = back)
        }
        composable(Routes.FAVORITES) {
            FavoritesScreen(onBack = back, onOpenModel = { navController.navigate(Routes.modelDetail(it)) })
        }
        composable(Routes.RECENT_MODELS) {
            RecentModelsScreen(onBack = back, onOpenModel = { navController.navigate(Routes.modelDetail(it)) })
        }
        composable(Routes.COLLECTIONS) {
            CollectionsScreen(onBack = back, onOpenCollection = { navController.navigate(Routes.collectionDetail(it)) })
        }
        composable(
            Routes.COLLECTION_DETAIL,
            arguments = listOf(navArgument("collectionId") { type = NavType.StringType }),
        ) { entry ->
            CollectionDetailScreen(
                collectionId = entry.arguments?.getString("collectionId").orEmpty(),
                onBack = back,
                onOpenModel = { navController.navigate(Routes.modelDetail(it)) },
            )
        }
        composable(
            Routes.HISTORY,
            arguments = listOf(navArgument("filter") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            val f = HistoryFilter.entries.firstOrNull { it.name == entry.arguments?.getString("filter") } ?: HistoryFilter.ALL
            HistoryScreen(onBack = back, onPrepareAgain = { container.intake.requestQuickPrint(it) }, initialFilter = f)
        }
        composable(Routes.FILAMENTS) { FilamentsScreen(onBack = back) }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = back,
                onSlicerServer = { navController.navigate(Routes.SLICER_SERVER) },
                onAbout = { navController.navigate(Routes.ABOUT) },
                onCatalogLogin = { id -> navController.navigate(Routes.catalog(id, null, BrowserMode.LOGIN)) },
                onRemoteSlicer = { navController.navigate(Routes.REMOTE_SLICER) },
            )
        }
        composable(Routes.SLICER_SERVER) { SlicerServerScreen(onBack = back) }
        composable(Routes.REMOTE_SLICER) { SlicerServerScreen(onBack = back, remote = true) }
        composable(
            Routes.CATALOG,
            arguments = listOf(
                navArgument("source") { type = NavType.StringType },
                navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("mode") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            CatalogBrowserScreen(
                sourceId = entry.arguments?.getString("source").orEmpty(),
                onBack = back,
                onOpenModel = { navController.navigate(Routes.modelDetail(it)) },
                startUrl = entry.arguments?.getString("url")?.ifBlank { null },
                mode = entry.arguments?.getString("mode")?.ifBlank { null } ?: BrowserMode.BROWSE,
            )
        }
        composable(
            Routes.CATALOG_ITEM,
            arguments = listOf("source", "url", "title", "image").map { n ->
                navArgument(n) { type = NavType.StringType; nullable = true; defaultValue = null }
            },
        ) { entry ->
            val a = entry.arguments
            CatalogItemScreen(
                sourceId = a?.getString("source").orEmpty(),
                url = a?.getString("url").orEmpty(),
                fallbackTitle = a?.getString("title")?.ifBlank { null },
                fallbackImage = a?.getString("image")?.ifBlank { null },
                onBack = back,
                onOpenSite = { source, url, mode -> navController.navigate(Routes.catalog(source, url, mode)) },
            )
        }
        composable(Routes.THINGIVERSE) {
            ThingiverseSearchScreen(onBack = back, onOpenThing = { navController.navigate(Routes.thingDetail(it)) })
        }
        composable(
            Routes.THING_DETAIL,
            arguments = listOf(navArgument("thingId") { type = NavType.LongType }),
        ) { entry ->
            ThingDetailScreen(
                thingId = entry.arguments?.getLong("thingId") ?: 0L,
                onBack = back,
                onOpenModel = { navController.navigate(Routes.modelDetail(it)) },
            )
        }
        composable(Routes.ABOUT) { AboutScreen(onBack = back) }
        composable(
            Routes.PREVIEW,
            arguments = listOf(navArgument("path") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            PreviewScreen(path = entry.arguments?.getString("path").orEmpty(), onBack = back)
        }
    }
}
