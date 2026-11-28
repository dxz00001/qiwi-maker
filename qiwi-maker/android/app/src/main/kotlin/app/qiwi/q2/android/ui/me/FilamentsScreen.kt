package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.EmptyAction
import app.qiwi.q2.android.ui.components.EmptyArt
import app.qiwi.q2.android.ui.components.IllustratedEmptyState
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.devices.SpoolDrawing
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FilamentsViewModel(private val repo: SpoolRepository) : ViewModel() {
    val spools: StateFlow<List<SpoolEntity>?> = repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun save(id: String?, material: String, brand: String, color: String, initial: Double, remaining: Double, price: Double?, preset: String?, notes: String) {
        viewModelScope.launch { repo.save(id, material, brand, color, initial, remaining, price, preset, notes) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repo.delete(id) }
    }
}

/** Inventário de filamentos: pesos e consumo são ESTIMATIVAS (o QIWI não pesa nada). */
@Composable
fun FilamentsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: FilamentsViewModel = viewModel(factory = vmFactory { FilamentsViewModel(container.spools) })
    val spools by vm.spools.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SpoolEntity?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }

    DeepScreen(
        AppText.get("Filamentos"),
        onBack,
        actions = { IconButton(onClick = { creating = true }) { Icon(Icons.Rounded.Add, contentDescription = AppText.get("Nova bobina")) } },
    ) { padding ->
        val list = spools
        when {
            list == null -> Unit
            list.isEmpty() -> IllustratedEmptyState(
                AppText.get("Nenhuma bobina cadastrada"),
                AppText.get("Com material, cor, peso e preço, o app estima custo e consumo."),
                EmptyArt.SPOOL,
                actions = listOf(EmptyAction(AppText.get("Adicionar bobina")) { creating = true }),
                modifier = Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.id }) { sp -> SpoolCard(sp) { editing = sp } }
            }
        }
    }

    if (creating || editing != null) {
        SpoolEditor(
            spool = editing,
            onDismiss = { creating = false; editing = null },
            onSave = { id, m, b, col, ini, rem, price, preset, notes ->
                vm.save(id, m, b, col, ini, rem, price, preset, notes)
                creating = false
                editing = null
            },
            onDelete = { id -> vm.delete(id); editing = null },
        )
    }
}

@Composable
private fun SpoolCard(sp: SpoolEntity, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    QiwiCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpoolDrawing(DesignMath.parseHex(sp.colorHex) ?: 0xFF888888, Modifier.size(64.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${SpoolRules.materialLabel(sp.material)} ${sp.brand}".trim(), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(
                    progress = { SpoolRules.fraction(sp) },
                    color = c.accent,
                    trackColor = c.neutralContainer,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                )
                Text(
                    listOfNotNull(
                        AppText.get("{0} de {1} (estimativa)", SpoolRules.grams(sp.remainingGrams), SpoolRules.grams(sp.initialGrams)),
                        sp.pricePerKg?.let { String.format(Formatters.locale, "R$ %.2f/kg", it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
                sp.filamentPreset?.let { Text(AppText.get("Perfil: {0}", it), style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SpoolEditor(
    spool: SpoolEntity?,
    onDismiss: () -> Unit,
    onSave: (String?, String, String, String, Double, Double, Double?, String?, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val c = QiwiTheme.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var material by rememberSaveable { mutableStateOf(spool?.material ?: "PLA") }
    var brand by rememberSaveable { mutableStateOf(spool?.brand ?: "") }
    var color by rememberSaveable { mutableStateOf(spool?.colorHex ?: "#8BD320") }
    var initial by rememberSaveable { mutableStateOf(spool?.initialGrams?.toLong()?.toString() ?: "1000") }
    var remaining by rememberSaveable { mutableStateOf(spool?.remainingGrams?.toLong()?.toString() ?: "1000") }
    var price by rememberSaveable { mutableStateOf(spool?.pricePerKg?.let { String.format(Formatters.locale, "%.2f", it) } ?: "") }
    var preset by rememberSaveable { mutableStateOf(spool?.filamentPreset ?: "") }
    var notes by rememberSaveable { mutableStateOf(spool?.notes ?: "") }
    val ini = SpoolForm.number(initial)
    val rem = SpoolForm.number(remaining)
    val pr = SpoolForm.number(price)
    val error = SpoolRules.validate(material, color, ini, rem, if (price.isBlank()) null else pr ?: -1.0)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = c.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (spool == null) AppText.get("Nova bobina") else AppText.get("Editar bobina"), style = MaterialTheme.typography.titleLarge)
            Text(AppText.get("Material"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SpoolRules.MATERIALS.forEach { m -> FilterChip(selected = material == m, onClick = { material = m }, label = { Text(SpoolRules.materialLabel(m)) }) }
            }
            OutlinedTextField(brand, { brand = it.take(40) }, label = { Text(AppText.get("Marca")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(AppText.get("Cor"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SpoolRules.COLORS.forEach { hex ->
                    val selected = hex.equals(color, ignoreCase = true)
                    Box(
                        Modifier.size(MinTouchTarget).clip(CircleShape)
                            .background(Color(DesignMath.parseHex(hex) ?: 0xFF888888))
                            .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) c.accent else c.outline), CircleShape)
                            .clickable { color = hex },
                    )
                }
            }
            OutlinedTextField(color, { color = it.trim().take(7) }, label = { Text(AppText.get("Cor (#RRGGBB)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(initial, { initial = it.take(6) }, label = { Text(AppText.get("Peso inicial (g)")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(remaining, { remaining = it.take(6) }, label = { Text(AppText.get("Restante (g)")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            OutlinedTextField(price, { price = it.take(8) }, label = { Text(AppText.get("Preço por kg (R\$, opcional)")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(preset, { preset = it.take(80) }, label = { Text(AppText.get("Perfil de filamento do computador (opcional)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it.take(500) }, label = { Text(AppText.get("Notas (secagem, lote...)")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            if (error != null) WarningBanner(error)
            PrimaryButton(
                text = AppText.get("Salvar"),
                onClick = { onSave(spool?.id, material, brand, color, ini ?: 0.0, rem ?: 0.0, if (price.isBlank()) null else pr, preset.ifBlank { null }, notes) },
                enabled = error == null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (spool != null) {
                TextButton(onClick = { onDelete(spool.id) }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Apagar bobina"), color = c.error) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Conversão dos campos numéricos (aceita vírgula decimal). Pura, testada. */
object SpoolForm {
    fun number(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
}
