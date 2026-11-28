package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.printer.PrintTimes
import app.qiwi.q2.android.printer.TempText
import app.qiwi.q2.android.ui.components.HeatBar
import app.qiwi.q2.android.ui.components.Overline
import app.qiwi.q2.android.ui.components.ProgressRing
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.pressClickable
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.ui.theme.QiwiType
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.android.printer.KlipperText
import app.qiwi.q2.android.util.PtText
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature

/** Cálculos de exibição da impressora (puros, testados). */
object PrinterUiMath {
    /** Fração de aquecimento atual/alvo (0..1); null quando não há alvo. */
    fun heatFraction(t: Temperature?): Float? {
        if (t == null || t.target <= 0) return null
        return (t.current / t.target).toFloat().coerceIn(0f, 1f)
    }

    /** Temperatura curta para chips: "215°" (sem casas). "–" sem sensor. */
    fun shortTemp(t: Temperature?): String = t?.let { "${Math.round(it.current)}°" } ?: "–"

    /** Porcentagem inteira de 0..1, ou null. */
    fun percent(progress: Double?): Int? = progress?.let { (it.coerceIn(0.0, 1.0) * 100).toInt() }

    /** "Camada 12/200", "Camada 12" ou null. */
    fun layer(current: Int?, total: Int?): String? = when {
        current == null -> null
        total != null && total > 0 -> "Camada $current/$total"
        else -> AppText.get("Camada {0}", current)
    }

    /** Estados em que mostramos o cartão de impressão (anel, tempo restante). */
    fun isJobActive(state: PrinterState, s: PrinterSnapshot?): Boolean =
        s != null && (s.filename != null || s.progress != null) &&
            state in setOf(PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.HEATING)
}

/** Pílula de estado translúcida sobre a câmera: ponto + "Imprimindo" + "37%" (textos separados). */
@Composable
fun StatusGlassPill(state: PrinterState, percent: Int?, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    val dot = when (state) {
        PrinterState.READY, PrinterState.COMPLETED -> c.success
        PrinterState.PRINTING -> c.accent
        PrinterState.HEATING -> c.warm
        PrinterState.PAUSED, PrinterState.CONNECTING -> c.warning
        PrinterState.ERROR -> c.error
        PrinterState.CANCELLED, PrinterState.OFFLINE, PrinterState.UNKNOWN -> c.textSecondary
    }
    Row(
        modifier.clip(QiwiShapes.pill).background(c.scrim).border(1.dp, Color.White.copy(alpha = 0.12f), QiwiShapes.pill)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(7.dp))
        Text(PtText.printerState(state), style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
        if (percent != null && (state == PrinterState.PRINTING || state == PrinterState.PAUSED)) {
            Spacer(Modifier.width(5.dp))
            Text("$percent%", style = MaterialTheme.typography.labelLarge.merge(app.qiwi.q2.android.ui.theme.TabularNumbers), color = Color.White.copy(alpha = 0.85f))
        }
    }
}

/** Chip translúcido de temperatura sobre a câmera (ícone quente quando aquecendo). */
@Composable
fun TempGlassChip(icon: ImageVector, t: Temperature?, label: String) {
    val c = QiwiTheme.colors
    val heating = t != null && t.target > 0
    Row(
        Modifier.clip(QiwiShapes.pill).background(c.scrim).border(1.dp, Color.White.copy(alpha = 0.12f), QiwiShapes.pill)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = if (heating) c.warm else Color.White.copy(alpha = 0.9f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(5.dp))
        Text(PrinterUiMath.shortTemp(t), style = MaterialTheme.typography.labelLarge.merge(app.qiwi.q2.android.ui.theme.TabularNumbers), color = Color.White)
    }
}

/** Linha de chips sobre a parte de baixo da câmera. */
@Composable
fun CameraOverlayChips(state: PrinterState, s: PrinterSnapshot?, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlassPill(state, PrinterUiMath.percent(s?.progress))
        TempGlassChip(QiwiIcons.Nozzle, s?.extruder, AppText.get("Bico"))
        TempGlassChip(QiwiIcons.Bed, s?.bed, AppText.get("Mesa"))
        if (s?.chamber != null) TempGlassChip(QiwiIcons.Chamber, s.chamber, AppText.get("Câmara"))
    }
}

