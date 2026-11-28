package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.flow.collectLatest
import app.qiwi.q2.android.util.PtText
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiShapes
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.PrinterState
import kotlin.math.abs

// ------------------------------------------------------------------ superfícies

/** Card padrão: cantos 24 dp, superfície em camada, borda fina de 1 dp, sem sombra. */
@Composable
fun QiwiCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: Dp = 16.dp,
    shape: androidx.compose.ui.graphics.Shape = QiwiShapes.cardLarge,
    raised: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = QiwiTheme.colors
    val base = modifier.clip(shape).background(if (raised) c.surfaceRaised else c.surface).border(1.dp, c.border, shape)
    val clickable = if (onClick != null) base.pressClickable(onClick = onClick) else base
    Column(clickable.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** Título de seção forte, com rótulo opcional em caixa-alta acima e ação "Ver tudo". */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String = AppText.get("Ver tudo"),
    overline: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            if (overline != null) Overline(overline)
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onAction != null) {
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                Text(actionLabel, color = QiwiTheme.colors.accentText, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Busca em formato de pílula (campo editável). */
@Composable
fun SearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    testTag: String = "search_field",
) {
    val c = QiwiTheme.colors
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val submit = { onSearch(); keyboard?.hide(); focus.clearFocus() }
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(QiwiShapes.pill)
            .background(c.surface)
            .border(1.dp, c.border, QiwiShapes.pill)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = submit, enabled = value.isNotBlank(), modifier = Modifier.size(40.dp).testTag("submit_search")) {
            Icon(Icons.Rounded.Search, contentDescription = AppText.get("Buscar"), tint = c.textSecondary, modifier = Modifier.size(22.dp))
        }
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (value.isEmpty()) Text(placeholder, color = c.textSecondary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                modifier = Modifier.fillMaxWidth().testTag(testTag).semantics { contentDescription = placeholder },
            )
        }
        if (value.isNotEmpty()) {
            IconButton(onClick = { onValueChange("") }) { Icon(Icons.Rounded.Clear, contentDescription = AppText.get("Limpar busca"), tint = c.textSecondary) }
        }
    }
}

/** Abas em forma de chips (fontes, filtros de histórico...). */
@Composable
fun TabChips(items: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, testTagPrefix: String? = null) {
    val c = QiwiTheme.colors
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(items) { i, label ->
            val selected = i == selectedIndex
            Box(
                Modifier
                    .heightIn(min = 40.dp)
                    .clip(QiwiShapes.pill)
                    .background(if (selected) c.textPrimary else c.surface)
                    .border(1.dp, if (selected) c.textPrimary else c.border, QiwiShapes.pill)
                    .clickable { onSelect(i) }
                    .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix$i") else Modifier)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) c.background else c.textPrimary,
                )
            }
        }
    }
}

