package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.delay
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.ThingSummary
import app.qiwi.q2.android.catalog.ThingFeed
import app.qiwi.q2.android.catalog.ThingiverseApi
import app.qiwi.q2.android.catalog.ThingiverseException
import kotlinx.serialization.json.JsonPrimitive

/** Observador de diagnóstico: cada carregamento informa URL, itens extraídos e motivo de falha. */
fun interface DiagnosticsSink {
    fun record(source: CatalogSource, url: String?, items: Int, failure: String?)
}

/**
 * Fonte lida das PÁGINAS PÚBLICAS do site (MakerWorld, Printables, Creality Cloud e Thingiverse sem
 * token) num WebView oculto. Só carrega o que a tela pede; página 2+ = rolar a mesma página.
 */
class PageCatalogSource(
    override val source: CatalogSource,
    private val loader: HiddenPageLoader,
    private val scripts: CatalogScripts,
    private val diagnostics: DiagnosticsSink,
) : CatalogFeedSource {

    companion object {
        /** Orçamento de uma carga com o WebView já nosso: acima disso vira tempo esgotado (e uma nova tentativa em segundo plano). */
        const val LOAD_BUDGET_MS = 12_000L
        const val CONSENT_FIRST_MS = 900L
        const val CONSENT_EVERY_MS = 1_500L
        const val CONSENT_MAX_RUNS = 4
        private val COMMUNITY_SCROLL_SCRIPT = """
            (function(){
              var main=document.querySelector('main,article,[role="main"]')||document.body;
              var section=main.querySelector('[itemprop="review"],#reviews,#comments,[data-testid="reviews"],[data-testid="comments"]');
              if(!section){
                var headings=main.querySelectorAll('h2,h3,[role="heading"]');
                for(var i=0;i<headings.length&&i<60;i++){
                  if(/^(reviews?|comments?|ratings?|avaliações|comentários)(\s|\(|$)/i.test((headings[i].textContent||'').trim())){section=headings[i];break;}
                }
              }
              if(section){section.scrollIntoView({block:'start'});return true;}
              return false;
            })();
        """.trimIndent()
    }

    override suspend fun feed(section: FeedSection, page: Int): CatalogPage = list(CatalogSites.feedUrl(source), page)

    override suspend fun search(query: String, page: Int): CatalogPage = list(CatalogSites.searchUrl(source, query), page)

    private suspend fun list(url: String, page: Int): CatalogPage {
        val t0 = android.os.SystemClock.elapsedRealtime()
        return try {
            // O relógio só começa quando o WebView é NOSSO (fila de espera não conta): carga travada vira tempo esgotado.
            loader.session(source) {
                try {
                    kotlinx.coroutines.withTimeout(LOAD_BUDGET_MS) { listIn(this@session, url, page) }
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    fail(FailureKind.TIMEOUT, url, AppText.get("{0} demorou demais para responder", source.label))
                }
            }
        } finally {
            app.qiwi.q2.android.util.Perf.duration("hidden_load", android.os.SystemClock.elapsedRealtime() - t0, "${source.id} page=$page")
        }
    }

    /** Extrai CEDO: lê a lista assim que há cartões estáveis, em vez de esperar o fim da página e rolagens fixas. */
    private suspend fun listIn(s: HiddenPageLoader.Session, url: String, page: Int): CatalogPage = with(s) {
        val started = android.os.SystemClock.elapsedRealtime()
        fun elapsed() = android.os.SystemClock.elapsedRealtime() - started
        val sameDoc = page > 1 && currentKey == url && ReadinessPolicy.matchesRequest(source, url,
            ReadinessPolicy.parseProbe(eval(ReadinessPolicy.PROBE_SCRIPT))?.url)
        if (!sameDoc) {
            val o = startOpen(url)
            if (o.error != null && o.error != "tempo esgotado") fail(FailureKind.NETWORK, url, o.error)
        }
        // 1) Espera (poll leve) até haver cartões suficientes e estáveis; página 2+ = rola e espera crescer.
        val history = ArrayList<Int>()
        var completeAt: Long? = null
        // Aviso de cookies cobrindo a página: o auxiliar aceita/rejeita (ou só detecta, se o dono decide).
        var consentRuns = 0
        var lastConsentAt = -CONSENT_EVERY_MS
        var consent: ConsentResult = ConsentResult.None
        suspend fun consentTick() {
            if (consentRuns >= CONSENT_MAX_RUNS || elapsed() - lastConsentAt < CONSENT_EVERY_MS) return
            lastConsentAt = elapsed(); consentRuns++
            val r = ConsentHelper.parse(eval(ConsentHelper.script(scripts.consent, ConsentHelper.modeFor(scripts.consentAuto))))
            if (r !is ConsentResult.None) consent = r
            if (r is ConsentResult.Rejected || r is ConsentResult.Accepted) lastConsentAt = elapsed() + CONSENT_EVERY_MS // clicou: dá tempo da página reagir
        }
        suspend fun growToPage() {
            while (scrolls < page - 1) {
                val before = ReadinessPolicy.parseProbe(eval(ReadinessPolicy.PROBE_SCRIPT))?.cards ?: 0
                scrollToEnd()
                val until = elapsed() + ReadinessPolicy.GROW_WAIT_MS
                while (elapsed() < until) {
                    delay(ReadinessPolicy.POLL_MS)
                    if ((ReadinessPolicy.parseProbe(eval(ReadinessPolicy.PROBE_SCRIPT))?.cards ?: 0) > before) break
                }
            }
        }
        if (sameDoc) growToPage() else {
            while (true) {
                val p = ReadinessPolicy.parseProbe(eval(ReadinessPolicy.PROBE_SCRIPT))
                val current = p != null && ReadinessPolicy.matchesRequest(source, url, p.url)
                if (current) {
                    history += requireNotNull(p).cards
                    if (p.complete && completeAt == null) completeAt = elapsed()
                } else {
                    history.clear(); completeAt = null
                }
                if (current && (history.lastOrNull() ?: 0) < ReadinessPolicy.MIN_CARDS && elapsed() >= CONSENT_FIRST_MS) consentTick()
                val st = state
                if (st.error != null && history.lastOrNull().let { it == null || it == 0 }) fail(FailureKind.NETWORK, url, st.error)
                if (ReadinessPolicy.shouldExtract(history, elapsed(), completeAt?.let { elapsed() - it })) break
                delay(ReadinessPolicy.POLL_MS)
            }
            if (page > 1) growToPage()
        }
        // 2) Extração completa; rolagem adaptativa só enquanto aparecem mais fotos.
        var raw = eval(extractScript("feed"))
        val document = CatalogExtraction.parseRaw(raw)
        if (document != null && !ReadinessPolicy.matchesRequest(source, url, document.url)) {
            when (CatalogExtraction.classify(document, false)) {
                PageKind.CHALLENGE -> fail(FailureKind.CHALLENGE, document.url, AppText.get("{0} pede verificação", source.label))
                PageKind.LOGIN -> fail(FailureKind.LOGIN, document.url, "${source.label} pediu login")
                PageKind.OK -> fail(FailureKind.TIMEOUT, url, AppText.get("{0} demorou demais para responder", source.label))
            }
        }
        var result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { CatalogExtraction.normalize(source, raw) }
        if (page <= 1 && result is ExtractResult.Items) {
            val withImages = ArrayList<Int>()
            var steps = 0
            withImages += result.items.count { it.imageUrl != null }
            while (ReadinessPolicy.shouldScrollMore(withImages, result.let { (it as ExtractResult.Items).items.size }, steps)) {
                steps++
                scrollStep(steps)
                delay(ReadinessPolicy.IMAGE_SCROLL_WAIT_MS)
                raw = eval(extractScript("feed"))
                val again = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { CatalogExtraction.normalize(source, raw) }
                if (again is ExtractResult.Items) { result = again; withImages += again.items.count { it.imageUrl != null } } else break
            }
            scrollTop()
        }
        app.qiwi.q2.android.util.Perf.duration("hidden_extract", elapsed(), "${source.id} page=$page items=${(result as? ExtractResult.Items)?.items?.size ?: 0}")
        when (val r = result) {
            is ExtractResult.Items -> {
                diagnostics.record(source, r.pageUrl, r.items.size, null)
                CatalogPage(r.items, if (page < CatalogSites.MAX_PAGES) page + 1 else null)
            }
            is ExtractResult.Challenge -> fail(FailureKind.CHALLENGE, r.pageUrl, AppText.get("{0} pede verificação", source.label))
            is ExtractResult.Login -> fail(FailureKind.LOGIN, r.pageUrl, "${source.label} pediu login")
            is ExtractResult.Empty ->
                if (consent.blocksPage) fail(FailureKind.EMPTY, r.pageUrl ?: url, SourceHealthRules.COOKIES_PREFIX + AppText.get(" o aviso de cookies cobre a página"))
                else fail(FailureKind.EMPTY, r.pageUrl ?: url, r.reason)
            is ExtractResult.Invalid -> fail(if (raw == null) FailureKind.TIMEOUT else FailureKind.PARSE, currentUrl ?: url, r.reason)
        }
    }

    override suspend fun detail(url: String): CatalogDetail = loadDetail(url, community = false)

    /** Publish validated browser metadata while the page is still enriching its gallery/profiles. */
    suspend fun progressiveDetail(url: String, onPartial: (CatalogDetail) -> Unit): CatalogDetail =
        loadDetail(url, community = false, onPartial = onPartial)

    /** User-requested public feedback: wait briefly for a lazy section without clicking or authenticating. */
    suspend fun communityDetail(url: String): CatalogDetail = loadDetail(url, community = true)

    private suspend fun loadDetail(url: String, community: Boolean, onPartial: ((CatalogDetail) -> Unit)? = null): CatalogDetail {
        // Count waiting for a busy browser slot too: queued enrichment must not exceed the
        // page's deadline before its own JavaScript budget even starts.
        val detail = loadDetailWithinBudget(source, url, LOAD_BUDGET_MS, onPartial) { recordPartial ->
            loader.session(source) {
            val o = startOpen(url)
            if (!o.finished && o.error != null && o.error != "tempo esgotado") fail(FailureKind.NETWORK, url, o.error)
            if (CatalogExtraction.idAndUrl(source, url) == null) fail(FailureKind.PARSE, url, AppText.get("Link inválido."))
            var feedbackDeadline: Long? = null
            var result: CatalogDetail? = null
            while (result == null) {
                val candidate = eval(extractScript("detail"))
                val documentFinished = state.finished
                val ready = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    CatalogExtraction.normalizeLoadedDetail(source, candidate, url, documentFinished)
                }
                if (ready is CatalogExtraction.DetailResult.Ok) {
                    recordPartial(ready.detail)
                    if (ready.detail.images.isNotEmpty() &&
                        (ready.detail.variants.isNotEmpty() || ready.detail.images.size > 1 || state.finished)) {
                        if (!community || ready.detail.community.reviews.isNotEmpty() ||
                            android.os.SystemClock.elapsedRealtime() >= (feedbackDeadline ?: Long.MAX_VALUE)) {
                            result = ready.detail
                        } else if (feedbackDeadline == null) {
                            eval(COMMUNITY_SCROLL_SCRIPT)
                            feedbackDeadline = android.os.SystemClock.elapsedRealtime() + 3000
                        }
                    }
                }
                if (ready is CatalogExtraction.DetailResult.Challenge) fail(FailureKind.CHALLENGE, ready.pageUrl, AppText.get("{0} pede verificação", source.label))
                if (ready is CatalogExtraction.DetailResult.Login) fail(FailureKind.LOGIN, ready.pageUrl, "${source.label} pediu login")
                if (state.error != null && ready == null) fail(FailureKind.NETWORK, url, state.error!!)
                if (result == null) delay(200)
            }
            result
            }
        }
        diagnostics.record(source, url, 1, null)
        return detail
    }

    override fun download(url: String): DownloadPlan = DownloadPlan.HiddenPage(url)

    private fun extractScript(mode: String) = "window.__qiwiMode=${JsonPrimitive(mode)};\n" + scripts.extract

    private fun fail(kind: FailureKind, url: String?, reason: String): Nothing {
        diagnostics.record(source, url, 0, reason)
        throw CatalogSourceException(kind, reason, url)
    }
}

