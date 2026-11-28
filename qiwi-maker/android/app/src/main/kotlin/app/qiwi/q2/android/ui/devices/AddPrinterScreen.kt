package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.BuildConfig
import app.qiwi.q2.android.printer.ProbeJson
import app.qiwi.q2.android.ui.components.DemoBadge
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.ProbeResult

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddPrinterScreen(onBack: () -> Unit, onSaved: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: AddPrinterViewModel = viewModel(
        factory = vmFactory { AddPrinterViewModel(container.printers, container.connections, container.audit, container.settings) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val simulator by vm.simulatorEnabled.collectAsStateWithLifecycle()
    var showAuthentication by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var showProbeDetails by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.savedId) { state.savedId?.let(onSaved) }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = app.qiwi.q2.android.ui.components.qiwiTopBarColors(),
                title = { Text(stringResource(R.string.title_add_printer), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                QidiProductImage(Modifier.size(100.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("QIDI Q2", style = MaterialTheme.typography.titleLarge)
                    Text(AppText.get("Conecte o celular à mesma rede Wi-Fi da impressora."),
                        style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
                }
            }
            OutlinedTextField(
                value = state.name,
                onValueChange = vm::setName,
                enabled = !state.saving,
                label = { Text(AppText.get("Nome")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.host,
                onValueChange = vm::setHost,
                enabled = !state.saving,
                label = { Text(AppText.get("IP ou nome na rede")) },
                placeholder = { Text("192.168.0.50") },
                supportingText = { Text(state.hostError ?: AppText.get("IP da impressora (porta 7125 padrão)")) },
                isError = state.hostError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { showAuthentication = !showAuthentication }) { Text(AppText.get("Chave de API (opcional)")) }
                TextButton(onClick = { showHelp = !showHelp }) { Text(AppText.get("Ajuda")) }
            }
            if (showHelp) {
                Text(AppText.get("O QR da QIDI Maker não é suportado. Informe o IP da impressora (tela da Q2 → Rede)."),
                    style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
            }
            if (showAuthentication || state.probe?.capabilities?.authRequired == true || state.apiKey.isNotBlank()) OutlinedTextField(
                value = state.apiKey,
                onValueChange = vm::setApiKey,
                enabled = !state.saving,
                label = { Text(AppText.get("Chave de API (opcional)")) },
                supportingText = { Text(AppText.get("Guardada cifrada no Android Keystore; nunca vai para backup ou exportação.")) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = vm::testConnection,
                enabled = !state.testing && !state.saving && state.host.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
            ) { Text(if (state.testing) "Testando…" else AppText.get("Testar conexão (somente leitura)")) }
            if (state.testing) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.probeError?.let { WarningBanner(it) }
            state.probe?.let { result ->
                if (!showProbeDetails && (result.reachable || state.probeError == null)) Text(if (result.reachable) AppText.get("Impressora respondeu") else AppText.get("Sem resposta"),
                    style = MaterialTheme.typography.titleSmall, color = if (result.reachable) QiwiTheme.colors.success else QiwiTheme.colors.textSecondary)
                TextButton(onClick = { showProbeDetails = !showProbeDetails }) {
                    Text(AppText.get("Detalhes da conexão"))
                    Icon(if (showProbeDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                }
                if (showProbeDetails) ProbeResultView(result)
            }

            PrimaryButton(
                text = when {
                    state.saving -> "Salvando…"
                    state.probe?.reachable == true -> AppText.get("Salvar impressora")
                    else -> AppText.get("Salvar sem confirmar conexão")
                },
                onClick = vm::save,
                enabled = state.host.isNotBlank() && !state.saving,
                modifier = Modifier.fillMaxWidth(),
            )

            state.saveError?.let { WarningBanner(it) }

            if (simulator && BuildConfig.DEBUG) {
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AppText.get("Simulador"), style = MaterialTheme.typography.titleSmall)
                    DemoBadge()
                }
                Text(
                    AppText.get("Adiciona uma Q2 simulada com dados fictícios. Nenhum comando real é enviado."),
                    style = MaterialTheme.typography.bodySmall,
                    color = QiwiTheme.colors.textSecondary,
                )
                OutlinedButton(
                    onClick = vm::addSimulator,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                ) { Text(AppText.get("Usar simulador (DEMONSTRAÇÃO)")) }
            }
        }
    }
}

/** Tabela de etapas da sondagem + versões. Reusada no Diagnóstico. */
@Composable
fun ProbeResultView(probe: ProbeResult) {
    SectionCard {
        SectionTitle(if (probe.reachable) AppText.get("Impressora respondeu") else AppText.get("Sem resposta"))
        KeyValueRow(AppText.get("Endereço"), probe.endpoint.toString())
        probe.hostname?.let { KeyValueRow(AppText.get("Hostname"), it) }
        ProbeJson.firmwareLabel(probe)?.let { KeyValueRow(AppText.get("Versões"), it) }
        probe.apiVersion?.let { KeyValueRow("API", it) }
        probe.klippyState?.let { KeyValueRow("Klippy", it) }
        KeyValueRow(AppText.get("Requer autenticação"), if (probe.capabilities.authRequired) AppText.get("Sim") else AppText.get("Não"))
        if (probe.steps.isNotEmpty()) {
            Text(AppText.get("Etapas (somente leitura)"), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                ProbeRow("Endpoint", "HTTP", AppText.get("Latência"), "Suporta?", header = true)
                probe.steps.forEach { s ->
                    ProbeRow(
                        "${s.method} ${s.path}",
                        s.httpStatus?.toString() ?: "—",
                        s.latencyMillis?.let { "$it ms" } ?: "—",
                        if (s.supported) AppText.get("Sim") else AppText.get("Não"),
                    )
                    s.note?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProbeRow(a: String, b: String, c: String, d: String, header: Boolean = false) {
    val weight = if (header) FontWeight.SemiBold else FontWeight.Normal
    Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(a, fontWeight = weight, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(220.dp))
        Text(b, fontWeight = weight, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(48.dp))
        Text(c, fontWeight = weight, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(72.dp))
        Text(d, fontWeight = weight, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
    }
}