/** Barra inferior fixa com a ação principal da tela. */
@Composable
fun BottomActionBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val c = QiwiTheme.colors
    Surface(color = c.surface, tonalElevation = 0.dp, modifier = modifier.fillMaxWidth()) {
        Column {
            androidx.compose.material3.HorizontalDivider(color = c.border)
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

// ------------------------------------------------------------------ imagem e cards

/** Avatar com iniciais (sem foto). */
@Composable
fun InitialsAvatar(name: String, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val initials = DesignMath.initials(name)
    val hue = DesignMath.hueOf(name)
    Box(
        modifier.size(size).clip(CircleShape).background(Color.hsl(hue, 0.45f, 0.38f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.4f).sp)
    }
}

/**
 * Cartão do mosaico: imagem dominante (cantos 20 dp), título de 2 linhas e autor com avatar pequeno.
 * [imageAction] fica sobreposto no canto inferior direito da imagem (ex.: ▶ Imprimir).
 * [image] desenha a miniatura/arte; nunca fica vazio.
 */
@Composable
fun ImageCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 1f,
    author: String? = null,
    metrics: List<Pair<ImageVector, String>> = emptyList(),
    overlay: @Composable BoxScope.() -> Unit = {},
    footer: @Composable RowScope.() -> Unit = {},
    imageAction: (@Composable BoxScope.() -> Unit)? = null,
    /** Canto superior direito da imagem (coração discreto). */
    topEnd: (@Composable BoxScope.() -> Unit)? = null,
    /** Canto inferior esquerdo da imagem (chip de estado). */
    bottomStart: (@Composable BoxScope.() -> Unit)? = null,
    image: @Composable BoxScope.() -> Unit,
) {
    val c = QiwiTheme.colors
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(aspectRatio).clip(QiwiShapes.card).background(c.surfaceRaised)
                .border(1.dp, c.border, QiwiShapes.card).pressClickable(onClick = onClick),
        ) {
            image()
            overlay()
            if (topEnd != null) Box(Modifier.align(Alignment.TopEnd)) { topEnd() }
            if (bottomStart != null) Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) { bottomStart() }
            if (imageAction != null) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp)) { imageAction() }
        }
        Column(Modifier.padding(start = 4.dp, end = 2.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = onClick),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (author != null) {
                    InitialsAvatar(author, size = 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        author,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (metrics.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    metrics.take(1).forEach { (icon, text) ->
                        Icon(icon, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(text, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
                footer()
            }
        }
    }
}

/** Selo pequeno sobre imagem (ex.: "3MF", "DEMONSTRAÇÃO"). */
@Composable
fun ImageTag(text: String, modifier: Modifier = Modifier, emphasized: Boolean = false) {
    val c = QiwiTheme.colors
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = if (emphasized) c.onAccent else Color.White,
        modifier = modifier
            .clip(QiwiShapes.chip)
            .background(if (emphasized) c.accent else Color(0xAA000000))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Arte de substituição elegante (gradiente + ícone), para itens sem imagem. */
@Composable
fun PlaceholderArt(key: String, icon: ImageVector, label: String?, modifier: Modifier = Modifier) {
    val hue = DesignMath.hueOf(key)
    val dark = QiwiTheme.colors.isDark
    val top = Color.hsl(hue, 0.35f, if (dark) 0.22f else 0.80f)
    val bottom = Color.hsl((hue + 40f) % 360f, 0.40f, if (dark) 0.12f else 0.68f)
    Box(
        modifier.fillMaxSize().background(Brush.linearGradient(listOf(top, bottom))),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(40.dp))
            if (label != null) {
                Spacer(Modifier.height(6.dp))
                Text(label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

// ------------------------------------------------------------------ métricas e estados

/** Valor grande + rótulo (tempo, filamento, temperatura...). */
@Composable
fun MetricTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    secondary: String? = null,
    highlight: Boolean = false,
) {
    val c = QiwiTheme.colors
    Column(
        modifier
            .clip(QiwiShapes.tile)
            .background(if (highlight) c.accentSoft else c.surfaceRaised)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall.merge(app.qiwi.q2.android.ui.theme.TabularNumbers),
            color = if (highlight) c.accentText else c.textPrimary,
            maxLines = 1,
        )
        if (secondary != null) Text(secondary, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2)
    }
}

/** Estado da impressora em pílula (ponto colorido + texto; nunca só cor). */
@Composable
fun StatusPill(state: PrinterState, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    val dot = when (state) {
        PrinterState.READY, PrinterState.COMPLETED -> c.success
        PrinterState.PRINTING, PrinterState.HEATING -> c.accent
        PrinterState.PAUSED, PrinterState.CONNECTING -> c.warning
        PrinterState.ERROR -> c.error
        PrinterState.CANCELLED, PrinterState.OFFLINE, PrinterState.UNKNOWN -> c.textSecondary
    }
    Row(
        modifier
            .clip(QiwiShapes.pill)
            .background(c.surfaceRaised)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = AppText.get("Estado da impressora: {0}", PtText.printerState(state)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(PtText.printerState(state), style = MaterialTheme.typography.labelLarge, color = c.textPrimary)
    }
}

/** Bolinha de cor (carretel/filamento). */
@Composable
fun ColorDot(argb: Long, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color(argb))
            .border(BorderStroke(1.dp, QiwiTheme.colors.outline), CircleShape),
    )
}

/**
 * Relógio ÚNICO do shimmer: todos os skeletons leem a mesma fase só na hora de DESENHAR (nenhuma recomposição
 * por quadro) e o relógio só roda enquanto houver algum skeleton na tela.
 */
object Shimmer {
    internal val users = androidx.compose.runtime.mutableIntStateOf(0)
    internal val phase = androidx.compose.runtime.mutableFloatStateOf(0f)
    const val MAX_MS = 2_600L
}

/** Colocar uma vez na raiz do app: anima a fase do [Shimmer] só quando há skeletons visíveis. */
@Composable
fun ShimmerClock() {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // collectLatest: quando o último skeleton sai da tela, o loop de quadros é CANCELADO (antes ficava rodando para sempre).
        androidx.compose.runtime.snapshotFlow { Shimmer.users.intValue > 0 }
            .collectLatest { active ->
                if (!active) return@collectLatest
                // Brilho por no máximo [Shimmer.MAX_MS] a cada vez que skeletons aparecem; depois fica parado (estático) até
                // a lista chegar. Um carregamento lento de site (até 15 s) não pode manter a tela pedindo quadros sem parar.
                val start = androidx.compose.runtime.withFrameNanos { it }
                while (Shimmer.users.intValue > 0) {
                    val done = androidx.compose.runtime.withFrameNanos { n ->
                        Shimmer.phase.floatValue = ((n / 1_000_000L) % 1300L) / 1300f * 3f - 1f
                        n - start > Shimmer.MAX_MS * 1_000_000L
                    }
                    if (done) { Shimmer.phase.floatValue = -1f; break }
                }
            }
    }
}

/** Bloco de carregamento (skeleton) com brilho deslizante (shimmer compartilhado). */
@Composable
fun SkeletonBox(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = QiwiShapes.card) {
    val c = QiwiTheme.colors
    androidx.compose.runtime.DisposableEffect(Unit) {
        Shimmer.users.intValue++
        onDispose { Shimmer.users.intValue-- }
    }
    val base = c.surfaceRaised
    val shine = c.neutralContainer
    Canvas(modifier.clip(shape)) {
        drawRect(base)
        val w = size.width
        val x = Shimmer.phase.floatValue // lida só no desenho
        drawRect(
            Brush.linearGradient(
                listOf(base, shine, base),
                start = Offset(w * x - w * 0.6f, 0f),
                end = Offset(w * x, size.height),
            ),
        )
    }
}

/** Grade de skeletons para listas de cards. */
@Composable
fun SkeletonCards(modifier: Modifier = Modifier, count: Int = 4) {
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat((count + 1) / 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonBox(Modifier.weight(1f).aspectRatio(0.78f))
                SkeletonBox(Modifier.weight(1f).aspectRatio(0.78f))
            }
        }
    }
}

/** Anel de progresso (0..1) com conteúdo no centro; null = indeterminado animado. */
@Composable
fun ProgressRing(progress: Float?, modifier: Modifier = Modifier, size: Dp = 120.dp, stroke: Dp = 10.dp, center: @Composable BoxScope.() -> Unit = {}) {
    val c = QiwiTheme.colors
    val animated by animateFloatAsState((progress ?: 0f).coerceIn(0f, 1f), animationSpec = tween(600), label = "ring")
    // Giro infinito SÓ no modo indeterminado (progress == null); com valor real, o anel só anima quando o valor muda.
    val spin: androidx.compose.runtime.State<Float>? = if (progress == null) {
        rememberInfiniteTransition(label = "ring-spin").animateFloat(0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "spin")
    } else null
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = stroke.toPx()
            val inset = sw / 2
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            drawArc(c.neutralContainer, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
            if (progress == null) {
                drawArc(c.accent, spin?.value ?: 0f, 90f, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            } else {
                drawArc(c.accent, -90f, 360f * animated, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            }
        }
        center()
    }
}

/** Ilustração vetorial simples de impressora fechada (não reproduz produto real). */
@Composable
fun PrinterIllustration(modifier: Modifier = Modifier, active: Boolean = false) {
    val c = QiwiTheme.colors
    val glow = if (active) c.accent else c.textSecondary
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val body = Size(w * 0.84f, h * 0.86f)
        val left = (w - body.width) / 2
        val top = h * 0.06f
        drawRoundRect(c.neutralContainer, Offset(left, top), body, CornerRadius(w * 0.08f))
        // janela frontal
        val win = Size(body.width * 0.78f, body.height * 0.62f)
        val wl = left + (body.width - win.width) / 2
        val wt = top + body.height * 0.08f
        drawRoundRect(c.background, Offset(wl, wt), win, CornerRadius(w * 0.04f))
        // mesa e peça
        drawRect(c.textSecondary.copy(alpha = 0.6f), Offset(wl + win.width * 0.12f, wt + win.height * 0.80f), Size(win.width * 0.76f, win.height * 0.05f))
        drawRoundRect(glow.copy(alpha = 0.9f), Offset(wl + win.width * 0.40f, wt + win.height * 0.55f), Size(win.width * 0.20f, win.height * 0.25f), CornerRadius(4f))
        // cabeçote
        drawRect(c.textSecondary, Offset(wl + win.width * 0.08f, wt + win.height * 0.18f), Size(win.width * 0.84f, win.height * 0.04f))
        drawRoundRect(c.textPrimary.copy(alpha = 0.8f), Offset(wl + win.width * 0.42f, wt + win.height * 0.14f), Size(win.width * 0.16f, win.height * 0.14f), CornerRadius(4f))
        // tela
        drawRoundRect(glow, Offset(left + body.width * 0.36f, top + body.height * 0.80f), Size(body.width * 0.28f, body.height * 0.08f), CornerRadius(6f))
    }
}

/** Ilustrações dos estados vazios: um só estilo (linhas arredondadas, 1–2 cores do tema), sem emoji nem ícone genérico. */
enum class EmptyArt { BOX, FAVORITES, PRINTER, SEARCH, HISTORY, SPOOL, OFFLINE, SITE_ERROR, FILAMENT }

@Composable
fun EmptyIllustration(art: EmptyArt, modifier: Modifier = Modifier) {
    if (art == EmptyArt.PRINTER) {
        app.qiwi.q2.android.ui.devices.QidiProductImage(modifier.size(120.dp))
        return
    }
    val c = QiwiTheme.colors
    Canvas(modifier.size(120.dp)) {
        val w = size.width
        val h = size.height
        val sw = w * 0.045f
        val line = Stroke(sw, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val soft = c.textSecondary
        val hot = c.accent
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun rr(x: Float, y: Float, ww: Float, hh: Float, r: Float, color: Color, st: Stroke = line) =
            drawRoundRect(color, p(x, y), Size(w * ww, h * hh), CornerRadius(w * r), style = st)
        drawCircle(c.surfaceRaised, radius = w * 0.48f, center = Offset(w / 2, h / 2))
        when (art) {
            EmptyArt.PRINTER -> Unit // QIDI product rendering above.
            EmptyArt.FAVORITES -> {
                val heart = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.5f, h * 0.76f)
                    cubicTo(w * 0.39f, h * 0.65f, w * 0.21f, h * 0.51f, w * 0.21f, h * 0.37f)
                    cubicTo(w * 0.21f, h * 0.17f, w * 0.43f, h * 0.17f, w * 0.5f, h * 0.33f)
                    cubicTo(w * 0.57f, h * 0.17f, w * 0.79f, h * 0.17f, w * 0.79f, h * 0.37f)
                    cubicTo(w * 0.79f, h * 0.51f, w * 0.61f, h * 0.65f, w * 0.5f, h * 0.76f)
                    close()
                }
                drawPath(heart, hot.copy(alpha = 0.15f))
                drawPath(heart, hot, style = line)
            }
            EmptyArt.BOX -> {
                // Caixa aberta (biblioteca vazia).
                rr(0.26f, 0.44f, 0.48f, 0.30f, 0.04f, soft)
                drawLine(hot, p(0.22f, 0.44f), p(0.40f, 0.30f), sw, StrokeCap.Round)
                drawLine(hot, p(0.78f, 0.44f), p(0.60f, 0.30f), sw, StrokeCap.Round)
                drawLine(soft, p(0.40f, 0.52f), p(0.60f, 0.52f), sw, StrokeCap.Round)
            }
            EmptyArt.SEARCH -> {
                drawCircle(soft, w * 0.17f, p(0.45f, 0.45f), style = line)
                drawLine(hot, p(0.57f, 0.57f), p(0.72f, 0.72f), sw * 1.3f, StrokeCap.Round)
            }
            EmptyArt.HISTORY -> {
                drawCircle(soft, w * 0.22f, p(0.5f, 0.5f), style = line)
                drawLine(hot, p(0.5f, 0.5f), p(0.5f, 0.36f), sw, StrokeCap.Round)
                drawLine(hot, p(0.5f, 0.5f), p(0.61f, 0.56f), sw, StrokeCap.Round)
            }
            EmptyArt.SPOOL -> {
                drawCircle(soft, w * 0.26f, p(0.5f, 0.5f), style = line)
                drawCircle(hot, w * 0.13f, p(0.5f, 0.5f), style = line)
                drawCircle(soft, w * 0.03f, p(0.5f, 0.5f))
            }
            EmptyArt.OFFLINE -> {
                // Ondas de sinal com uma barra: sem internet.
                for ((i, r) in listOf(0.10f, 0.19f, 0.28f).withIndex()) {
                    drawArc(if (i == 2) soft.copy(alpha = 0.5f) else soft, 225f, 90f, false, p(0.5f - r, 0.62f - r), Size(w * r * 2, h * r * 2), style = line)
                }
                drawCircle(soft, w * 0.025f, p(0.5f, 0.62f))
                drawLine(hot, p(0.28f, 0.28f), p(0.72f, 0.72f), sw * 1.2f, StrokeCap.Round)
            }
            EmptyArt.SITE_ERROR -> {
                // Janela de navegador com "!" em destaque: o site mudou/não respondeu.
                rr(0.22f, 0.26f, 0.56f, 0.48f, 0.05f, soft)
                drawLine(soft, p(0.22f, 0.38f), p(0.78f, 0.38f), sw, StrokeCap.Round)
                drawLine(hot, p(0.5f, 0.45f), p(0.5f, 0.57f), sw * 1.2f, StrokeCap.Round)
                drawCircle(hot, w * 0.02f, p(0.5f, 0.65f))
            }
            EmptyArt.FILAMENT -> {
                // Carretel + compartimento (QIDI Box / bobina externa): nada carregado.
                rr(0.24f, 0.30f, 0.52f, 0.40f, 0.05f, soft)
                drawCircle(hot, w * 0.11f, p(0.5f, 0.5f), style = line)
                drawCircle(soft, w * 0.025f, p(0.5f, 0.5f))
                drawLine(soft, p(0.32f, 0.78f), p(0.68f, 0.78f), sw, StrokeCap.Round)
            }
        }
    }
}

