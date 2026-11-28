package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.FallbackChain
import app.qiwi.q2.android.catalog.FileNames
import app.qiwi.q2.android.catalog.DownloadText
import app.qiwi.q2.android.catalog.DownloadVerdict
import app.qiwi.q2.android.catalog.DownloadValidator
import android.webkit.CookieManager
import android.webkit.URLUtil
import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.SafeDownloader
import app.qiwi.q2.android.catalog.ThingFile
import app.qiwi.q2.android.catalog.ThingiverseApi
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.library.ImportOrigin
import app.qiwi.q2.android.library.ImportOutcome
import app.qiwi.q2.android.library.IntakeCoordinator
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.library.ShareIntakeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

/** Pedido "Imprimir na Q2" a partir de um modelo de catálogo. */
data class AutoPrintRequest(
    val source: CatalogSource,
    val pageUrl: String,
    val title: String?,
    val author: String? = null,
    val license: String? = null,
    val profileId: String? = null,
)

/** Opção que o usuário escolhe quando a página tem vários arquivos/perfis. */
data class AutoPrintOption(
    val label: String,
    val kind: DownloadKind,
    val detail: String? = null,
    /** Pré-selecionado ("Recomendado"): perfil Q2/QIDI, ou o de melhor nota. */
    val recommended: Boolean = false,
    internal val buttonLabel: String? = null,
    internal val thingFile: ThingFile? = null,
    internal val profileIndex: Int? = null,
    val estimatedTimeSec: Long? = null,
    val filamentGrams: Double? = null,
)

/** Passos mostrados na folha única de impressão. */
enum class PrintStep(private val labelSource: String) { DOWNLOAD("Baixando"), PREPARE("Preparando para a Q2"), READY("Pronto para enviar") ;
    val label: String get() = AppText.get(labelSource)
}

sealed class AutoPrintState {
    data object Idle : AutoPrintState()
    /** [fraction] 0..1 enquanto baixa (barra de progresso em bytes); null = sem medida. */
    data class Working(val request: AutoPrintRequest, val message: String, val step: PrintStep = PrintStep.DOWNLOAD, val fraction: Float? = null) : AutoPrintState()
    data class Choose(val request: AutoPrintRequest, val options: List<AutoPrintOption>) : AutoPrintState()
    data class NeedsLogin(val request: AutoPrintRequest, val loginUrl: String) : AutoPrintState()
    data class NeedsVerification(val request: AutoPrintRequest, val pageUrl: String) : AutoPrintState()
    /** Nada funcionou em 20 s: abrir a página visível com a dica "toque em Baixar" (captura continua automática). */
    data class Fallback(val request: AutoPrintRequest, val reason: String) : AutoPrintState()
    /** [canOpenPage] = oferecer "Abrir página" (o site visível pode entregar o arquivo). */
    data class Failed(val request: AutoPrintRequest, val message: String, val canOpenPage: Boolean = false) : AutoPrintState()
}

/** Resultado da busca do arquivo na página oculta. */
private sealed class Found {
    data class File(val url: String, val userAgent: String?, val contentDisposition: String?, val mime: String?, val pageUrl: String?) : Found()
    data class Login(val url: String) : Found()
    data class Verify(val url: String) : Found()
    data class Ask(val options: List<AutoPrintOption>) : Found()
    data class Nothing(val reason: String) : Found()
}

/**
 * "Imprimir na Q2" automático: abre a página do modelo num WebView oculto, aciona o botão de
 * download (3MF > STL) e importa o arquivo — depois a folha "Imprimir na Q2" (fatiamento) assume.
 * Nunca digita senha, nunca guarda senha, nunca resolve CAPTCHA, nunca aciona compra/assinatura.
 */
