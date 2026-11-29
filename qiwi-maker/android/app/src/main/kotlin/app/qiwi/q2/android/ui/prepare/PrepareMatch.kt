package app.qiwi.q2.android.ui.prepare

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxRules
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.PrintEstimateText
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.SpoolArt
import app.qiwi.q2.android.ui.components.SpoolArtMath
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText

/** O que cada cartão de "Combinar meu filamento" mostra (puro, testado). */
internal object FilamentMatch {
    data class Tile(val id: Int, val fileType: String, val fileColorHex: String?, val grams: Double?)

    /** Um cartão por filamento do projeto; sem lista no arquivo, um cartão com o material escolhido. */
    fun tiles(s: PrepareUiState): List<Tile> {
        val channels = ProjectFilamentDisplay.forProject(s)
        if (channels.isNotEmpty()) {
            return channels.map { Tile(it.id, it.type ?: FilamentAdvice.fileMaterial(s), it.color, it.grams) }
        }
        val material = PrepareFlow.selectedMaterial(s) ?: "PLA"
        return listOf(Tile(1, material, s.selectedSpool?.colorHex, null))
    }

    /** Rótulo curto da fonte física: "Ext" (bobina externa) ou "Slot n". */
    fun sourceShort(s: PrepareUiState): String {
        val now = s.printerFilament ?: return "Ext"
        return if (now.label.startsWith("Slot") || now.label.startsWith("Caixa")) now.label else "Ext"
    }

    /** Texto legível sobre a cor do cabeçalho do cartão. */
    fun onColor(argb: Long?): Color =
        if (argb != null && SpoolArtMath.luminance(argb) < 0.55f) Color.White else Color(0xFF101214)

    /** O material do arquivo pode ser trocado aqui? (só quando o arquivo não fixa o material). */
    fun canPickMaterial(s: PrepareUiState): Boolean = s.projectHints?.material == null && ProjectFilamentDisplay.forProject(s).isEmpty()
}

