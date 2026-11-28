package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Air
import androidx.compose.animation.togetherWith
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.ui.components.HairlineDivider
import app.qiwi.q2.android.ui.components.ListGroupRow
import app.qiwi.q2.android.ui.components.ListGroup
import app.qiwi.q2.android.ui.components.IconButtonRound
import app.qiwi.q2.android.ui.components.PillTone
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.SegmentedPills
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.printer.Heater
import app.qiwi.q2.android.printer.KlipperText
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import app.qiwi.q2.android.ui.components.ColorDot
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.FreshnessText
import app.qiwi.q2.android.ui.components.IndicatorTabs
import app.qiwi.q2.android.ui.components.KiwiBackdrop
import app.qiwi.q2.android.ui.components.StatusPill
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.TabularNumbers
import app.qiwi.q2.model.FanRole
import app.qiwi.q2.model.Temperature
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Warning
import app.qiwi.q2.android.printer.PrintTimes
import app.qiwi.q2.android.printer.TempText
import app.qiwi.q2.android.ui.components.ControlTile
import app.qiwi.q2.android.ui.components.MetricTile
import app.qiwi.q2.android.ui.components.ProgressRing
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.TabChips
import app.qiwi.q2.model.PrinterState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.navigationBarsPadding
import app.qiwi.q2.android.ui.components.PrimaryButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.repo.jobStateLabel
import app.qiwi.q2.android.ui.components.EmptyState
import app.qiwi.q2.android.ui.components.ErrorState
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.SafetyLockedBanner
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.components.rememberNow
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.prepare.DisabledReason
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.model.CameraEndpoint
import app.qiwi.q2.model.RemoteJobStatus

/** Rótulos curtos: cabem em 360 dp com fonte 1,3× (a aba "Filamento" truncava). */
internal val printerPageTabs get() = listOf(AppText.get("Status"), AppText.get("Bobina"), AppText.get("Mover"), AppText.get("Outros"))

/** Painéis secundários do menu ⋮. */
private enum class Panel(private val labelSource: String) { FILES("Arquivos"), HISTORY("Histórico da impressora"), CAMERA("Câmera"), DIAGNOSTICS("Diagnóstico") ;
    val label: String get() = AppText.get(labelSource)
}

@Composable
fun PrinterDetailScreen(printerId: String, onBack: () -> Unit) {
    DevicePage(printerId = printerId, onBack = onBack, onDeleted = onBack)
}

/**
 * Página do dispositivo (referência de ergonomia: apps de impressoras), com identidade QIWI:
 * herói de câmera 16:9, linha de estado e abas Status / Filamento / Mover / Outros.
 * Toda ação física passa por OperationPolicy; movimento/luz/aquecimento só mostram o motivo.
 */