/** Estado vazio ilustrado com ações. */
@Composable
fun IllustratedEmptyState(
    title: String,
    message: String?,
    art: EmptyArt,
    modifier: Modifier = Modifier,
    actions: List<EmptyAction> = emptyList(),
) {
    // Uma só peça para estados vazios em toda a app: ilustração, título, uma linha e UMA ação.
    QiwiEmptyState(art, title, modifier, message, actions.firstOrNull())
}

/** Botão secundário (contorno discreto, pílula). */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = QiwiShapes.pill,
        border = BorderStroke(1.dp, QiwiTheme.colors.outline),
        modifier = modifier.heightIn(min = MinTouchTarget),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text)
    }
}

/** Ladrilho de controle com ícone (grade da impressora). Bloqueado mostra cadeado. */
@Composable
fun ControlTile(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    onExplainBlocked: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    val c = QiwiTheme.colors
    Box(modifier) {
        androidx.compose.material3.Surface(
            onClick = onClick,
            enabled = enabled && !busy,
            shape = QiwiShapes.tile,
            color = if (enabled) c.surfaceRaised else c.surface,
            border = BorderStroke(1.dp, c.neutralContainer),
            modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp),
        ) {
            Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(icon, contentDescription = null, tint = if (enabled) c.textPrimary else c.textSecondary, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (enabled) c.textPrimary else c.textSecondary, maxLines = 1)
            }
        }
        if (!enabled) {
            IconButton(onClick = onExplainBlocked, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Rounded.Lock, contentDescription = AppText.get("Por que \"{0}\" está bloqueado", label), tint = c.warning, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Funções puras de aparência (testadas). */
object DesignMath {
    fun initials(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() && it.first().isLetterOrDigit() }
        return when {
            words.isEmpty() -> "Q"
            words.size == 1 -> words[0].take(2).uppercase()
            else -> (words[0].take(1) + words.last().take(1)).uppercase()
        }
    }

    /** Matiz estável (0–360) a partir de um texto, para cores de avatar/arte. */
    fun hueOf(key: String): Float = (abs(key.hashCode().toLong()) % 360).toFloat()

    /** "#RRGGBB" → ARGB opaco; inválido → null. */
    fun parseHex(hex: String?): Long? {
        val h = hex?.trim()?.removePrefix("#") ?: return null
        if (!h.matches(Regex("[0-9a-fA-F]{6}"))) return null
        return 0xFF000000L or h.toLong(16)
    }

    fun toHex(argb: Long): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
}


// ------------------------------------------------------------------ identidade "Kiwi Graphite"

/**
 * Fundo da identidade QIWI: grafite profundo com gradiente radial verde-oliva no topo e textura
 * sutil de "sementes de kiwi" (pontos em elipse). Desenhado uma vez por tamanho.
 */
@Composable
fun KiwiBackdrop(modifier: Modifier = Modifier, seeds: Boolean = false) {
    val c = QiwiTheme.colors
    Canvas(modifier.fillMaxSize()) {
        drawRect(c.background)
        drawRect(
            Brush.radialGradient(
                colors = listOf(c.backdropTint, c.background),
                center = Offset(size.width * 0.5f, -size.height * 0.05f),
                radius = size.maxDimension * 0.75f,
            ),
        )
        if (seeds) {
            val dot = if (c.isDark) Color(0x0FFFFFFF) else Color(0x0F000000)
            KiwiSeeds.points(size.width, size.height * 0.45f).forEach { (x, y, r) ->
                drawCircle(dot, radius = r, center = Offset(x, y))
            }
        }
    }
}

/** Posições determinísticas das "sementes" (puro, testado). */
object KiwiSeeds {
    /** Pontos em anéis elípticos ao redor do centro superior: (x, y, raio). */
    fun points(width: Float, height: Float, rings: Int = 4, perRing: Int = 18): List<Triple<Float, Float, Float>> {
        if (width <= 0f || height <= 0f) return emptyList()
        val cx = width / 2f
        val cy = height * 0.35f
        val out = ArrayList<Triple<Float, Float, Float>>(rings * perRing)
        for (r in 1..rings) {
            val rx = width * 0.14f * r
            val ry = height * 0.16f * r
            for (i in 0 until perRing) {
                val a = (2.0 * Math.PI * i / perRing) + r * 0.17
                out += Triple(
                    (cx + rx * kotlin.math.cos(a)).toFloat(),
                    (cy + ry * kotlin.math.sin(a)).toFloat(),
                    2.2f + (r % 2) * 0.8f,
                )
            }
        }
        return out
    }
}

/** Abas de texto roláveis com indicador curto sob a aba ativa (estilo feed). */
@Composable
fun IndicatorTabs(items: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, testTagPrefix: String? = null) {
    val c = QiwiTheme.colors
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(items) { i, label ->
            val selected = i == selectedIndex
            Column(
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clip(QiwiShapes.chip)
                    .clickable { onSelect(i) }
                    .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix$i") else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    label,
                    style = if (selected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    color = if (selected) c.textPrimary else c.textSecondary,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.width(if (selected) 18.dp else 0.dp).height(3.dp).clip(QiwiShapes.pill)
                        .background(if (selected) c.accent else Color.Transparent),
                )
            }
        }
    }
}

