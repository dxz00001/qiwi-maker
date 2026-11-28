package app.qiwi.q2.android.slicing.local

import androidx.core.net.toUri
import app.qiwi.q2.model.AppText

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * WebView OCULTO (nunca anexado a uma janela) que roda a ponte `slicer-local/qiwi-slice.html`.
 *
 * Segurança:
 * - nenhum `JavascriptInterface`; o único canal é um MessagePort entregue à página;
 * - a página vem de uma origem virtual (https://appassets.androidplatform.net) servida por
 *   [shouldInterceptRequest]; qualquer outra URL (internet, file://, content://) recebe 403;
 * - o modelo só é servido em `/job/<token>/model.stl`, com o token aleatório deste trabalho;
 * - sem acesso a arquivos/conteúdo, sem armazenamento DOM, sem navegação para fora.
 *
 * Handshake: `onPageFinished` NÃO garante que o JS da página já registrou o ouvinte, e um
 * `postWebMessage` sem ouvinte se perde. Por isso o porto é reenviado a cada
 * [SliceDeadlines.handshakeRetryMs] até a página responder "boot" (qiwi-boot.js fica com o mais novo).
 *
 * Diagnóstico: console do WebView e eventos da ponte vão para o logcat (tag [TAG]) e para [trail].
 * Todos os métodos públicos rodam na thread principal.
 */
internal class WebViewSliceHost(
    context: Context,
    private val token: String,
    private val modelStl: File,
    private val trail: BridgeTrail,
    private val deadlines: SliceDeadlines,
    private val onEvent: (BridgeEvent) -> Unit,
) {
    private val appContext = context.applicationContext
    private var webView: WebView? = null
    /** Porto vigente (o último entregue à página). */
    private var port: WebMessagePort? = null
    private val ports = ArrayList<WebMessagePort>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var destroyed = false
    @Volatile private var booted = false
    private var pageFinished = false

    @SuppressLint("SetJavaScriptEnabled")
    fun start() {
        val wv = WebView(appContext)
        webView = wv
        wv.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            safeBrowsingEnabled = false // nada sai para a rede
        }
        run {
            // Oculto não deve virar "renderer de fundo" e ser morto/estrangulado primeiro.
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        // Sem janela, a WebView tem 0×0 e fica "invisível" para o Chromium; dá um tamanho e a marca visível.
        wv.visibility = View.VISIBLE
        wv.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
        wv.layout(0, 0, WIDTH, HEIGHT)
        wv.webViewClient = Client()
        wv.webChromeClient = Chrome()
        wv.onResume()
        wv.resumeTimers()
        log(Log.INFO, "abrindo ${BridgeProtocol.PAGE_URL} (WebView ${webViewVersion()})")
        wv.loadUrl(BridgeProtocol.PAGE_URL)
    }

    fun send(json: String) {
        if (destroyed) return
        val p = port
        if (p == null) { log(Log.ERROR, "envio sem porto (página não conectada)"); return }
        p.postMessage(WebMessage(json))
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        main.removeCallbacksAndMessages(null)
        ports.forEach { runCatching { it.close() } }
        ports.clear()
        port = null
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.removeAllViews()
                wv.destroy()
            }
        }
        webView = null
    }

    /** Recebe um evento da ponte: registra e repassa. Chamado na thread principal. */
    private fun deliver(ev: BridgeEvent) {
        if (destroyed) return
        if (ev is BridgeEvent.Boot) booted = true
        val line = BridgeTrail.describe(ev)
        trail.add(line)
        if (ev !is BridgeEvent.Chunk || ev.seq % 20 == 0) {
            Log.println(if (BridgeTrail.isError(ev)) Log.ERROR else Log.INFO, TAG, line)
        }
        onEvent(ev)
    }

    private fun log(priority: Int, msg: String) {
        trail.add(msg)
        Log.println(priority, TAG, msg)
    }

    private fun handshake() {
        val wv = webView ?: return
        if (destroyed || booted) return
        val channel = wv.createWebMessageChannel()
        val mine = channel[0]
        mine.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(p: WebMessagePort?, message: WebMessage?) {
                val data = message?.data ?: return
                val ev = BridgeProtocol.parse(data)
                if (ev == null) log(Log.WARN, "mensagem desconhecida da ponte: ${data.take(120)}") else deliver(ev)
            }
        }, main)
        ports += mine
        port = mine
        wv.postWebMessage(WebMessage(BridgeProtocol.PORT_HANDSHAKE, arrayOf(channel[1])), BridgeProtocol.ORIGIN.toUri())
        log(Log.INFO, "handshake #${ports.size} enviado")
        // Sem "boot" ainda: o ouvinte pode não existir; tenta de novo com um porto novo.
        main.postDelayed({ handshake() }, deadlines.handshakeRetryMs)
    }

    private fun webViewVersion(): String =
        runCatching { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(appContext)?.versionName }.getOrNull() ?: "?"

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            val level = m.messageLevel()
            val prio = when (level) {
                ConsoleMessage.MessageLevel.ERROR -> Log.ERROR
                ConsoleMessage.MessageLevel.WARNING -> Log.WARN
                else -> Log.INFO
            }
            log(prio, "console ${level?.name?.lowercase()}: ${m.message()} @ ${m.sourceId()?.substringAfterLast('/')}:${m.lineNumber()}")
            return true
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

        override fun onPageFinished(view: WebView, url: String?) {
            log(Log.INFO, "página carregada: $url")
            if (url == BridgeProtocol.PAGE_URL && !pageFinished) {
                pageFinished = true
                handshake()
            }
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse {
            val u = request.url
            return when (val r = AssetRoutes.resolve(u.scheme, u.host, u.path)) {
                is AssetRoutes.Route.Asset -> runCatching {
                    WebResourceResponse(r.mime, if (r.mime.startsWith("text/") || r.mime.endsWith("javascript")) "utf-8" else null,
                        200, AppText.get("OK"), HEADERS, appContext.assets.open(r.assetPath))
                }.getOrElse {
                    Log.e(TAG, "asset ausente: ${r.assetPath}")
                    denied(404)
                }
                is AssetRoutes.Route.JobModel ->
                    if (r.token == token && !destroyed && modelStl.isFile) {
                        WebResourceResponse("application/octet-stream", null, 200, AppText.get("OK"),
                            HEADERS + ("Content-Length" to modelStl.length().toString()), FileInputStream(modelStl))
                    } else {
                        Log.e(TAG, "modelo negado: ${u.path}")
                        denied(404)
                    }
                AssetRoutes.Route.Denied -> {
                    Log.w(TAG, "requisição bloqueada: ${u.scheme}://${u.host}${u.path}")
                    denied(403)
                }
            }
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            val msg = AppText.get("erro de carga {0} ({1}: {2})", request?.url, error?.errorCode, error?.description)
            main.post {
                log(Log.ERROR, msg)
                if (request?.isForMainFrame == true) deliver(BridgeEvent.Error(null, "page_failed", msg))
            }
        }

        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
            main.post { log(Log.ERROR, "HTTP ${response?.statusCode} em ${request?.url}") }
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            // Sem isto, o app inteiro cairia junto com o renderer (ex.: falta de memória).
            val crashed = detail?.didCrash() == true
            main.post {
                deliver(BridgeEvent.Error(null, "renderer_gone",
                    if (crashed) AppText.get("o motor do WebView travou") else AppText.get("o sistema encerrou o motor do WebView (memória insuficiente?)")))
                destroy()
            }
            return true
        }
    }

    private fun denied(code: Int) = WebResourceResponse("text/plain", "utf-8", code, if (code == 403) "Forbidden" else "Not Found",
        HEADERS, ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val TAG = "QiwiLocalSlicer"
        private const val WIDTH = 640
        private const val HEIGHT = 480
        private val HEADERS = mapOf(
            "Cache-Control" to "no-store",
            "Access-Control-Allow-Origin" to BridgeProtocol.ORIGIN,
            "X-Content-Type-Options" to "nosniff",
        )
    }
}