@Composable
fun DevicePage(
    printerId: String,
    onBack: (() -> Unit)?,
    onDeleted: () -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    val container = LocalAppContainer.current
    val vm: PrinterDetailViewModel = viewModel(
        key = "printer-$printerId",
        factory = vmFactory {
            PrinterDetailViewModel(
                printerId, container.printers, container.connections, container.audit, container.settings, container.clock, container.spools,
                thumbDir = java.io.File(container.filesDir, "thumbs/printer"), library = container.library, thumbnails = container.thumbnails,
            )
        },
    )
    val printer by vm.printer.collectAsStateWithLifecycle()
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    var tab by rememberSaveable(printerId) { mutableIntStateOf(0) }
    var panel by rememberSaveable(printerId) { mutableStateOf<Panel?>(if (app.qiwi.q2.android.ui.prepare.DeviceNavHints.consumeFiles()) Panel.FILES else null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var cameraPaused by rememberSaveable(printerId) { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = QiwiTheme.colors

    LaunchedEffect(deleted) { if (deleted) onDeleted() }
    // Impressão em andamento: progresso na notificação (serviço leve) se a opção estiver ligada.
    val appSettingsDp by vm.appSettings.collectAsStateWithLifecycle()
    val printingNow = live.displayState == PrinterState.PRINTING || live.displayState == PrinterState.PAUSED
    LaunchedEffect(printingNow, appSettingsDp.printProgressService) {
        if (printingNow && appSettingsDp.printProgressService && printer?.isSimulated == false) {
            app.qiwi.q2.android.notify.PrintProgressService.start(context, printerId)
        }
    }
    // Leitura rápida só enquanto esta tela está na frente (onResume/onPause).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        var entered = false
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> if (!entered) { entered = true; app.qiwi.q2.android.printer.PollIntervals.enterDeviceScreen() }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> if (entered) { entered = false; app.qiwi.q2.android.printer.PollIntervals.leaveDeviceScreen() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            if (entered) app.qiwi.q2.android.printer.PollIntervals.leaveDeviceScreen()
        }
    }

    val p = printer
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
            }
            if (header != null) {
                Box(Modifier.weight(1f)) { header() }
            } else {
                Text(
                    p?.name ?: stringResource(R.string.title_printer_detail),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = AppText.get("Mais opções")) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Panel.entries.forEach { pn ->
                        DropdownMenuItem(text = { Text(pn.label) }, onClick = { menu = false; panel = pn })
                    }
                    DropdownMenuItem(text = { Text(if (cameraPaused) AppText.get("Retomar câmera") else AppText.get("Pausar câmera")) }, onClick = { menu = false; cameraPaused = !cameraPaused })
                    DropdownMenuItem(text = { Text(AppText.get("Exportar diagnóstico")) }, onClick = {
                        menu = false
                        scope.launch {
                            val text = vm.exportDiagnostic(container.appVersion)
                            if (text == null) vm.showMessage(AppText.get("Diagnóstico indisponível (simulador ou fora da rede local)."))
                            else context.startActivity(
                                android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/json")
                                        .putExtra(android.content.Intent.EXTRA_SUBJECT, AppText.get("Diagnóstico QIWI Maker"))
                                        .putExtra(android.content.Intent.EXTRA_TEXT, text),
                                    AppText.get("Compartilhar diagnóstico"),
                                ),
                            )
                        }
                    })
                    DropdownMenuItem(text = { Text(AppText.get("Remover impressora"), color = c.error) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        if (p == null) {
            LoadingState()
            return@Column
        }
        val shownHero = live.current?.takeIf { !live.isOffline } ?: live.lastData
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Câmera em destaque com chips de status sobrepostos; toque abre a tela cheia.
            Box(Modifier.fillMaxWidth().clip(QiwiShapes.cardLarge).border(1.dp, c.border, QiwiShapes.cardLarge)) {
                CameraArea(vm, p, cameraPaused)
                Box(
                    Modifier.matchParentSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f)),
                    ),
                )
                CameraOverlayChips(live.displayState, shownHero, Modifier.align(Alignment.BottomStart))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FreshnessText((if (live.isOffline) live.lastData else live.current)?.receivedAtMillis, Modifier.weight(1f))
                val origin = when {
                    p.isSimulated -> app.qiwi.q2.model.DataOrigin.MOCK
                    live.isOffline && live.lastData != null -> app.qiwi.q2.model.DataOrigin.CACHED
                    else -> null
                }
                if (origin != null) app.qiwi.q2.android.ui.components.OriginBadge(origin)
            }
            val current = panel
            androidx.compose.animation.AnimatedContent(
                targetState = current,
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(200)) { it / 12 }) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
                },
                label = "device-panel",
            ) { pnl ->
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (pnl != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pnl.label, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { panel = null }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Voltar"), color = c.accentText) }
                        }
                        Box(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 2000.dp)) {
                            when (pnl) {
                                Panel.FILES -> FilesTab(vm)
                                Panel.HISTORY -> RemoteHistoryTab(vm)
                                Panel.CAMERA -> CameraTab(vm)
                                Panel.DIAGNOSTICS -> DiagnosticsTab(vm, p)
                            }
                        }
                    } else {
                        SegmentedPills(printerPageTabs, tab, { tab = it }, testTagPrefix = "device_tab_")
                        when (tab) {
                            0 -> StatusTab(vm, p, onFiles = { panel = Panel.FILES }, onHistory = { panel = Panel.HISTORY })
                            1 -> FilamentTab(vm, p)
                            2 -> MoveTab(vm)
                            else -> OthersTab(vm)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(AppText.get("Remover impressora?")) },
            text = { Text(AppText.get("O QIWI Maker esquece o endereço e a chave de API desta impressora. Nada é alterado na impressora.")) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(AppText.get("Remover")) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun StatusTab(vm: PrinterDetailViewModel, p: PrinterEntity, onFiles: () -> Unit, onHistory: () -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val message by vm.actionMessage.collectAsStateWithLifecycle()
    val busy by vm.busyAction.collectAsStateWithLifecycle()
    val now = rememberNow(3_000)
    var confirm by remember { mutableStateOf<PrinterAction?>(null) }
    var explain by remember { mutableStateOf<Pair<String, String>?>(null) }
    val c = QiwiTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val cmd = rememberCommandRequester(vm)
        var tempSheet by remember { mutableStateOf<Heater?>(null) }
        ControlsGateCard(vm)
        if (live.connecting && live.current == null) Pill(AppText.get("Conectando…"), icon = Icons.Rounded.Refresh)
        val unreachable = stringResource(R.string.msg_printer_unreachable)
        if (live.isOffline) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(
                    if (live.lastData != null) AppText.get("Sem resposta · último dado") else AppText.get("Sem resposta"),
                    icon = Icons.Rounded.Warning,
                    tone = PillTone.WARNING,
                    onClick = { explain = AppText.get("Impressora fora do ar") to (live.error ?: unreachable) },
                    modifier = Modifier.weight(1f, fill = false),
                )
                Pill(AppText.get("Reconectar"), icon = Icons.Rounded.Refresh, tone = PillTone.ACCENT, onClick = vm::reconnect)
            }
        }
        val shown = live.current?.takeIf { !live.isOffline } ?: live.lastData

        // Impressão em andamento: anel grande, miniatura, camada, tempo restante e "termina às".
        if (PrinterUiMath.isJobActive(live.displayState, shown) && shown != null) {
            PrintProgressCard(shown, now) { m -> PrinterFileThumb(vm, shown.filename, m) }
        } else {
            IdleCard(live.displayState, onFiles)
        }

        // Ações rápidas em botões redondos (cadeado quando bloqueado; tocar no cadeado explica).
        val paused = live.displayState == PrinterState.PAUSED
        val pauseAction = if (paused) PrinterAction.RESUME else PrinterAction.PAUSE
        val lightOn = (shown?.light ?: 0.0) > 0
        val partFan = shown?.fans?.get(app.qiwi.q2.model.FanRole.PART)
        val lightCmd = ControlCommand.Light(!lightOn)
        val fanCmd = ControlCommand.SetFan(null, app.qiwi.q2.model.FanRole.PART.label.lowercase(), if ((partFan ?: 0.0) > 0) 0 else 100)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val lightD = vm.commandDecision(lightCmd, now)
            IconButtonRound(
                AppText.get("Luz"), Icons.Rounded.Lightbulb, onClick = { cmd.request(lightCmd) },
                enabled = shown?.light != null && lightD is Decision.Allowed,
                locked = lightD is Decision.Denied, active = lightOn,
                onBlocked = { explain = "Luz" to ((lightD as? Decision.Denied)?.reason ?: AppText.get("Sem luz controlável.")) },
                modifier = Modifier.weight(1f),
            )
            val fanD = vm.commandDecision(fanCmd, now)
            IconButtonRound(
                AppText.get("Ventoinha"), app.qiwi.q2.android.ui.components.DomainIcons.Fan, onClick = { cmd.request(fanCmd) },
                enabled = partFan != null && fanD is Decision.Allowed,
                locked = fanD is Decision.Denied, active = (partFan ?: 0.0) > 0,
                onBlocked = { explain = "Ventoinha" to ((fanD as? Decision.Denied)?.reason ?: "") },
                modifier = Modifier.weight(1f),
            )
            val pd = vm.decision(pauseAction, now)
            IconButtonRound(
                pauseAction.label, if (paused) QiwiIcons.Play else QiwiIcons.Pause, onClick = { confirm = pauseAction },
                enabled = pd is Decision.Allowed && busy == null,
                locked = pd is Decision.Denied,
                onBlocked = { explain = pauseAction.label to ((pd as? Decision.Denied)?.reason ?: "") },
                modifier = Modifier.weight(1f),
            )
            val cd = vm.decision(PrinterAction.CANCEL, now)
            IconButtonRound(
                AppText.get("Parar"), QiwiIcons.Stop, onClick = { confirm = PrinterAction.CANCEL },
                enabled = cd is Decision.Allowed && busy == null,
                locked = cd is Decision.Denied, danger = true,
                onBlocked = { explain = "Parar" to ((cd as? Decision.Denied)?.reason ?: "") },
                modifier = Modifier.weight(1f),
            )
        }

        // Temperaturas: 3 cartões compactos; toque abre o ajuste (sujeito ao portão + confirmação).
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TempCard(AppText.get("Bico"), QiwiIcons.Nozzle, shown?.extruder, feminine = false, modifier = Modifier.weight(1f).testTag("temp_tile_nozzle")) { tempSheet = Heater.NOZZLE }
            TempCard(AppText.get("Mesa"), QiwiIcons.Bed, shown?.bed, feminine = true, modifier = Modifier.weight(1f)) { tempSheet = Heater.BED }
            TempCard(AppText.get("Câmara"), QiwiIcons.Chamber, shown?.chamber, feminine = true, modifier = Modifier.weight(1f), enabled = shown?.chamber != null) { tempSheet = Heater.CHAMBER }
        }
        tempSheet?.let { h ->
            val t = when (h) { Heater.NOZZLE -> shown?.extruder; Heater.BED -> shown?.bed; Heater.CHAMBER -> shown?.chamber }
            TempControlSheet(h, t?.current, t?.target, onSend = { c2 -> tempSheet = null; cmd.request(c2) }, onDismiss = { tempSheet = null })
        }

        message?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InfoBanner(it, Modifier.weight(1f))
                TextButton(onClick = vm::dismissMessage, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Ok")) }
            }
        }
        shown?.stateMessage?.takeIf { it.isNotBlank() && !live.isOffline }?.let {
            Text(KlipperText.translate(it) ?: it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (live.displayState == PrinterState.PRINTING || live.displayState == PrinterState.PAUSED) PrintTuning(cmd)
        val busyCtl by vm.busyControl.collectAsStateWithLifecycle()
        busyCtl?.let { Pill("Enviando: $it…", icon = Icons.Rounded.Refresh) }

        // Iniciar: só pelo fluxo Preparar (pílula; o toque explica).
        val startDecision = vm.decision(PrinterAction.START, now)
        Pill(
            AppText.get("Iniciar: pelo Preparar"),
            icon = Icons.Rounded.Info,
            onClick = {
                explain = "Iniciar impressão" to (
                    if (startDecision is Decision.Denied) startDecision.reason
                    else AppText.get("Envie e confira um arquivo pelo fluxo Preparar antes de iniciar.")
                    )
            },
        )

        ListGroup(null) {
            ListGroupRow(AppText.get("Arquivos da impressora"), Icons.Rounded.Folder, onFiles)
            HairlineDivider()
            ListGroupRow(AppText.get("Histórico"), Icons.Rounded.History, onHistory)
        }
        EmergencyStopButton(vm)
        CommandDialogs(cmd, vm)
    }

    val pending = confirm
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("${pending.label}?") },
            text = {
                Text(
                    AppText.get("Destino: {0} ({1}:{2}). O status é consultado de novo antes do envio do comando. ", p.name, p.host, p.port) +
                        AppText.get("O comando não é repetido automaticamente."),
                )
            },
            confirmButton = { TextButton(onClick = { confirm = null; vm.execute(pending) }) { Text(AppText.get("Confirmar {0}", pending.label.lowercase())) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    ExplainDialog(explain) { explain = null }
}

@Composable
private fun ExplainDialog(explain: Pair<String, String>?, onDismiss: () -> Unit) {
    if (explain == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppText.get("\"{0}\" bloqueado", explain.first)) },
        text = { Text(explain.second) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(AppText.get("Entendi")) } },
    )
}

