package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxRules
import app.qiwi.q2.android.printer.BoxSlot
import app.qiwi.q2.android.printer.BoxState
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.theme.QiwiTheme

/** Regras puras do cartão "Filamento": o que a Q2 vai usar × o material do arquivo (testado). */
object FilamentAdvice {
    data class Target(val label: String, val type: String?, val colorHex: String?)

    fun fileMaterial(s: PrepareUiState): String = s.selectedSpool?.material ?: s.selectedFilament ?: "PLA"

    /** Slot/bobina que a Q2 usará nesta impressão (a escolha do dono, ou o que a Q2 já tem). */
    fun target(box: BoxState?, choice: BoxChoice?): Target? {
        if (box == null || !box.hasBox) return null
        return when {
            choice is BoxChoice.External || (choice == null && box.usesExternal) ->
                Target(AppText.get("Bobina externa"), box.external?.type, box.external?.colorHex)
            choice is BoxChoice.Slot -> box.slots.firstOrNull { it.klipperName == choice.klipperName }
                ?.let { Target(it.label(box.multiBox), it.type, it.colorHex) }
            else -> box.current?.let { Target(it.label(box.multiBox), it.type, it.colorHex) }
        }
    }

    fun mismatch(s: PrepareUiState): String? {
        val t = target(s.box, s.boxChoice) ?: return null
        val file = fileMaterial(s)
        return if (BoxRules.typeMatches(t.type, file)) null else BoxRules.mismatchMessage(t.label, t.type, file)
    }

    /** Motivo que segura o "Imprimir": tipo diferente sem confirmação do dono. null = liberado. */
    fun blocker(s: PrepareUiState): String? =
        mismatch(s)?.takeIf { !s.boxAck }?.let { AppText.get("Filamento diferente do arquivo: escolha uma opção acima.") }

    fun parseColor(hex: String?): Color? = hex?.removePrefix("#")?.takeIf { it.length == 6 }
        ?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
}

@Composable
private fun Dot(hex: String?) {
    val c = FilamentAdvice.parseColor(hex) ?: QiwiTheme.colors.textSecondary.copy(alpha = 0.3f)
    Box(Modifier.size(14.dp).clip(CircleShape).background(c))
}

/**
 * "Filamento": uma linha com o que a Q2 vai usar. Só mostra o seletor quando a Q2 expôs os slots;
 * sem Box, nada de seletor (a Q2 usa a bobina externa).
 */
@Composable
fun FilamentCard(vm: PrepareViewModel, state: PrepareUiState, enabled: Boolean) {
    val c = QiwiTheme.colors
    val box = state.box
    if (state.printers.isEmpty() || box == null) return
    val file = FilamentAdvice.fileMaterial(state)
    val target = FilamentAdvice.target(box, state.boxChoice)
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("filament_card"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceRaised)
                .then(if (box.canChoose && enabled) Modifier.clickable { open = !open } else Modifier)
                .heightIn(min = MinTouchTarget).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(target?.colorHex)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(AppText.get("Filamento"), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                Text(
                    when {
                        !box.hasBox -> AppText.get("Bobina externa · {0}", file)
                        target != null -> "${target.label} · ${target.type ?: "tipo não informado"}"
                        else -> AppText.get("Veja na tela da Q2")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("filament_value"),
                )
            }
            if (box.canChoose && enabled) Text(if (open) AppText.get("fechar") else AppText.get("trocar"), color = c.accentText, style = MaterialTheme.typography.labelLarge)
        }
        if (open && box.canChoose) {
            Column(Modifier.fillMaxWidth().testTag("filament_options")) {
                box.selectable.forEach { sl ->
                    SlotRow(sl, box, selected = state.boxChoice.let { ch -> (ch as? BoxChoice.Slot)?.klipperName == sl.klipperName } ||
                        (state.boxChoice == null && box.current?.klipperName == sl.klipperName), file) {
                        vm.chooseBox(BoxChoice.Slot(sl.klipperName!!, sl.label(box.multiBox))); open = false
                    }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable { vm.chooseBox(BoxChoice.External); open = false }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(box.external?.colorHex); Spacer(Modifier.width(10.dp))
                    Text(AppText.get("Bobina externa") + (box.external?.type?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    AppText.get("Recurso novo: na primeira vez, confira na tela da Q2 se o slot certo foi usado."),
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
        }
        FilamentAdvice.mismatch(state)?.let { msg ->
            WarningBanner(msg)
            val t = target?.type
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t != null && BoxRules.baseType(t) != null) {
                    SecondaryButton(AppText.get("Usar {0} neste arquivo", BoxRules.baseType(t)), { vm.useMaterialOfSlot(t) }, Modifier.weight(1f).testTag("filament_use_slot_type"))
                }
                if (!state.boxAck) SecondaryButton(AppText.get("Imprimir assim mesmo"), vm::acknowledgeBoxMismatch, Modifier.weight(1f).testTag("filament_ack"))
            }
        }
    }
}

@Composable
private fun SlotRow(sl: BoxSlot, box: BoxState, selected: Boolean, file: String, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    val ok = BoxRules.typeMatches(sl.type, file)
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(sl.colorHex); Spacer(Modifier.width(10.dp))
        Text("${sl.label(box.multiBox)} · ${sl.type ?: "?"}${sl.vendor?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (!ok) Text(AppText.get("outro tipo"), style = MaterialTheme.typography.labelMedium, color = c.warm)
        if (selected) Text(AppText.get("  em uso"), style = MaterialTheme.typography.labelMedium, color = c.accentText)
    }
}
