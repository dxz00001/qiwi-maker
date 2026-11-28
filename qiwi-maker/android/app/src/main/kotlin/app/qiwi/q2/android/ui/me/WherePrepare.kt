package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.slicer.ServerSummary
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.launch

/** Resumo curto de "Onde preparar" para a lista de Eu (puro, testado). */
object WherePrepareSummary {
    fun of(phoneAvailable: Boolean, pcConfigured: Boolean, remoteConfigured: Boolean): String = when {
        phoneAvailable -> AppText.get("Este celular disponível")
        pcConfigured -> AppText.get("Meu PC")
        remoteConfigured -> "Nuvem / remoto"
        else -> AppText.get("Configurar")
    }
}

/** Estado de um teste de "Onde preparar" (online, latência, versão do Orca). */
data class PrepareProbe(val ok: Boolean, val text: String)

object PrepareProbeText {
    fun of(s: ServerSummary, latencyMs: Long): PrepareProbe = PrepareProbe(
        ok = s.engineAvailable && !s.isMock,
        text = (if (s.engineAvailable) AppText.get("Online") else AppText.get("Sem OrcaSlicer")) + " · ${latencyMs} ms" +
            (s.engineVersion?.let { " · Orca $it" } ?: ""),
    )
}

/**
 * Configurações › "Onde preparar": Meu PC (LAN), Nuvem / remoto (https) e Este celular (só aparece
 * quando o motor local estiver instalado). O "Automático" tenta PC → nuvem → celular.
 */
@Composable
fun WherePrepareSection(s: AppSettings, onPc: () -> Unit, onRemote: () -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var showServers by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var pcProbe by remember { mutableStateOf<PrepareProbe?>(null) }
    var remoteProbe by remember { mutableStateOf<PrepareProbe?>(null) }
    SectionCard {
        SectionTitle(AppText.get("Onde preparar"))
        Text(
            AppText.get("Escolha onde preparar seus modelos."),
            style = MaterialTheme.typography.bodySmall,
            color = QiwiTheme.colors.textSecondary,
        )
        if (container.engines.phoneEngineInstalled) {
            val phoneOk by androidx.compose.runtime.produceState(initialValue = false) {
                value = runCatching { container.engines.engines().any { it.location == app.qiwi.q2.domain.slicing.EngineLocation.PHONE && it.available } }.getOrDefault(false)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(AppText.get("Este celular"), style = MaterialTheme.typography.titleSmall)
                app.qiwi.q2.android.ui.components.Pill(
                    if (phoneOk) AppText.get("Este celular disponível") else AppText.get("Este celular indisponível agora"),
                    icon = app.qiwi.q2.android.ui.components.DomainIcons.Phone,
                    tone = if (phoneOk) app.qiwi.q2.android.ui.components.PillTone.ACCENT else app.qiwi.q2.android.ui.components.PillTone.NEUTRAL,
                )
                Text(AppText.get("Prepara no aparelho. Confira o resultado antes de imprimir."), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
            }
        }
        TextButton(onClick = { showServers = !showServers }, modifier = Modifier.testTag("prepare_servers_toggle")) {
            Text(AppText.get("PC e servidor remoto (opcional)"))
        }
        if (showServers) {
            PrepareRow(
                title = AppText.get("Meu PC"),
                subtitle = s.slicerServerUrl ?: AppText.get("Não configurado"),
                probe = pcProbe,
                canTest = s.slicerServerUrl != null,
                onTest = {
                    scope.launch {
                        val t0 = System.currentTimeMillis()
                        pcProbe = runCatching { PrepareProbeText.of(container.slicerServer.test(), System.currentTimeMillis() - t0) }
                            .getOrElse { PrepareProbe(false, AppText.get("Offline: {0}", it.message ?: AppText.get("sem resposta"))) }
                    }
                },
                onConfigure = onPc,
                configureTag = "open_slicer_server",
                configureLabel = AppText.get("Servidor de preparo"),
            )
            PrepareRow(
                title = AppText.get("Servidor remoto"),
                subtitle = s.remoteSlicerUrl ?: AppText.get("Não configurado (VPS, Tailscale ou Cloudflare Tunnel, só https)"),
                probe = remoteProbe,
                canTest = s.remoteSlicerUrl != null,
                onTest = {
                    scope.launch {
                        val t0 = System.currentTimeMillis()
                        remoteProbe = runCatching { PrepareProbeText.of(container.slicerServer.testRemote(), System.currentTimeMillis() - t0) }
                            .getOrElse { PrepareProbe(false, AppText.get("Offline: {0}", it.message ?: AppText.get("sem resposta"))) }
                    }
                },
                onConfigure = onRemote,
                configureTag = "open_remote_slicer",
                configureLabel = AppText.get("Configurar remoto"),
            )

        }
    }
}

@Composable
private fun PrepareRow(
    title: String,
    subtitle: String,
    probe: PrepareProbe?,
    canTest: Boolean,
    onTest: () -> Unit,
    onConfigure: () -> Unit,
    configureTag: String,
    configureLabel: String,
) {
    val c = QiwiTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        probe?.let { Text(it.text, style = MaterialTheme.typography.bodySmall, color = if (it.ok) c.success else c.warning) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onConfigure, modifier = Modifier.heightIn(min = MinTouchTarget).testTag(configureTag)) { Text(configureLabel) }
            TextButton(onClick = onTest, enabled = canTest, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Testar")) }
        }
    }
}