@Composable
private fun FilamentTab(vm: PrinterDetailViewModel, p: PrinterEntity) {
    val settings by vm.appSettings.collectAsStateWithLifecycle()
    val spools by vm.spoolList.collectAsStateWithLifecycle()
    var choose by remember { mutableStateOf(false) }
    val c = QiwiTheme.colors
    val spool = spools.firstOrNull { it.id == settings.printerSpools[p.id] }
    val filament by vm.filament.collectAsStateWithLifecycle()
    LaunchedEffect(p.id) { vm.loadFilament() }
    NowInPrinterCard(filament, onRefresh = vm::loadFilament)
    // Sugestão automática de carretel pelo tipo/cor que a impressora informou.
    val suggested = filament?.file?.let { f ->
        app.qiwi.q2.android.printer.FilamentDetect.suggest(spools, { it.material }, { it.colorHex }, f.type, f.colorHex)
    }?.takeIf { it.id != spool?.id }
    if (suggested != null) {
        QiwiCard {
            Text(AppText.get("Parece ser o carretel {0} {1}", suggested.material, suggested.brand).trim() + ".", style = MaterialTheme.typography.bodyMedium)
            SecondaryButton(AppText.get("Associar este carretel"), { vm.setSpool(suggested.id) }, Modifier.fillMaxWidth())
        }
    }
    QiwiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpoolDrawing(DesignMath.parseHex(spool?.colorHex) ?: 0xFF3A3F43, Modifier.size(96.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(AppText.get("Extrusora"), style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
                Text(spool?.let { "${it.material} ${it.brand}".trim() } ?: AppText.get("Nenhum carretel associado"), style = MaterialTheme.typography.titleMedium)
                spool?.let { Text(AppText.get("{0} restantes (estimativa)", SpoolRules.grams(it.remainingGrams)), style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
            }
        }
        SecondaryButton(AppText.get("Editar"), { choose = true }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Edit)
        Text(
            AppText.get("O carretel escolhido fica anotado só no QIWI Maker."),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
        )
    }
    val live by vm.live.collectAsStateWithLifecycle()
    val cmd = rememberCommandRequester(vm)
    var heat by remember { mutableStateOf(false) }
    val shownF = live.current?.takeIf { !live.isOffline } ?: live.lastData
    FilamentChangeWizard(cmd, shownF, filament)
    if (heat) TempControlSheet(Heater.NOZZLE, shownF?.extruder?.current, shownF?.extruder?.target, onSend = { c2 -> heat = false; cmd.request(c2) }, onDismiss = { heat = false })
    CommandDialogs(cmd, vm)
    if (choose) {
        AlertDialog(
            onDismissRequest = { choose = false },
            title = { Text(AppText.get("Carretel na extrusora")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (spools.isEmpty()) Text(AppText.get("Cadastre carretéis em Eu → Filamentos."))
                    spools.forEach { sp ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable { vm.setSpool(sp.id); choose = false },
                        ) {
                            ColorDot(DesignMath.parseHex(sp.colorHex) ?: 0xFF888888, size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("${sp.material} ${sp.brand}".trim())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.setSpool(null); choose = false }) { Text(AppText.get("Nenhum")) } },
            dismissButton = { TextButton(onClick = { choose = false }) { Text(AppText.get("Fechar")) } },
        )
    }
}

/** Desenho de carretel (cor do filamento). */
@Composable
fun SpoolDrawing(argb: Long, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    Canvas(modifier) {
        val r = size.minDimension / 2
        val center = Offset(size.width / 2, size.height / 2)
        drawCircle(c.neutralContainer, radius = r, center = center)
        drawCircle(Color(argb), radius = r * 0.82f, center = center)
        for (i in 1..5) drawCircle(Color(0x22000000), radius = r * (0.82f - i * 0.07f), center = center, style = Stroke(1.5f))
        drawCircle(c.surfaceRaised, radius = r * 0.32f, center = center)
        drawCircle(c.neutralContainer, radius = r * 0.14f, center = center)
    }
}

@Composable
private fun MoveTab(vm: PrinterDetailViewModel) {
    val live by vm.live.collectAsStateWithLifecycle()
    val cmd = rememberCommandRequester(vm)
    val shown = live.current?.takeIf { !live.isOffline } ?: live.lastData
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ControlsGateCard(vm)
        MoveControls(cmd, shown)
    }
    CommandDialogs(cmd, vm)
}

@Composable
private fun MovePadButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(containerColor = QiwiTheme.colors.neutralContainer, contentColor = QiwiTheme.colors.textSecondary),
        modifier = modifier.padding(6.dp).size(52.dp),
    ) { Icon(icon, contentDescription = "$label (bloqueado)") }
}

