package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import app.qiwi.q2.model.ModelSourceType
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.library.label
import app.qiwi.q2.android.ui.components.PlaceholderArt
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.KiwiGreen
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.ModelFormat
import kotlinx.coroutines.CancellationException

fun placeholderIcon(m: LibraryModel): ImageVector = when {
    m.isDemo -> app.qiwi.q2.android.ui.components.DomainIcons.Cube
    m.isLinkOnly -> Icons.Rounded.Link
    m.format == ModelFormat.GCODE -> app.qiwi.q2.android.ui.components.DomainIcons.Layers
    else -> app.qiwi.q2.android.ui.components.DomainIcons.Cube
}

fun placeholderLabel(m: LibraryModel): String = when {
    m.isDemo -> AppText.get("Demonstração")
    m.isLinkOnly -> AppText.get("Só link · {0}", m.source.label)
    else -> m.format.label()
}

/**
 * Miniatura do modelo: imagem do 3MF ou render do STL (cor-base = filamento ou kiwi);
 * enquanto carrega ou sem geometria, arte de substituição (nunca caixa vazia).
 */
@Composable
// Both producers explicitly assign value; Compose lint misses the link producer inside key/if.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
fun ModelThumb(model: LibraryModel, modifier: Modifier = Modifier, baseColor: Long? = null, showLabel: Boolean = true) {
    if (model.isLinkOnly && model.canonicalUrl != null) {
        val source = app.qiwi.q2.android.catalog.CatalogSource.entries.firstOrNull { it.modelSource == model.source }
        if (source != null) {
            val feeds = LocalAppContainer.current.catalogFeeds
            androidx.compose.runtime.key(model.id, model.canonicalUrl) {
                val url by produceState<String?>(initialValue = feeds.cachedImage(model.canonicalUrl), model.canonicalUrl) {
                    value = try {
                        feeds.imageFor(app.qiwi.q2.android.catalog.feed.CatalogItem(source, model.externalId ?: model.id, model.title, model.canonicalUrl))
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                }
                app.qiwi.q2.android.catalog.RemoteThumbnail(url, AppText.get("Miniatura de {0}", model.title), modifier.fillMaxSize(),
                    referer = app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(source) + "/",
                    placeholder = { SourcePlaceholder(model.source, model.id) })
            }
            return
        }
    }
    val repo = LocalAppContainer.current.thumbnails
    val bg = QiwiTheme.colors.surfaceRaised.toArgb()
    val base = baseColor?.toInt() ?: KiwiGreen.toArgb()
    androidx.compose.runtime.key(model.id, model.sha256, model.localPath, bg, base) {
    val image by produceState<ImageBitmap?>(initialValue = repo.cachedModel(model.sha256, model.format, bg, base)?.asImageBitmap(), model.id, model.sha256, model.localPath, bg, base) {
        value = try {
            repo.modelThumbnail(model.localPath, model.sha256, model.format, bg, base)?.asImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }
    // Crossfade suave da arte de substituição para a miniatura real.
    Crossfade(targetState = image, modifier = modifier.fillMaxSize(), label = "thumb") { img ->
        if (img != null) {
            Image(img, contentDescription = AppText.get("Miniatura de {0}", model.title), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (model.isLinkOnly) {
            SourcePlaceholder(model.source, model.id)
        } else {
            PlaceholderArt(
                key = model.source.name + model.format.name + model.id.take(4),
                icon = placeholderIcon(model),
                label = if (showLabel) placeholderLabel(model) else null,
            )
        }
    }
    }
}

/** Cor da fonte (MakerWorld, Printables…) ou null para origem genérica/local. */
fun ModelSourceType.brandColorOrNull(): androidx.compose.ui.graphics.Color? =
    app.qiwi.q2.android.catalog.CatalogSource.entries.firstOrNull { it.modelSource == this }?.brandColor()

/**
 * Placeholder elegante de um link sem arquivo: gradiente na cor da fonte, inicial grande e o nome da fonte
 * (no lugar do ícone de compartilhar). Sem logos de terceiros.
 */
@Composable
fun SourcePlaceholder(source: ModelSourceType, key: String, modifier: Modifier = Modifier) {
    val brand = source.brandColorOrNull() ?: androidx.compose.ui.graphics.Color.hsl(app.qiwi.q2.android.ui.components.DesignMath.hueOf(key), 0.35f, 0.4f)
    val dark = QiwiTheme.colors.isDark
    val top = androidx.compose.ui.graphics.lerp(brand, androidx.compose.ui.graphics.Color.Black, if (dark) 0.62f else 0.1f)
    val bottom = androidx.compose.ui.graphics.lerp(brand, androidx.compose.ui.graphics.Color.Black, if (dark) 0.85f else 0.35f)
    androidx.compose.foundation.layout.Box(
        modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(top, bottom))),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                source.label.take(1).uppercase(),
                style = MaterialTheme.typography.displaySmall,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f),
            )
            Text(
                source.label,
                style = MaterialTheme.typography.labelMedium,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.75f),
                maxLines = 1,
            )
        }
    }
}
