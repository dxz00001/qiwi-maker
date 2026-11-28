package app.qiwi.q2.android.ui.devices

import app.qiwi.q2.model.AppText

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.model.CameraEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Vídeo da câmera sem piscar: o último quadro válido fica SEMPRE na tela (nada de troca animada
 * por quadro nem placeholder entre quadros). Em falha, um selo pequeno "reconectando…".
 */
@Composable
fun LiveCameraBox(
    vm: PrinterDetailViewModel,
    cam: CameraEndpoint,
    placeholder: @Composable (String) -> Unit,
    onOpenFullscreen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onFrame: (ImageBitmap) -> Unit = {},
) {
    val feed = remember(cam) { vm.cameraLive(cam) }
    val frame by feed.collectAsStateWithLifecycle(initialValue = CameraFrame.Loading)
    var shown by remember(cam) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(frame) {
        when (val f = frame) {
            is CameraFrame.Image -> { shown = f.bitmap; onFrame(f.bitmap) }
            is CameraFrame.Unavailable -> f.last?.let { if (shown == null) shown = it.bitmap }
            CameraFrame.Loading -> Unit
        }
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val img = shown
        if (img != null) {
            Image(
                img,
                contentDescription = AppText.get("Imagem da câmera {0}", cam.name),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(if (onOpenFullscreen != null) Modifier.clickable(onClick = onOpenFullscreen) else Modifier),
            )
            val f = frame
            if (f is CameraFrame.Unavailable) {
                Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Ponto estático (antes um spinner infinito que mantinha a tela redesenhando sem parar).
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(Color(0xFFFFB547)))
                    Spacer(Modifier.width(6.dp))
                    Text(f.reason, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
                }
            }
        } else {
            placeholder(
                when (val f = frame) {
                    is CameraFrame.Unavailable -> AppText.get("Câmera indisponível: {0}", f.reason)
                    else -> AppText.get("Conectando à câmera…")
                },
            )
        }
    }
}

/** Câmera em tela cheia (paisagem), zoom com pinça e "Salvar foto". */
@Composable
fun CameraFullscreen(vm: PrinterDetailViewModel, cam: CameraEndpoint, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    DisposableEffect(Unit) {
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (previous != null) activity.requestedOrientation = previous }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    var latest by remember { mutableStateOf<ImageBitmap?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            LiveCameraBox(
                vm = vm, cam = cam,
                placeholder = { Text(it, color = Color.White) },
                onOpenFullscreen = null,
                onFrame = { latest = it },
                modifier = Modifier.transformable(transform).graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                },
            )
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = AppText.get("Fechar tela cheia"), tint = Color.White)
            }
            Row(Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                saved?.let { Text(it, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 8.dp)) }
                TextButton(
                    onClick = {
                        val img = latest ?: return@TextButton
                        scope.launch {
                            saved = if (saveCameraPhoto(context, img.asAndroidBitmap())) AppText.get("Foto salva em Imagens") else AppText.get("Não deu para salvar")
                        }
                    },
                    enabled = latest != null,
                ) { Text(AppText.get("Salvar foto"), color = Color.White) }
            }
        }
    }
}

/** Salva uma cópia JPEG em Imagens/QIWI Maker (MediaStore; sem permissão no Android 10+). */
suspend fun saveCameraPhoto(context: Context, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "qiwi-maker-${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/QIWI Maker")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
        context.contentResolver.openOutputStream(uri)?.use { bitmap.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.JPEG, 92, it) } ?: false
    }.getOrDefault(false)
}
