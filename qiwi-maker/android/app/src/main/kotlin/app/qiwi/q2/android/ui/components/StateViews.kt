package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiSpacing
import app.qiwi.q2.android.ui.theme.QiwiTheme

/*
 * Estados de tela compartilhados (Frente D). Toda lista tem 4 estados visíveis: carregando (skeleton),
 * conteúdo, vazio (ilustração + UMA ação) e erro (motivo curto + ação; o técnico fica recolhido em "Detalhes").
 * Avisos dentro de uma tela: UMA [QiwiNotice] por problema, sempre no mesmo formato.
 */

/** Tom de um aviso: informação neutra, sucesso, atenção ou erro. */
enum class NoticeTone { INFO, SUCCESS, WARNING, ERROR }

/** Regras puras dos estados (testadas). */
object StateRules {
    /** Primeira frase curta de um motivo (o resto vai para "Detalhes"). */
    fun headline(reason: String, max: Int = 140): String {
        val first = reason.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (first.length <= max) first else first.take(max - 3).trimEnd() + "…"
    }

    /** Remove avisos repetidos (mesmo texto, ignorando caixa/pontuação final) mantendo a ordem. */
    fun dedupe(messages: List<String?>): List<String> {
        val seen = HashSet<String>()
        return messages.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase().trimEnd('.', '!', '…', ' ')) }
    }
}

/** Aviso contextual único (substitui InfoBanner/WarningBanner soltos). Opcionalmente com uma ação. */
@Composable
fun QiwiNotice(
    text: String,
    modifier: Modifier = Modifier,
    tone: NoticeTone = NoticeTone.INFO,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = QiwiTheme.colors
    val (bg, fg, icon) = noticeStyle(tone)
    Surface(
        color = bg, contentColor = c.textPrimary, shape = QiwiShapes.tile,
        border = if (tone == NoticeTone.INFO) BorderStroke(1.dp, c.border) else null,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag("notice_${tone.name.lowercase()}"),
    ) {
        Row(Modifier.padding(horizontal = QiwiSpacing.sm, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(QiwiSpacing.xs))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(actionLabel, color = c.accentText) }
            }
        }
    }
}

@Composable
private fun noticeStyle(tone: NoticeTone): Triple<Color, Color, ImageVector> {
    val c = QiwiTheme.colors
    return when (tone) {
        NoticeTone.INFO -> Triple(c.surface, c.textSecondary, Icons.Rounded.Info)
        NoticeTone.SUCCESS -> Triple(c.accentSoft, c.accentText, Icons.Rounded.CheckCircle)
        NoticeTone.WARNING -> Triple(c.warningContainer, c.warning, Icons.Rounded.WarningAmber)
        NoticeTone.ERROR -> Triple(c.errorContainer, c.error, Icons.Rounded.ErrorOutline)
    }
}

/** Estado vazio: ilustração, título curto, uma linha de apoio e UMA ação. */
@Composable
fun QiwiEmptyState(
    art: EmptyArt,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    action: EmptyAction? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(QiwiSpacing.xl).testTag("empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(QiwiSpacing.sm),
    ) {
        EmptyIllustration(art, Modifier.size(112.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary, textAlign = TextAlign.Center)
        if (action != null) PrimaryButton(action.label, action.onClick, Modifier.fillMaxWidth())
    }
}

/** Erro recuperável: título, motivo curto, "Tentar de novo" e o texto técnico recolhido em "Detalhes". */
@Composable
fun QiwiErrorState(
    title: String,
    reason: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    details: String? = null,
    art: EmptyArt = EmptyArt.SITE_ERROR,
) {
    val c = QiwiTheme.colors
    var open by rememberSaveable(details) { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().padding(QiwiSpacing.xl).semantics { liveRegion = LiveRegionMode.Polite }.testTag("error_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(QiwiSpacing.sm),
    ) {
        EmptyIllustration(art, Modifier.size(96.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(StateRules.headline(reason), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (onRetry != null) PrimaryButton(AppText.get("Tentar de novo"), onRetry, Modifier.fillMaxWidth())
        val extra = details ?: reason.takeIf { StateRules.headline(it) != it.trim() }
        if (extra != null) {
            TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(if (open) AppText.get("Ocultar detalhes") else AppText.get("Detalhes"), color = c.textSecondary) }
            if (open) SelectionContainer { Text(extra, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = c.textSecondary) }
        }
    }
}

/** Carregando uma lista: linhas-esqueleto (miniatura + 2 linhas de texto). */
@Composable
fun QiwiLoadingList(modifier: Modifier = Modifier, rows: Int = 5) {
    Column(modifier.fillMaxWidth().padding(QiwiSpacing.gutter).testTag("loading_list"), verticalArrangement = Arrangement.spacedBy(QiwiSpacing.md)) {
        repeat(rows) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeletonBox(Modifier.size(48.dp), shape = QiwiShapes.chip)
                Spacer(Modifier.width(QiwiSpacing.sm))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.7f).height(14.dp), shape = QiwiShapes.pill)
                    SkeletonBox(Modifier.fillMaxWidth(0.4f).height(12.dp), shape = QiwiShapes.pill)
                }
            }
        }
    }
}

/** Carregando uma grade de cartões: [count] cartões-esqueleto em 2 colunas. */
@Composable
fun QiwiLoadingGrid(modifier: Modifier = Modifier, count: Int = 6) {
    Column(modifier.fillMaxWidth().padding(QiwiSpacing.gutter).testTag("loading_grid"), verticalArrangement = Arrangement.spacedBy(QiwiSpacing.sm)) {
        repeat((count + 1) / 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(QiwiSpacing.sm)) {
                repeat(2) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(QiwiSpacing.xs)) {
                        SkeletonBox(Modifier.fillMaxWidth().aspectRatio(1f))
                        SkeletonBox(Modifier.fillMaxWidth(0.8f).height(14.dp), shape = QiwiShapes.pill)
                    }
                }
            }
        }
    }
}
