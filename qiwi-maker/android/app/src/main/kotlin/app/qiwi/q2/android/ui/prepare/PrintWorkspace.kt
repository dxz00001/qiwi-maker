package app.qiwi.q2.android.ui.prepare

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.qiwi.q2.android.ui.devices.QidiProductImage
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText

/** Shared frame for the download and prepare stages, with an independent action area. */
@Composable
internal fun PrintWorkspace(
    onBack: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val c = QiwiTheme.colors
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false,
    )) {
        Surface(Modifier.fillMaxSize().testTag("print_workspace"), color = c.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Surface(color = c.surface) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Voltar"))
                        }
                        Text(AppText.get("Preparar para imprimir"), style = MaterialTheme.typography.titleLarge)
                    }
                }
                HorizontalDivider(color = c.border)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { content() }
                if (footer != null) {
                    HorizontalDivider(color = c.border)
                    Surface(color = c.surface) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                footer()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PrepareDestination(
    printer: String?,
    printerOptions: List<Pair<String, String>>,
    bed: String,
    bedOptions: List<Pair<String, String>>,
    onPrinter: (String) -> Unit,
    onBed: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 320.dp
        val printerLabel = AppText.get("Impressora")
        val bedLabel = AppText.get("Tipo de mesa")
        val printerContent: @Composable (Modifier) -> Unit = { modifier ->
            DestinationCard(printerLabel, printer ?: AppText.get("Indisponível"), printerOptions, onPrinter, modifier) {
                QidiProductImage(Modifier.size(92.dp))
            }
        }
        val bedContent: @Composable (Modifier) -> Unit = { modifier ->
            DestinationCard(bedLabel, bed, bedOptions, onBed, modifier) { BuildPlateIllustration() }
        }
        if (wide) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                printerContent(Modifier.weight(1f).fillMaxHeight())
                bedContent(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                printerContent(Modifier.fillMaxWidth())
                bedContent(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun DestinationCard(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    modifier: Modifier,
    artwork: @Composable () -> Unit,
) {
    val c = QiwiTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val change = options.isNotEmpty()
    Column(
        modifier.clip(QiwiShapes.tile).background(c.surface).border(1.dp, c.border, QiwiShapes.tile),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .clickable(enabled = change) { expanded = true }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
                if (change) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = c.textSecondary)
            }
            DropdownMenu(expanded = expanded && change, onDismissRequest = { expanded = false }) {
                options.forEach { (id, name) ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onSelect(id) })
                }
            }
        }
        Column {
            HorizontalDivider(color = c.border)
            Box(Modifier.fillMaxWidth().height(108.dp).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
                artwork()
            }
        }
    }
}

@Composable
private fun BuildPlateIllustration() {
    val c = QiwiTheme.colors
    Canvas(Modifier.size(74.dp)) {
        val margin = size.width * .08f
        val rounding = CornerRadius(size.width * .06f)
        drawRoundRect(c.background, Offset(margin, 0f), Size(size.width - margin * 2, size.height), rounding)
        drawRoundRect(c.textSecondary, Offset(margin, 0f), Size(size.width - margin * 2, size.height), rounding, style = Stroke(1.dp.toPx()))
        for (i in 2..8) {
            val d = size.width * i / 10f
            drawLine(c.border, Offset(margin * 1.8f, d), Offset(size.width - margin * 1.8f, d))
            drawLine(c.border, Offset(d, margin * 1.8f), Offset(d, size.height - margin * 1.8f))
        }
    }
}
