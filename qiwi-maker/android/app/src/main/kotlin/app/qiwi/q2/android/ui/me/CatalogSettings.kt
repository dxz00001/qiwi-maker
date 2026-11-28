package app.qiwi.q2.android.ui.me

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogSessions
import app.qiwi.q2.android.catalog.feed.SourceState
import app.qiwi.q2.android.catalog.feed.SourceStatus
import app.qiwi.q2.android.catalog.feed.SourceStatusRules
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import kotlinx.coroutines.launch

val CATALOG_SOURCES_NOTE: String get() = AppText.get("As fontes são lidas das páginas públicas dos sites, como no navegador; podem parar se o site mudar.")

/** Configurações › Catálogos: liga/desliga, estado, Entrar (login visível) e Sair (limpa cookies do site). */
@Composable
fun CatalogSourcesSection(s: AppSettings, onLogin: (String) -> Unit) {
    val container = LocalAppContainer.current
    val statuses by container.catalogFeeds.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showNote by rememberSaveable { mutableStateOf(false) }
    var menuSource by rememberSaveable { mutableStateOf<String?>(null) }
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(AppText.get("Fontes do feed"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { showNote = !showNote }) { Text(AppText.get("Detalhes")) }
        }
        if (showNote) Text(CATALOG_SOURCES_NOTE, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
        CatalogSource.entries.forEach { src ->
            val enabled = src.id !in s.disabledCatalogs
            val st = statuses[src] ?: SourceStatus(SourceState.UNKNOWN)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) {
                    app.qiwi.q2.android.ui.components.SourceMark(src, size = 28.dp)
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(src.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            SourceStatusRules.label(st),
                            style = MaterialTheme.typography.bodySmall,
                            color = when (st.state) {
                                SourceState.OK -> QiwiTheme.colors.success
                                SourceState.ERROR -> QiwiTheme.colors.error
                                SourceState.LOGIN, SourceState.VERIFY -> QiwiTheme.colors.warning
                                SourceState.UNKNOWN -> QiwiTheme.colors.textSecondary
                            },
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on -> scope.launch { container.settings.setCatalogEnabled(src.id, on) } },
                    )
                    Box {
                        IconButton(onClick = { menuSource = src.id }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = AppText.get("Mais opções"))
                        }
                        DropdownMenu(expanded = menuSource == src.id, onDismissRequest = { menuSource = null }) {
                            DropdownMenuItem(text = { Text(AppText.get("Entrar")) }, onClick = {
                                menuSource = null
                                onLogin(src.id)
                            })
                            DropdownMenuItem(text = { Text(AppText.get("Sair")) }, onClick = {
                                menuSource = null
                                scope.launch {
                                    CatalogSessions.logout(src)
                                    container.catalogFeeds.invalidate(src)
                                    container.catalogFeeds.setStatus(src, SourceStatus(SourceState.UNKNOWN, AppText.get("sessão encerrada"), container.clock()))
                                }
                            })
                        }
                    }
                }
                if (st.state == SourceState.LOGIN || st.state == SourceState.VERIFY) {
                    OutlinedButton(onClick = { onLogin(src.id) }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Entrar")) }
                }
            }
        }
    }
}

/** Configurações › Impressora e segurança: liberações de controles por impressora (revogáveis). */
@Composable
fun PrinterUnlocksSection(s: AppSettings) {
    val container = LocalAppContainer.current
    val printers by container.printers.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    SectionCard {
        SectionTitle(AppText.get("Controles remotos"))
        val unlocked = printers.filter { it.id in s.printerUnlocks }
        if (unlocked.isEmpty()) {
            Text(AppText.get("Bloqueados em todas as impressoras (padrão)."), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
        }
        unlocked.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) {
                Column(Modifier.weight(1f)) {
                    Text(p.name)
                    Text(AppText.get("Liberado em {0}", Formatters.dateTime(s.printerUnlocks[p.id]) ?: "–"), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                }
                TextButton(onClick = {
                    scope.launch {
                        container.settings.setPrinterUnlock(p.id, null)
                        container.audit.record("REVOGAR_CONTROLES", p.id, AppText.get("OK"), AppText.get("Revogado em Configurações."))
                    }
                }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Bloquear de novo")) }
            }
        }
    }
}


/** Configurações › Sites: cookies automáticos e onde entrar quando o site pede login. */
@Composable
fun SiteBehaviorSection(s: AppSettings) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val pref = app.qiwi.q2.android.catalog.feed.LoginPref.of(s.loginMode)
    SectionCard {
        SectionTitle(AppText.get("Cookies e login"))
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(AppText.get("Aceitar cookies sozinho"), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (s.consentAuto) AppText.get("Escolhe \"somente necessários\" quando o site oferece; senão, aceita.") else AppText.get("Eu decido: o app só avisa quando o aviso de cookies atrapalha."),
                    style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary,
                )
            }
            androidx.compose.material3.Switch(checked = s.consentAuto, onCheckedChange = { on -> scope.launch { container.settings.setConsentAuto(on) } })
        }
        Text(AppText.get("Ao precisar entrar num site"), style = MaterialTheme.typography.titleSmall)
        app.qiwi.q2.android.ui.components.SegmentedPills(
            items = app.qiwi.q2.android.catalog.feed.LoginPref.entries.map { it.label },
            selectedIndex = pref.ordinal,
            onSelect = { i -> scope.launch { container.settings.setLoginMode(app.qiwi.q2.android.catalog.feed.LoginPref.entries[i].id) } },
            testTagPrefix = "login_pref_",
        )
        Text(app.qiwi.q2.android.catalog.feed.LoginChoice.BROWSER_NOTE, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
    }
}
