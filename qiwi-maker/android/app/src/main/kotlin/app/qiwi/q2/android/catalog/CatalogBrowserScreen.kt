package app.qiwi.q2.android.catalog

import androidx.core.net.toUri
import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.util.PtText
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Message
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.DownloadSteps
import app.qiwi.q2.android.catalog.feed.PageDriver
import app.qiwi.q2.android.catalog.feed.StepResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.CatalogSites
import app.qiwi.q2.android.catalog.feed.SourceState
import app.qiwi.q2.android.catalog.feed.SourceStatus
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import kotlin.coroutines.resume
import app.qiwi.q2.android.ui.components.InfoBanner
import app.qiwi.q2.android.ui.components.WarningBanner
import app.qiwi.q2.android.ui.navigation.ExternalLinks
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.vmFactory
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters
import java.io.ByteArrayInputStream
import java.io.File

/** Bridge JS só para blobs: aceita o nonce do pedido pendente (validado no ViewModel). */
private class BlobBridge(private val vm: CatalogBrowserViewModel) {
    @JavascriptInterface
    fun deliver(nonce: String?, name: String?, mime: String?, dataUrl: String?) {
        if (nonce == null) return
        try {
            if (dataUrl != null) vm.onBlobDelivered(nonce, dataUrl) else vm.onBlobFailed(nonce)
        } catch (e: OutOfMemoryError) {
            vm.onBlobFailed(nonce)
        }
    }

    @JavascriptInterface
    fun fail(nonce: String?, message: String?) {
        if (nonce != null) vm.onBlobFailed(nonce)
    }
}

/** Diálogo JS pendente (alert/confirm/prompt) — sem isso, avisos de cookies travam a página. */
private sealed class JsDialog(val message: String) {
    class Alert(message: String, val result: JsResult) : JsDialog(message)
    class Confirm(message: String, val result: JsResult) : JsDialog(message)
    class Prompt(message: String, val default: String, val result: JsPromptResult) : JsDialog(message)
}

