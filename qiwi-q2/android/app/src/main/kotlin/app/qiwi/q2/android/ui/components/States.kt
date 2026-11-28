package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.Freshness
import app.qiwi.q2.domain.SafetyGate
import kotlinx.coroutines.delay

data class EmptyAction(val label: String, val onClick: () -> Unit)

/** Estado vazio com UMA ação principal (ilustração, título curto e, se preciso, uma linha de apoio). */
@Composable
fun EmptyState(
    title: String,
    message: String?,
    actions: List<EmptyAction>,
    modifier: Modifier = Modifier,
    art: EmptyArt = EmptyArt.BOX,
) {
    // Mesma peça de toda a app (QiwiEmptyState): UMA ação.
    QiwiEmptyState(art, title, modifier, message, actions.firstOrNull())
}

/** Falha recuperável: cartão curto com "Tentar de novo". */
@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, title: String = AppText.get("Não deu certo")) {
    QiwiErrorState(title, message, modifier, onRetry)
}

@Composable
fun LoadingState(modifier: Modifier = Modifier, message: String = AppText.get("Carregando…")) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            Text(message, style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
        }
    }
}

/** Faixa exibida quando o aparelho está sem rede. */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    Surface(color = c.warningContainer, contentColor = c.textPrimary, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Warning, contentDescription = AppText.get("Sem rede"), tint = c.warning)
            Spacer(Modifier.width(8.dp))
            Text(
                AppText.get("Sem conexão. A impressora e os sites voltam quando a rede voltar."),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Banner da trava de segurança P0-01. */
@Composable
fun SafetyLockedBanner(modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    Surface(color = c.surface, contentColor = c.textPrimary, shape = app.qiwi.q2.android.ui.theme.QiwiShapes.tile, border = androidx.compose.foundation.BorderStroke(1.dp, c.border), modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, contentDescription = AppText.get("Trava de segurança ativa"), tint = c.warning, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(SafetyGate.LOCKED_MESSAGE, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
}

/** Aviso informativo neutro (ex.: "A busca é na sua biblioteca local"). */
@Composable
fun InfoBanner(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Info) {
    QiwiNotice(text, modifier, if (icon == Icons.Rounded.CheckCircle) NoticeTone.SUCCESS else NoticeTone.INFO)
}

/** Aviso de atenção (mesmo formato de [QiwiNotice]). */
@Composable
fun WarningBanner(text: String, modifier: Modifier = Modifier) {
    QiwiNotice(text, modifier, NoticeTone.WARNING)
}

/** "Atualizado há 12s" recalculado a cada segundo. */
@Composable
fun FreshnessText(receivedAtMillis: Long?, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(receivedAtMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Text(
        Freshness.describe(receivedAtMillis, now),
        style = MaterialTheme.typography.bodySmall,
        color = QiwiTheme.colors.textSecondary,
        modifier = modifier,
    )
}

/** Relógio que atualiza a cada [periodMs] — usado para reavaliar OperationPolicy (frescor). */
@Composable
fun rememberNow(periodMs: Long = 1_000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMs) {
        while (true) {
            delay(periodMs)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Botão de ação primária: pílula verde-kiwi sólida (único lugar onde o kiwi preenche o fundo). */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val c = QiwiTheme.colors
    val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = androidx.compose.animation.core.animateFloatAsState(if (pressed) app.qiwi.q2.android.ui.theme.QiwiMotion.PRESS_SCALE else 1f, label = "primary-press")
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = app.qiwi.q2.android.ui.theme.QiwiShapes.pill,
        interactionSource = source,
        colors = ButtonDefaults.buttonColors(
            containerColor = c.accent,
            contentColor = c.onAccent,
            disabledContainerColor = c.neutralContainer,
            disabledContentColor = c.textSecondary,
        ),
        modifier = modifier.heightIn(min = 52.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value },
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = modifier.padding(top = 8.dp, bottom = 4.dp),
    )
}

/** Linha rótulo/valor para relatórios. */
@Composable
fun KeyValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary, modifier = Modifier.weight(0.45f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.55f))
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        shape = app.qiwi.q2.android.ui.theme.QiwiShapes.cardLarge,
        border = androidx.compose.foundation.BorderStroke(1.dp, QiwiTheme.colors.border),
        colors = CardDefaults.cardColors(containerColor = QiwiTheme.colors.surface, contentColor = QiwiTheme.colors.textPrimary),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))
