package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.StatusPill
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme

/**
 * Dispositivos: sem impressora → estado vazio ilustrado; com impressora → página do dispositivo
 * com seletor "Nome ▾" e "+" no topo (várias impressoras alternam pelo seletor).
 */
@Composable
fun DevicesScreen(onAddPrinter: () -> Unit, onOpenPrinter: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: DevicesViewModel = viewModel(factory = vmFactory { DevicesViewModel(container.printers, container.connections, container.settings) })
    val list by vm.printerList.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    val printers = list
    when {
        printers == null -> LoadingState()
        printers.isEmpty() -> Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(AppText.get("Impressora"), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.fillMaxWidth())
            QidiProductImage(Modifier.fillMaxWidth().height(240.dp))
            Text("QIDI Q2", style = MaterialTheme.typography.titleLarge)
            Text(AppText.get("Digite o IP da Q2. O teste é só leitura."),
                style = MaterialTheme.typography.bodyLarge, color = QiwiTheme.colors.textSecondary)
            PrimaryButton(AppText.get("Adicionar impressora"), onAddPrinter, Modifier.fillMaxWidth())
        }
        else -> {
            val current = printers.firstOrNull { it.id == selectedId } ?: printers.first()
            DevicePage(
                printerId = current.id,
                onBack = null,
                onDeleted = { selectedId = null },
                header = {
                    PrinterSelector(
                        names = printers.map { it.id to it.name },
                        currentId = current.id,
                        live = { id -> vm.statusFor(printers.first { it.id == id }) },
                        onSelect = { selectedId = it },
                        onAdd = onAddPrinter,
                    )
                },
            )
        }
    }
}

@Composable
private fun PrinterSelector(
    names: List<Pair<String, String>>,
    currentId: String,
    live: (String) -> kotlinx.coroutines.flow.StateFlow<app.qiwi.q2.android.printer.LiveStatus>,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val currentName = names.firstOrNull { it.first == currentId }?.second ?: AppText.get("Impressora")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.heightIn(min = MinTouchTarget).clickable { open = true }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(currentName, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = AppText.get("Trocar impressora"))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                names.forEach { (id, name) ->
                    val st by live(id).collectAsStateWithLifecycle()
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, modifier = Modifier.weight(1f, fill = false))
                                Spacer(Modifier.width(8.dp))
                                StatusPill(st.displayState)
                            }
                        },
                        onClick = { open = false; onSelect(id) },
                    )
                }
            }
        }
        IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = AppText.get("Adicionar impressora"), tint = QiwiTheme.colors.textPrimary) }
    }
}