/** Faixa compacta da trava: cadeado, título, LOCKED_MESSAGE em letra pequena e "Liberar". */
@Composable
fun LockStrip(title: String, lockedMessage: String, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    Row(
        modifier.fillMaxWidth().clip(QiwiShapes.tile).background(c.surface).border(1.dp, c.border, QiwiShapes.tile)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(c.warningContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = c.warning, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(lockedMessage, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing), color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.heightIn(min = MinTouchTarget).clip(QiwiShapes.pill).pressClickable(role = Role.Button, onClick = onUnlock).testTag("unlock_controls"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                AppText.get("Liberar"),
                style = MaterialTheme.typography.labelLarge,
                color = c.onAccent,
                modifier = Modifier.clip(QiwiShapes.pill).background(c.accent).padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

/** Cartão da impressão em andamento: anel grande, miniatura, camada, tempo restante e "termina às". */
@Composable
fun PrintProgressCard(s: PrinterSnapshot, nowMillis: Long, thumb: @Composable (Modifier) -> Unit) {
    val c = QiwiTheme.colors
    val pct = PrinterUiMath.percent(s.progress)
    val remaining = PrintTimes.remainingSec(s)
    QiwiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(s.progress?.toFloat(), size = 128.dp, stroke = 10.dp) {
                Box(Modifier.size(84.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    thumb(Modifier.size(84.dp))
                    Box(Modifier.size(84.dp).background(Color.Black.copy(alpha = 0.45f)))
                    Text(
                        pct?.let { "$it%" } ?: "–",
                        style = QiwiType.metric,
                        color = Color.White,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Overline(AppText.get("Restante"))
                Text(
                    Formatters.duration(remaining) ?: "–",
                    style = QiwiType.metricLarge.copy(fontSize = QiwiType.metric.fontSize),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (remaining != null) Text(PrintTimes.finishLabel(nowMillis, remaining), style = MaterialTheme.typography.bodyMedium, color = c.accentText, maxLines = 1)
                PrinterUiMath.layer(s.currentLayer, s.totalLayers)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall.merge(app.qiwi.q2.android.ui.theme.TabularNumbers), color = c.textSecondary, maxLines = 1)
                }
            }
        }
        Text(KlipperText.cleanFileName(s.filename), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Cartão compacto de temperatura: ícone, valor grande, alvo pequeno e barra de aquecimento. */
@Composable
fun TempCard(label: String, icon: ImageVector, t: Temperature?, feminine: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = QiwiTheme.colors
    val heating = t != null && t.target > 0
    Column(
        modifier
            .clip(QiwiShapes.tile)
            .background(c.surface)
            .border(1.dp, if (heating) c.warm.copy(alpha = 0.35f) else c.border, QiwiShapes.tile)
            .pressClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (heating) c.warm else c.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Overline(label, Modifier.weight(1f))
        }
        Text(
            PrinterUiMath.shortTemp(t),
            style = QiwiType.metric,
            color = if (heating) c.warm else c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(TempText.target(t, feminine), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        HeatBar(PrinterUiMath.heatFraction(t))
    }
}

/** Estado ocioso: ilustração da impressora e o estado em texto grande. */
@Composable
fun IdleCard(state: PrinterState, onFiles: () -> Unit) {
    val c = QiwiTheme.colors
    QiwiCard(onClick = onFiles) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            QidiProductImage(Modifier.size(80.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Overline(AppText.get("Nada imprimindo"))
                Text(
                    when (state) {
                        PrinterState.READY -> AppText.get("Pronta para imprimir")
                        PrinterState.COMPLETED -> AppText.get("Impressão concluída")
                        PrinterState.OFFLINE -> AppText.get("Fora do ar")
                        else -> PtText.printerState(state)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(AppText.get("Toque para ver os arquivos"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
    }
}

/** Linha de lista com miniatura grande (arquivos e histórico da impressora). */
@Composable
fun ThumbListRow(title: String, subtitle: String, thumb: @Composable (Modifier) -> Unit, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = QiwiTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(QiwiShapes.tile)
            .then(if (onClick != null) Modifier.pressClickable(onClick = onClick) else Modifier)
            .background(c.surface).border(1.dp, c.border, QiwiShapes.tile).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        thumb(Modifier.size(76.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
    }
}

/** Espaço vertical entre seções da página do dispositivo. */