/** Abre no Chrome (se instalado) ou no navegador padrão / Custom Tab. */
private fun openInChrome(context: Context, url: String) {
    val uri = url.toUri()
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.chrome").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        ExternalLinks.open(context, url)
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogBrowserScreen(
    sourceId: String,
    onBack: () -> Unit,
    onOpenModel: (String) -> Unit,
    startUrl: String? = null,
    mode: String = "browse",
) {
    val source = CatalogSource.fromId(sourceId) ?: CatalogSource.MAKERWORLD
    val firstUrl = startUrl?.takeIf { CatalogRules.decide(it) == NavDecision.Allow } ?: source.startUrl
    val scope = rememberCoroutineScope()
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val vm: CatalogBrowserViewModel = viewModel(
        key = "catalog-${source.id}",
        factory = vmFactory {
            CatalogBrowserViewModel(container.importer, SafeDownloader(), File(container.cacheDir, "downloads"))
        },
    )
    val status by vm.status.collectAsStateWithLifecycle()
    val blockLog = remember { BlockLog() }

    var webView by remember { mutableStateOf<WebView?>(null) }
    var webViewKey by remember { mutableIntStateOf(0) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var pageUrl by remember { mutableStateOf<String?>(firstUrl) }
    // Login/verificação feitos pelo usuário no site visível (o QIWI só observa a URL/título).
    var sawLogin by remember { mutableStateOf(CatalogSites.isLoginUrl(firstUrl)) }
    var sawChallenge by remember { mutableStateOf(mode == "verify") }
    var finishedUserStep by remember { mutableStateOf(false) }
    fun finishUserStep() {
        if (finishedUserStep) return
        finishedUserStep = true
        scope.launch {
            container.catalogFeeds.invalidate(source)
            container.catalogFeeds.setStatus(
                source,
                SourceStatus(SourceState.UNKNOWN, if (mode == "verify") AppText.get("verificação resolvida") else AppText.get("login feito"), container.clock()),
            )
            container.autoPrint.resumeAfterUser(source)
            onBack()
        }
    }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    var googleBlocked by remember { mutableStateOf<String?>(null) }
    var blockedMessage by remember { mutableStateOf<String?>(null) }
    var pendingSlicerFile by remember { mutableStateOf<String?>(null) }
    var jsDialog by remember { mutableStateOf<JsDialog?>(null) }
    var popup by remember { mutableStateOf<WebView?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    /** "Capturar mapa de download": JSON limpo à espera da confirmação do usuário. */
    var downloadMap by remember { mutableStateOf<String?>(null) }
    // Faixa fina no topo (some sozinha) em vez de diálogo modal.
    var hint by remember { mutableStateOf<String?>(if (mode == "print") AppText.get("Toque em Baixar 3MF no site — o QIWI Maker importa sozinho.") else null) }
    LaunchedEffect(hint) { if (hint != null) { kotlinx.coroutines.delay(6_000); hint = null } }
    // Download automático na própria página visível (mesmos passos da página oculta).
    var autoRunning by remember { mutableStateOf<String?>(null) }
    var autoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val captures = remember { kotlinx.coroutines.channels.Channel<Capture>(kotlinx.coroutines.channels.Channel.CONFLATED) }
    var armedUntil by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var loginRetry by remember { mutableStateOf(false) }
    /** Link entregue pela estratégia do site (ex.: Creality): baixado por [startDownload] logo abaixo. */
    var siteFile by remember { mutableStateOf<Capture.File?>(null) }

    /** "Imprimir na Q2" na página visível: abre o menu do botão, toca "Baixar 3MF" e importa sozinho. */
    fun runVisibleDownload() {
        val wv = webView ?: return
        if (autoJob?.isActive == true) return
        while (captures.tryReceive().isSuccess) Unit
        armedUntil = System.currentTimeMillis() + 25_000
        autoRunning = "Procurando o 3MF…"
        autoJob = scope.launch {
            try {
                val driver = object : PageDriver {
                    override val currentUrl: String? get() = webView?.url
                    override suspend fun eval(script: String): String? = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                        kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
                            (webView ?: wv).evaluateJavascript(script) { v -> if (cont.isActive) cont.resume(v) }
                        }
                    }
                    override fun pollCapture(): Capture? = captures.tryReceive().getOrNull()
                    override suspend fun awaitCapture(timeoutMs: Long): Capture? =
                        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { captures.receive() }
                }
                val steps = DownloadSteps(container.catalogScripts.download, System::currentTimeMillis, progress = { autoRunning = it }, siteScript = container.catalogScripts::site)
                // Na página visível não há pergunta: usa o perfil/arquivo recomendado.
                when (val r = steps.run(driver, source.label, System.currentTimeMillis() + 20_000, allowAsk = false)) {
                    is StepResult.Got -> {
                        hint = AppText.get("Baixando… o QIWI Maker importa e prepara para a Q2.")
                        // Link gerado pela estratégia do site (não passou pelo DownloadListener): baixa aqui.
                        val c = r.capture
                        if (c is Capture.File && app.qiwi.q2.android.catalog.feed.sites.SiteDownloads.forUrl(webView?.url) != null) siteFile = c
                    }
                    is StepResult.Login -> {
                        loginRetry = true
                        r.url.takeIf { it.isNotBlank() && it != webView?.url && CatalogRules.decide(it) == NavDecision.Allow }?.let { webView?.loadUrl(it) }
                    }
                    is StepResult.Verify -> hint = AppText.get("Resolva a verificação do site e toque de novo em Imprimir.")
                    else -> hint = AppText.get("Toque em Baixar 3MF no site — o QIWI Maker importa sozinho.")
                }
            } finally {
                autoRunning = null
            }
        }
    }
    var restartUrl by remember { mutableStateOf<String?>(null) }
    /** Há aviso de cookies cobrindo a página sem botão visível: barra "Cookies: aceitar e continuar". */
    var consentBar by remember { mutableStateOf(false) }
    var consentJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    /** Roda o auxiliar de cookies na página visível (mesmo script do WebView oculto); nunca em desafio/login. */
    fun runConsent(mode: app.qiwi.q2.android.catalog.feed.ConsentMode, thenRecheck: Boolean = true) {
        val wv = webView ?: return
        if (CatalogExtraction.isChallengeTitle(pageTitle) || CatalogSites.isLoginUrl(wv.url)) return
        consentJob?.cancel()
        consentJob = scope.launch {
            val delays = if (thenRecheck) listOf(700L, 1_800L, 3_500L) else listOf(0L)
            for (d in delays) {
                kotlinx.coroutines.delay(d)
                val raw = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                    kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
                        (webView ?: wv).evaluateJavascript(app.qiwi.q2.android.catalog.feed.ConsentHelper.script(container.catalogScripts.consent, mode)) { v -> if (cont.isActive) cont.resume(v) }
                    }
                }
                val r = app.qiwi.q2.android.catalog.feed.ConsentHelper.parse(raw)
                consentBar = r.blocksPage
                if (r is app.qiwi.q2.android.catalog.feed.ConsentResult.Rejected || r is app.qiwi.q2.android.catalog.feed.ConsentResult.Accepted) break
            }
        }
    }

    BackHandler(enabled = canGoBack) { webView?.goBack() }

    // Download importado → folha "Imprimir na Q2" (fluxo um toque), sem sair do catálogo.
    LaunchedEffect(status) {
        val s = status
        if (s is CatalogStatus.Imported) {
            container.intake.requestQuickPrint(s.modelId)
            vm.consume()
        }
    }

    fun startDownload(view: WebView?, url: String, userAgent: String?, contentDisposition: String?, mime: String?) {
        val name = CatalogRules.safeFileName(URLUtil.guessFileName(url, contentDisposition, mime), url)
        val origin = CatalogRules.originOf(pageUrl, source, pageTitle)
        when {
            url.startsWith("blob:", ignoreCase = true) -> {
                if (view == null || !CatalogRules.blobOriginMatches(url, view.url)) {
                    vm.fail(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
                    return
                }
                val nonce = vm.prepareBlob(name, origin) ?: return
                view.evaluateJavascript(CatalogRules.blobScript(url, nonce, name), null)
            }
            CatalogRules.isAllowedDownloadUrl(url) -> {
                // Cookie da sessão do site: só se o arquivo for do MESMO host da página principal;
                // lido agora, usado só nesta requisição, nunca gravado.
                val page = webView?.url ?: pageUrl
                val cookie = if (page != null && CatalogRules.sameHost(url, page)) CookieManager.getInstance().getCookie(url) else null
                vm.downloadHttps(url, userAgent ?: view?.settings?.userAgentString, cookie, name, origin)
            }
            else -> {
                blockLog.add(BlockLog.Kind.BLOCKED_REQUEST, url, "download fora de https/rede local")
                vm.fail(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
            }
        }
    }

    LaunchedEffect(siteFile) {
        val f = siteFile ?: return@LaunchedEffect
        siteFile = null
        startDownload(webView, f.url, f.userAgent, f.contentDisposition, f.mime)
    }

    /** Mesmas regras para a janela principal e para pop-ups. */
    fun configure(wv: WebView, isPopup: Boolean) {
        app.qiwi.q2.android.catalog.WebAppearance.apply(wv)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        wv.settings.safeBrowsingEnabled = true
        wv.settings.javaScriptCanOpenWindowsAutomatically = false
        wv.settings.setSupportMultipleWindows(true)
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.setSupportZoom(true)
        wv.settings.builtInZoomControls = true
        wv.settings.displayZoomControls = false
        wv.settings.mediaPlaybackRequiresUserGesture = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        if (!isPopup) wv.addJavascriptInterface(BlobBridge(vm), "QiwiBlob")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return when (val d = CatalogRules.decide(url)) {
                    NavDecision.Allow -> false
                    NavDecision.GoogleLogin -> {
                        googleBlocked = url
                        true
                    }
                    is NavDecision.Redirect -> {
                        view?.loadUrl(d.url)
                        true
                    }
                    is NavDecision.SlicerDownload -> {
                        if (System.currentTimeMillis() < armedUntil) {
                            // O usuário tocou "Imprimir na Q2": o arquivo do "abrir no fatiador" vem direto.
                            captures.trySend(Capture.SlicerFile(d.fileUrl, view?.url))
                            startDownload(view, d.fileUrl, view?.settings?.userAgentString, null, null)
                        } else if (request.isForMainFrame && request.hasGesture()) {
                            pendingSlicerFile = d.fileUrl
                        } else {
                            blockLog.add(BlockLog.Kind.BLOCKED_NAVIGATION, url, AppText.get("fatiador sem toque do usuário"))
                            blockedMessage = AppText.get("O site tentou abrir um fatiador sem você tocar em nada; bloqueado.")
                        }
                        true
                    }
                    is NavDecision.Block -> {
                        blockLog.add(BlockLog.Kind.BLOCKED_NAVIGATION, url, d.reason)
                        if (request.isForMainFrame) blockedMessage = d.reason
                        true
                    }
                }
            }

            // TODA requisição (sub-recursos, fetch, XHR): sem http e sem LAN/loopback.
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (CatalogRules.isWebRequestAllowed(url)) return null
                blockLog.add(BlockLog.Kind.BLOCKED_REQUEST, url, AppText.get("http ou endereço da rede local"))
                return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (isPopup) return
                pageUrl = url
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (isPopup) return
                pageUrl = url
                pageTitle = view?.title?.takeIf { it.isNotBlank() }
                runConsent(app.qiwi.q2.android.catalog.feed.ConsentHelper.modeFor(container.catalogScripts.consentAuto))
                if (loginRetry && url != null && !CatalogSites.isLoginUrl(url) && CatalogRules.isModelPage(url)) {
                    loginRetry = false
                    hint = AppText.get("Login feito — baixando…")
                    runVisibleDownload()
                }
                when (mode) {
                    "login" -> {
                        if (CatalogSites.isLoginUrl(url)) sawLogin = true
                        else if (sawLogin && CatalogSites.hostAllowed(source, url?.let { CatalogRules.hostOf(it) })) finishUserStep()
                    }
                    "verify" -> {
                        if (CatalogExtraction.isChallengeTitle(pageTitle)) sawChallenge = true
                        else if (sawChallenge && view?.progress == 100 && pageTitle != null && CatalogSites.hostAllowed(source, url?.let { CatalogRules.hostOf(it) })) {
                            // Saiu da página de verificação: o próprio usuário resolveu.
                            if (url != null && !CatalogSites.isLoginUrl(url)) finishUserStep()
                        }
                    }
                }
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
            }

            // Processo de renderização caiu: recria o WebView em vez de deixar tela cinza.
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                blockLog.add(BlockLog.Kind.RENDERER, view?.url ?: "", AppText.get("o navegador interno foi reiniciado"))
                if (isPopup) {
                    popup = null
                } else {
                    restartUrl = view?.url ?: pageUrl
                    webView = null
                    webViewKey++
                }
                runCatching { view?.destroy() }
                return true
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (!isPopup) progress = newProgress
            }

            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                if (result == null) return false
                jsDialog = JsDialog.Alert(message.orEmpty(), result)
                return true
            }

            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                if (result == null) return false
                jsDialog = JsDialog.Confirm(message.orEmpty(), result)
                return true
            }

            override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean {
                if (result == null) return false
                jsDialog = JsDialog.Prompt(message.orEmpty(), defaultValue.orEmpty(), result)
                return true
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    blockLog.add(BlockLog.Kind.CONSOLE_ERROR, consoleMessage.message().orEmpty(), consoleMessage.sourceId()?.let { BlockLog.sanitize(it) })
                }
                return false
            }

            // Pop-ups (políticas, consentimento): WebView filho num diálogo, com as mesmas regras.
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (!isUserGesture || resultMsg == null || isPopup) return false
                val child = WebView(wv.context)
                BrowserCookies.onWebViewCreated(child)
                configure(child, isPopup = true)
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = child
                resultMsg.sendToTarget()
                popup = child
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                if (window != null && window == popup) popup = null
            }
        }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (System.currentTimeMillis() < armedUntil) captures.trySend(Capture.File(url, userAgent, contentDisposition, mimetype, wv.url))
            startDownload(wv, url, userAgent, contentDisposition, mimetype)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = app.qiwi.q2.android.ui.components.qiwiTopBarColors(),
                title = {
                    Column {
                        Text(
                            when (mode) {
                                "login" -> AppText.get("Entrar no {0}", source.label)
                                "verify" -> AppText.get("Verificação do {0}", source.label)
                                else -> source.label
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (mode != "login" && mode != "verify") {
                            Text(pageTitle ?: pageUrl.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = AppText.get("Fechar catálogo")) }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = AppText.get("Mais opções")) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(AppText.get("Abrir no meu navegador")) }, onClick = { menu = false; container.externalBrowse.opened(); openInChrome(context, pageUrl ?: source.startUrl) })
                            DropdownMenuItem(text = { Text(AppText.get("Recarregar")) }, onClick = { menu = false; webView?.reload() })
                            DropdownMenuItem(text = { Text(AppText.get("Diagnóstico da página")) }, onClick = { menu = false; showDiagnostics = true })
                            DropdownMenuItem(text = { Text(AppText.get("Capturar mapa de download")) }, onClick = {
                                menu = false
                                webView?.evaluateJavascript(container.catalogScripts.captureMap) { raw ->
                                    downloadMap = app.qiwi.q2.android.catalog.feed.DownloadMap.render(raw) ?: "{}"
                                }
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = QiwiTheme.colors.surface) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { webView?.goBack() }, enabled = canGoBack) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = AppText.get("Voltar página"))
                    }
                    IconButton(onClick = { webView?.goForward() }, enabled = canGoForward) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = AppText.get("Avançar página"))
                    }
                    IconButton(onClick = { webView?.reload() }) { Icon(Icons.Rounded.Refresh, contentDescription = AppText.get("Recarregar")) }
                    Spacer(Modifier.weight(1f))
                    val running = autoRunning
                    if (running != null) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(running, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp).weight(1f, fill = false))
                        TextButton(onClick = { autoJob?.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(AppText.get("Parar")) }
                    } else if (CatalogRules.isModelPage(pageUrl)) {
                        app.qiwi.q2.android.ui.components.PrimaryButton(AppText.get("Imprimir na Q2"), onClick = { runVisibleDownload() })
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            when (val s = status) {
                is CatalogStatus.Downloading -> {
                    InfoBanner(AppText.get("Baixando {0}… o QIWI Maker importa sozinho.", s.fileName), modifier = Modifier.padding(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton(onClick = vm::cancel, modifier = Modifier.padding(horizontal = 8.dp)) { Text(AppText.get("Cancelar download")) }
                }
                is CatalogStatus.Failed -> Column(Modifier.padding(8.dp)) {
                    WarningBanner(s.message)
                    TextButton(onClick = vm::consume) { Text(AppText.get("Ok")) }
                }
                else -> Unit
            }
            hint?.let { HintStrip(it) }
            if (consentBar) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).testTag("consent_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(AppText.get("O aviso de cookies do site não apareceu direito."), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    app.qiwi.q2.android.ui.components.SecondaryButton(AppText.get("Cookies: aceitar e continuar"), { runConsent(app.qiwi.q2.android.catalog.feed.ConsentMode.ACCEPT, thenRecheck = false); consentBar = false })
                }
            }
            if (loginRetry) UserStepBanner(AppText.get("Entre no {0} para baixar — depois continuamos sozinhos.", source.label), onDone = { loginRetry = false; runVisibleDownload() })
            when (mode) {
                "login" -> UserStepBanner(
                    AppText.get("Entre no {0} para baixar — depois continuamos sozinhos.", source.label),
                    onDone = ::finishUserStep,
                )
                "verify" -> UserStepBanner(
                    if (sawChallenge) AppText.get("Resolva a verificação do site. Depois toque em Pronto.") else AppText.get("Verificação concluída? Toque em Pronto para voltar ao feed."),
                    onDone = ::finishUserStep,
                )
            }
            blockedMessage?.let { msg ->
                Column(Modifier.padding(8.dp)) {
                    WarningBanner(msg)
                    TextButton(onClick = { blockedMessage = null }) { Text(AppText.get("Ok")) }
                }
            }
            key(webViewKey) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            BrowserCookies.onWebViewCreated(this)
                            configure(this, isPopup = false)
                            loadUrl(restartUrl?.takeIf { CatalogRules.decide(it) == NavDecision.Allow } ?: firstUrl)
                            webView = this
                        }
                    },
                    onRelease = { wv ->
                        vm.cancel()
                        wv.stopLoading()
                        wv.setDownloadListener(null)
                        wv.destroy()
                        if (webView == wv) webView = null
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }

    // Pop-up (janela filha)
    val pop = popup
    if (pop != null) {
        Dialog(onDismissRequest = { popup = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(color = QiwiTheme.colors.surface, modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppText.get("Janela do site"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 12.dp))
                        IconButton(onClick = { popup = null }) { Icon(Icons.Rounded.Close, contentDescription = AppText.get("Fechar janela")) }
                    }
                    AndroidView(factory = { pop }, onRelease = { it.destroy() }, modifier = Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }

    // Diálogos JS (alert/confirm/prompt)
    when (val d = jsDialog) {
        is JsDialog.Alert -> AlertDialog(
            onDismissRequest = { d.result.confirm(); jsDialog = null },
            title = { Text(pageTitle ?: source.label) },
            text = { Text(d.message) },
            confirmButton = { TextButton(onClick = { d.result.confirm(); jsDialog = null }) { Text(AppText.get("OK")) } },
        )
        is JsDialog.Confirm -> AlertDialog(
            onDismissRequest = { d.result.cancel(); jsDialog = null },
            title = { Text(pageTitle ?: source.label) },
            text = { Text(d.message) },
            confirmButton = { TextButton(onClick = { d.result.confirm(); jsDialog = null }) { Text(AppText.get("OK")) } },
            dismissButton = { TextButton(onClick = { d.result.cancel(); jsDialog = null }) { Text(AppText.get("Cancelar")) } },
        )
        is JsDialog.Prompt -> {
            var value by remember(d) { mutableStateOf(d.default) }
            AlertDialog(
                onDismissRequest = { d.result.cancel(); jsDialog = null },
                title = { Text(d.message) },
                text = { OutlinedTextField(value, { value = it.take(500) }, singleLine = true) },
                confirmButton = { TextButton(onClick = { d.result.confirm(value); jsDialog = null }) { Text(AppText.get("OK")) } },
                dismissButton = { TextButton(onClick = { d.result.cancel(); jsDialog = null }) { Text(AppText.get("Cancelar")) } },
            )
        }
        null -> Unit
    }

    val slicerFile = pendingSlicerFile
    if (slicerFile != null) {
        AlertDialog(
            onDismissRequest = { pendingSlicerFile = null },
            title = { Text(AppText.get("Baixar arquivo de {0}?", CatalogRules.hostOf(slicerFile) ?: AppText.get("site desconhecido"))) },
            text = { Text(AppText.get("O site pediu para abrir o modelo num fatiador. O QIWI Maker vai baixar o arquivo e importá-lo para a biblioteca.")) },
            confirmButton = {
                TextButton(onClick = {
                    pendingSlicerFile = null
                    startDownload(webView, slicerFile, webView?.settings?.userAgentString, null, null)
                }) { Text(AppText.get("Baixar")) }
            },
            dismissButton = { TextButton(onClick = { pendingSlicerFile = null }) { Text(AppText.get("Cancelar")) } },
        )
    }

    if (showDiagnostics) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val entries = remember(showDiagnostics) { blockLog.snapshot() }
        ModalBottomSheet(onDismissRequest = { showDiagnostics = false }, sheetState = sheet, containerColor = QiwiTheme.colors.surface) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
                Text(AppText.get("Diagnóstico da página"), style = MaterialTheme.typography.titleLarge)
                Text(
                    AppText.get("Últimas {0} (bloqueios do QIWI Maker e erros do site). Tire um print para o suporte; endereços aparecem sem parâmetros.", PtText.count(entries.size, "ocorrência", "ocorrências")),
                    style = MaterialTheme.typography.bodySmall,
                    color = QiwiTheme.colors.textSecondary,
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(entries) { e ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${Formatters.dateTime(e.atMillis) ?: ""} · ${e.kind.label}", style = MaterialTheme.typography.labelMedium, color = QiwiTheme.colors.accentText)
                            Text(e.detail, style = MaterialTheme.typography.bodySmall)
                            e.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary) }
                        }
                    }
                }
                TextButton(onClick = { blockLog.clear(); showDiagnostics = false }) { Text(AppText.get("Limpar")) }
                androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            }
        }
    }

    downloadMap?.let { text ->
        app.qiwi.q2.android.ui.models.DownloadMapDialog(text, onCopied = { downloadMap = null; hint = "Mapa copiado." }, onDismiss = { downloadMap = null })
    }

    val google = googleBlocked
    if (google != null) {
        AlertDialog(
            onDismissRequest = { googleBlocked = null },
            title = { Text(AppText.get("Login com Google")) },
            text = { Text(CatalogRules.GOOGLE_LOGIN_MESSAGE) },
            confirmButton = {
                TextButton(onClick = {
                    googleBlocked = null
                    ExternalLinks.open(context, pageUrl ?: source.startUrl)
                }) { Text(AppText.get("Abrir no navegador")) }
            },
            dismissButton = { TextButton(onClick = { googleBlocked = null }) { Text(AppText.get("Entrar com e-mail")) } },
        )
    }
}

/** Faixa do passo que só o usuário pode fazer (login/verificação), com "Pronto". */
@Composable
private fun UserStepBanner(text: String, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        InfoBanner(text, modifier = Modifier.weight(1f))
        TextButton(onClick = onDone, modifier = Modifier.heightIn(min = app.qiwi.q2.android.ui.theme.MinTouchTarget)) { Text(AppText.get("Pronto")) }
    }
}

/** Faixa fina e discreta no topo (some sozinha). */
@Composable
private fun HintStrip(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = QiwiTheme.colors.textPrimary,
        modifier = Modifier.fillMaxWidth().background(QiwiTheme.colors.accentSoft).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
