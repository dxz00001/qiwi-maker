package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.slicer.SlicerOptions
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.MetricTile
import app.qiwi.q2.android.ui.components.PrintEstimateText
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.StatusPill
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.components.rememberNow
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.domain.CostEstimator
import app.qiwi.q2.domain.Decision
import kotlinx.coroutines.delay

/** Texto quando o envio terminou e o início segue bloqueado pela política (P0-01/P0-03). */
val SENT_START_BLOCKED: String get() = AppText.get("Enviado. Inicie pela tela da impressora.")

/** Tela de preparo e confirmação para o modelo selecionado. */
@Composable
fun QuickPrintSheet(
    modelId: String,
    onDismiss: () -> Unit,
    onConfigureServer: () -> Unit,
    onOpenFilaments: () -> Unit = {},
    /** Abre a aba Impressora (e, com true, já na lista "Arquivos da impressora"). */
    onOpenPrinter: (showFiles: Boolean) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: PrepareViewModel = viewModel(
        key = "quick-$modelId",
        factory = vmFactory {
            PrepareViewModel(
                modelId = modelId,
                library = container.library,
                printers = container.printers,
                history = container.history,
                audit = container.audit,
                settings = container.settings,
                importer = container.importer,
                connections = container.connections,
                engines = container.engines,
                clock = container.clock,
                spoolRepo = container.spools,
                onReady = { title -> container.notifier.ready(title) },
            )
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val now = rememberNow(3_000)
    var autoTried by rememberSaveable(modelId) { mutableStateOf(false) }
    var confirmUpload by rememberSaveable { mutableStateOf(false) }
    var printSignal by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val pickGcode = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onGcodePicked(uri)
    }
    val c = QiwiTheme.colors
    val m = state.model
    val sliceable = m?.let { it.hasGeometry && it.format in PrepareUiState.SLICEABLE } == true
    // Modelo que não existe mais (apagado / pedido antigo): avisa e passa para o próximo, sem ficar em "Carregando…".
    LaunchedEffect(state.modelMissing) {
        if (state.modelMissing) {
            delay(1_200)
            if (vm.state.value.modelMissing) {
                container.intake.post(MODEL_MISSING, isError = true)
                onDismiss()
            }
        }
    }

    // Fatia sozinho quando há motor, consentimento e nada em andamento.
    LaunchedEffect(state.readyForAutoSlice, state.needsConsent, state.slicing, state.serverLoading) {
        if (!autoTried && sliceable && state.readyForAutoSlice && !state.needsConsent && !state.serverLoading && state.slicing == SlicingState.Idle) {
            autoTried = true
            vm.slice()
        }
    }
    // Mantém o status da impressora fresco enquanto há arquivo pronto para enviar.
    LaunchedEffect(state.verified != null, state.selectedPrinterId) {
        while (state.verified != null && state.currentReceipt == null) {
            vm.refreshSnapshot()
            delay(10_000)
        }
    }

    val decision = vm.uploadDecision(now)
    val receipt = state.currentReceipt
    val flow = state.startFlow
    val canSend = state.verified != null && decision is Decision.Allowed && !state.uploading && FilamentAdvice.blocker(state) == null
    val blocker = SendBlocker.reason(state, (decision as? Decision.Denied)?.reason)
    val canPrepareAgain = sliceable && autoTried && state.gcode == null &&
        state.slicing == SlicingState.Idle && state.readyForAutoSlice && !state.needsConsent && !state.serverLoading
    val footer: (@Composable () -> Unit)? = if (flow.visible) null else {
        {
            val label = when {
                state.uploading -> AppText.get("Enviando…")
                canPrepareAgain -> AppText.get("Preparar para a Q2")
                else -> AppText.get("Imprimir na Q2")
            }
            PrimaryButton(
                text = label,
                onClick = { if (canPrepareAgain) vm.slice() else printSignal++ },
                enabled = canPrepareAgain || if (receipt == null) canSend else !state.uploading && !state.starting,
                modifier = Modifier.fillMaxWidth().testTag("print_start_button"),
            )
        }
    }
    PrintWorkspace(
        onBack = onDismiss,
        footer = footer,
    ) {
        PrintStartHost(vm, state, printSignal)
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(m?.let { app.qiwi.q2.android.ui.models.CleanTitle.of(it.title, it.author) }
                ?: AppText.get("Carregando…"), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sliceable && state.plateOptions.size > 1) {
                val originalPlates = state.plateInfos.associateBy { it.id }
                Text(AppText.get("Placas"), style = MaterialTheme.typography.titleMedium)
                PlatePicker(
                    state.plateOptions.map { id -> originalPlates[id] ?: LocalPlateInfo(id, null, null) },
                    state.selectedPlate,
                    enabled = state.canEditSliceOptions && !state.gcodeBusy,
                ) { id ->
                    if (id != state.selectedPlate) {
                        if (state.readyForAutoSlice && !state.needsConsent) autoTried = true
                        vm.selectPlate(id)
                    }
                }
                if (originalPlates.values.any { it.seconds != null || it.grams != null }) {
                    Text(AppText.get("Estimativas do projeto original"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
            val plate = state.chosenSlicedPlate
            EngineWarningChips(plate?.warnings.orEmpty())
            val estimate = state.printEstimate
            val seconds = estimate.seconds
            val grams = estimate.grams
            if (m != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(PrintEstimateText.duration(seconds) ?: "—", AppText.get("Tempo"), Modifier.weight(1f), highlight = true)
                    MetricTile(PrintEstimateText.filament(grams, estimate.metres) ?: "—", AppText.get("Filamento"), Modifier.weight(1f))
                }
                if (seconds == null && grams == null && estimate.metres == null) {
                    Text(if (state.gcode == null && state.slicing !is SlicingState.Done)
                        AppText.get("Disponível após preparar") else AppText.get("Indisponível"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
                val price = state.pricePerKg
                val cost = if (grams != null && price != null)
                    CostEstimator.estimate(grams, price).total.takeIf { it.isFinite() } else null
                if (cost != null) MetricTile(
                    String.format(Formatters.locale, "R$ %.2f", cost),
                    AppText.get("Custo est."), Modifier.fillMaxWidth(),
                )
            }
            if (m != null) {
                val editable = !state.uploading && !state.starting && !flow.active && !state.isSlicing
                PrepareDestination(
                    printer = state.selectedPrinter?.name,
                    printerOptions = state.printers.takeIf { editable && it.size > 1 }.orEmpty().map { it.id to it.name },
                    bed = SlicerOptions.bedLabel(state.bedType),
                    bedOptions = SlicerOptions.BED_TYPES.takeIf { editable && sliceable }.orEmpty().map { it to SlicerOptions.bedLabel(it) },
                    onPrinter = vm::selectPrinter,
                    onBed = vm::setBedType,
                )
                state.currentSnapshot?.let { StatusPill(it.state) }
                if (!flow.visible && state.printers.isNotEmpty()) {
                    MatchFilamentSection(state, vm, enabled = editable && receipt == null, onOpenFilaments = onOpenFilaments)
                } else ProjectFilamentList(state)
                if (!flow.visible && receipt == null && state.printers.isNotEmpty()) PrintToggles(state, vm, enabled = editable)
            }

            // Versão (perfil do MakerWorld) usada automaticamente, com "trocar" discreto.
            val version = m?.canonicalUrl?.let { container.autoPrint.versionFor(it) }
            if (version?.chosenLabel != null && version.options.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppText.get("Versão: {0}", version.chosenLabel), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    TextButton(onClick = { onDismiss(); container.autoPrint.changeVersion(version) }, enabled = !state.uploading && !state.isSlicing, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                        Text(AppText.get("trocar"), color = c.accentText)
                    }
                }
            }
            when {
                state.modelError != null -> {
                    WarningBanner(state.modelError ?: "")
                    FailureDetails("modelo=$modelId; ${state.modelError}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(AppText.get("Tentar de novo"), vm::reloadModel, Modifier.weight(1f))
                        SecondaryButton(AppText.get("Fechar"), onDismiss, Modifier.weight(1f))
                    }
                }
                m == null -> Text(AppText.get("Carregando o modelo…"), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                m.isLinkOnly -> InfoBanner(AppText.get("Este item é só um link. Baixe o arquivo no site; a folha abre de novo quando ele chegar."))
                !sliceable && !m.isGcode -> InfoBanner(AppText.get("Este item não tem arquivo 3MF ou STL para preparar."))
                sliceable && !state.anyEngineConfigured -> {
                    InfoBanner(AppText.get("Nenhum lugar para preparar está disponível."))
                    SecondaryButton(AppText.get("Configurar onde preparar"), onConfigureServer, Modifier.fillMaxWidth())
                }
                sliceable && state.experimentalWouldWork -> {
                    WarningBanner(AppText.get("Só há um preparo experimental (ainda não comparado ao QIDI Studio)."))
                    SecondaryButton(AppText.get("Permitir fatiador experimental"), vm::enableExperimental, Modifier.fillMaxWidth())
                }
                sliceable && !state.serverLoading && state.route is app.qiwi.q2.domain.slicing.RouteDecision.NoEngine -> {
                    WarningBanner(AppText.get("Não dá para preparar aqui: ") + SendBlocker.noEngineText(state.route as app.qiwi.q2.domain.slicing.RouteDecision.NoEngine))
                    FailureDetails((state.route as app.qiwi.q2.domain.slicing.RouteDecision.NoEngine).reasons.joinToString("\n"))
                    SecondaryButton(AppText.get("Configurar onde preparar"), onConfigureServer, Modifier.fillMaxWidth())
                }
                sliceable && state.needsConsent -> {
                    InfoBanner(AppText.get("O modelo será preparado no seu computador ({0}), sem passar por nuvem ou terceiros.", state.serverUrl))
                    PrimaryButton(AppText.get("Preparar para a Q2"), vm::giveConsentAndSlice, Modifier.fillMaxWidth())
                }
            }

            when (val sl = state.slicing) {
                is SlicingState.Running -> SlicingProgress(sl.percent, sl.stage, state.routeLocation, vm::cancelSlice)
                is SlicingState.Failed -> {
                    WarningBanner(SendFailure.headline(sl.reason))
                    if (SendFailure.hasMoreThanHeadline(sl.reason)) FailureDetails(sl.reason)
                    SecondaryButton(AppText.get("Tentar de novo"), { vm.slice() }, Modifier.fillMaxWidth())
                }
                SlicingState.Cancelled -> {
                    InfoBanner(AppText.get("Preparo cancelado."))
                    SecondaryButton(AppText.get("Preparar de novo"), { vm.slice() }, Modifier.fillMaxWidth())
                }
                else -> Unit
            }

            val sel = state.gcode
            if (sel != null) {
                if (state.gcodeBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.report?.takeIf { !it.passed }?.let { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = if (r.passed) c.success else c.error)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (r.passed) AppText.get("Arquivo conferido") else SendFailure.reportText(r, experimental = sel.sliced?.experimental == true).orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!r.passed) FailureDetails(SendFailure.reportDetails(r, sel))
                }
                state.gcodeError?.let { WarningBanner(it) }
            }

            if (m != null && !state.startFlow.visible && state.currentReceipt == null) {
                PrepareMoreOptions(state, vm, sliceable, onPick = { pickGcode.launch(arrayOf("*/*")) }, onConfigureSlicer = onConfigureServer)
            }

            if (state.printers.isEmpty()) {
                InfoBanner(AppText.get("Adicione a sua QIDI Q2 na aba Impressora para enviar."))
                TextButton(onClick = { onOpenPrinter(false) }) { Text(AppText.get("Impressora")) }
            }
            StartFlowCard(
                vm, state,
                onRetry = { printSignal++ },
                onOpenPrinter = { onOpenPrinter(false) },
                onShowFiles = { onOpenPrinter(true) },
            )
            if (!flow.visible) {
                if (receipt == null) {
                    // A confirmação do arquivo experimental habilita a ação de impressão.
                    if (blocker == SendBlocker.TRUST_NEEDED) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
                                .toggleable(value = state.userConfirmedProfile, onValueChange = vm::setUserConfirmedProfile, enabled = !state.uploading, role = Role.Checkbox)
                                .testTag("trust_near_send"),
                        ) {
                            Checkbox(checked = state.userConfirmedProfile, onCheckedChange = null)
                            Text(SlicedSource.EXPERIMENTAL_CONFIRM_LABEL, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    blocker?.takeIf { SendBlocker.showInline(it) }?.let { DisabledReason(it) }
                    TextButton(
                        onClick = { confirmUpload = true },
                        enabled = canSend,
                        modifier = Modifier.heightIn(min = MinTouchTarget).testTag("send_only_button"),
                    ) { Text(AppText.get("Só enviar, sem iniciar"), color = c.textSecondary) }
                    state.uploadError?.let {
                        WarningBanner(it)
                        FailureDetails(state.uploadErrorDetails)
                    }
                } else {
                    // Enviado sem iniciar (ação secundária): o botão principal inicia o que já está na Q2.
                    InfoBanner(AppText.get("Enviado sem iniciar. O arquivo está na Q2."), icon = Icons.Rounded.CheckCircle)
                }
            }

        }
    }

    if (confirmUpload) {
        val p = state.selectedPrinter
        val v = state.verified
        AlertDialog(
            onDismissRequest = { confirmUpload = false },
            title = { Text(AppText.get("Enviar sem iniciar?")) },
            text = {
                Text(
                    AppText.get("Destino: {0} ({1})\nArquivo: {2}\n", p?.name ?: "—", p?.let { "${it.host}:${it.port}" } ?: "—", v?.remoteFileName ?: "—") +
                        AppText.get("Código do arquivo: {0}…\nO arquivo será enviado SEM iniciar a impressão.", v?.sha256?.take(16) ?: "—"),
                )
            },
            confirmButton = { TextButton(onClick = { confirmUpload = false; vm.confirmUpload() }) { Text(AppText.get("Confirmar envio")) } },
            dismissButton = { TextButton(onClick = { confirmUpload = false }) { Text(AppText.get("Cancelar")) } },
        )
    }
}

/** Rótulos amigáveis de "Onde preparar". */
fun prepareLabel(mode: app.qiwi.q2.domain.slicing.RouteMode): String = when (mode) {
    app.qiwi.q2.domain.slicing.RouteMode.AUTO -> AppText.get("Automático")
    app.qiwi.q2.domain.slicing.RouteMode.HOME_SERVER -> AppText.get("Meu PC")
    app.qiwi.q2.domain.slicing.RouteMode.CLOUD -> "Nuvem / remoto"
    app.qiwi.q2.domain.slicing.RouteMode.PHONE -> AppText.get("Este celular")
}

fun prepareLabel(loc: app.qiwi.q2.domain.slicing.EngineLocation?): String = when (loc) {
    app.qiwi.q2.domain.slicing.EngineLocation.HOME_SERVER -> AppText.get("Meu PC")
    app.qiwi.q2.domain.slicing.EngineLocation.CLOUD -> "Nuvem / remoto"
    app.qiwi.q2.domain.slicing.EngineLocation.PHONE -> AppText.get("Este celular")
    else -> "–"
}
