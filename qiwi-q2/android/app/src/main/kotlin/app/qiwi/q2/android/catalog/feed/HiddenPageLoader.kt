package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.NavDecision
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/** Arquivo/navegação capturados enquanto um download está "armado" (após o toque do usuário). */
sealed class Capture {
    data class File(val url: String, val userAgent: String?, val contentDisposition: String?, val mime: String?, val pageUrl: String?) : Capture()
    data class SlicerFile(val url: String, val pageUrl: String?) : Capture()
    data class Login(val url: String) : Capture()
}

/** Scripts de extração (assets/catalog: extract.js e download.js), lidos uma vez. */
class CatalogScripts(private val context: Context) {
    val extract: String by lazy { read("catalog/extract.js") }
    val download: String by lazy { read("catalog/download.js") }
    /** Auxiliar de cookies (consent.js), o mesmo no WebView oculto e no visível. */
    val consent: String by lazy { read("catalog/consent.js") }
    /** "Aceitar cookies sozinho" (Configurações › Sites); atualizado pelo AppContainer. */
    @Volatile var consentAuto: Boolean = true
    /** "Capturar mapa de download" (só estrutura da página; ver [DownloadMap]). */
    val captureMap: String by lazy { read("catalog/capture-map.js") }
    private val sites = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Script de estratégia de um site (assets/catalog/sites/<nome>.js), ou null se não existir. */
    fun site(name: String): String? = sites[name] ?: runCatching { read("catalog/sites/$name.js") }.getOrNull()?.also { sites[name] = it }
    private fun read(path: String) = context.assets.open(path).bufferedReader().use { it.readText() }
}

/**
 * Regras do que o WebView OCULTO nem precisa baixar (só lemos URLs do DOM/JSON): vídeo/áudio, fontes e
 * rastreadores/anúncios conhecidos. Puro e testado. Nunca bloqueia o que a verificação anti-robô usa
 * (recaptcha, hcaptcha, challenges.cloudflare.com).
 */
object HiddenBlockRules {
    private val MEDIA_EXT = setOf("mp4", "webm", "m4v", "mov", "m3u8", "mpd", "mp3", "ogg", "wav", "aac", "flac", "woff", "woff2", "ttf", "otf", "eot")

    /** Sufixos de host de analytics/anúncios/rastreadores (lista curta, só o que pesa nas páginas dos catálogos). */
    private val TRACKER_SUFFIXES = listOf(
        "google-analytics.com", "analytics.google.com", "googletagmanager.com", "googletagservices.com", "doubleclick.net",
        "googlesyndication.com", "googleadservices.com", "adservice.google.com", "connect.facebook.net", "facebook.net",
        "hotjar.com", "hotjar.io", "clarity.ms", "bat.bing.com", "sentry.io", "segment.io", "segment.com", "mixpanel.com",
        "amplitude.com", "fullstory.com", "nr-data.net", "newrelic.com", "analytics.tiktok.com", "snap.licdn.com",
        "ads-twitter.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "cloudflareinsights.com",
        "optimizely.com", "intercom.io", "crisp.chat", "hs-analytics.net", "hubspot.com", "adnxs.com", "scorecardresearch.com",
    )
    private val NEVER_BLOCK = listOf("recaptcha", "gstatic.com/recaptcha", "hcaptcha.com", "challenges.cloudflare.com", "cdn-cgi/challenge-platform",
        // Avisos de cookies (CMP) e Turnstile: garantia explícita de que nenhuma regra de bloqueio os atinge (nenhum estava na lista; testado).
        "cookiebot.com", "onetrust.com", "cookielaw.org", "usercentrics.eu", "didomi.io", "consensu.org", "cookieyes.com", "turnstile",
    )

    fun shouldBlock(url: String): Boolean {
        val lower = url.lowercase()
        if (NEVER_BLOCK.any { lower.contains(it) }) return false
        val host = CatalogRules.hostOf(url)?.lowercase() ?: return false
        if (TRACKER_SUFFIXES.any { host == it || host.endsWith(".$it") }) return true
        val path = lower.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "")
        return ext in MEDIA_EXT
    }
}