/** Thingiverse pela API oficial (quando o usuário salvou um token). */
class ThingiverseApiSource(
    private val api: ThingiverseApi,
    private val diagnostics: DiagnosticsSink,
) : CatalogFeedSource {
    override val source = CatalogSource.THINGIVERSE

    override suspend fun feed(section: FeedSection, page: Int): CatalogPage = call("feed") {
        val r = api.feed(ThingFeed.POPULAR, page)
        CatalogPage(r.items.map(::item), if (r.items.isNotEmpty() && page < CatalogSites.MAX_PAGES) page + 1 else null)
    }

    override suspend fun search(query: String, page: Int): CatalogPage = call("search") {
        val r = api.search(query, page)
        CatalogPage(r.items.map(::item), if (r.items.isNotEmpty() && page < CatalogSites.MAX_PAGES) page + 1 else null)
    }

    override suspend fun detail(url: String): CatalogDetail = call("thing") {
        val id = idOf(url) ?: throw CatalogSourceException(FailureKind.PARSE, AppText.get("link do Thingiverse sem número do modelo"), url)
        val t = api.thing(id)
        val files = runCatching { api.files(id) }.getOrDefault(emptyList()).filter { it.supported }
        CatalogDetail(
            source = source, id = id.toString(), url = t.publicUrl ?: CatalogSites.modelUrl(source, id.toString()),
            title = t.name, author = t.creator, description = t.description?.replace(Regex("<[^>]+>"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.take(600),
            images = listOfNotNull(t.thumbnailUrl), license = t.license,
            files = files.map { CatalogFileOption(it.name, DownloadButtons.kindOf(it.name, null)) },
        )
    }

    override fun download(url: String): DownloadPlan =
        idOf(url)?.let { DownloadPlan.ThingiverseApi(it) } ?: DownloadPlan.HiddenPage(url)

    private fun item(t: ThingSummary) = CatalogItem(
        source = source, id = t.id.toString(), title = t.name,
        url = t.publicUrl ?: CatalogSites.modelUrl(source, t.id.toString()),
        imageUrl = t.thumbnailUrl, author = t.creator, likes = t.likeCount,
    )

    private suspend fun <T> call(what: String, block: suspend () -> T): T = try {
        block().also { diagnostics.record(source, "api.thingiverse.com/$what", (it as? CatalogPage)?.items?.size ?: 1, null) }
    } catch (e: ThingiverseException) {
        diagnostics.record(source, "api.thingiverse.com/$what", 0, e.message)
        throw CatalogSourceException(if (e.httpStatus == 401 || e.httpStatus == 403) FailureKind.LOGIN else FailureKind.NETWORK, e.message ?: AppText.get("falha no Thingiverse"))
    }

    companion object {
        fun idOf(url: String): Long? = Regex("thing:(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()
    }
}
