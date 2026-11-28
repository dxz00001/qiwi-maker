package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.android.ui.components.EmptyIllustration
import app.qiwi.q2.android.ui.components.EmptyArt
import androidx.compose.ui.text.style.TextAlign
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.library.label
import app.qiwi.q2.android.printer.SnapshotFreshness
import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.android.slicer.SliceSummary
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.slicer.SlicerOptions
import app.qiwi.q2.android.ui.components.BottomActionBar
import app.qiwi.q2.android.ui.components.ColorDot
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.ExperimentalBadge
import app.qiwi.q2.android.ui.components.FreshnessText
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.MetricTile
import app.qiwi.q2.android.ui.components.OriginBadge
import app.qiwi.q2.android.ui.components.Overline
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.PillTone
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.ProgressBar
import app.qiwi.q2.android.ui.components.ProgressRing
import app.qiwi.q2.android.ui.components.QiwiBadge
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.SafetyLockedBanner
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.SegmentedPills
import app.qiwi.q2.android.ui.components.StatChip
import app.qiwi.q2.android.ui.components.StatusPill
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.components.pressClickable
import app.qiwi.q2.android.ui.components.rememberNow
import app.qiwi.q2.android.ui.devices.UnlockSheet
import app.qiwi.q2.android.ui.models.CleanTitle
import app.qiwi.q2.android.ui.models.FOREIGN_PROFILE_MESSAGE
import app.qiwi.q2.android.ui.models.ModelThumb
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.ui.theme.QiwiType
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.android.util.PtText
import app.qiwi.q2.domain.CostEstimator
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.gcode.PreflightReport
import app.qiwi.q2.domain.gcode.Severity
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.delay

/** Opções de preparo compartilhadas pela folha "Imprimir na Q2" (a única tela de impressão). */
@Composable
fun PrepareDecisions(state: PrepareUiState, vm: PrepareViewModel, onOpenFilaments: () -> Unit) {
    val c = QiwiTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // (A placa é escolhida pelas miniaturas no topo da folha: tocar já prepara aquela placa.)
        // 1) Material
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline(AppText.get("Material"))
            val selMaterial = PrepareFlow.selectedMaterial(state)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.spools, key = { "sp-" + it.id }) { sp ->
                    ChoiceChip(
                        label = "${sp.material} ${sp.brand}".trim(),
                        selected = state.selectedSpoolId == sp.id,
                        onClick = { vm.setSpool(if (state.selectedSpoolId == sp.id) null else sp.id) },
                        leading = { ColorDot(DesignMath.parseHex(sp.colorHex) ?: 0xFF888888, size = 16.dp) },
                    )
                }
                items(PrepareFlow.MATERIALS, key = { "mat-$it" }) { m ->
                    ChoiceChip(m, selected = state.selectedSpool == null && selMaterial == m, onClick = { vm.setMaterial(m) })
                }
            }
            if (state.spools.isEmpty()) {
                Text(AppText.get("Cadastre suas bobinas para ver cor e custo."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                    modifier = Modifier.clickable(onClick = onOpenFilaments))
            }
        }
        Text(
            PrepareFlow.processLabel(state),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
        )

    }
}

@Composable
fun PrepareMoreOptions(state: PrepareUiState, vm: PrepareViewModel, sliceable: Boolean, onPick: () -> Unit, onConfigureSlicer: () -> Unit) {
    val c = QiwiTheme.colors
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(QiwiShapes.cardLarge).background(c.surface).border(1.dp, c.border, QiwiShapes.cardLarge)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).pressClickable { open = !open }.padding(horizontal = 16.dp).testTag("more_options"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(AppText.get("Mais opções"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = if (open) AppText.get("Recolher") else AppText.get("Expandir"), tint = c.textSecondary)
        }
        AnimatedVisibility(open, enter = fadeIn(tween(200)) + expandVertically(tween(200)), exit = fadeOut(tween(150)) + shrinkVertically(tween(150))) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (sliceable) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(QiwiShapes.tile).background(c.surface).border(1.dp, c.border, QiwiShapes.tile)
                            .clickable { vm.setSupportsAuto(!state.supportsAuto) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(AppText.get("Suportes"), style = MaterialTheme.typography.titleSmall)
                            Text(AppText.get("Apoio automático em partes suspensas"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(checked = state.supportsAuto, onCheckedChange = { vm.setSupportsAuto(it) }, modifier = Modifier.testTag("supports_switch"))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Overline(AppText.get("Preparar em"))
                        PrepareWherePicker(state, vm::setRouteMode, onConfigureSlicer)
                        TextButton(onClick = vm::refreshEngines, enabled = !state.serverLoading && !state.isSlicing, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                            Text(AppText.get("Atualizar lista"), color = c.textSecondary)
                        }
                    }
                    if (state.filamentGroups.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Overline(AppText.get("Perfil de filamento do servidor"))
                            state.filamentGroups.forEach { g ->
                                Text(g.type, style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(g.presets) { name -> ChoiceChip(name, state.selectedFilament == name, { vm.setFilament(name) }) }
                                }
                            }
                        }
                    }
                    // (O aviso de "só há preparo experimental" aparece uma vez, no topo da folha.)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Overline(AppText.get("Arquivo pronto (já preparado)"))
                    SecondaryButton(if (state.gcode == null) AppText.get("Escolher arquivo pronto") else AppText.get("Trocar arquivo pronto"), onPick, Modifier.fillMaxWidth(), enabled = !state.uploading && !state.isSlicing)
                    if (state.gcodeBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.gcode?.takeIf { it.sliced == null }?.let { sel ->
                        Text(sel.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        ConfirmRow(AppText.get("Preparei este arquivo com o perfil da QIDI Q2"), state.userConfirmedProfile, !state.uploading, vm::setUserConfirmedProfile)
                        if (sel.generator == null) Text(AppText.get("Sem o programa de origem no cabeçalho, o arquivo fica bloqueado mesmo com a caixa marcada."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        TextButton(onClick = vm::clearGcode, enabled = !state.uploading, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Remover arquivo"), color = c.error) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfirmRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .toggleable(value = checked, onValueChange = onChange, enabled = enabled, role = Role.Checkbox),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Chip de escolha compacto (pílula; selecionado = borda e fundo kiwi). */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null) {
    val c = QiwiTheme.colors
    Row(
        Modifier
            .heightIn(min = MinTouchTarget)
            .clip(QiwiShapes.pill)
            .background(if (selected) c.accentSoft else c.surface)
            .border(BorderStroke(1.dp, if (selected) c.accent else c.border), QiwiShapes.pill)
            .selectable(selected = selected, enabled = enabled, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) c.accentText else c.textPrimary, maxLines = 1)
    }
}

@Composable
fun DisabledReason(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Warning, contentDescription = AppText.get("Motivo"), tint = QiwiTheme.colors.warning)
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
    }
}
