package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.slicer.ServerSummary
import app.qiwi.q2.android.slicer.SlicerServerRepository
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.KeyValueRow
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SlicerServerUi(
    val configuredUrl: String? = null,
    val allowExperimental: Boolean = false,
    val address: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val summary: ServerSummary? = null,
)

class SlicerServerViewModel(
    private val repo: SlicerServerRepository,
    private val settings: SettingsStore,
    /** true = servidor remoto (nuvem/VPS/túnel, só https); false = Meu PC na LAN. */
    private val remote: Boolean = false,
) : ViewModel() {
    private val _state = MutableStateFlow(SlicerServerUi())
    val state: StateFlow<SlicerServerUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settings.settings.collect { s ->
                _state.update {
                    it.copy(
                        configuredUrl = if (remote) s.remoteSlicerUrl else s.slicerServerUrl,
                        allowExperimental = s.allowExperimentalSlicing,
                        address = if (it.address.isEmpty()) (if (remote) s.remoteSlicerUrl else s.slicerServerUrl).orEmpty() else it.address,
                    )
                }
            }
        }
    }

    fun setAddress(v: String) = _state.update { it.copy(address = v.trim().take(200), error = null) }
    fun setCode(v: String) = _state.update { it.copy(code = v.trim().take(64), error = null) }

    private fun launchTask(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: AppText.get("Falha no servidor de preparo.")) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun pair() = launchTask {
        val url = if (remote) repo.pairRemote(_state.value.address, _state.value.code)
        else repo.pair(_state.value.address, _state.value.code, settings.settings.first().lanOnly)
        _state.update { it.copy(code = "", message = AppText.get("Pareado com {0}.", url)) }
        val summary = if (remote) repo.testRemote() else repo.test()
        _state.update { it.copy(summary = summary) }
    }

    fun test() = launchTask {
        val summary = if (remote) repo.testRemote() else repo.test()
        _state.update { it.copy(summary = summary, message = if (summary.ready) AppText.get("Servidor pronto para preparar.") else null) }
    }

    fun forget() = launchTask {
        if (remote) repo.forgetRemote() else repo.forget()
        _state.update { it.copy(summary = null, address = "", message = AppText.get("Servidor esquecido. O token foi apagado deste aparelho.")) }
    }

    fun setAllowExperimental(allow: Boolean) {
        viewModelScope.launch { settings.setAllowExperimentalSlicing(allow) }
    }
}

@Composable
fun SlicerServerScreen(onBack: () -> Unit, remote: Boolean = false) {
    val container = LocalAppContainer.current
    val vm: SlicerServerViewModel = viewModel(key = "slicer-$remote", factory = vmFactory { SlicerServerViewModel(container.slicerServer, container.settings, remote) })
    val state by vm.state.collectAsStateWithLifecycle()
    var confirmForget by rememberSaveable { mutableStateOf(false) }

    DeepScreen(if (remote) "Nuvem / remoto" else AppText.get("Servidor de preparo"), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (remote) {
                WarningBanner(
                    AppText.get("O modelo vai para ESSE servidor (ex.: VPS, Tailscale ou Cloudflare Tunnel) para ser preparado. ") +
                        AppText.get("Só https é aceito. Parear vale como seu consentimento."),
                )
            } else {
                InfoBanner(
                    AppText.get("Seu PC prepara o modelo com o OrcaSlicer e devolve o arquivo G-code. O servidor nunca fala com a impressora: ") +
                        AppText.get("o envio continua pelo app, com verificação de segurança e confirmação."),
                )
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { WarningBanner(it) }
            state.message?.let { InfoBanner(it) }

            SectionCard {
                SectionTitle(AppText.get("Pareamento"))
                state.configuredUrl?.let { KeyValueRow(AppText.get("Pareado com"), it) }
                OutlinedTextField(
                    value = state.address,
                    onValueChange = vm::setAddress,
                    label = { Text(AppText.get("Endereço do servidor")) },
                    placeholder = { Text(if (remote) "https://meu-servidor.exemplo.com" else "192.168.0.20:8000") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.code,
                    onValueChange = vm::setCode,
                    label = { Text(AppText.get("Código de pareamento")) },
                    supportingText = { Text(AppText.get("O servidor mostra um código curto ao iniciar. O token fica cifrado neste aparelho.")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                PrimaryButton(
                    text = AppText.get("Parear"),
                    onClick = vm::pair,
                    enabled = !state.busy && state.address.isNotBlank() && state.code.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SectionCard {
                SectionTitle(AppText.get("Situação"))
                OutlinedButton(
                    onClick = vm::test,
                    enabled = !state.busy && state.configuredUrl != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                ) { Text(AppText.get("Testar servidor")) }
                state.summary?.let { s ->
                    if (s.experimental) KeyValueRow(AppText.get("Validação do perfil"), AppText.get("Não verificado no QIDI Studio"))
                    KeyValueRow(AppText.get("Servidor"), s.serverVersion.ifBlank { "—" })
                    KeyValueRow(AppText.get("Fatiador"), s.engineId + (s.engineVersion?.let { " $it" } ?: ""))
                    KeyValueRow(AppText.get("OrcaSlicer disponível"), if (s.engineAvailable) AppText.get("Sim") else AppText.get("Não — {0}", s.engineDetail))
                    if (s.isMock) WarningBanner(AppText.get("Servidor em modo demonstração: o arquivo não é imprimível."))
                    KeyValueRow(AppText.get("Perfil qidi-q2 utilizável"), if (s.profileUsable) AppText.get("Sim") else if (s.profileFound) AppText.get("Não") else AppText.get("Não encontrado"))
                    s.profileProblems.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.warning) }
                    KeyValueRow(AppText.get("Perfis"), s.presetCount.toString())
                    s.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary) }
                }
            }

            if (state.summary?.experimental == true) SectionCard {
                SectionTitle(AppText.get("Compatibilidade"))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MinTouchTarget)
                        .toggleable(value = state.allowExperimental, onValueChange = vm::setAllowExperimental, role = Role.Switch),
                ) {
                    Text(AppText.get("Permitir preparação não validada"), modifier = Modifier.weight(1f))
                    Switch(checked = state.allowExperimental, onCheckedChange = null)
                }
                Text(
                    AppText.get("O arquivo pode ser enviado à Q2, mas o início continua bloqueado até a validação do perfil contra o QIDI Studio."),
                    style = MaterialTheme.typography.bodySmall,
                    color = QiwiTheme.colors.textSecondary,
                )
            }

            if (state.configuredUrl != null) {
                OutlinedButton(
                    onClick = { confirmForget = true },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                ) { Text(AppText.get("Esquecer servidor"), color = QiwiTheme.colors.error) }
            }
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(AppText.get("Esquecer servidor?")) },
            text = { Text(AppText.get("O endereço e o token do servidor serão apagados deste aparelho. Para usar de novo, pareie outra vez.")) },
            confirmButton = { TextButton(onClick = { confirmForget = false; vm.forget() }) { Text(AppText.get("Esquecer")) } },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text(AppText.get("Cancelar")) } },
        )
    }
}
