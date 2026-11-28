package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.printer.ControlUnlock
import app.qiwi.q2.android.printer.Heater
import app.qiwi.q2.android.printer.KlipperText
import app.qiwi.q2.android.printer.MaterialPreset
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.model.FanRole
import app.qiwi.q2.model.PrinterSnapshot

/**
 * Pedido de comando: verifica limites + OperationPolicy; bloqueado → explica; permitido → confirmação
 * de UM toque mostrando o que vai acontecer. Nada é enviado sem esse toque.
 */
class CommandRequester(private val vm: PrinterDetailViewModel) {
    var pending by mutableStateOf<ControlCommand?>(null)
    var denied by mutableStateOf<Pair<String, String>?>(null)

    fun request(cmd: ControlCommand) {
        when (val d = vm.commandDecision(cmd, System.currentTimeMillis())) {
            is Decision.Denied -> denied = cmd.describe() to d.reason
            Decision.Allowed -> pending = cmd
        }
    }
}

@Composable
fun rememberCommandRequester(vm: PrinterDetailViewModel): CommandRequester = remember(vm) { CommandRequester(vm) }

@Composable
fun CommandDialogs(r: CommandRequester, vm: PrinterDetailViewModel) {
    r.pending?.let { cmd ->
        AlertDialog(
            onDismissRequest = { r.pending = null },
            title = { Text(cmd.describe()) },
            text = { Text(AppText.get("Confirme para enviar este comando agora. Ele não é repetido sozinho.")) },
            confirmButton = {
                TextButton(onClick = { r.pending = null; vm.sendCommand(cmd) }, modifier = Modifier.testTag("confirm_command")) { Text(AppText.get("Confirmar")) }
            },
            dismissButton = { TextButton(onClick = { r.pending = null }) { Text(AppText.get("Cancelar")) } },
        )
    }
    r.denied?.let { (what, why) ->
        AlertDialog(
            onDismissRequest = { r.denied = null },
            title = { Text(what) },
            text = { Text(why) },
            confirmButton = { TextButton(onClick = { r.denied = null }) { Text(AppText.get("Entendi")) } },
        )
    }
}

