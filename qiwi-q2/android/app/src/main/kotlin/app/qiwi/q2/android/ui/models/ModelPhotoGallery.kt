package app.qiwi.q2.android.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.qiwi.q2.android.catalog.CatalogImageUrls
import app.qiwi.q2.android.catalog.ThumbnailLoader
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.model.AppText
import kotlinx.coroutines.launch

/** Fit rather than crop. Paging order and selected photo are shared by the inline and full-screen views. */
@Composable
fun ModelPhotoGallery(images: List<String>, referer: String, modifier: Modifier = Modifier, previewUrl: String? = null, previewMaxDim: Int = 1200) {
    val photos = remember(images) { images.distinctBy(CatalogImageUrls::identity) }
    if (photos.isEmpty()) return
    val pager = rememberPagerState { photos.size }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(photos, pager.currentPage, previewMaxDim) {
        if (pager.currentPage >= photos.size) pager.scrollToPage(photos.lastIndex)
        ThumbnailLoader.prefetch(photos.drop((pager.currentPage - 1).coerceAtLeast(0)).take(3).map { CatalogImageUrls.sized(it, previewMaxDim) }, referer, maxDim = previewMaxDim)
    }
    Box(modifier.testTag("model_gallery")) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { CatalogImageUrls.identity(photos[it]) }) { index ->
            RemoteThumbnail(CatalogImageUrls.sized(photos[index], previewMaxDim),
                AppText.get("Imagem {0} de {1}", index + 1, photos.size),
                Modifier.fillMaxSize().testTag("model_photo_$index").clickable { expanded = true }, referer, previewMaxDim, ContentScale.Fit,
                previewUrl = if (index == 0) previewUrl else null)
        }
        Row(Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = .65f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White, modifier = Modifier.padding(8.dp))
            IconButton(onClick = { expanded = true }, Modifier.testTag("expand_model_photo")) {
                Icon(Icons.Rounded.Fullscreen, AppText.get("Imagem {0} de {1}", pager.currentPage + 1, photos.size), tint = Color.White)
            }
        }
    }
    if (expanded) Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val full = rememberPagerState(initialPage = pager.currentPage) { photos.size }
        var zoom by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(photos) { if (full.currentPage >= photos.size) full.scrollToPage(photos.lastIndex) }
        LaunchedEffect(full.currentPage, photos) { zoom = 1f; pager.scrollToPage(full.currentPage.coerceIn(photos.indices)) }
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("model_photo_viewer")) {
            HorizontalPager(full, Modifier.fillMaxSize().safeDrawingPadding().testTag("model_photo_pager"),
                userScrollEnabled = zoom <= 1f, key = { CatalogImageUrls.identity(photos[it]) }) { index ->
                var scale by remember(index) { mutableFloatStateOf(1f) }
                var offset by remember(index) { mutableStateOf(Offset.Zero) }
                LaunchedEffect(full.currentPage) { scale = 1f; offset = Offset.Zero }
                BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val width = with(density) { maxWidth.toPx() }
                    val height = with(density) { maxHeight.toPx() }
                    Box(Modifier.fillMaxSize()
                        .pointerInput(index) { detectTapGestures(onDoubleTap = {
                            scale = if (scale > 1f) 1f else 2.5f; offset = Offset.Zero; zoom = scale
                        }) }
                        .pointerInput(index) {
                            // At 1x, a one-finger swipe belongs to the pager. Pinch or a zoomed image owns the gesture.
                            awaitEachPhotoGesture(width, height, { scale }, { offset }) { z, p -> scale = z; offset = p; zoom = z }
                        }
                    ) {
                        RemoteThumbnail(CatalogImageUrls.sized(photos[index], 2048), AppText.get("Imagem {0} de {1}", index + 1, photos.size),
                            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                            referer, 2048, ContentScale.Fit, previewUrl = CatalogImageUrls.sized(photos[index], previewMaxDim))
                    }
                }
            }
            IconButton(onClick = { expanded = false }, Modifier.align(Alignment.TopEnd).safeDrawingPadding().testTag("close_model_photo")) {
                Icon(Icons.Rounded.Close, AppText.get("Fechar tela cheia"), tint = Color.White)
            }
            Row(Modifier.align(Alignment.BottomCenter).safeDrawingPadding(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { val target = (full.currentPage - 1).coerceIn(photos.indices); scope.launch { full.animateScrollToPage(target) } }, enabled = full.currentPage > 0,
                    modifier = Modifier.testTag("previous_model_photo")) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, AppText.get("Voltar"), tint = Color.White) }
                Text("${full.currentPage + 1} / ${photos.size}", color = Color.White)
                IconButton(onClick = { val target = (full.currentPage + 1).coerceIn(photos.indices); scope.launch { full.animateScrollToPage(target) } }, enabled = full.currentPage < photos.lastIndex,
                    modifier = Modifier.testTag("next_model_photo")) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, AppText.get("Próximo"), tint = Color.White) }
            }
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.awaitEachPhotoGesture(
    width: Float, height: Float, scale: () -> Float, offset: () -> Offset, update: (Float, Offset) -> Unit,
) {
    // detectTransformGestures consumes one-finger drags, so install it only after a pinch has begun.
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var transforming = false
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } >= 2 || scale() > 1f) transforming = true
            if (transforming) {
                val z = (scale() * event.calculateZoom()).coerceIn(1f, 4f)
                val pan = offset() + event.calculatePan()
                update(z, if (z <= 1f) Offset.Zero else Offset(pan.x.coerceIn(-width * (z - 1f) / 2, width * (z - 1f) / 2), pan.y.coerceIn(-height * (z - 1f) / 2, height * (z - 1f) / 2)))
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}
