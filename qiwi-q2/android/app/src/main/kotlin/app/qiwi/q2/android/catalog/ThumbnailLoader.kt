package app.qiwi.q2.android.catalog

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.android.ui.theme.QiwiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Miniaturas remotas: só https, até 8 MB, decodificadas reduzidas e guardadas num LRU por bytes. */
object ThumbnailLoader {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_DIM = 480
    private const val DISK_BYTES = 64L * 1024 * 1024
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = SharedImageRequests<Bitmap?>(scope)
    private val transfers = SharedImageRequests<ByteArray?>(scope)
    private val refusals = ImageRequestBackoff()
    private val pendingPrefetch = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val permits = Semaphore(4)
    private val prefetchPermits = Semaphore(2) // Reserve capacity for visible cards after a new search.

    /** Memória: 1/8 do heap do app (entre 16 e 64 MB), contada em bytes dos bitmaps. */
    private val cacheBytes: Int = (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L * 1024 * 1024, 64L * 1024 * 1024).toInt()

    /** Pasta do cache HTTP em disco (as miniaturas sobrevivem ao reinício do app). Definida em QiwiApp. */
    @Volatile
    var diskCacheDir: java.io.File? = null

    private val cache = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    @Volatile private var clientRef: OkHttpClient? = null
    private fun httpClient(): OkHttpClient = clientRef ?: synchronized(this) {
        clientRef ?: buildClient().also { clientRef = it }
    }
    private fun buildClient(): OkHttpClient {
        val dispatcher = okhttp3.Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 8 }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(SafeDownloader.publicDns())
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false) // nunca https → http
            .apply { diskCacheDir?.let { cache(okhttp3.Cache(java.io.File(it, "thumbs_http"), DISK_BYTES)) } }
            .addNetworkInterceptor(SafeDownloader.guardInterceptor()) // cada redirect é conferido (sem LAN/loopback)
            // Miniaturas são públicas: guarda em disco por 7 dias mesmo quando o CDN não manda Cache-Control útil.
            .addNetworkInterceptor { chain ->
                val r = chain.proceed(chain.request())
                if (r.isSuccessful && (r.header("Content-Type") ?: "").startsWith("image/")) {
                    r.newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=604800").build()
                } else r
            }
            .build()
    }

    /**
     * User-Agent de navegador (o do WebView do aparelho, definido em QiwiApp). Alguns CDNs recusam
     * pedidos sem ele. Nunca leva dados do usuário.
     */
    @Volatile
    var browserUserAgent: String = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** "Apagar todos os dados": esvazia o cache em memória. */
    suspend fun clear() {
        scope.coroutineContext.cancelChildren()
        requests.clearAndJoin()
        transfers.clearAndJoin()
        pendingPrefetch.clear()
        refusals.clear()
        synchronized(cache) { cache.evictAll() }
        withContext(Dispatchers.IO) {
            synchronized(this@ThumbnailLoader) {
                clientRef?.dispatcher?.cancelAll()
                clientRef?.cache?.close()
                clientRef = null
            }
        }
    }

    /** [referer] = origem do site (ex.: https://makerworld.com/) — alguns CDNs exigem; tenta 2 vezes. */
    suspend fun load(url: String, referer: String? = null, maxDim: Int = MAX_DIM): Bitmap? {
        if (!CatalogRules.isAllowedDownloadUrl(url)) return null
        val key = "$url#$maxDim"
        cachedAtLeast(url, maxDim)?.let { return it }
        if (refusals.blocked(CatalogImageUrls.sized(url, maxDim))) return null
        return requests.get(key) {
            cachedAtLeast(url, maxDim) ?: run {
                val first = fetch(url, referer, maxDim)
                val bmp = if (first != null || refusals.blocked(CatalogImageUrls.sized(url, maxDim))) first else {
                    kotlinx.coroutines.delay(500)
                    fetch(url, referer, maxDim, refresh = true)
                }
                if (bmp != null) synchronized(cache) { cache.put(key, bmp) }
                bmp
            }
        }
    }

    /** A deliberate tap can retry immediately after access or an image URL has been repaired. */
    internal fun allowRetry(url: String, maxDim: Int = MAX_DIM) {
        refusals.allowRetry(CatalogImageUrls.sized(url, maxDim))
    }

    /** Já está na memória? (a lista pinta na hora, sem placeholder, ao voltar para uma tela). */
    fun cached(url: String, maxDim: Int = MAX_DIM): Bitmap? {
        val identity = CatalogImageUrls.bitmapIdentity(url)
        return synchronized(cache) {
            cache.get("$url#$maxDim") ?: cache.snapshot().entries
                .filter { CatalogImageUrls.bitmapIdentity(it.key.substringBeforeLast('#')) == identity }
                .maxByOrNull { it.value.width * it.value.height }?.value
        }
    }

    private fun cachedAtLeast(url: String, maxDim: Int): Bitmap? {
        val identity = CatalogImageUrls.bitmapIdentity(url)
        return synchronized(cache) {
            cache.get("$url#$maxDim") ?: cache.snapshot().entries
                .filter { CatalogImageUrls.bitmapIdentity(it.key.substringBeforeLast('#')) == identity && maxOf(it.value.width, it.value.height) >= maxDim }
                .minByOrNull { it.key.substringAfterLast('#').toIntOrNull() ?: Int.MAX_VALUE }?.value
        }
    }

    /** Warm the first screen while the result is arriving; UI and warmup share the same request. */
    fun prefetch(urls: List<String>, referer: String? = null, maxDim: Int = MAX_DIM) {
        urls.distinct().take(12).forEach { url ->
            val key = "$url#$maxDim"
            val owner = Any()
            if (pendingPrefetch.size < 32 && cachedAtLeast(url, maxDim) == null && pendingPrefetch.putIfAbsent(key, owner) == null) scope.launch {
                try { prefetchPermits.withPermit { load(url, referer, maxDim) } }
                // A cancelled warmup from before clear() must not remove its replacement's key.
                finally { pendingPrefetch.remove(key, owner) }
            }
        }
    }

    private suspend fun fetch(url: String, referer: String?, maxDim: Int, refresh: Boolean = false): Bitmap? {
        // Resize on the known public CDN before transfer, not only after downloading the full
        // original. A feed can contain dozens of multi-megapixel photos. Keep full-size gallery
        // requests separate, and leave signed/unknown image services untouched.
        val transferUrl = CatalogImageUrls.sized(url, maxDim)
        if (refusals.blocked(transferUrl)) return null
        val bytes = transfers.get(transferUrl + if (refresh) "#fresh" else "") {
            withContext(Dispatchers.IO) { permits.withPermit {
                val started = android.os.SystemClock.elapsedRealtime()
                try {
                    val rb = Request.Builder().url(transferUrl).get().header("User-Agent", browserUserAgent)
                        .header("Accept", "image/webp,image/png,image/jpeg,image/gif;q=0.8")
                    if (refresh) rb.cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                    if (referer != null && CatalogRules.isAllowedDownloadUrl(referer)) rb.header("Referer", referer)
                    httpClient().newCall(rb.build()).readResponse { r ->
                        if (!r.isSuccessful) {
                            refusals.remember(transferUrl, r.code)
                            app.qiwi.q2.android.util.Perf.duration("image_failure", android.os.SystemClock.elapsedRealtime() - started, "host=${r.request.url.host} status=${r.code}")
                            return@readResponse null
                        }
                        val body = r.body ?: return@readResponse null
                        if (body.contentLength() > MAX_BYTES) return@readResponse null
                        body.byteStream().use { CameraSnapshotFetcher.readBounded(it, MAX_BYTES) }.also {
                            app.qiwi.q2.android.util.Perf.duration("image_transfer", android.os.SystemClock.elapsedRealtime() - started,
                                "via=${if (r.networkResponse == null) "disk" else "network"} bytes=${it.size}")
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    app.qiwi.q2.android.util.Perf.duration("image_failure", android.os.SystemClock.elapsedRealtime() - started,
                        "host=${CatalogRules.hostOf(transferUrl)} error=${e.javaClass.simpleName}")
                    null
                }
            } }
        } ?: return null
        return withContext(Dispatchers.Default) {
            try { CameraSnapshotFetcher.decodeSampled(bytes, maxDim) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { null } // Preserve the force-network retry for corrupt disk responses.
        }
    }

}

@Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
fun RemoteThumbnail(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    referer: String? = null,
    /** Lado maior da decodificação: o tamanho do cartão (480 px basta nos cartões; os Destaques pedem mais). */
    maxDim: Int = 480,
    contentScale: ContentScale = ContentScale.Crop,
    previewUrl: String? = null,
    onFailure: (() -> Unit)? = null,
    placeholder: @Composable () -> Unit = {},
) {
    androidx.compose.runtime.key(url, maxDim, referer) {
    var retry by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var failed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val latestOnFailure by rememberUpdatedState(onFailure)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && failed) { failed = false; retry++ }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val image by produceState<ImageBitmap?>(initialValue = (url?.let { ThumbnailLoader.cached(it, maxDim) }
        ?: previewUrl?.let { ThumbnailLoader.cached(it) })?.asImageBitmap(), url, maxDim, previewUrl, retry) {
        if (value == null) value = (url?.let { ThumbnailLoader.cached(it, maxDim) }
            ?: previewUrl?.let { ThumbnailLoader.cached(it) })?.asImageBitmap()
        val loaded = url?.let { u ->
            retryVisibleImage(
                load = {
                    try { ThumbnailLoader.load(u, referer, maxDim)?.asImageBitmap() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                },
                onMiss = { failed = true },
                onExhausted = { latestOnFailure?.invoke() },
            )
        }
        // A failed high-resolution request must not erase an already cached preview.
        if (loaded != null) value = loaded
        failed = url != null && loaded == null
    }
    Box(modifier.background(QiwiTheme.colors.surfaceRaised)) {
        val img = image
        if (img != null) {
            Image(bitmap = img, contentDescription = contentDescription, contentScale = contentScale, modifier = Modifier.fillMaxSize())
        } else {
            placeholder()
            if (failed) androidx.compose.material3.IconButton(
                onClick = { url?.let { ThumbnailLoader.allowRetry(it, maxDim) }; failed = false; retry++ },
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd),
            ) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Refresh,
                    contentDescription = app.qiwi.q2.model.AppText.get("Tentar de novo"))
            }
        }
    }
    }
}
