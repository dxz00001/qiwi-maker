package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.ui.components.Overline
import app.qiwi.q2.android.ui.components.ProgressBar
import app.qiwi.q2.android.ui.components.pressClickable
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.ui.theme.QiwiType
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.RouteMode

/** Estado de cada opção de "Preparar no" (puro, testado). */
enum class WhereStatus(private val labelSource: String) { AVAILABLE("Disponível"), NOT_CONFIGURED("Não configurado"), OFFLINE("Sem resposta"), MISSING("Indisponível") ;
    val label: String get() = AppText.get(labelSource)
}

object PrepareWhereRules {
    /** Ordem do seletor: o celular primeiro (é o que sempre existe), Automático por último. */
    val ORDER = listOf(RouteMode.PHONE, RouteMode.HOME_SERVER, RouteMode.CLOUD, RouteMode.AUTO)

    fun status(mode: RouteMode, s: PrepareUiState): WhereStatus = when (mode) {
        RouteMode.PHONE -> when {
            !s.phoneEngine -> WhereStatus.MISSING
            EngineLocation.PHONE in s.enginesAvailable -> WhereStatus.AVAILABLE
            else -> WhereStatus.OFFLINE
        }
        RouteMode.HOME_SERVER -> when {
            s.serverUrl == null -> WhereStatus.NOT_CONFIGURED
            EngineLocation.HOME_SERVER in s.enginesAvailable -> WhereStatus.AVAILABLE
            else -> WhereStatus.OFFLINE
        }
        RouteMode.CLOUD -> when {
            s.remoteUrl == null -> WhereStatus.NOT_CONFIGURED
            EngineLocation.CLOUD in s.enginesAvailable -> WhereStatus.AVAILABLE
            else -> WhereStatus.OFFLINE
        }
        RouteMode.AUTO -> if (s.enginesAvailable.isNotEmpty()) WhereStatus.AVAILABLE else WhereStatus.MISSING
    }

    /** Título do preparo em andamento conforme o local escolhido. */
    fun runningTitle(loc: EngineLocation?): String = when (loc) {
        EngineLocation.PHONE -> AppText.get("Preparando neste celular")
        EngineLocation.HOME_SERVER -> AppText.get("Preparando no seu PC")
        EngineLocation.CLOUD -> AppText.get("Preparando na nuvem")
        null -> AppText.get("Preparando para a Q2")
    }
}

fun whereIcon(mode: RouteMode): ImageVector = when (mode) {
    RouteMode.PHONE -> app.qiwi.q2.android.ui.components.DomainIcons.Phone
    RouteMode.HOME_SERVER -> app.qiwi.q2.android.ui.components.DomainIcons.Computer
    RouteMode.CLOUD -> app.qiwi.q2.android.ui.components.DomainIcons.Cloud
    RouteMode.AUTO -> Icons.Rounded.Tune
}

fun whereIcon(loc: EngineLocation?): ImageVector = when (loc) {
    EngineLocation.PHONE -> app.qiwi.q2.android.ui.components.DomainIcons.Phone
    EngineLocation.HOME_SERVER -> app.qiwi.q2.android.ui.components.DomainIcons.Computer
    EngineLocation.CLOUD -> app.qiwi.q2.android.ui.components.DomainIcons.Cloud
    null -> Icons.Rounded.Tune
}

/**
 * Seletor "Preparar no": linha compacta com ícone e estado (ex.: "Preparar no · Este celular ·
 * Automático"); o toque abre as 4 opções com o estado de cada uma. Opções não configuradas levam a
 * [onConfigure].
 */