@Composable
private fun OthersTab(vm: PrinterDetailViewModel) {
    val live by vm.live.collectAsStateWithLifecycle()
    val cmd = rememberCommandRequester(vm)
    var chamber by remember { mutableStateOf(false) }
    val shown = live.current?.takeIf { !live.isOffline } ?: live.lastData
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ControlsGateCard(vm)
        FansLightControls(vm, shown, cmd, onChamberTemp = { chamber = true })
        ConsoleSection(vm, cmd)
    }
    if (chamber) TempControlSheet(Heater.CHAMBER, shown?.chamber?.current, shown?.chamber?.target, onSend = { c2 -> chamber = false; cmd.request(c2) }, onDismiss = { chamber = false })
    CommandDialogs(cmd, vm)
}

@Composable
private fun LockedSwitchRow(label: String, value: String, checked: Boolean, onExplain: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable(onClick = onExplain),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(value, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
        }
        Icon(Icons.Rounded.Lock, contentDescription = AppText.get("Bloqueado"), tint = QiwiTheme.colors.warning, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = false)
    }
}

/** Câmera no topo; sem quadro disponível, mostra a mesma QIDI Q2 do cartão de status. */
@Composable
private fun CameraArea(vm: PrinterDetailViewModel, p: PrinterEntity, paused: Boolean) {
    val cams by vm.cameras.collectAsStateWithLifecycle()
    LaunchedEffect(p.id) { if (vm.cameras.value is LoadState.Idle && !p.isSimulated) vm.loadCameras() }
    val cam = (cams as? LoadState.Loaded)?.data?.firstOrNull { it.streamUrl != null || it.snapshotUrl != null }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 10f).background(QiwiTheme.colors.surfaceRaised),
        contentAlignment = Alignment.Center,
    ) {
        if (cam != null && !paused) {
            var fullscreen by remember { mutableStateOf(false) }
            LiveCameraBox(
                vm = vm, cam = cam,
                placeholder = { CameraPlaceholder(it) },
                onOpenFullscreen = { fullscreen = true },
            )
            if (fullscreen) CameraFullscreen(vm, cam, onDismiss = { fullscreen = false })
        } else {
            CameraPlaceholder(
                when {
                    paused -> AppText.get("Atualização da câmera pausada")
                    p.isSimulated -> AppText.get("Simulador sem câmera")
                    else -> AppText.get("Câmera indisponível")
                },
            )
        }
    }
}