class AutoPrintController(
    private val scope: CoroutineScope,
    private val loader: HiddenPageLoader,
    private val scripts: CatalogScripts,
    private val feeds: CatalogFeedRepository,
    private val secrets: SecretStore,
    private val importer: ModelImporter,
    private val intake: IntakeCoordinator,
    private val downloadDir: File,
    private val downloader: SafeDownloader = SafeDownloader(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val notifier: app.qiwi.q2.android.notify.Notifier? = null,
) {
    private val work = app.qiwi.q2.android.library.PausableWork(scope)

    /** Pedidos esperando a vez (o usuário pode tocar ▶ em vários cartões). */
    private val pendingRequests = ArrayDeque<AutoPrintRequest>()
    private val _queueSize = MutableStateFlow(0)
    val queueSize: StateFlow<Int> = _queueSize.asStateFlow()
    private val _state = MutableStateFlow<AutoPrintState>(AutoPrintState.Idle)
    val state: StateFlow<AutoPrintState> = _state.asStateFlow()
    private var job: Job? = null
    private var last: AutoPrintRequest? = null

    init {
        // Progresso em segundo plano na notificação (some quando o app está aberto).
        scope.launch {
            state.collect { st ->
                when (st) {
                    is AutoPrintState.Working -> notifier?.progress(st.request.title ?: AppText.get("Imprimir na Q2"), st.message)
                    is AutoPrintState.NeedsLogin -> notifier?.message(AppText.get("Entrar no {0}", st.request.source.label), AppText.get("Para baixar \"{0}\" é preciso entrar na sua conta.", st.request.title ?: "o modelo"))
                    is AutoPrintState.Failed -> notifier?.message(AppText.get("Não deu para baixar"), st.message)
                    else -> notifier?.clearProgress()
                }
            }
        }
    }

    fun start(request: AutoPrintRequest) {
        if (!work.isAccepting) return
        preJob?.cancel() // a pré-resolução em segundo plano nunca atrasa o toque do usuário
        if (job?.isActive == true || _state.value !is AutoPrintState.Idle) {
            synchronized(pendingRequests) {
                if (pendingRequests.none { it.pageUrl == request.pageUrl } && last?.pageUrl != request.pageUrl) pendingRequests.addLast(request)
                _queueSize.value = pendingRequests.size
            }
            return
        }
        awaitingUser = false
        last = request
        job = work.launch {
            run(request, chosen = null)
            if (_state.value is AutoPrintState.Idle) next()
        }
    }

    // ---------------------------------------------------------------- versão (perfil) escolhida automaticamente

    /** Perfis da página e o escolhido (o recomendado) para a folha mostrar "Versão: … · trocar". */
    data class VersionInfo(val request: AutoPrintRequest, val options: List<AutoPrintOption>, val chosenLabel: String?)

    private val versions = java.util.concurrent.ConcurrentHashMap<String, VersionInfo>()

    private fun profileOptions(profiles: List<ProfileOption>, recommended: Int?): List<AutoPrintOption> =
        profiles.map { p ->
            AutoPrintOption(
                label = ProfileText.shortTitle(p.title.ifBlank { AppText.get("Perfil {0}", p.index + 1) }),
                kind = DownloadKind.THREE_MF,
                detail = ProfileText.detail(p),
                recommended = p.index == recommended,
                estimatedTimeSec = p.estimatedTimeSec,
                filamentGrams = p.filamentGrams,
                profileIndex = p.index,
            )
        }.sortedByDescending { it.recommended }

    private fun rememberVersions(r: AutoPrintRequest, profiles: List<ProfileOption>, target: Int?) {
        val opts = profileOptions(profiles, ProfileRules.recommended(profiles))
        val info = VersionInfo(r, opts, opts.firstOrNull { it.profileIndex == target }?.label)
        versions[r.pageUrl] = info
        CatalogRules.originOf(r.pageUrl, r.source, r.title).canonicalUrl?.let { versions[it] = info }
    }

    /** Versão usada para o modelo com este link (canônico ou da página), se a página tinha perfis. */
    fun versionFor(url: String?): VersionInfo? = url?.let { versions[it] }

    /** "Trocar" a versão: abre a lista limpa; a escolha baixa o perfil escolhido (mesmo fluxo). */
    fun changeVersion(info: VersionInfo) {
        if (!work.isAccepting) return
        if (job?.isActive == true) return
        last = info.request
        _state.value = AutoPrintState.Choose(info.request, info.options)
    }

    // ---------------------------------------------------------------- pré-resolução (sem baixar o arquivo)

    /** URL do melhor arquivo já descoberta ao abrir o detalhe (as URLs podem expirar: vale [RESOLVED_TTL_MS]). */
    private val resolved = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Found.File>>()
    private var preJob: Job? = null

    /**
     * Ao abrir o detalhe de um modelo: descobre em segundo plano a URL do melhor arquivo (3MF > STL) SEM baixar
     * o arquivo, para o toque em "Imprimir na Q2" começar o download na hora. Não faz nada se já houver uma
     * impressão em andamento, se a URL já foi resolvida há pouco, nem para o Thingiverse com token (a API é rápida).
     */
    fun preResolve(source: CatalogSource, pageUrl: String) {
        if (!work.isAccepting) return
        if (job?.isActive == true || _state.value !is AutoPrintState.Idle) return
        if (preJob?.isActive == true) return
        resolved[pageUrl]?.takeIf { clock() - it.first <= RESOLVED_TTL_MS }?.let { return }
        preJob = work.launch {
            val t0 = clock()
            try {
                if (source == CatalogSource.THINGIVERSE && withContext(Dispatchers.IO) { secrets.getNamed(SecretStore.THINGIVERSE_TOKEN) } != null) return@launch
                val req = AutoPrintRequest(source, pageUrl, null)
                val found = findFile(req, chosen = null, excludeKinds = emptySet(), allowAsk = false, report = null, budgetMs = PRERESOLVE_TIMEOUT_MS)
                if (found is Found.File && !found.url.startsWith("blob:", ignoreCase = true) && CatalogRules.isAllowedDownloadUrl(found.url)) {
                    resolved[pageUrl] = clock() to found
                    app.qiwi.q2.android.util.Perf.duration("preresolve", clock() - t0, "${source.id} ok")
                } else {
                    app.qiwi.q2.android.util.Perf.duration("preresolve", clock() - t0, "${source.id} none")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // pré-resolver é só um atalho: qualquer falha cai no caminho normal
            }
        }
    }

    /** Próximo da fila, quando o atual terminou (importado). */
    private fun next() {
        val n = synchronized(pendingRequests) { pendingRequests.removeFirstOrNull().also { _queueSize.value = pendingRequests.size } } ?: return
        work.launch { start(n) }
    }

    /** Depois do login/verificação feitos pelo usuário no site visível: tenta de novo, uma vez. */
    fun retry() {
        if (!work.isAccepting) return
        val r = last ?: return
        if (job?.isActive == true) return
        job = work.launch { run(r, chosen = null) }
    }

    fun choose(option: AutoPrintOption) {
        if (!work.isAccepting) return
        val r = last ?: return
        if (job?.isActive == true) return
        job = work.launch { run(r, chosen = option) }
    }

    /** O usuário foi resolver login/verificação no site visível: retomar quando ele voltar. */
    @Volatile private var awaitingUser = false

    fun dismiss() {
        val s = _state.value
        awaitingUser = s is AutoPrintState.NeedsLogin || s is AutoPrintState.NeedsVerification || s is AutoPrintState.Fallback
        job?.cancel()
        _state.value = AutoPrintState.Idle
    }

    /** Chamado quando o login/verificação daquela fonte terminou no navegador visível. Repete UMA vez. */
    fun resumeAfterUser(source: CatalogSource): Boolean {
        if (!work.isAccepting) return false
        val r = last ?: return false
        if (!awaitingUser || r.source != source) return false
        awaitingUser = false
        retry()
        return true
    }

    suspend fun pauseForWipe() {
        work.pauseAndJoin()
        synchronized(pendingRequests) { pendingRequests.clear(); _queueSize.value = 0 }
        versions.clear()
        resolved.clear()
        last = null
        awaitingUser = false
        _state.value = AutoPrintState.Idle
    }

    fun resumeAfterWipe() = work.resume()

    /** Como a cadeia de download terminou (sem tocar no estado da tela). */
    private sealed class FetchEnd {
        data object Done : FetchEnd()
        data class Login(val url: String) : FetchEnd()
        data class Verify(val url: String) : FetchEnd()
        data class Ask(val options: List<AutoPrintOption>) : FetchEnd()
        data class Fallback(val reason: String) : FetchEnd()
        data class Failed(val reason: String) : FetchEnd()
    }

    /** Para onde vão o progresso e o arquivo validado: a impressão de verdade (importa) ou o teste dos sites (guarda). */
    private interface Sink {
        fun status(message: String, step: PrintStep = PrintStep.DOWNLOAD, fraction: Float? = null)
        /** Recebe o arquivo JÁ validado; [fileName] tem a extensão certa. */
        suspend fun accept(file: File, fileName: String, bytes: Long)
    }

    private fun liveSink(r: AutoPrintRequest) = object : Sink {
        override fun status(message: String, step: PrintStep, fraction: Float?) {
            _state.value = AutoPrintState.Working(r, message, step, fraction)
        }
        override suspend fun accept(file: File, fileName: String, bytes: Long) = importAndOpen(r, file, fileName)
    }

    private suspend fun run(r: AutoPrintRequest, chosen: AutoPrintOption?) {
        val name = r.source.label
        try {
            _state.value = AutoPrintState.Working(r, AppText.get("Procurando o arquivo…"))
            // Um toque: o perfil recomendado é usado direto; a folha mostra "Versão: … · trocar".
            when (val end = resolveAndFetch(r, chosen, liveSink(r), allowAsk = false, budgetMs = TOTAL_TIMEOUT_MS, usePreResolved = true)) {
                FetchEnd.Done -> Unit // importAndOpen já abriu a folha (ou mostrou a falha do import)
                is FetchEnd.Login -> _state.value = AutoPrintState.NeedsLogin(r, end.url)
                is FetchEnd.Verify -> _state.value = AutoPrintState.NeedsVerification(r, end.url)
                is FetchEnd.Ask -> _state.value = AutoPrintState.Choose(r, end.options)
                is FetchEnd.Fallback -> _state.value = AutoPrintState.Fallback(r, end.reason)
                is FetchEnd.Failed -> _state.value = AutoPrintState.Failed(r, end.reason, canOpenPage = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.value = AutoPrintState.Failed(r, AppText.get("Não foi possível baixar do {0}: {1}", name, e.message ?: AppText.get("erro")), canOpenPage = true)
        }
    }

    private suspend fun resolveAndFetch(
        r: AutoPrintRequest,
        chosen: AutoPrintOption?,
        sink: Sink,
        allowAsk: Boolean,
        budgetMs: Long,
        usePreResolved: Boolean,
    ): FetchEnd {
        // Já resolvido ao abrir o detalhe (e ainda válido): vai direto ao download.
        val pre = if (usePreResolved && chosen == null && r.profileId == null) resolved.remove(r.pageUrl)?.takeIf { clock() - it.first <= RESOLVED_TTL_MS }?.second else null
        if (pre != null) {
            sink.status(AppText.get("Baixando…"))
            return chain(r, chosen, pre, sink, allowAsk, budgetMs)
        }
        return when (val plan = feeds.downloadPlan(r.source, r.pageUrl)) {
            is DownloadPlan.ThingiverseApi -> viaThingiverse(r, plan.thingId, chosen, sink, allowAsk, budgetMs)
            is DownloadPlan.HiddenPage -> chain(r, chosen, null, sink, allowAsk, budgetMs)
        }
    }

    private suspend fun viaThingiverse(r: AutoPrintRequest, thingId: Long, chosen: AutoPrintOption?, sink: Sink, allowAsk: Boolean, budgetMs: Long): FetchEnd {
        val token = withContext(Dispatchers.IO) { secrets.getNamed(SecretStore.THINGIVERSE_TOKEN) }
            ?: return chain(r, chosen, null, sink, allowAsk, budgetMs)
        val api = ThingiverseApi(token)
        // 3MF > STL > OBJ (a API lista só os formatos suportados).
        val files = if (chosen?.thingFile != null) listOf(chosen.thingFile) else api.files(thingId).filter { it.supported }
            .sortedByDescending { DownloadButtons.kindOf(it.name, null).priority }
        if (files.isEmpty()) return FetchEnd.Fallback(AppText.get("O Thingiverse não listou arquivos STL/3MF para este modelo."))
        if (allowAsk && chosen == null && files.size > 1 && files.map { DownloadButtons.kindOf(it.name, null) }.distinct().size < files.size) {
            return FetchEnd.Ask(files.take(20).mapIndexed { i, f -> AutoPrintOption(f.name, DownloadButtons.kindOf(f.name, null), recommended = i == 0, thingFile = f) })
        }
        var reason: String? = null
        for (file in files.take(3)) {
            sink.status(AppText.get("Baixando {0}…", DownloadButtons.kindOf(file.name, null).label), PrintStep.DOWNLOAD, 0f)
            val dest = File(downloadDir.apply { mkdirs() }, "auto-${UUID.randomUUID()}.bin")
            try {
                api.download(file, dest)
                when (val out = validateAndAccept(r, dest, file.name, null, r.pageUrl, sink)) {
                    FetchOutcome.Done -> return FetchEnd.Done
                    is FetchOutcome.End -> return out.end
                    is FetchOutcome.Rejected -> reason = out.reason // tenta o próximo arquivo da lista
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { dest.delete() }
            }
        }
        return FetchEnd.Failed((reason ?: AppText.get("Nenhum arquivo do Thingiverse serviu.")) + AppText.get(" Tente de novo ou abra a página."))
    }

    /**
     * Cadeia de plano B: acha o arquivo na página oculta, baixa, VALIDA o conteúdo e, se não servir
     * (HTML, vazio, 3MF só com G-code...), tenta o próximo tipo (3MF → STL → OBJ → ZIP → qualquer). Login e
     * verificação voltam ao chamador (site visível).
     */
    private suspend fun chain(r: AutoPrintRequest, chosen: AutoPrintOption?, first: Found.File?, sink: Sink, allowAsk: Boolean, budgetMs: Long): FetchEnd {
        val failed = LinkedHashSet<DownloadKind>()
        var reason: String? = null
        var preset = first
        var attempts = 0
        while (attempts < MAX_ATTEMPTS) {
            attempts++
            val found: Found = preset ?: findFile(r, chosen, FallbackChain.excluded(failed), allowAsk = allowAsk,
                report = { msg -> sink.status(msg) }, budgetMs = budgetMs)
            preset = null
            when (found) {
                is Found.File -> when (val out = fetchValidated(r, found, sink)) {
                    FetchOutcome.Done -> return FetchEnd.Done
                    is FetchOutcome.End -> return out.end
                    is FetchOutcome.Rejected -> {
                        if (r.profileId != null) return FetchEnd.Failed(out.reason)
                        reason = out.reason
                        failed += FallbackChain.kindOfCapture(found.url, found.mime, found.contentDisposition)
                        if (FallbackChain.next(failed) == null) break
                        sink.status(AppText.get("Procurando outro formato…"))
                    }
                }
                is Found.Login -> return FetchEnd.Login(found.url)
                is Found.Verify -> return FetchEnd.Verify(found.url)
                is Found.Ask -> return FetchEnd.Ask(found.options)
                // Já tentamos outro formato antes? Então o erro útil é o do arquivo recusado.
                is Found.Nothing -> if (failed.isEmpty()) return FetchEnd.Fallback(found.reason) else break
            }
        }
        return FetchEnd.Failed((reason ?: AppText.get("O site não entregou um arquivo 3MF ou STL válido.")) + AppText.get(" Tente de novo ou abra a página."))
    }

    /** Resultado de baixar+validar UM arquivo capturado. */
    private sealed class FetchOutcome {
        data object Done : FetchOutcome()
        data class End(val end: FetchEnd) : FetchOutcome()
        data class Rejected(val reason: String) : FetchOutcome()
    }

    private suspend fun findFile(
        r: AutoPrintRequest,
        chosen: AutoPrintOption?,
        excludeKinds: Set<DownloadKind>,
        allowAsk: Boolean,
        report: ((String) -> Unit)?,
        budgetMs: Long,
    ): Found {
        val name = r.source.label
        return loader.session(r.source) {
            val captures = armDownloads()
            val deadline = clock() + budgetMs
            open(r.pageUrl)
            report?.invoke(AppText.get("Procurando o arquivo…"))
            val driver = object : PageDriver {
                override val currentUrl: String? get() = this@session.currentUrl
                override suspend fun eval(script: String): String? = this@session.eval(script)
                override fun pollCapture(): Capture? = captures.tryReceive().getOrNull()
                override suspend fun awaitCapture(timeoutMs: Long): Capture? =
                    withTimeoutOrNull(timeoutMs) { captures.receiveCatching().getOrNull() }
            }
            val steps = DownloadSteps(scripts.download, clock, progress = { msg -> report?.invoke(msg) }, siteScript = scripts::site, onProfiles = { list, target ->
                rememberVersions(r, list, target)
            })
            when (val res = steps.run(driver, name, deadline, chosenProfile = chosen?.profileIndex, chosenLabel = chosen?.buttonLabel, allowAsk = allowAsk, excludeKinds = excludeKinds, chosenProfileId = if (chosen == null) r.profileId else null)) {
                is StepResult.Got -> toFound(res.capture)
                is StepResult.Login -> Found.Login(res.url.ifBlank { r.pageUrl })
                is StepResult.Verify -> Found.Verify(res.url.ifBlank { r.pageUrl })
                is StepResult.AskProfile -> Found.Ask(profileOptions(res.profiles, res.recommended))
                is StepResult.AskFile -> Found.Ask(
                    res.options.mapIndexed { idx, b ->
                        AutoPrintOption(b.candidate.label.take(80), b.kind, recommended = idx == 0, buttonLabel = DownloadButtons.norm(b.candidate.label))
                    },
                )
                is StepResult.Nothing -> Found.Nothing(res.reason)
            }
        }
    }

    private fun toFound(c: Capture): Found = when (c) {
        is Capture.File -> Found.File(c.url, c.userAgent, c.contentDisposition, c.mime, c.pageUrl)
        is Capture.SlicerFile -> Found.File(c.url, null, null, null, c.pageUrl)
        is Capture.Login -> Found.Login(c.url)
    }

    /** Baixa por HTTP direto (OkHttp) com UA/cookies da sessão do site, mostrando bytes; depois valida. */
    private suspend fun fetchValidated(r: AutoPrintRequest, f: Found.File, sink: Sink): FetchOutcome {
        if (f.url.startsWith("blob:", ignoreCase = true) || !CatalogRules.isAllowedDownloadUrl(f.url)) {
            // Blob/links fora de https: o navegador visível faz a captura (mesmas regras de sempre).
            return FetchOutcome.End(FetchEnd.Fallback(AppText.get("o site entrega o arquivo de um jeito que só funciona na página visível")))
        }
        val label = FallbackChain.kindOfCapture(f.url, f.mime, f.contentDisposition).label
        sink.status(AppText.get("Baixando {0}…", label), PrintStep.DOWNLOAD, 0f)
        // Cookie da sessão do site: só para o MESMO host da página; usado só nesta requisição.
        val page = f.pageUrl ?: r.pageUrl
        val cookie = withContext(Dispatchers.Main) {
            if (CatalogRules.sameHost(f.url, page)) runCatching { CookieManager.getInstance().getCookie(f.url) }.getOrNull() else null
        }
        val guessed = CatalogRules.safeFileName(URLUtil.guessFileName(f.url, f.contentDisposition, f.mime), f.url)
        val dest = File(downloadDir.apply { mkdirs() }, "auto-${UUID.randomUUID()}.part.bin")
        try {
            val result = downloader.download(
                url = f.url, dest = dest, maxBytes = CatalogRules.MAX_DOWNLOAD_BYTES,
                plainHeaders = f.userAgent?.let { mapOf("User-Agent" to it) } ?: emptyMap(),
                sensitiveHeaders = cookie?.takeIf { it.isNotBlank() }?.let { mapOf("Cookie" to it) } ?: emptyMap(),
                onProgress = { done, total ->
                    val pct = total?.let { (done * 100 / it).toInt().coerceIn(0, 100) }
                    sink.status(
                        if (pct != null) "Baixando $label… $pct%" else AppText.get("Baixando {0}… {1}", label, DownloadText.megabytes(done)),
                        PrintStep.DOWNLOAD,
                        total?.let { (done.toFloat() / it).coerceIn(0f, 1f) },
                    )
                },
            )
            if (result.httpLoginLike()) return FetchOutcome.End(FetchEnd.Login(page))
            val cdName = result.contentDispositionName?.let { CatalogRules.safeFileName(it, result.finalUrl) }
            val fileName = cdName?.takeIf { ShareIntakeParser.isSupportedFileName(it) || it.endsWith(".zip", true) } ?: guessed
            return validateAndAccept(r, result.file, fileName, result.contentType, page, sink)
        } catch (e: app.qiwi.q2.android.catalog.DownloadException) {
            if (e.httpStatus == 401 || e.httpStatus == 403) return FetchOutcome.End(FetchEnd.Login(page))
            return FetchOutcome.Rejected(AppText.get("Falha no download: {0}.", e.message ?: AppText.get("erro")))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { dest.delete() }
        }
    }

    /** "Verificando arquivo…": confere o CONTEÚDO (HTML de login/erro, 3MF sem malha, ZIP) e só então entrega ao [sink]. */
    private suspend fun validateAndAccept(r: AutoPrintRequest, file: File, nameHint: String, contentType: String?, page: String, sink: Sink): FetchOutcome {
        sink.status(AppText.get("Verificando arquivo…"), PrintStep.PREPARE)
        val work = File(downloadDir.apply { mkdirs() }, "zip-work")
        val bytes = file.length()
        val verdict = withContext(Dispatchers.IO) { DownloadValidator.validate(file, nameHint, contentType, work) }
        return when (verdict) {
            is DownloadVerdict.Rejected ->
                if (verdict.needsLogin) FetchOutcome.End(FetchEnd.Login(page)) else FetchOutcome.Rejected(verdict.reason)
            is DownloadVerdict.Ok -> {
                try {
                    val ext = verdict.fileName.substringAfterLast('.', "stl")
                    sink.accept(verdict.file, FileNames.forModel(r.title, r.author, ext), bytes)
                    FetchOutcome.Done
                } finally {
                    if (verdict.extractedFromZip) withContext(NonCancellable + Dispatchers.IO) { verdict.file.delete() }
                }
            }
        }
    }

    // ---------------------------------------------------------------- teste dos sites (sem importar, sem enviar)

    /** Resultado do download de teste de UM site. */
    sealed class TestFetch {
        data class Got(val file: File, val fileName: String, val bytes: Long) : TestFetch()
        data class NeedsLogin(val reason: String) : TestFetch()
        data class NeedsVerification(val reason: String) : TestFetch()
        data class Failed(val reason: String) : TestFetch()
    }

    /**
     * Mesmo caminho do "Imprimir na Q2" (resolver → baixar → validar), mas o arquivo validado é COPIADO para
     * [keepDir] em vez de importado. Nada vai para a biblioteca nem para a impressora. Escolhas viram a recomendada.
     */
    suspend fun fetchForTest(source: CatalogSource, pageUrl: String, title: String?, keepDir: File, budgetMs: Long, onStatus: (String) -> Unit): TestFetch {
        if (job?.isActive == true) return TestFetch.Failed(AppText.get("há uma impressão em andamento"))
        preJob?.cancel()
        var got: TestFetch.Got? = null
        val sink = object : Sink {
            override fun status(message: String, step: PrintStep, fraction: Float?) = onStatus(message)
            override suspend fun accept(file: File, fileName: String, bytes: Long) {
                val dest = File(keepDir.apply { mkdirs() }, fileName)
                withContext(Dispatchers.IO) { file.copyTo(dest, overwrite = true) }
                got = TestFetch.Got(dest, fileName, bytes)
            }
        }
        val r = AutoPrintRequest(source, pageUrl, title)
        return when (val end = resolveAndFetch(r, null, sink, allowAsk = false, budgetMs = budgetMs, usePreResolved = false)) {
            FetchEnd.Done -> got ?: TestFetch.Failed(AppText.get("arquivo não chegou"))
            is FetchEnd.Login -> TestFetch.NeedsLogin(AppText.get("precisa entrar no site"))
            is FetchEnd.Verify -> TestFetch.NeedsVerification(AppText.get("site pediu verificação"))
            is FetchEnd.Ask -> TestFetch.Failed(AppText.get("o site pediu uma escolha"))
            is FetchEnd.Fallback -> TestFetch.Failed(end.reason)
            is FetchEnd.Failed -> TestFetch.Failed(end.reason)
        }
    }

    private fun app.qiwi.q2.android.catalog.DownloadResult.httpLoginLike(): Boolean = CatalogSites.isLoginUrl(finalUrl)

    private suspend fun importAndOpen(r: AutoPrintRequest, file: File, fileName: String) {
        _state.value = AutoPrintState.Working(r, AppText.get("Preparando…"), PrintStep.PREPARE)
        val origin = CatalogRules.originOf(r.pageUrl, r.source, r.title).let {
            ImportOrigin(it.source, it.canonicalUrl, it.externalId, it.profileId, r.author, r.license, r.title ?: it.title)
        }
        when (val out = importer.importFile(file, fileName, origin)) {
            is ImportOutcome.Imported -> {
                _state.value = AutoPrintState.Idle
                intake.requestQuickPrint(out.modelId)
                if (!app.qiwi.q2.android.notify.AppForeground.isForeground) notifier?.message("Baixado: ${out.title}", AppText.get("Toque para preparar e enviar à Q2."))
            }
            is ImportOutcome.Duplicate -> {
                _state.value = AutoPrintState.Idle
                intake.requestQuickPrint(out.existingModelId)
            }
            is ImportOutcome.Failed -> _state.value = AutoPrintState.Failed(r, AppText.get("Não foi possível importar \"{0}\": {1}", out.fileName, out.reason))
        }
    }

    companion object {
        const val TOTAL_TIMEOUT_MS = 20_000L
        const val PRERESOLVE_TIMEOUT_MS = 12_000L
        const val RESOLVED_TTL_MS = 5 * 60_000L
        const val MAX_ATTEMPTS = 3
        const val CLICK_WAIT_MS = 5_000L
    }
}