/** Ícones da navegação (Material: outlined inativo, cheio ativo, 24 dp). */
enum class NavGlyph { EXPLORE, DEVICES, ME }

@Composable
fun NavGlyphIcon(glyph: NavGlyph, color: Color, modifier: Modifier = Modifier, selected: Boolean = false) {
    val icon = when (glyph) {
        NavGlyph.EXPLORE -> QiwiIcons.explore(selected)
        NavGlyph.DEVICES -> QiwiIcons.devices(selected)
        NavGlyph.ME -> QiwiIcons.me(selected)
    }
    Icon(icon, contentDescription = null, tint = color, modifier = modifier.size(24.dp))
}

/** Passos da impressão numa só folha: Baixando → Preparando para a Q2 → Pronto para enviar (animado). */
@Composable
fun PrintStepsBar(current: Int, modifier: Modifier = Modifier) {
    val c = QiwiTheme.colors
    val labels = listOf(AppText.get("Baixando"), AppText.get("Preparando para a Q2"), AppText.get("Pronto para enviar"))
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            val done = i < current
            val active = i == current
            val color by androidx.compose.animation.animateColorAsState(
                when { done -> c.accent; active -> c.accentText; else -> c.outline },
                label = "step$i",
            )
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(QiwiShapes.pill).background(color))
                Spacer(Modifier.height(4.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active || done) c.textPrimary else c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
