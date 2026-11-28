package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiMotion
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.ui.theme.QiwiType

/*
 * Kit de componentes do design "Kiwi Graphite Premium". Todas as telas usam estes blocos em vez
 * de estilos soltos: Pill, StatChip, IconButtonRound, SegmentedPills, Overline, HeatBar e o
 * modificador de pressão (escala 0,97).
 */

/** Clique com "press-state": encolhe para 0,97 enquanto pressionado. */
fun Modifier.pressClickable(enabled: Boolean = true, role: Role? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // A escala é lida só na camada gráfica (sem recompor o conteúdo a cada quadro da animação).
    val scale = animateFloatAsState(if (pressed && enabled) QiwiMotion.PRESS_SCALE else 1f, tween(120), label = "press")
    this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), enabled = enabled, role = role, onClick = onClick)
}

/** Rótulo pequeno em caixa-alta com tracking (hierarquia: "IMPRIMINDO", "BICO"…). */
@Composable
fun Overline(text: String, modifier: Modifier = Modifier, color: Color = QiwiTheme.colors.textSecondary) {
    Text(text.uppercase(), style = QiwiType.overline, color = color, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Tons de pílula. */
enum class PillTone { NEUTRAL, ACCENT, WARM, WARNING, ERROR, GLASS }

/**
 * Pílula compacta com ícone (substitui banners longos). [onClick] abre o detalhe.
 * GLASS = translúcida para ficar sobre imagem/câmera.
 */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: PillTone = PillTone.NEUTRAL,
    dot: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = QiwiTheme.colors
    val (bg, fg) = when (tone) {
        PillTone.NEUTRAL -> c.surfaceRaised to c.textPrimary
        PillTone.ACCENT -> c.accentSoft to c.accentText
        PillTone.WARM -> c.warmSoft to c.warm
        PillTone.WARNING -> c.warningContainer to c.warning
        PillTone.ERROR -> c.errorContainer to c.error
        PillTone.GLASS -> c.scrim to Color.White
    }
    val base = modifier
        .clip(QiwiShapes.pill)
        .background(bg)
        .then(if (tone == PillTone.GLASS) Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), QiwiShapes.pill) else Modifier.border(1.dp, c.border, QiwiShapes.pill))
        .then(if (onClick != null) Modifier.heightIn(min = 36.dp).pressClickable(onClick = onClick) else Modifier)
        .padding(horizontal = 12.dp, vertical = 7.dp)
    Row(base, verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Cartão pequeno de estatística: número grande tabular + rótulo em caixa-alta. */
@Composable
fun StatChip(value: String, label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, accent: Boolean = false) {
    val c = QiwiTheme.colors
    Column(
        modifier
            .clip(QiwiShapes.tile)
            .background(c.surface)
            .border(1.dp, c.border, QiwiShapes.tile)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = if (accent) c.accent else c.textSecondary, modifier = Modifier.size(18.dp))
        Text(value, style = QiwiType.metricSmall, color = if (accent) c.accentText else c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            label.uppercase(),
            style = QiwiType.overline.copy(fontSize = 10.sp, letterSpacing = 0.4.sp),
            color = c.textSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/**
 * Botão redondo grande com rótulo embaixo (ações rápidas da impressora). Ícone + rótulo formam UM
 * nó de toque (o rótulo herda o estado habilitado). Bloqueado mostra cadeado e chama [onBlocked].
 */
@Composable
fun IconButtonRound(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    locked: Boolean = false,
    active: Boolean = false,
    danger: Boolean = false,
    size: Dp = 60.dp,
    onBlocked: (() -> Unit)? = null,
) {
    val c = QiwiTheme.colors
    val bg by animateColorAsState(
        when {
            active -> c.accent
            !enabled -> c.surface
            else -> c.surfaceRaised
        },
        tween(QiwiMotion.ENTER_MS), label = "round-bg",
    )
    val fg = when {
        active -> c.onAccent
        !enabled -> c.textSecondary
        danger -> c.error
        else -> c.textPrimary
    }
    Box(modifier.widthIn(min = 72.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(QiwiShapes.tile)
                .pressClickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(size).clip(CircleShape).background(bg).border(1.dp, if (active) c.accent else c.border, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.42f))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (enabled) c.textPrimary else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (locked) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(x = size / 2 - 4.dp)
                    .size(MinTouchTarget)
                    .clip(CircleShape)
                    .then(if (onBlocked != null) Modifier.clickable(role = Role.Button, onClick = onBlocked) else Modifier),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    Modifier.padding(top = 2.dp).size(20.dp).clip(CircleShape).background(c.warningContainer).border(1.dp, c.background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = AppText.get("Por que \"{0}\" está bloqueado", label), tint = c.warning, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

/** Controle segmentado em pílula com indicador animado (abas de 2–5 itens). */
@Composable
fun SegmentedPills(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String? = null,
) {
    val c = QiwiTheme.colors
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clip(QiwiShapes.pill)
            .background(c.surface)
            .border(1.dp, c.border, QiwiShapes.pill)
            .padding(4.dp),
    ) {
        val n = items.size.coerceAtLeast(1)
        val w = maxWidth / n
        val x by animateDpAsState(w * selectedIndex.coerceIn(0, n - 1), tween(220), label = "seg")
        // Like the chip edge fade, the decorative indicator must not size its parent.
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }.width(w).fillMaxHeight().clip(QiwiShapes.pill).background(c.surfaceRaised).border(1.dp, c.outline, QiwiShapes.pill))
        }
        Row(Modifier.fillMaxWidth()) {
            items.forEachIndexed { i, label ->
                val selected = i == selectedIndex
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(QiwiShapes.pill)
                        .selectable(selected = selected, onClick = { onSelect(i) }, role = Role.Tab)
                        .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix$i") else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) c.textPrimary else c.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** Barra fina de aquecimento (atual/alvo), animada, no acento quente. */
@Composable
fun HeatBar(fraction: Float?, modifier: Modifier = Modifier, color: Color = QiwiTheme.colors.warm) {
    val c = QiwiTheme.colors
    val f by animateFloatAsState((fraction ?: 0f).coerceIn(0f, 1f), tween(QiwiMotion.PROGRESS_MS), label = "heat")
    Box(modifier.fillMaxWidth().height(4.dp).clip(QiwiShapes.pill).background(c.neutralContainer)) {
        if (fraction != null) {
            Box(
                Modifier.fillMaxWidth(f).height(4.dp).clip(QiwiShapes.pill)
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color))),
            )
        }
    }
}

/** Barra de progresso linear animada (pílula, verde-kiwi). */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val c = QiwiTheme.colors
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(QiwiMotion.PROGRESS_MS), label = "progress")
    Box(modifier.fillMaxWidth().height(height).clip(QiwiShapes.pill).background(c.neutralContainer)) {
        Box(Modifier.fillMaxWidth(f).height(height).clip(QiwiShapes.pill).background(c.accent))
    }
}

/** Linha de grupo de lista (ícone em quadrado arredondado, título, valor/subtítulo e seta). */
@Composable
fun ListGroupRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    trailingAccent: Boolean = false,
) {
    val c = QiwiTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(QiwiShapes.chip).background(c.surfaceRaised).border(1.dp, c.border, QiwiShapes.chip), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                trailing,
                style = MaterialTheme.typography.labelMedium,
                color = if (trailingAccent) c.accentText else c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp),
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.textSecondary)
    }
}

/** Grupo de linhas com título em caixa-alta e cartão com bordas finas e divisórias. */
@Composable
fun ListGroup(title: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = QiwiTheme.colors
    Column(modifier.fillMaxWidth()) {
        if (title != null) Overline(title, Modifier.padding(start = 4.dp, bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth().clip(QiwiShapes.cardLarge).background(c.surface).border(1.dp, c.border, QiwiShapes.cardLarge),
        ) { content() }
    }
}

/** Divisória fina entre linhas de [ListGroup]. */
@Composable
fun HairlineDivider(modifier: Modifier = Modifier, inset: Dp = 68.dp) {
    Box(modifier.padding(start = inset).fillMaxWidth().height(1.dp).background(QiwiTheme.colors.border))
}

/** Barra superior transparente (o fundo grafite aparece por trás) com título em destaque. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun qiwiTopBarColors() = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
    containerColor = Color.Transparent,
    scrolledContainerColor = Color.Transparent,
    titleContentColor = QiwiTheme.colors.textPrimary,
    navigationIconContentColor = QiwiTheme.colors.textPrimary,
    actionIconContentColor = QiwiTheme.colors.textPrimary,
)