/** Cartão claro do portão (no lugar do banner vermelho) com "Liberar controles". */
@Composable
fun ControlsGateCard(vm: PrinterDetailViewModel) {
    val settings by vm.appSettings.collectAsStateWithLifecycle()
    val c = QiwiTheme.colors
    var sheet by remember { mutableStateOf(false) }
    val unlocked = settings.printerUnlocks.containsKey(vm.printerIdForUi) || settings.safetyGate.physicalActionsUnlocked
    if (!unlocked) {
        LockStrip(ControlUnlock.LOCKED_TITLE, SafetyGate.LOCKED_MESSAGE, onUnlock = { sheet = true })
    }
    if (sheet) UnlockSheet(onConfirm = { sheet = false; vm.unlockControls() }, onDismiss = { sheet = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockSheet(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var checked by remember { mutableStateOf(setOf<Int>()) }
    var owner by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = QiwiTheme.colors.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(AppText.get("Liberar controles remotos"), style = MaterialTheme.typography.titleLarge)
            Text(
                AppText.get("Vale só para esta impressora e pode ser revogado em Configurações. Mesmo liberado, aquecer, mover e iniciar pedem confirmação."),
                style = MaterialTheme.typography.bodySmall,
                color = QiwiTheme.colors.textSecondary,
            )
            ControlUnlock.CHECKLIST.forEachIndexed { i, item ->
                CheckRow(item, i in checked, Modifier.testTag("unlock_check_$i")) { on -> checked = if (on) checked + i else checked - i }
            }
            Spacer(Modifier.height(4.dp))
            CheckRow(AppText.get(ControlUnlock.OWNER_STATEMENT), owner, Modifier.testTag("unlock_owner")) { owner = it }
            app.qiwi.q2.android.ui.components.PrimaryButton(
                AppText.get("Liberar controles"),
                onClick = onConfirm,
                enabled = ControlUnlock.canUnlock(checked, owner),
                modifier = Modifier.fillMaxWidth().testTag("unlock_confirm"),
            )
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Cancelar")) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = MinTouchTarget).toggleable(checked, onValueChange = onChange, role = Role.Checkbox),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(text, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Parada de emergência: sempre disponível, com confirmação. */
@Composable
fun EmergencyStopButton(vm: PrinterDetailViewModel) {
    var confirm by remember { mutableStateOf(false) }
    val c = QiwiTheme.colors
    OutlinedButton(
        onClick = { confirm = true },
        shape = app.qiwi.q2.android.ui.theme.QiwiShapes.pill,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.error.copy(alpha = 0.6f)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = c.errorContainer, contentColor = c.error),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(AppText.get("Parada de emergência"), style = MaterialTheme.typography.titleSmall) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(AppText.get("Parada de emergência?")) },
            text = { Text(AppText.get("Desliga motores e aquecedores na hora. A impressão atual é perdida e a Q2 precisa ser reiniciada pela tela dela.")) },
            confirmButton = { TextButton(onClick = { confirm = false; vm.emergencyStop() }) { Text(AppText.get("Parar agora"), color = c.error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(AppText.get("Cancelar")) } },
        )
    }
}

/** Folha de temperatura: teclado numérico, predefinições de material e "Desligar". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TempControlSheet(heater: Heater, current: Double?, target: Double?, onSend: (ControlCommand) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember { mutableStateOf(target?.takeIf { it > 0 }?.toInt()?.toString() ?: "") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = QiwiTheme.colors.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(AppText.get("Temperatura: {0}", heater.label.lowercase()), style = MaterialTheme.typography.titleLarge)
            Text(AppText.get("Agora: {0}", current?.let { "${it.toInt()} °C" } ?: "–"), style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter(Char::isDigit).take(3) },
                label = { Text(AppText.get("Alvo (°C)")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("temp_input_${heater.name.lowercase()}"),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MaterialPreset.entries.filter { it.targetFor(heater) > 0 }) { m ->
                    FilterChip(selected = text == m.targetFor(heater).toString(), onClick = { text = m.targetFor(heater).toString() }, label = { Text("${m.label} ${m.targetFor(heater)}°") })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSend(ControlCommand.SetTemp(heater, 0)) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text(AppText.get("Desligar")) }
                Button(
                    onClick = { text.toIntOrNull()?.let { onSend(ControlCommand.SetTemp(heater, it)) } },
                    enabled = text.toIntOrNull() != null,
                    modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget).testTag("temp_set"),
                ) { Text(AppText.get("Definir")) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Ventoinhas (0–100%), luz e aquecedor da câmara com controles de verdade (sujeitos ao portão). */
@Composable
fun FansLightControls(vm: PrinterDetailViewModel, s: PrinterSnapshot?, r: CommandRequester, onChamberTemp: () -> Unit) {
    val objects by vm.objects.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadObjects() }
    val generic = app.qiwi.q2.android.printer.ExtrasJson.genericFans(objects)
    QiwiCard {
        SectionTitle(AppText.get("Ventoinhas"))
        FanRole.entries.forEach { role ->
            val current = s?.fans?.get(role)
            // Peça = M106; demais: fan_generic detectado no objeto da impressora.
            val name = when (role) {
                FanRole.PART -> null
                FanRole.AUXILIARY -> generic.firstOrNull { it.contains("aux", true) }
                FanRole.CHAMBER -> generic.firstOrNull { it.contains("chamber", true) || it.contains("exhaust", true) || it.contains("box", true) }
            }
            val available = current != null && (role == FanRole.PART || name != null)
            var pos by remember(current) { mutableFloatStateOf(((current ?: 0.0) * 100).toFloat()) }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(role.label, modifier = Modifier.weight(1f))
                    Text(if (current == null) "–" else "${pos.toInt()}%", style = MaterialTheme.typography.labelLarge)
                }
                Slider(
                    value = pos, onValueChange = { pos = it }, valueRange = 0f..100f, steps = 9,
                    enabled = available,
                    onValueChangeFinished = { r.request(ControlCommand.SetFan(name, role.label.lowercase(), pos.toInt())) },
                )
            }
        }
    }
    QiwiCard {
        SectionTitle(AppText.get("Luz e câmara"))
        val lightOn = (s?.light ?: 0.0) > 0
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) {
            Text(AppText.get("Luz"), modifier = Modifier.weight(1f))
            Switch(checked = lightOn, onCheckedChange = { r.request(ControlCommand.Light(it)) }, enabled = s?.light != null)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clickable(enabled = s?.chamber != null, onClick = onChamberTemp)) {
            Column(Modifier.weight(1f)) {
                Text(AppText.get("Aquecedor da câmara"))
                Text(s?.chamber?.let { if (it.target > 0) "Alvo ${it.target.toInt()} °C" else AppText.get("Desligado") } ?: "–", style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
            }
            TextButton(onClick = onChamberTemp, enabled = s?.chamber != null) { Text(AppText.get("Ajustar")) }
        }
    }
}