/**
 * "Combinar meu filamento", como no QIDI Maker: cada filamento do arquivo (faixa colorida no topo)
 * aponta para o que está na impressora (carretel embaixo). Com a Q2 desligada, mostra o último lido.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MatchFilamentSection(state: PrepareUiState, vm: PrepareViewModel, enabled: Boolean, onOpenFilaments: () -> Unit) {
    val c = QiwiTheme.colors
    var help by remember { mutableStateOf(false) }
    val now = state.printerFilament
    Column(Modifier.fillMaxWidth().testTag("match_filament"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(AppText.get("Combinar meu filamento"), style = MaterialTheme.typography.titleMedium, color = c.textSecondary)
            IconButton(onClick = { help = true }) {
                Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = AppText.get("Ajuda"), tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilamentMatch.tiles(state).forEach { tile -> MatchTile(tile, state, vm, enabled, onOpenFilaments) }
        }
        when {
            now == null && state.selectedPrinter != null && state.boxLoading ->
                Text(AppText.get("Lendo o filamento da impressora…"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            now == null && state.selectedPrinter != null ->
                Text(AppText.get("A Q2 não informou o filamento. Defina tipo e cor na tela dela."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            now != null && now.source != app.qiwi.q2.android.printer.FilamentNow.Source.LIVE ->
                Text(now.sourceText.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        FilamentAdvice.mismatch(state)?.let { msg ->
            WarningBanner(msg)
            val t = FilamentAdvice.target(state.box, state.boxChoice)?.type ?: now?.type
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t != null && BoxRules.baseType(t) != null) {
                    SecondaryButton(AppText.get("Usar {0} neste arquivo", BoxRules.baseType(t)), { vm.useMaterialOfSlot(t) }, Modifier.weight(1f).testTag("filament_use_slot_type"))
                }
                if (!state.boxAck) SecondaryButton(AppText.get("Imprimir assim mesmo"), vm::acknowledgeBoxMismatch, Modifier.weight(1f).testTag("filament_ack"))
            }
        }
    }
    if (help) {
        AlertDialog(
            onDismissRequest = { help = false },
            title = { Text(AppText.get("Combinar meu filamento")) },
            text = {
                Text(AppText.get("Em cima, o filamento que o arquivo pede (tipo e cor). Embaixo, o que está na impressora agora. Toque no cartão para escolher outro slot do Box, a bobina externa ou um carretel cadastrado."))
            },
            confirmButton = { TextButton(onClick = { help = false }) { Text(AppText.get("Entendi")) } },
        )
    }
}

@Composable
private fun MatchTile(tile: FilamentMatch.Tile, state: PrepareUiState, vm: PrepareViewModel, enabled: Boolean, onOpenFilaments: () -> Unit) {
    val c = QiwiTheme.colors
    var open by remember { mutableStateOf(false) }
    val now = state.printerFilament
    val headerArgb = DesignMath.parseHex(tile.fileColorHex)
    val spoolArgb = DesignMath.parseHex(now?.colorHex)
    val box = state.box
    val pickMaterial = FilamentMatch.canPickMaterial(state)
    val hasOptions = (box?.canChoose == true) || state.spools.isNotEmpty() || pickMaterial
    Box {
        Column(
            Modifier.width(132.dp).clip(QiwiShapes.tile).background(c.surface).border(1.dp, c.border, QiwiShapes.tile)
                .clickable(enabled = enabled && hasOptions, role = Role.DropdownList) { open = true }
                .testTag("match_tile_${tile.id}"),
        ) {
            Box(
                Modifier.fillMaxWidth().background(headerArgb?.let { Color(it) } ?: c.accentSoft).padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(tile.fileType, style = MaterialTheme.typography.labelLarge, color = if (headerArgb != null) FilamentMatch.onColor(headerArgb) else c.accentText, maxLines = 1)
            }
            HorizontalDivider(color = c.border)
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SpoolArt(spoolArgb, Modifier.size(40.dp))
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(FilamentMatch.sourceShort(state), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, maxLines = 1)
                    Text(now?.type ?: "?", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (hasOptions && enabled) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = AppText.get("Trocar"), tint = c.textSecondary)
            }
            tile.grams?.let { g ->
                PrintEstimateText.filament(g)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp)) }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (box?.canChoose == true) {
                box.selectable.forEach { sl ->
                    DropdownMenuItem(
                        leadingIcon = { Dot(sl.colorHex) },
                        text = { Text("${sl.label(box.multiBox)} · ${sl.type ?: "?"}") },
                        onClick = { open = false; vm.chooseBox(BoxChoice.Slot(sl.klipperName!!, sl.label(box.multiBox))) },
                    )
                }
                DropdownMenuItem(
                    leadingIcon = { Dot(box.external?.colorHex) },
                    text = { Text(AppText.get("Bobina externa") + (box.external?.type?.let { " · $it" } ?: "")) },
                    onClick = { open = false; vm.chooseBox(BoxChoice.External) },
                )
            }
            state.spools.forEach { sp ->
                DropdownMenuItem(
                    leadingIcon = { Dot(sp.colorHex) },
                    text = { Text(AppText.get("Carretel: {0}", "${sp.material} ${sp.brand}".trim())) },
                    onClick = { open = false; vm.setSpool(if (state.selectedSpoolId == sp.id) null else sp.id) },
                )
            }
            if (pickMaterial) {
                PrepareFlow.MATERIALS.forEach { m ->
                    DropdownMenuItem(text = { Text(AppText.get("Material: {0}", m)) }, onClick = { open = false; vm.setMaterial(m) })
                }
            }
            if (state.spools.isEmpty()) {
                DropdownMenuItem(text = { Text(AppText.get("Cadastrar carretéis…")) }, onClick = { open = false; onOpenFilaments() })
            }
        }
    }
}

@Composable
private fun Dot(hex: String?) {
    val color = FilamentAdvice.parseColor(hex) ?: QiwiTheme.colors.textSecondary.copy(alpha = 0.3f)
    Box(Modifier.size(14.dp).clip(CircleShape).background(color))
}

/** Interruptores da impressão (como "Time-lapse" no QIDI Maker), logo acima das opções avançadas. */
@Composable
internal fun PrintToggles(state: PrepareUiState, vm: PrepareViewModel, enabled: Boolean) {
    val c = QiwiTheme.colors
    var help by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(QiwiShapes.cardLarge).background(c.surface).border(1.dp, c.border, QiwiShapes.cardLarge),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(enabled = enabled, role = Role.Switch) { vm.setTimelapse(!state.timelapse) }
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(AppText.get("Time-lapse"), style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = { help = true }) {
                Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = AppText.get("Ajuda"), tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.weight(1f))
            Switch(checked = state.timelapse, onCheckedChange = { vm.setTimelapse(it) }, enabled = enabled, modifier = Modifier.testTag("timelapse_switch"))
        }
        state.timelapseNote?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.warning, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
        }
    }
    if (help) {
        AlertDialog(
            onDismissRequest = { help = false },
            title = { Text(AppText.get("Time-lapse")) },
            text = { Text(AppText.get("A câmera da Q2 tira uma foto a cada camada e junta tudo num vídeo no fim da impressão. O vídeo fica na aba Timelapse do Fluidd da impressora.")) },
            confirmButton = { TextButton(onClick = { help = false }) { Text(AppText.get("Entendi")) } },
        )
    }
}

/** Linha só de leitura: o suporte é decidido sozinho (projeto ou análise da peça). */
internal object SupportText {
    fun of(s: PrepareUiState): String = when {
        s.projectHints?.supports == true -> AppText.get("Suportes: ligados (definido no projeto)")
        s.projectHints?.supports == false -> AppText.get("Suportes: desligados (definido no projeto)")
        s.supportsDetected == true -> AppText.get("Suportes: automáticos (a peça tem partes no ar)")
        s.supportsDetected == false -> AppText.get("Suportes: não precisa (a peça se apoia sozinha)")
        else -> AppText.get("Suportes: decididos automaticamente ao preparar")
    }
}
