package app.qiwi.q2.android.ui.components

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.di.AppContainer
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cálculos puros da foto de perfil (testados na JVM): recorte quadrado central (center-crop),
 * amostragem na decodificação e orientação EXIF.
 */
object AvatarMath {
    const val MAX_SIDE = 512

    /** Quadrado central de uma imagem [w]×[h]: (left, top, lado). */
    data class Square(val left: Int, val top: Int, val side: Int)

    fun centerSquare(w: Int, h: Int): Square {
        require(w > 0 && h > 0) { AppText.get("dimensões inválidas") }
        val side = minOf(w, h)
        return Square((w - side) / 2, (h - side) / 2, side)
    }

    /**
     * Maior potência de 2 que ainda deixa o lado menor ≥ [target] (economiza memória ao decodificar
     * fotos de 12–50 MP). Sempre ≥ 1.
     */
    fun sampleSize(w: Int, h: Int, target: Int = MAX_SIDE): Int {
        if (w <= 0 || h <= 0 || target <= 0) return 1
        var s = 1
        while (minOf(w, h) / (s * 2) >= target) s *= 2
        return s
    }

    /** Lado final: nunca amplia; no máximo [max]. */
    fun outputSide(side: Int, max: Int = MAX_SIDE): Int = side.coerceAtMost(max).coerceAtLeast(1)

    /** Orientação EXIF (1..8) → rotação em graus (espelhamentos são tratados como a rotação equivalente). */
    fun exifRotation(orientation: Int): Int = when (orientation) {
        3, 4 -> 180
        5, 6 -> 90
        7, 8 -> 270
        else -> 0
    }
}

/** Arquivo e gravação da foto do perfil (Photo Picker → recorte circular → 512 px). */
object ProfilePhotoStore {
    fun file(filesDir: File) = File(filesDir, "profile/avatar.jpg")

    /** Lê, gira pelo EXIF, recorta o quadrado central, reduz a 512 px e grava em JPEG. */
    fun save(container: AppContainer, uri: android.net.Uri): File? = try {
        val bytes = container.contentResolverBytes(uri, 20 * 1024 * 1024) ?: throw java.io.IOException(AppText.get("foto grande demais"))
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = AvatarMath.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: throw java.io.IOException(AppText.get("imagem inválida"))
        val rotation = runCatching {
            AvatarMath.exifRotation(
                androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                    .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL),
            )
        }.getOrDefault(0)
        val sq = AvatarMath.centerSquare(decoded.width, decoded.height)
        val out = AvatarMath.outputSide(sq.side)
        val matrix = android.graphics.Matrix().apply {
            val scale = out.toFloat() / sq.side
            postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val cropped = android.graphics.Bitmap.createBitmap(decoded, sq.left, sq.top, sq.side, sq.side, matrix, true)
        val dest = file(container.filesDir)
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "avatar.tmp")
        tmp.outputStream().use { cropped.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
        dest
    } catch (e: Throwable) {
        null
    }

    fun delete(filesDir: File) {
        runCatching { file(filesDir).delete() }
    }
}

/**
 * Avatar do perfil: FOTO quando houver (Eu › tocar no avatar); iniciais só como reserva.
 * Usado em Explorar, Eu e onde mais houver avatar do usuário.
 */
@Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
fun ProfileAvatar(name: String, size: Dp, modifier: Modifier = Modifier, ring: Boolean = false) {
    val container = LocalAppContainer.current
    val s by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val path = s?.profilePhotoPath
    val stamp = s?.profilePhotoStamp ?: 0L
    // Foto salva por versões antigas (antes do caminho ir para as configurações): adota uma vez.
    androidx.compose.runtime.LaunchedEffect(s != null, path, stamp) {
        val legacy = ProfilePhotoStore.file(container.filesDir)
        if (s != null && path == null && stamp == 0L && withContext(Dispatchers.IO) { legacy.isFile }) {
            container.settings.setProfilePhoto(legacy.absolutePath, legacy.lastModified().coerceAtLeast(1L))
        }
    }
    val photo by produceState<ImageBitmap?>(initialValue = null, path, stamp) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            try {
                val f = File(path)
                if (f.isFile) android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
        }
    }
    val c = QiwiTheme.colors
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(c.surfaceRaised)
            .then(if (ring) Modifier.border(2.dp, c.accent, CircleShape) else Modifier.border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        val img = photo
        if (img != null) Image(img, contentDescription = AppText.get("Foto do perfil"), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else InitialsAvatar(name, size = size)
    }
}