/** Mover: passos 0.1/1/10/50, XY, Z, origem, extrudar/retrair e desligar motores. */
@Composable
fun MoveControls(r: CommandRequester, s: PrinterSnapshot?) {
    var step by remember { mutableDoubleStateOf(10.0) }
    val c = QiwiTheme.colors
    QiwiCard {
        SectionTitle(AppText.get("Mover"))
        app.qiwi.q2.android.ui.components.Overline(AppText.get("Passo (mm)"))
        app.qiwi.q2.android.ui.components.SegmentedPills(
            ControlCommand.JOG_STEPS.map { ControlCommand.fmt(it) },
            ControlCommand.JOG_STEPS.indexOf(step).coerceAtLeast(0),
            { i -> step = ControlCommand.JOG_STEPS[i] },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PadButton(Icons.Rounded.KeyboardArrowUp, "Y+") { r.request(ControlCommand.Jog('Y', step)) }
                Row {
                    PadButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "X−") { r.request(ControlCommand.Jog('X', -step)) }
                    PadButton(Icons.Rounded.Home, AppText.get("Origem XY")) { r.request(ControlCommand.Home("XY")) }
                    PadButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "X+") { r.request(ControlCommand.Jog('X', step)) }
                }
                PadButton(Icons.Rounded.KeyboardArrowDown, "Y−") { r.request(ControlCommand.Jog('Y', -step)) }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PadButton(Icons.Rounded.KeyboardArrowUp, "Z+") { r.request(ControlCommand.Jog('Z', step)) }
                PadButton(Icons.Rounded.Home, "Origem Z") { r.request(ControlCommand.Home("Z")) }
                PadButton(Icons.Rounded.KeyboardArrowDown, "Z−") { r.request(ControlCommand.Jog('Z', -step)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { r.request(ControlCommand.Home()) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text(AppText.get("Origem (todos)")) }
            OutlinedButton(onClick = { r.request(ControlCommand.MotorsOff) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text(AppText.get("Soltar motores")) }
        }
        val hot = (s?.extruder?.current ?: 0.0) >= ControlCommand.MIN_EXTRUDE_TEMP
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { r.request(ControlCommand.Extrude(10)) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text(AppText.get("Extrudar 10 mm")) }
            OutlinedButton(onClick = { r.request(ControlCommand.Extrude(-10)) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text(AppText.get("Retrair 10 mm")) }
        }
        if (!hot) Text(AppText.get("Para extrudar, aqueça o bico a {0} °C ou mais.", ControlCommand.MIN_EXTRUDE_TEMP), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        if (ControlCommand.busy(s)) Text(AppText.get("Movimentos ficam bloqueados durante a impressão."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
    }
}

@Composable
private fun PadButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(60.dp).padding(3.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.surfaceRaised).border(1.dp, c.border, androidx.compose.foundation.shape.CircleShape),
    ) { Icon(icon, contentDescription = label) }
}

/** Durante a impressão: velocidade (M220), fluxo (M221) e ajuste fino de Z. */
@Composable
fun PrintTuning(r: CommandRequester) {
    var speed by remember { mutableFloatStateOf(100f) }
    var flow by remember { mutableFloatStateOf(100f) }
    QiwiCard {
        SectionTitle(AppText.get("Ajustes durante a impressão"))
        Text(AppText.get("Velocidade {0}%", speed.toInt()))
        Slider(value = speed, onValueChange = { speed = it }, valueRange = 50f..200f, steps = 14, onValueChangeFinished = { r.request(ControlCommand.Speed(speed.toInt())) })
        Text(AppText.get("Fluxo {0}%", flow.toInt()))
        Slider(value = flow, onValueChange = { flow = it }, valueRange = 80f..120f, steps = 7, onValueChangeFinished = { r.request(ControlCommand.Flow(flow.toInt())) })
        Text(AppText.get("Ajuste fino de Z"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-0.05, -0.01, 0.01, 0.05).forEach { v ->
                OutlinedButton(onClick = { r.request(ControlCommand.Babystep(v)) }, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) {
                    Text((if (v > 0) "+" else "") + ControlCommand.fmt(v))
                }
            }
        }
    }
}

/** Console: últimas mensagens do Klipper; campo de comando só depois de liberado. */
@Composable
fun ConsoleSection(vm: PrinterDetailViewModel, r: CommandRequester) {
    val lines by vm.console.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadConsole() }
    var text by remember { mutableStateOf("") }
    val c = QiwiTheme.colors
    QiwiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(AppText.get("Console"), Modifier.weight(1f))
            TextButton(onClick = vm::loadConsole) { Text(AppText.get("Atualizar")) }
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
            if (lines.isEmpty()) Text(AppText.get("Sem mensagens."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            lines.takeLast(60).forEach { l ->
                Text(
                    (if (l.isResponse) "← " else "→ ") + (KlipperText.translate(l.message) ?: l.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (l.isResponse) c.textPrimary else c.textSecondary,
                )
            }
        }
        if (vm.controlsUnlocked) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = text, onValueChange = { text = it.take(200) }, singleLine = true, label = { Text(AppText.get("Comando")) }, modifier = Modifier.weight(1f))
                TextButton(onClick = { r.request(ControlCommand.Console(text)); text = "" }, enabled = text.isNotBlank()) { Text(AppText.get("Enviar")) }
            }
        }
    }
}