@Composable
fun PrepareWherePicker(state: PrepareUiState, onMode: (RouteMode) -> Unit, onConfigure: () -> Unit, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val loc = state.routeLocation
    val shownLabel = if (loc != null) prepareLabel(loc) else prepareLabel(state.routeMode)
    Column(
        modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surfaceRaised).border(1.dp, c.border, QiwiShapes.tile),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).pressClickable(enabled = !state.isSlicing, role = Role.Button) { open = !open }
                .padding(horizontal = 12.dp, vertical = 8.dp).testTag("prepare_where"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (loc != null) c.accentSoft else c.neutralContainer), contentAlignment = Alignment.Center) {
                Icon(whereIcon(loc), contentDescription = null, tint = if (loc != null) c.accentText else c.textSecondary, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Overline(AppText.get("Preparar no"))
                Text(
                    shownLabel + if (state.routeMode == RouteMode.AUTO && loc != null) AppText.get(" · automático") else "",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.serverLoading) Text("…", color = c.textSecondary)
            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = if (open) AppText.get("Fechar opções") else AppText.get("Trocar onde preparar"), tint = c.textSecondary)
        }
        AnimatedVisibility(open, enter = fadeIn(tween(200)) + expandVertically(tween(200)), exit = fadeOut(tween(150)) + shrinkVertically(tween(150))) {
            Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PrepareWhereRules.ORDER.filter { it != RouteMode.PHONE || state.phoneEngine }.forEach { mode ->
                    val st = PrepareWhereRules.status(mode, state)
                    val selected = state.routeMode == mode
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).clip(QiwiShapes.chip)
                            .background(if (selected) c.accentSoft else c.surface)
                            .selectable(selected = selected, role = Role.RadioButton) {
                                if (st == WhereStatus.NOT_CONFIGURED) onConfigure() else { onMode(mode); open = false }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(whereIcon(mode), contentDescription = null, tint = if (selected) c.accentText else c.textPrimary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(prepareLabel(mode), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (mode == RouteMode.AUTO) AppText.get("PC → nuvem → celular") else st.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (st == WhereStatus.AVAILABLE) c.success else c.textSecondary,
                                maxLines = 1,
                            )
                        }
                        when {
                            selected -> Icon(Icons.Rounded.Check, contentDescription = AppText.get("Escolhido"), tint = c.accentText)
                            st == WhereStatus.NOT_CONFIGURED -> TextButton(onClick = onConfigure) { Text(AppText.get("Configurar"), color = c.accentText) }
                        }
                    }
                }
            }
        }
    }
}

/** Progresso do preparo: local (ícone), etapa e porcentagem grandes, barra animada e Cancelar. */
@Composable
fun SlicingProgress(percent: Int, stage: String, loc: EngineLocation?, onCancel: () -> Unit) {
    val c = QiwiTheme.colors
    Column(
        Modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surfaceRaised).border(1.dp, c.border, QiwiShapes.tile).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(whereIcon(loc), contentDescription = null, tint = c.accentText, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(PrepareWhereRules.runningTitle(loc), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(StageText.friendly(stage), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("$percent%", style = QiwiType.metricSmall, color = c.accentText)
        }
        ProgressBar(percent / 100f)
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Cancelar"), color = c.textSecondary) }
    }
}

/** Etapa do fatiador em texto de usuário (puro, testado): sem nome de motor nem termo técnico. */
object StageText {
    fun friendly(stage: String?): String {
        val t = stage?.trim().orEmpty()
        if (t.isEmpty()) return AppText.get("Preparando…")
        val lower = t.lowercase()
        return when {
            Regex("motor|kiri|orca|engine|webview|worker|wasm").containsMatchIn(lower) -> AppText.get("Preparando…")
            Regex("lendo|reading|carregando|loading").containsMatchIn(lower) -> AppText.get("Lendo o modelo…")
            Regex("camad|slic|fatiand").containsMatchIn(lower) -> AppText.get("Gerando as camadas…")
            Regex("g-?code|export|gravando|salvando").containsMatchIn(lower) -> AppText.get("Finalizando o arquivo…")
            t.length > 40 -> AppText.get("Preparando…")
            else -> t
        }
    }
}