@Composable
internal fun CameraPlaceholder(text: String) {
    val c = QiwiTheme.colors
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.radialGradient(listOf(c.accentSoft, c.surface), radius = 900f),
            ),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 36.dp)) {
            QidiProductImage(Modifier.size(144.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FilesTab(vm: PrinterDetailViewModel) {
    val files by vm.files.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (vm.files.value is LoadState.Idle) vm.loadFiles() }
    when (val f = files) {
        LoadState.Idle, LoadState.Loading -> LoadingState(message = AppText.get("Lendo arquivos da impressora…"))
        is LoadState.Failed -> ErrorState(f.message, onRetry = vm::loadFiles, modifier = Modifier.padding(16.dp))
        is LoadState.Loaded -> if (f.data.isEmpty()) {
            EmptyState(AppText.get("Nenhum arquivo na impressora"), null, emptyList())
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                f.data.sortedByDescending { it.modifiedEpochSec }.forEach { file ->
                    ThumbListRow(
                        title = KlipperText.cleanFileName(file.path),
                        subtitle = listOfNotNull(Formatters.bytes(file.sizeBytes), Formatters.dateTimeFromEpochSec(file.modifiedEpochSec)).joinToString(" · "),
                        thumb = { m -> PrinterFileThumb(vm, file.path, m) },
                    )
                }
                TextButton(onClick = vm::loadFiles, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Atualizar"), color = QiwiTheme.colors.accentText) }
            }
        }
    }
}

@Composable
private fun RemoteHistoryTab(vm: PrinterDetailViewModel) {
    val hist by vm.remoteHistory.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<app.qiwi.q2.model.PrintRecord?>(null) }
    selected?.let { r -> HistoryRecordSheet(vm, r, onDismiss = { selected = null }) }
    LaunchedEffect(Unit) { if (vm.remoteHistory.value is LoadState.Idle) vm.loadHistory() }
    when (val h = hist) {
        LoadState.Idle, LoadState.Loading -> LoadingState(message = AppText.get("Lendo histórico da impressora…"))
        is LoadState.Failed -> ErrorState(h.message, onRetry = vm::loadHistory, modifier = Modifier.padding(16.dp))
        is LoadState.Loaded -> if (h.data.isEmpty()) {
            EmptyState(AppText.get("Sem histórico na impressora"), AppText.get("O firmware não registrou trabalhos ainda."), emptyList(), art = app.qiwi.q2.android.ui.components.EmptyArt.HISTORY)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                h.data.forEach { r ->
                    ThumbListRow(
                        title = KlipperText.cleanFileName(r.filename),
                        subtitle = listOfNotNull(
                            remoteStatusLabel(r.status),
                            Formatters.dateTimeFromEpochSec(r.startEpochSec),
                            Formatters.duration(r.printDurationSec),
                            r.filamentUsedMm?.let { String.format(Formatters.locale, "%.2f m", it / 1000.0) },
                        ).joinToString(" · "),
                        thumb = { m -> PrinterFileThumb(vm, r.filename, m) },
                        onClick = { selected = r },
                    )
                }
            }
        }
    }
}