/** Miniatura de um arquivo da impressora (metadata → 3MF → biblioteca), com espera elegante. */
@Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
fun PrinterFileThumb(vm: PrinterDetailViewModel, filename: String?, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    val img by produceState<ImageBitmap?>(null, filename) { value = filename?.let { runCatching { vm.thumbnailFor(it) }.getOrNull() } }
    Box(modifier.clip(QiwiShapes.tile).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
        val i = img
        if (i != null) Image(i, contentDescription = AppText.get("Miniatura"), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else app.qiwi.q2.android.ui.components.PrinterIllustration(Modifier.fillMaxSize().padding(10.dp))
    }
}

/** "Na impressora agora": cor, tipo, sensor e de onde veio o dado. */
@Composable
fun NowInPrinterCard(f: app.qiwi.q2.android.printer.PrinterFilament?, onRefresh: () -> Unit) {
    val c = QiwiTheme.colors
    QiwiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(AppText.get("Na impressora agora"), Modifier.weight(1f))
            TextButton(onClick = onRefresh, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Atualizar")) }
        }
        if (f == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@QiwiCard
        }
        val file = f.file
        Row(verticalAlignment = Alignment.CenterVertically) {
            val argb = app.qiwi.q2.android.ui.components.DesignMath.parseHex(file?.colorHex)
            Box(
                Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(argb?.let { androidx.compose.ui.graphics.Color(it) } ?: c.neutralContainer)
                    .border(1.dp, c.glow, androidx.compose.foundation.shape.CircleShape),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(listOfNotNull(file?.type, file?.name?.takeIf { it != file.type }).joinToString(" · ").ifBlank { AppText.get("Tipo não informado") }, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(f.sensorLabel, file?.weightGrams?.let { String.format(app.qiwi.q2.android.util.Formatters.locale, AppText.get("%.0f g no arquivo"), it) }).joinToString(" · ").ifBlank { "–" },
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
            }
        }
        Text(AppText.get("Origem: {0}", f.sourceLabel) + (f.fileName?.let { " (${KlipperText.cleanFileName(it)})" } ?: ""), style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
        f.boxVariables.take(8).forEach { (k, v) ->
            Row { Text(k, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)); Text(v, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
        }
        if (f.sensors.isEmpty() && f.boxObjects.isEmpty() && file == null) {
            Text(AppText.get("A impressora não informou sensor nem QIDI Box. Use ⋮ › Exportar diagnóstico para descobrirmos o que ela expõe."), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
}

/** Assistente "Trocar filamento": aquecer na temperatura do material → descarregar → carregar (cada passo confirmado). */
@Composable
fun FilamentChangeWizard(r: CommandRequester, s: PrinterSnapshot?, f: app.qiwi.q2.android.printer.PrinterFilament?) {
    var material by remember { mutableStateOf(MaterialPreset.entries.firstOrNull { it.label.equals(f?.file?.type, true) } ?: MaterialPreset.PLA) }
    val hot = (s?.extruder?.current ?: 0.0) >= ControlCommand.MIN_EXTRUDE_TEMP
    QiwiCard {
        SectionTitle(AppText.get("Trocar filamento"))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(MaterialPreset.entries) { m -> FilterChip(selected = material == m, onClick = { material = m }, label = { Text(m.label) }) }
        }
        StepRow(1, AppText.get("Aquecer o bico a {0} °C", material.nozzle), done = hot) { r.request(ControlCommand.SetTemp(Heater.NOZZLE, material.nozzle)) }
        StepRow(2, AppText.get("Descarregar"), done = false, enabled = hot) {
            r.request(if (f?.hasUnloadMacro == true) ControlCommand.Macro("UNLOAD_FILAMENT", AppText.get("Descarregar filamento")) else ControlCommand.Extrude(-50))
        }
        StepRow(3, AppText.get("Colocar o novo e carregar"), done = false, enabled = hot) {
            r.request(if (f?.hasLoadMacro == true) ControlCommand.Macro("LOAD_FILAMENT", AppText.get("Carregar filamento")) else ControlCommand.Extrude(50))
        }
    }
}

@Composable
private fun StepRow(n: Int, label: String, done: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) {
        Box(
            Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (done) c.accent else c.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) { Text("$n", style = MaterialTheme.typography.labelLarge, color = if (done) c.onAccent else c.textPrimary) }
        Spacer(Modifier.width(12.dp))
        Text(label, modifier = Modifier.weight(1f))
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(if (done) AppText.get("Feito") else AppText.get("Fazer")) }
    }
}