/** Estado da página principal carregada por uma sessão (para extrair cedo, sem esperar o onPageFinished). */
data class PageState(val finished: Boolean, val httpStatus: Int?, val error: String?)

/**
 * Até [maxSlots] WebViews ocultos (fora da tela, nunca anexados à janela) para carregar fontes em
 * PARALELO, com o MESMO CookieManager do navegador embutido (sessões logadas compartilhadas) e as mesmas
 * regras: só https, nada de LAN/loopback, Safe Browsing, sem acesso a arquivos, sem JavascriptInterface.
 * Não carrega imagens (só lemos URLs), nem vídeo/fontes/rastreadores. No máximo 1 carregamento a cada
 * 1,5 s por fonte; tempo limite de 15 s por página. Cada fonte prefere "seu" WebView (continua rolando a
 * página 2+ sem recarregar). Instâncias paradas são liberadas depois de [IDLE_RELEASE_MS].
 */
class HiddenPageLoader(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    maxSlots: Int = defaultSlots(context),
) {
    private val appContext = context.applicationContext
    private val lastLoadAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val main = Handler(Looper.getMainLooper())

    /** Um WebView e tudo o que é dele (carregamento atual, capturas, página lógica). */
    internal inner class Slot(val id: Int) {
        val mutex = Mutex()
        var webView: WebView? = null
        var pageDone: CompletableDeferred<Int?>? = null
        var finishedFlag = false
        var mainFrameStatus: Int? = null
        var mainFrameError: String? = null
        var captures: Channel<Capture>? = null
        var currentKey: String? = null
        var scrolls: Int = 0
        var lastSource: CatalogSource? = null
        val idleRelease = Runnable { destroyNow(this) }
    }

    private val slots = List(maxSlots.coerceIn(1, 3)) { Slot(it) }

    /** Quantidade de WebViews já criados (diagnóstico). */
    val liveWebViews: Int get() = slots.count { it.webView != null }

    class Session internal constructor(private val loader: HiddenPageLoader, private val slot: Slot, val source: CatalogSource) {
        val currentUrl: String? get() = slot.webView?.url
        val currentKey: String? get() = slot.currentKey
        val scrolls: Int get() = slot.scrolls
        val state: PageState get() = PageState(slot.finishedFlag, slot.mainFrameStatus, slot.mainFrameError)

        /** Abre e ESPERA o fim do carregamento (+ assentamento curto). Usado por detalhe e download. */
        suspend fun open(url: String, key: String = url, timeoutMs: Long = PAGE_TIMEOUT_MS): LoadOutcome = loader.open(slot, source, url, key, timeoutMs, wait = true)

        /** Só dispara o carregamento (respeitando 1 carga/1,5 s); o chamador consulta [state] e extrai cedo. */
        suspend fun startOpen(url: String, key: String = url): LoadOutcome = loader.open(slot, source, url, key, PAGE_TIMEOUT_MS, wait = false)

        suspend fun eval(script: String, timeoutMs: Long = EVAL_TIMEOUT_MS): String? = loader.eval(slot, script, timeoutMs)

        /** Rola até o fim da página uma vez (o chamador espera o crescimento da lista). */
        suspend fun scrollToEnd() = loader.scrollToEnd(slot)

        /** Rola um passo (fração da altura da tela) para disparar o carregamento preguiçoso das imagens. */
        suspend fun scrollStep(step: Int) {
            eval("window.scrollTo(0, Math.round(window.innerHeight * 0.9 * $step)); true")
        }

        suspend fun scrollTop() {
            eval("window.scrollTo(0, 0); true")
        }

        /** Liga a captura de downloads; devolve o canal de eventos. */
        fun armDownloads(): Channel<Capture> = loader.arm(slot)
        fun disarm() = loader.disarm(slot)
    }

    data class LoadOutcome(val finished: Boolean, val finalUrl: String?, val httpStatus: Int?, val error: String?)

    private fun pick(source: CatalogSource): Slot {
        slots.firstOrNull { it.lastSource == source && !it.mutex.isLocked }?.let { return it }
        slots.firstOrNull { it.lastSource == source }?.let { return it }
        slots.firstOrNull { !it.mutex.isLocked && it.lastSource == null }?.let { return it }
        slots.firstOrNull { !it.mutex.isLocked }?.let { return it }
        return slots[source.ordinal % slots.size]
    }

    suspend fun <T> session(source: CatalogSource, block: suspend Session.() -> T): T {
        val slot = pick(source)
        return slot.mutex.withLock {
            withContext(Dispatchers.Main) {
                main.removeCallbacks(slot.idleRelease)
                if (slot.lastSource != source) {
                    // Outra fonte usou este WebView por último: a "página lógica" não é mais a nossa.
                    slot.currentKey = null
                    slot.scrolls = 0
                }
                slot.lastSource = source
                // Chromium reduz carga/timers de WebView pausado: garantimos "ativo" enquanto há carga.
                ensureWebView(slot).also { it.onResume(); it.resumeTimers() }
                try {
                    Session(this@HiddenPageLoader, slot, source).block()
                } finally {
                    disarm(slot)
                    slot.webView?.onPause()
                    main.postDelayed(slot.idleRelease, IDLE_RELEASE_MS)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(slot: Slot): WebView {
        slot.webView?.let { return it }
        val wv = WebView(appContext)
        app.qiwi.q2.android.catalog.BrowserCookies.onWebViewCreated(wv)
        app.qiwi.q2.android.catalog.WebAppearance.apply(wv)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        wv.settings.safeBrowsingEnabled = true
        wv.settings.javaScriptCanOpenWindowsAutomatically = false
        wv.settings.setSupportMultipleWindows(false)
        wv.settings.mediaPlaybackRequiresUserGesture = true
        // Só lemos URLs do DOM/JSON (data-src, srcset, JSON embutido): sem baixar nenhuma imagem.
        wv.settings.loadsImagesAutomatically = false
        wv.settings.blockNetworkImage = true
        wv.settings.cacheMode = WebSettings.LOAD_DEFAULT // cache HTTP do WebView ligado
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        // Tamanho de um celular para o layout acontecer (lazy-load) sem anexar à janela.
        wv.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY))
        wv.layout(0, 0, WIDTH_PX, HEIGHT_PX)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return when (val d = CatalogRules.decide(url)) {
                    NavDecision.Allow -> {
                        if (request.isForMainFrame && slot.captures != null && CatalogSites.isLoginUrl(url)) {
                            slot.captures?.trySend(Capture.Login(url))
                        }
                        false
                    }
                    NavDecision.GoogleLogin -> { slot.captures?.trySend(Capture.Login(url)); true }
                    is NavDecision.Redirect -> { view?.loadUrl(d.url); true }
                    // "Abrir no fatiador" só vale enquanto o download está armado (o usuário tocou Imprimir).
                    is NavDecision.SlicerDownload -> { slot.captures?.trySend(Capture.SlicerFile(d.fileUrl, view?.url)); true }
                    is NavDecision.Block -> true
                }
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (!CatalogRules.isWebRequestAllowed(url)) return emptyResponse(403, "Forbidden")
                // Vídeo, fontes e rastreadores nunca mudam o que extraímos: não baixa (a verificação anti-robô continua livre).
                if (!request.isForMainFrame && HiddenBlockRules.shouldBlock(url)) return emptyResponse(204, "No Content")
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (slot.captures != null && CatalogSites.isLoginUrl(url)) slot.captures?.trySend(Capture.Login(url.orEmpty()))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                slot.finishedFlag = true
                slot.pageDone?.complete(slot.mainFrameStatus)
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                if (request?.isForMainFrame == true) {
                    slot.mainFrameStatus = errorResponse?.statusCode
                    val code = errorResponse?.statusCode
                    if ((code == 401 || code == 403) && slot.captures != null) slot.captures?.trySend(Capture.Login(request.url.toString()))
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    slot.mainFrameError = error?.description?.toString() ?: AppText.get("erro de rede")
                    slot.finishedFlag = true
                    slot.pageDone?.complete(null)
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                slot.pageDone?.complete(null)
                slot.mainFrameError = AppText.get("o navegador interno foi reiniciado")
                slot.finishedFlag = true
                if (view == slot.webView) {
                    slot.webView = null
                    slot.currentKey = null
                }
                runCatching { view?.destroy() }
                return true
            }
        }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            slot.captures?.trySend(Capture.File(url, userAgent ?: wv.settings.userAgentString, contentDisposition, mimetype, wv.url))
        }
        slot.webView = wv
        return wv
    }

    private fun emptyResponse(code: Int, reason: String) =
        WebResourceResponse("text/plain", "utf-8", code, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private suspend fun open(slot: Slot, source: CatalogSource, url: String, key: String, timeoutMs: Long, wait: Boolean): LoadOutcome {
        if (CatalogRules.decide(url) != NavDecision.Allow) return LoadOutcome(false, null, null, AppText.get("endereço recusado"))
        // 1 carga a cada 1,5 s POR FONTE (reserva o horário antes de esperar, para duas cargas seguidas não furarem a regra).
        val now = clock()
        val slotAt = maxOf(now, (lastLoadAt[source.id] ?: 0L) + MIN_INTERVAL_MS)
        lastLoadAt[source.id] = slotAt
        if (slotAt > now) delay(slotAt - now)
        val wv = ensureWebView(slot)
        slot.mainFrameStatus = null
        slot.mainFrameError = null
        slot.finishedFlag = false
        val done = CompletableDeferred<Int?>()
        slot.pageDone = done
        slot.currentKey = key
        slot.scrolls = 0
        wv.loadUrl(url)
        if (!wait) return LoadOutcome(false, wv.url, null, null)
        val finished = withTimeoutOrNull(timeoutMs) { done.await() } != null || done.isCompleted
        slot.pageDone = null
        // Páginas de app (React/Vue) montam a lista depois do onPageFinished.
        if (finished) delay(SETTLE_MS)
        return LoadOutcome(finished, slot.webView?.url, slot.mainFrameStatus, slot.mainFrameError ?: if (!finished) AppText.get("tempo esgotado") else null)
    }

    private suspend fun eval(slot: Slot, script: String, timeoutMs: Long): String? {
        val wv = slot.webView ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { value -> if (cont.isActive) cont.resume(value) }
            }
        }
    }

    private suspend fun scrollToEnd(slot: Slot) {
        eval(slot, "window.scrollTo(0, document.body ? document.body.scrollHeight : 0); true", EVAL_TIMEOUT_MS)
        slot.scrolls++
    }

    private fun arm(slot: Slot): Channel<Capture> {
        val ch = Channel<Capture>(Channel.CONFLATED)
        slot.captures = ch
        return ch
    }

    private fun disarm(slot: Slot) {
        slot.captures?.close()
        slot.captures = null
    }

    private fun destroyNow(slot: Slot) {
        val wv = slot.webView ?: return
        slot.webView = null
        slot.currentKey = null
        slot.lastSource = null
        runCatching {
            wv.stopLoading()
            wv.setDownloadListener(null)
            wv.destroy()
        }
    }

    /** "Apagar todos os dados" / logout: descarta todos os WebViews ocultos. */
    suspend fun release(clearCache: Boolean = false) {
        for (slot in slots) slot.mutex.withLock { withContext(Dispatchers.Main) {
            if (clearCache) slot.webView?.clearCache(true)
            destroyNow(slot)
        } }
    }

    companion object {
        const val PAGE_TIMEOUT_MS = 15_000L
        const val EVAL_TIMEOUT_MS = 5_000L
        const val MIN_INTERVAL_MS = 1_500L
        const val SETTLE_MS = 500L
        const val IDLE_RELEASE_MS = 90_000L
        const val WIDTH_PX = 1080
        const val HEIGHT_PX = 2400

        /** Teto de memória: 1 WebView em aparelho de pouca RAM, 2 em médio, 3 nos demais. */
        fun defaultSlots(context: Context): Int {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val totalGb = runCatching {
                android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem / (1024.0 * 1024 * 1024)
            }.getOrDefault(0.0)
            return when {
                am == null -> 1
                am.isLowRamDevice -> 1
                totalGb < 4.5 -> 1   // ex.: emulador de 3 GB e celulares de entrada
                totalGb < 7.0 -> 2
                else -> 3
            }
        }
    }
}
