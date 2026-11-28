package app.qiwi.q2.android.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.domain.files.ModelThumbnail
import app.qiwi.q2.model.ModelFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Imagens por placa embutidas no 3MF (Metadata/plate_N.png) — leitura limitada, sem XML. */
object ThreeMfImages {
    private val PLATE = Regex("^metadata/plate_(\\d{1,3})\\.png$")

    fun plateImages(input: InputStream, maxImages: Int = 12, maxBytesEach: Int = 4 * 1024 * 1024, maxEntries: Int = 5_000): Map<Int, ByteArray> {
        val out = sortedMapOf<Int, ByteArray>()
        ZipInputStream(input).use { zip ->
            var n = 0
            while (out.size < maxImages) {
                val e = zip.nextEntry ?: break
                if (++n > maxEntries) break
                val m = PLATE.matchEntire(e.name.lowercase()) ?: continue
                val id = m.groupValues[1].toInt()
                val buf = ByteArray(32 * 1024)
                val bytes = ByteArrayOutputStream()
                var total = 0
                var tooBig = false
                while (true) {
                    val r = zip.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > maxBytesEach) { tooBig = true; break }
                    bytes.write(buf, 0, r)
                }
                val b = bytes.toByteArray()
                if (!tooBig && isPng(b)) out[id] = b
            }
        }
        return out
    }

    fun isPng(b: ByteArray): Boolean =
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    /** Chave de cache estável: 3MF independe do tema; STL depende do fundo e da cor-base. */
    fun cacheKey(sha256: String, format: ModelFormat, background: Int, base: Int): String? = when (format) {
        ModelFormat.THREE_MF -> "${sha256.take(32)}_3mf"
        ModelFormat.STL -> "${sha256.take(32)}_stl_${Integer.toHexString(background)}_${Integer.toHexString(base)}"
        else -> null
    }
}

/**
 * Miniaturas dos modelos: 3MF usa a imagem embutida; STL é renderizado (vista 3/4 sombreada).
 * Cache em memória (LRU por bytes) + disco em filesDir/thumbs/<chave>.png; gerado em IO,
 * no máximo 2 ao mesmo tempo, com limite de tamanho do arquivo de origem.
 */
class ThumbnailRepository(filesDir: File) {
    private val dir = File(filesDir, "thumbs")
    private val semaphore = Semaphore(2)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val requests = app.qiwi.q2.android.catalog.SharedImageRequests<Bitmap?>(scope)
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cachedModel(sha256: String?, format: ModelFormat, background: Int, base: Int): Bitmap? {
        val key = sha256?.let { ThreeMfImages.cacheKey(it, format, background, base) } ?: return null
        return synchronized(memory) { memory.get(key) }
    }

    suspend fun modelThumbnail(path: String?, sha256: String?, format: ModelFormat, background: Int, base: Int): Bitmap? {
        if (path == null || sha256 == null) return null
        val key = ThreeMfImages.cacheKey(sha256, format, background, base) ?: return null
        return cached(key) {
            val src = File(path)
            if (!src.isFile || src.length() > MAX_SOURCE_BYTES) return@cached null
            when (format) {
                ModelFormat.THREE_MF -> src.inputStream().buffered().use { ModelThumbnail.extract3mfThumbnail(it) }
                    ?.let { CameraSnapshotFetcher.decodeSampled(it, SIZE) }
                ModelFormat.STL -> {
                    val img = src.inputStream().buffered(256 * 1024).use {
                        ModelThumbnail.renderStl(it, src.length(), SIZE, SIZE, ModelThumbnail.Palette(background, base))
                    }
                    Bitmap.createBitmap(img.argb, img.width, img.height, Bitmap.Config.ARGB_8888)
                }
                else -> null
            }
        }
    }

    /** Imagens das placas do 3MF (para o pager do detalhe). */
    suspend fun plateThumbnails(path: String?, sha256: String?): List<Pair<Int, Bitmap>> {
        if (path == null || sha256 == null) return emptyList()
        val src = File(path)
        if (!src.isFile || src.length() > MAX_SOURCE_BYTES) return emptyList()
        val images = withContext(Dispatchers.IO) {
            try {
                semaphore.withPermit { src.inputStream().buffered().use { ThreeMfImages.plateImages(it) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyMap()
            }
        }
        return images.mapNotNull { (id, bytes) ->
            cached("${sha256.take(32)}_plate$id") { CameraSnapshotFetcher.decodeSampled(bytes, SIZE) }?.let { id to it }
        }
    }

    private suspend fun cached(key: String, make: suspend () -> Bitmap?): Bitmap? = requests.get(key) { cachedInternal(key, make) }

    private suspend fun cachedInternal(key: String, make: suspend () -> Bitmap?): Bitmap? {
        synchronized(memory) { memory.get(key) }?.let { return it }
        if (key in failed) return null
        val bmp = withContext(Dispatchers.IO) {
            val file = File(dir, "$key.png")
            try {
                if (file.isFile) {
                    BitmapFactory.decodeFile(file.absolutePath)?.let { return@withContext it }
                }
                semaphore.withPermit {
                    val made = make() ?: return@withPermit null
                    dir.mkdirs()
                    val tmp = File(dir, "$key.tmp")
                    tmp.outputStream().use { made.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    if (!tmp.renameTo(file)) tmp.delete()
                    made
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // OOM, arquivo corrompido etc.: placeholder elegante na UI, sem tentar de novo nesta sessão.
                null
            }
        }
        if (bmp == null) failed += key else synchronized(memory) { memory.put(key, bmp) }
        return bmp
    }

    fun clear() {
        requests.clear()
        synchronized(memory) { memory.evictAll() }
        failed.clear()
        dir.deleteRecursively()
    }

    companion object {
        const val SIZE = 512
        const val MAX_SOURCE_BYTES = 150L * 1024 * 1024
    }
}
