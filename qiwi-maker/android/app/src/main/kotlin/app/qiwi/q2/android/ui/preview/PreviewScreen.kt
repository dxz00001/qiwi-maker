package app.qiwi.q2.android.ui.preview

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.Canvas
import kotlinx.coroutines.delay
import app.qiwi.q2.android.ui.theme.KiwiGreen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.ui.components.ErrorState
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.LoadingState
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.domain.gcode.PathType
import app.qiwi.q2.domain.gcode.Toolpath
import kotlin.math.roundToInt

@Composable
fun PreviewScreen(path: String, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: PreviewViewModel = viewModel(key = "preview-$path", factory = vmFactory { PreviewViewModel(path, container.filesDir) })
    val state by vm.state.collectAsStateWithLifecycle()

    // Tela cheia escura (independe do tema), como num visualizador de fatiador.
    Box(Modifier.fillMaxSize().background(PREVIEW_BG)) {
        when (val s = state) {
            PreviewState.Loading -> LoadingState(message = AppText.get("Lendo o arquivo…"))
            is PreviewState.Failed -> ErrorState(s.message, onRetry = vm::load, modifier = Modifier.statusBarsPadding().padding(16.dp).padding(top = 56.dp))
            is PreviewState.Loaded -> ToolpathViewer(s.toolpath)
        }
        IconButton(
            onClick = onBack,
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0x99000000), contentColor = Color.White),
            modifier = Modifier.statusBarsPadding().padding(8.dp),
        ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Voltar")) }
        Text(
            AppText.get("Prévia"),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.statusBarsPadding().padding(top = 18.dp).align(Alignment.TopCenter),
        )
    }
}

private val PREVIEW_BG = Color(0xFF0B0C0B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolpathViewer(toolpath: Toolpath) {
    val dark = true
    val layers = toolpath.layers
    var layerIndex by rememberSaveable(toolpath) { mutableIntStateOf((layers.size - 1).coerceAtLeast(0)) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(false) }

    if (layers.isEmpty()) {
        ErrorState(AppText.get("O arquivo não tem camadas com extrusão para mostrar."), onRetry = null, modifier = Modifier.padding(16.dp).padding(top = 72.dp))
        return
    }
    val idx = layerIndex.coerceIn(0, layers.size - 1)
    val layer = layers[idx]

    LaunchedEffect(playing) {
        if (playing) {
            if (layerIndex >= layers.size - 1) layerIndex = 0
            while (playing && layerIndex < layers.size - 1) {
                delay(PreviewMath.PLAY_FRAME_MS)
                layerIndex += 1
            }
            playing = false
        }
    }

    val current: Map<PathType, List<Offset>> = remember(toolpath, idx) {
        val out = HashMap<PathType, ArrayList<Offset>>()
        val seg = layer.segments
        for (i in 0 until layer.segmentCount) {
            val list = out.getOrPut(PreviewMath.pathTypeOf(layer.types[i])) { ArrayList() }
            list += Offset(seg[4 * i], PreviewMath.BED_Y_MM - seg[4 * i + 1])
            list += Offset(seg[4 * i + 2], PreviewMath.BED_Y_MM - seg[4 * i + 3])
        }
        out
    }
    val previous: List<Offset> = remember(toolpath, idx) {
        val out = ArrayList<Offset>()
        for (li in PreviewMath.previousLayers(idx)) {
            val l = layers[li]
            val seg = l.segments
            for (i in 0 until l.segmentCount) {
                out += Offset(seg[4 * i], PreviewMath.BED_Y_MM - seg[4 * i + 1])
                out += Offset(seg[4 * i + 2], PreviewMath.BED_Y_MM - seg[4 * i + 3])
            }
        }
        out
    }
    val types = remember(toolpath, idx) { PreviewMath.typesIn(layer) }
    val prevColor = Color(PathColors.previousLayerArgb(dark))
    val bedColor = Color(PathColors.bedOutlineArgb(dark))

    Box(Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("toolpath_canvas")
                .semantics { contentDescription = AppText.get("Prévia da camada {0} de {1}, vista de cima", idx + 1, layers.size) }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        zoom = (zoom * zoomChange).coerceIn(PreviewMath.MIN_ZOOM, PreviewMath.MAX_ZOOM)
                        panX += pan.x
                        panY += pan.y
                    }
                },
        ) {
            val fit = PreviewMath.fit(size.width, size.height * 0.72f, paddingPx = 24f)
            // Centraliza a mesa na parte de cima (a base da tela tem o painel de controles).
            val t = PreviewMath.withUser(fit, zoom, panX, panY, size.width, size.height * 0.72f)
            val s = t.scale
            withTransform({
                translate(left = t.offsetX, top = t.offsetY + size.height * 0.04f)
                scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
            }) {
                drawRect(color = bedColor, topLeft = Offset.Zero, size = Size(PreviewMath.BED_X_MM, PreviewMath.BED_Y_MM), style = Stroke(width = 1.5f / s))
                if (previous.isNotEmpty()) drawPoints(previous, PointMode.Lines, prevColor, strokeWidth = 1.5f / s, cap = StrokeCap.Round)
                current.forEach { (type, pts) ->
                    drawPoints(pts, PointMode.Lines, Color(PathColors.argb(type, dark)), strokeWidth = 2.5f / s, cap = StrokeCap.Round)
                }
            }
        }

        // Botões flutuantes
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FloatingRound(Icons.Rounded.Refresh, AppText.get("Ajustar à tela")) { zoom = 1f; panX = 0f; panY = 0f }
            FloatingRound(Icons.Rounded.KeyboardArrowUp, AppText.get("Próxima camada")) { playing = false; layerIndex = (idx + 1).coerceAtMost(layers.size - 1) }
            FloatingRound(Icons.Rounded.KeyboardArrowDown, AppText.get("Camada anterior")) { playing = false; layerIndex = (idx - 1).coerceAtLeast(0) }
            FloatingRound(if (playing) QiwiIcons.Pause else QiwiIcons.Play, if (playing) AppText.get("Pausar animação") else AppText.get("Animar camadas")) {
                playing = !playing
            }
        }

        // Painel inferior
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xE6141615))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (toolpath.decimated) {
                Text(
                    AppText.get("Arquivo grande: a prévia foi simplificada. O arquivo enviado não muda."),
                    color = Color(0xFFFFB547),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    AppText.get("Camada {0} de {1}", idx + 1, layers.size),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text("Z ${Formatters.mm(layer.z)}", color = Color(0xFFA9B0AA), style = MaterialTheme.typography.titleMedium)
            }
            Slider(
                value = idx.toFloat(),
                onValueChange = { playing = false; layerIndex = it.roundToInt().coerceIn(0, layers.size - 1) },
                valueRange = 0f..(layers.size - 1).coerceAtLeast(1).toFloat(),
                colors = SliderDefaults.colors(thumbColor = KiwiGreen, activeTrackColor = KiwiGreen, inactiveTrackColor = Color(0xFF3A3F43)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("layer_slider"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                types.forEach { type -> LegendItem(Color(PathColors.argb(type, dark)), type.label) }
                if (previous.isNotEmpty()) LegendItem(prevColor, AppText.get("Camadas anteriores"))
            }
        }
    }
}

@Composable
private fun FloatingRound(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0xCC1F2224), contentColor = Color.White),
        modifier = Modifier.size(52.dp),
    ) { Icon(icon, contentDescription = description) }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF1F2224)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(10.dp).background(color, RoundedCornerShape(50)))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}
