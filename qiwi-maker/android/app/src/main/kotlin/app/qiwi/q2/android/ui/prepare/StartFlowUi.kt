package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.ui.components.Overline
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.PillTone
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.models.CleanTitle
import app.qiwi.q2.android.ui.models.ModelThumb
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters

/**
 * Diálogos do "Imprimir na Q2": liberação inline (uma vez por impressora) e a confirmação do dono.
 * [requestSignal] sobe a cada toque no botão principal; o resto é decidido aqui (liberar → confirmar → imprimir).
 */
@Composable
fun PrintStartHost(vm: PrepareViewModel, state: PrepareUiState, requestSignal: Int) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    var unlock by rememberSaveable { mutableStateOf(false) }
    var afterUnlock by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(requestSignal) {
        if (requestSignal > 0 && state.verified != null && state.selectedPrinter != null && !state.startFlow.active) {
            if (StartRules.needsUnlock(state)) unlock = true else confirm = true
        }
    }
    // Depois de liberar (gate atualizado), segue direto para a confirmação.
    LaunchedEffect(afterUnlock, state.gate.physicalActionsUnlocked) {
        if (afterUnlock && state.gate.physicalActionsUnlocked) { afterUnlock = false; confirm = true }
    }

    if (unlock) {
        InlineUnlockSheet(
            printerName = state.selectedPrinter?.name ?: "esta Q2",
            onConfirm = { unlock = false; afterUnlock = true; vm.unlockSelectedPrinter() },
            onDismiss = { unlock = false },
        )
    }
    if (confirm) {
        PrintConfirmDialog(
            state = state,
            onCancel = { confirm = false },
            onPrint = { confirm = false; vm.startPrint() },
        )
    }
}

