package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import android.widget.Toast
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.R
import app.qiwi.q2.android.BuildConfig
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.data.settings.SafetyUnlock
import app.qiwi.q2.android.data.settings.ThemeMode
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.SafetyLockedBanner
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import java.time.LocalDate
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSlicerServer: () -> Unit = {},
    onAbout: () -> Unit = {},
    onCatalogLogin: (String) -> Unit = {},
    onRemoteSlicer: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: SettingsViewModel = viewModel(factory = vmFactory { SettingsViewModel(container) })
    val settings by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    val audit by vm.audit.collectAsStateWithLifecycle()
    val hasThingiverseToken by vm.hasThingiverseToken.collectAsStateWithLifecycle()
    var thingiverseToken by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current

    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var showSitePreferences by rememberSaveable { mutableStateOf(false) }
    val notifScope = androidx.compose.runtime.rememberCoroutineScope()
    var confirmWipe by rememberSaveable { mutableStateOf(false) }
    var unlockDialog by rememberSaveable { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) vm.export(uri)
    }

    LaunchedEffect(message) {
        val m = message
        if (m != null) {
            Toast.makeText(context, m, Toast.LENGTH_LONG).show()
            vm.consumeMessage()
        }
    }

    DeepScreen(stringResource(R.string.title_settings), onBack) { padding ->
        val s = settings
        if (s == null) {
            LoadingState(modifier = Modifier.padding(padding))
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                app.qiwi.q2.android.ui.components.ListGroup(null) { LanguagePreference() }
                AppearanceSection(s, vm::setTheme)

                WherePrepareSection(s, onPc = onSlicerServer, onRemote = onRemoteSlicer)

                GroupHeader(AppText.get("Sites"))
                CatalogSourcesSection(s, onLogin = onCatalogLogin)
                SecondaryButtonRow(AppText.get("Cookies e login"), { showSitePreferences = !showSitePreferences })
                if (showSitePreferences) SiteBehaviorSection(s)

                GroupHeader(AppText.get("Impressora e segurança"))
                SafetySection(s, onUnlock = { unlockDialog = true }, onLock = vm::lockGate)
                PrinterUnlocksSection(s)

                GroupHeader(AppText.get("Notificações"))
                SectionCard {
                    SwitchRow(AppText.get("Avisar fim, erro e pausa da impressão"), s.notifyPrintEvents) { on ->
                        notifScope.launch {
                            container.settings.setNotifyPrintEvents(on)
                            if (on) app.qiwi.q2.android.notify.PrintWatchWorker.schedule(context) else app.qiwi.q2.android.notify.PrintWatchWorker.cancel(context)
                        }
                    }
                    Text(
                        AppText.get("Com o app fechado, confere o status a cada 15 min (só leitura)."),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                    SwitchRow(AppText.get("Progresso da impressão na notificação"), s.printProgressService) { on ->
                        notifScope.launch { container.settings.setPrintProgressService(on) }
                    }
                }

                SectionCard {
                    SectionTitle(AppText.get("Privacidade"))
                    Text(
                        AppText.get("Exporta biblioteca, coleções, favoritos, impressoras (sem chave de API) e histórico."),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                    OutlinedButton(
                        onClick = { exportLauncher.launch("qiwi-maker-biblioteca-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + ".json") },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                    ) { Text(AppText.get("Exportar biblioteca")) }
                    OutlinedButton(
                        onClick = { confirmWipe = true },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                    ) { Text(AppText.get("Apagar todos os dados"), color = QiwiTheme.colors.error) }
                }

                GroupHeader(AppText.get("Sobre"))
                SecondaryButtonRow(AppText.get("Ajuda, licenças e versão"), onAbout)

                // Avançado (escondido por padrão): ferramentas de teste.
                SecondaryButtonRow(if (showAdvanced) AppText.get("Ocultar avançado") else AppText.get("Avançado"), { showAdvanced = !showAdvanced })
                if (showAdvanced) {
                SectionCard {
                    SectionTitle(AppText.get("Token do Thingiverse"))
                    Text(
                        AppText.get("Opcional. Crie um app em thingiverse.com/apps/create e cole o App Token. Fica cifrado neste aparelho."),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                    KeyValueRow(AppText.get("Situação"), if (hasThingiverseToken) AppText.get("Token salvo") else AppText.get("Sem token"))
                    OutlinedTextField(
                        value = thingiverseToken,
                        onValueChange = { thingiverseToken = it.trim().take(200) },
                        label = { Text(AppText.get("App Token")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.saveThingiverseToken(thingiverseToken); thingiverseToken = "" },
                            enabled = thingiverseToken.isNotBlank(),
                            modifier = Modifier.heightIn(min = MinTouchTarget),
                        ) { Text(AppText.get("Salvar token")) }
                        if (hasThingiverseToken) {
                            TextButton(onClick = vm::removeThingiverseToken, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Remover token")) }
                        }
                    }
                }

                SectionCard {
                    SectionTitle(AppText.get("Rede"))
                    SwitchRow(AppText.get("Somente rede local (LAN)"), s.lanOnly, vm::setLanOnly)
                    Text(
                        AppText.get("Recusa IPs públicos. Fora de casa, use VPN; nunca exponha a porta 7125."),
                        style = MaterialTheme.typography.bodySmall,
                        color = QiwiTheme.colors.textSecondary,
                    )
                }

                SectionCard {
                    SectionTitle(AppText.get("Registro de auditoria (últimos 20)"))
                    if (audit.isEmpty()) {
                        Text(AppText.get("Nenhum comando registrado."), style = MaterialTheme.typography.bodySmall)
                    }
                    audit.forEach { e ->
                        Text(
                            "${Formatters.dateTime(e.timestamp) ?: ""} · ${e.action} · ${e.result}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(e.detail, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                    }
                }
                    if (BuildConfig.DEBUG) SectionCard {
                        SectionTitle(AppText.get("Simulador de impressora (testes)"))
                        SwitchRow(AppText.get("Habilitar impressora simulada"), s.simulatorEnabled, vm::setSimulator)
                        Text(
                            AppText.get("Mostra \"Usar simulador (DEMONSTRAÇÃO)\" em Adicionar impressora. O simulador nunca executa comandos."),
                            style = MaterialTheme.typography.bodySmall,
                            color = QiwiTheme.colors.textSecondary,
                        )
                        OutlinedButton(
                            onClick = vm::removeSimulators,
                            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                        ) { Text(AppText.get("Remover impressoras simuladas")) }
                    }
                }

            }
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text(AppText.get("Apagar todos os dados?")) },
            text = {
                Text(
                    AppText.get("Biblioteca, arquivos importados, coleções, favoritos, impressoras, chaves de API, histórico local, ") +
                        AppText.get("registro de auditoria e preferências serão apagados deste aparelho. Não é possível desfazer."),
                )
            },
            confirmButton = { TextButton(onClick = { confirmWipe = false; vm.wipeAll() }) { Text(AppText.get("Apagar tudo"), color = QiwiTheme.colors.error) } },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (unlockDialog) {
        UnlockDialog(
            onDismiss = { unlockDialog = false },
            onConfirm = { note ->
                unlockDialog = false
                vm.unlockGate(note)
            },
        )
    }
}

@Composable
private fun AppearanceSection(s: AppSettings, onTheme: (ThemeMode) -> Unit) {
    SectionCard {
        SectionTitle(AppText.get("Aparência"))
        ThemeMode.entries.forEach { mode ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouchTarget)
                    .selectable(selected = s.theme == mode, onClick = { onTheme(mode) }, role = Role.RadioButton),
            ) {
                RadioButton(selected = s.theme == mode, onClick = null)
                Text(mode.label, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun SafetySection(s: AppSettings, onUnlock: () -> Unit, onLock: () -> Unit) {
    SectionCard {
        SectionTitle(AppText.get("Segurança física"))
        val gate = s.safetyGate
        // Uma frase por estado; os detalhes ficam no Diagnóstico.
        if (!gate.physicalActionsUnlocked) {
            Text(
                AppText.get("Comandos que aquecem, movem ou iniciam a impressora estão travados neste aparelho."),
                style = MaterialTheme.typography.bodyMedium,
                color = QiwiTheme.colors.textSecondary,
            )
            OutlinedButton(onClick = onUnlock, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) {
                Text(AppText.get("Destravar ações físicas…"))
            }
        } else {
            Text(
                AppText.get("Liberado") + (Formatters.dateTime(gate.unlockedAtMillis)?.let { " em $it" } ?: "") + AppText.get(". Cada comando ainda pede confirmação."),
                style = MaterialTheme.typography.bodyMedium,
                color = QiwiTheme.colors.textSecondary,
            )
            gate.unlockNote?.let { KeyValueRow(AppText.get("Nota da revisão"), it) }
            OutlinedButton(onClick = onLock, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) { Text(AppText.get("Travar novamente")) }
        }
    }
}

@Composable
private fun UnlockDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var phrase by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val ok = remember(phrase, note) { SafetyUnlock.canUnlock(phrase, note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppText.get("Destravar ações físicas")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppText.get("Confirme que você revisou a fonte, a fiação e o firmware da impressora. Digite exatamente: {0}", SafetyUnlock.PHRASE))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it.take(40) },
                    label = { Text(AppText.get("Frase de confirmação")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(500) },
                    label = { Text(AppText.get("O que foi revisado (obrigatório)")) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(note.trim()) }, enabled = ok) { Text(AppText.get("Destravar")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun GroupHeader(title: String) {
    app.qiwi.q2.android.ui.components.Overline(title, Modifier.padding(top = 16.dp, start = 4.dp), color = QiwiTheme.colors.accentText)
}

@Composable
private fun SecondaryButtonRow(text: String, onClick: () -> Unit) {
    app.qiwi.q2.android.ui.components.SecondaryButton(text, onClick, Modifier.fillMaxWidth())
}