private fun remoteStatusLabel(s: RemoteJobStatus): String = when (s) {
    RemoteJobStatus.COMPLETED -> AppText.get("Concluído")
    RemoteJobStatus.CANCELLED -> AppText.get("Cancelado")
    RemoteJobStatus.ERROR -> AppText.get("Erro")
    RemoteJobStatus.KLIPPY_SHUTDOWN -> AppText.get("Firmware desligou")
    RemoteJobStatus.KLIPPY_DISCONNECT -> AppText.get("Firmware desconectou")
    RemoteJobStatus.IN_PROGRESS -> AppText.get("Em andamento")
    RemoteJobStatus.INTERRUPTED -> AppText.get("Interrompido")
    RemoteJobStatus.UNKNOWN -> jobStateLabel("UNKNOWN_REMOTE")
}

@Composable
private fun CameraTab(vm: PrinterDetailViewModel) {
    val cams by vm.cameras.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (vm.cameras.value is LoadState.Idle) vm.loadCameras() }
    when (val c = cams) {
        LoadState.Idle, LoadState.Loading -> LoadingState(message = AppText.get("Procurando câmeras…"))
        is LoadState.Failed -> Column(Modifier.padding(16.dp)) {
            ErrorState(c.message, onRetry = vm::loadCameras, title = AppText.get("Câmera não disponível"))
        }
        is LoadState.Loaded -> if (c.data.isEmpty()) {
            EmptyState(AppText.get("Câmera não disponível"), AppText.get("A impressora não informou nenhuma câmera."), emptyList(), art = app.qiwi.q2.android.ui.components.EmptyArt.PRINTER)
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                c.data.forEach { cam -> CameraCard(vm, cam) }
            }
        }
    }
}