/** Liberação curta, UMA vez por impressora (revogável em Configurações). Mesma gravação/auditoria da aba Impressora. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InlineUnlockSheet(printerName: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var owner by rememberSaveable { mutableStateOf(false) }
    val c = QiwiTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = c.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(AppText.get("Liberar a impressão remota"), style = MaterialTheme.typography.titleLarge)
            Text(
                AppText.get("Com a liberação, o QIWI Maker pode aquecer e começar a imprimir em {0} quando você tocar em Imprimir. ", printerName) +
                    AppText.get("Vale só para esta impressora e pode ser desligada em Configurações. Cada impressão ainda pede a sua confirmação."),
                style = MaterialTheme.typography.bodyMedium,
                color = c.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(QiwiShapes.tile).background(c.surfaceRaised)
                    .toggleable(value = owner, onValueChange = { owner = it }, role = Role.Checkbox)
                    .padding(horizontal = 12.dp).testTag("inline_unlock_owner"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = owner, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text(AppText.get("Eu, dono da impressora, libero a impressão remota nesta Q2"), style = MaterialTheme.typography.bodyMedium)
            }
            PrimaryButton(AppText.get("Liberar e imprimir"), onConfirm, Modifier.fillMaxWidth().testTag("inline_unlock_confirm"), enabled = owner)
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Cancelar"), color = c.textSecondary) }
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** Confirmação estilo app oficial: miniatura, nome, material, tempo e filamento, destino e a frase de segurança. */
@Composable
fun PrintConfirmDialog(state: PrepareUiState, onCancel: () -> Unit, onPrint: () -> Unit) {
    val c = QiwiTheme.colors
    val m = state.model
    val estimate = state.printEstimate
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(AppText.get("Imprimir agora?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(72.dp).clip(QiwiShapes.tile).background(c.surfaceRaised)) {
                        if (m != null) ModelThumb(m, showLabel = false)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m?.let { CleanTitle.of(it.title, it.author) } ?: AppText.get("Modelo"), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(PrepareFlow.summary(state), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        app.qiwi.q2.android.ui.components.PrintEstimateDetails(
                            estimate.seconds, estimate.grams, metres = estimate.metres,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(AppText.get("Destino: {0}", state.selectedPrinter?.name ?: "—"))
                }
                app.qiwi.q2.android.ui.prepare.FilamentAdvice.target(state.box, state.boxChoice)?.let { t ->
                    Text(AppText.get("Filamento: {0}", t.label) + (t.type?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                }
                if (state.boxChoice != null) Text(AppText.get("Vou trocar o slot na Q2 antes de começar. Recurso novo: confira na tela da Q2 se o slot certo foi usado."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                Text(AppText.get("A Q2 vai aquecer e começar a imprimir. Confira se a mesa está livre e o filamento carregado."), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onPrint, modifier = Modifier.testTag("print_confirm")) { Text(AppText.get("Imprimir")) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(AppText.get("Cancelar")) } },
    )
}

/** Lista de passos animados: Enviando → Confirmando na Q2 → Iniciando → Imprimindo. Erro curto com "Detalhes" e "Tentar de novo". */
@Composable
fun StartFlowCard(
    vm: PrepareViewModel,
    state: PrepareUiState,
    onRetry: () -> Unit,
    onOpenPrinter: () -> Unit,
    onShowFiles: () -> Unit,
) {
    val f = state.startFlow
    if (!f.visible) return
    val c = QiwiTheme.colors
    QiwiCard(raised = true, modifier = Modifier.testTag("start_flow")) {
        // Miniatura: a que a Q2 mostra do arquivo enviado; se ela não tiver, a do modelo da biblioteca.
        val thumb = state.remoteThumb
        val model = state.model
        if (thumb != null || model != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(QiwiShapes.tile).background(c.surfaceRaised).testTag("start_flow_thumb")) {
                    if (thumb != null) androidx.compose.foundation.Image(
                        thumb.asImageBitmap(), contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) else if (model != null) ModelThumb(model, showLabel = false)
                }
                Spacer(Modifier.width(12.dp))
                Text(model?.let { CleanTitle.of(it.title, it.author) } ?: (f.remoteName ?: AppText.get("Arquivo")), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        f.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
        if (f.done) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = c.onAccent)
                }
                Spacer(Modifier.width(12.dp))
                Text(AppText.get("Imprimindo!"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("printing_now"))
            }
        }
        StartRules.steps(f).forEach { step ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 36.dp)) {
                val bg by animateColorAsState(
                    when (step.status) {
                        StepStatus.DONE -> c.accent
                        StepStatus.ACTIVE -> c.accentSoft
                        StepStatus.FAILED -> c.errorContainer
                        StepStatus.PENDING -> c.surfaceRaised
                    },
                    tween(200), label = "start-step-bg",
                )
                Box(Modifier.size(28.dp).clip(CircleShape).background(bg).border(1.dp, if (step.status == StepStatus.PENDING) c.border else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                    when (step.status) {
                        StepStatus.DONE -> Icon(Icons.Rounded.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(16.dp))
                        StepStatus.ACTIVE -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                        StepStatus.FAILED -> Icon(Icons.Rounded.Warning, contentDescription = null, tint = c.error, modifier = Modifier.size(16.dp))
                        StepStatus.PENDING -> Unit
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(step.label, style = MaterialTheme.typography.titleSmall, color = if (step.status == StepStatus.PENDING) c.textSecondary else c.textPrimary)
            }
        }
        StartRules.confirmedLine(f.remoteName, f.remoteSizeBytes)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = c.accentText, modifier = Modifier.testTag("confirmed_on_q2"))
            SecondaryButton(AppText.get("Ver arquivos da Q2"), onShowFiles, Modifier.fillMaxWidth())
        }
        f.error?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodyMedium, color = c.error)
            FailureDetails(f.details)
            // "Tentar de novo" do INÍCIO só depois de provar que a impressão NÃO começou; as outras etapas ainda não iniciaram nada.
            if (f.failedAt != StartStage.STARTING || f.canRetryStart) {
                PrimaryButton(AppText.get("Tentar de novo"), onRetry, Modifier.fillMaxWidth().testTag("start_retry"))
            }
            TextButton(onClick = vm::dismissStartFlow, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Fechar"), color = c.textSecondary) }
        }
        if (f.done) {
            PrimaryButton(AppText.get("Ver na Impressora"), onOpenPrinter, Modifier.fillMaxWidth().testTag("open_printer_tab"))
            Overline(AppText.get("Parar e acompanhar ao vivo na aba Impressora"))
        }
    }
}