@Composable
private fun CameraCard(vm: PrinterDetailViewModel, cam: CameraEndpoint) {
    SectionCard {
        SectionTitle(cam.name)
        cam.service?.let { KeyValueRow(AppText.get("Serviço"), it) }
        if (cam.snapshotUrl == null) {
            WarningBanner(AppText.get("Câmera não disponível: sem URL de snapshot. Streams MJPEG/WebRTC ainda não são exibidos no app."))
        } else {
            val feed = remember(cam) { vm.cameraFeed(cam) }
            val frame by feed.collectAsStateWithLifecycle(initialValue = CameraFrame.Loading)
            when (val f = frame) {
                CameraFrame.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                is CameraFrame.Image -> {
                    Image(
                        bitmap = f.bitmap,
                        contentDescription = AppText.get("Imagem da câmera {0}", cam.name),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    )
                    Text(
                        AppText.get("Snapshot a cada 2 s · {0}", Formatters.dateTime(f.atMillis) ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                }
                is CameraFrame.Unavailable -> {
                    f.last?.let { img ->
                        Image(
                            bitmap = img.bitmap,
                            contentDescription = AppText.get("Última imagem recebida da câmera"),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        )
                    }
                    WarningBanner(AppText.get("Câmera não disponível: {0}. Tentando de novo…", f.reason))
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsTab(vm: PrinterDetailViewModel, p: PrinterEntity) {
    val probe by vm.probe.collectAsStateWithLifecycle()
    val probeWarning by vm.probeWarning.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (vm.probe.value is LoadState.Idle) vm.loadProbe(rerun = false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard {
            SectionTitle(AppText.get("Dispositivo"))
            KeyValueRow(AppText.get("Endereço"), if (p.isSimulated) AppText.get("Simulador") else "${p.host}:${p.port}")
            KeyValueRow(AppText.get("Impressão digital"), p.fingerprint ?: AppText.get("Não verificada"))
            KeyValueRow(AppText.get("Firmware"), p.firmware ?: AppText.get("Desconhecido"))
            KeyValueRow(AppText.get("Última leitura"), Formatters.dateTime(p.lastSeenAt) ?: AppText.get("Nunca"))
            KeyValueRow(AppText.get("Chave de API"), if (p.hasApiKey) AppText.get("Configurada (cifrada)") else AppText.get("Não configurada"))
        }
        val cameraDiag by vm.cameraDiagnostic.collectAsStateWithLifecycle()
        cameraDiag?.let { detail ->
            SectionCard {
                SectionTitle(AppText.get("Câmera"))
                Text(AppText.get("Último erro técnico"), style = MaterialTheme.typography.labelLarge)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
            }
        }
        OutlinedButton(
            onClick = { vm.loadProbe(rerun = true) },
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
        ) { Text(AppText.get("Rodar diagnóstico (somente leitura)")) }
        probeWarning?.let { WarningBanner(it) }
        when (val pr = probe) {
            LoadState.Idle, LoadState.Loading -> CircularProgressIndicator()
            is LoadState.Failed -> ErrorState(pr.message, onRetry = { vm.loadProbe(rerun = true) })
            is LoadState.Loaded -> {
                val r = pr.data
                if (r == null) {
                    InfoBanner(AppText.get("Nenhuma sondagem registrada ainda."))
                } else {
                    ProbeResultView(r)
                    SectionCard {
                        SectionTitle(AppText.get("Capacidades detectadas"))
                        val c = r.capabilities
                        KeyValueRow(AppText.get("Gerenciador de arquivos"), yesNo(c.hasFileManager))
                        KeyValueRow(AppText.get("Histórico"), yesNo(c.hasHistory))
                        KeyValueRow(AppText.get("API de webcam"), yesNo(c.hasWebcamApi))
                        KeyValueRow(AppText.get("Sensor de câmara"), yesNo(c.hasChamberSensor))
                        KeyValueRow("QIDI Box", when (c.qidiBoxDetected) { true -> AppText.get("Detectada"); false -> AppText.get("Não detectada"); null -> AppText.get("Desconhecido") })
                        KeyValueRow(AppText.get("Autenticação"), if (c.authRequired) AppText.get("Exigida") else AppText.get("Não exigida"))
                        if (c.moonrakerComponents.isNotEmpty()) KeyValueRow(AppText.get("Componentes"), c.moonrakerComponents.sorted().joinToString())
                        if (c.klipperObjects.isNotEmpty()) KeyValueRow(AppText.get("Objetos Klipper"), c.klipperObjects.sorted().joinToString())
                    }
                }
            }
        }
    }
}

private fun yesNo(b: Boolean) = if (b) AppText.get("Sim") else AppText.get("Não")

/** Detalhe de um trabalho do histórico da impressora: miniatura grande, dados e "Imprimir de novo". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryRecordSheet(vm: PrinterDetailViewModel, r: app.qiwi.q2.model.PrintRecord, onDismiss: () -> Unit) {
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val now = rememberNow(3_000)
    var details by remember { mutableStateOf(false) }
    val c = QiwiTheme.colors
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrinterFileThumb(vm, r.filename, Modifier.fillMaxWidth().aspectRatio(1.4f))
            Text(KlipperText.cleanFileName(r.filename), style = MaterialTheme.typography.titleLarge)
            KeyValueRow(AppText.get("Situação"), remoteStatusLabel(r.status))
            KeyValueRow(AppText.get("Data"), Formatters.dateTimeFromEpochSec(r.startEpochSec) ?: "–")
            KeyValueRow(AppText.get("Duração"), Formatters.duration(r.printDurationSec) ?: "–")
            KeyValueRow(AppText.get("Filamento"), r.filamentUsedMm?.let { String.format(Formatters.locale, "%.2f m", it / 1000.0) } ?: "–")
            val d = vm.decision(PrinterAction.START, now)
            PrimaryButton(AppText.get("Imprimir de novo"), onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth())
            Text(
                if (d is Decision.Denied) d.reason
                else AppText.get("Para imprimir de novo, prepare o modelo pelo QIWI Maker: só arquivos conferidos podem ser iniciados."),
                style = MaterialTheme.typography.bodySmall,
                color = c.textSecondary,
            )
            TextButton(onClick = { details = !details }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(if (details) AppText.get("Ocultar detalhes") else AppText.get("Detalhes")) }
            if (details) Text(AppText.get("Arquivo: {0}", r.filename), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
        }
    }
}
