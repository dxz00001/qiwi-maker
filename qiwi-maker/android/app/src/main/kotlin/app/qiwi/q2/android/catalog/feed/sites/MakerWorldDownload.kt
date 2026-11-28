package app.qiwi.q2.android.catalog.feed.sites

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.ProfileOption
import app.qiwi.q2.android.catalog.feed.MakerWorldProfileEstimates
import app.qiwi.q2.android.catalog.feed.StepResult
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.JsonPrimitive as JP

/** Perfil de impressão ("Arquivos de Impressão"): um projeto 3MF do Bambu Studio. */
data class MwInstance(
    val id: String,
    val title: String,
    val printers: List<String>,
    val rating: Double?,
    val ratings: Int?,
    val downloads: Long,
    val byAuthor: Boolean,
    val isDefault: Boolean,
    val paid: Boolean,
    val estimatedTimeSec: Long? = null,
    val filamentGrams: Double? = null,
)

/** Arquivo do modelo (STL/OBJ/STEP...) quando a página o lista. */
data class MwFile(val name: String, val sizeBytes: Long?)

data class MwListing(val designId: String, val title: String?, val paid: Boolean, val instances: List<MwInstance>, val files: List<MwFile>)

data class MwLink(val status: String, val index: Int?, val http: Int?, val code: String?, val message: String?, val url: String?, val name: String?)

data class MwState(val url: String, val userAgent: String?, val loginVisible: Boolean, val listStatus: String, val listing: MwListing?, val link: MwLink?, val clickedOk: Boolean?)

/** Alvo: perfil (índice = posição em instances) ou o pacote de arquivos do modelo (índice = instances.size). */
data class MwTarget(val index: Int, val label: String, val kind: DownloadKind, val profile: Boolean, val fileName: String)

sealed class MwPlan {
    data class Fetch(val target: MwTarget) : MwPlan()
    data class AskProfile(val targets: List<MwTarget>, val recommended: Int) : MwPlan()
    data object Paid : MwPlan()
    data class OnlyStep(val names: List<String>) : MwPlan()
    /** Nada aproveitável nos dados da página: o fluxo genérico (download.js) tenta. */
    data object Unknown : MwPlan()
}

sealed class MwLinkOutcome {
    data class Url(val url: String, val name: String?) : MwLinkOutcome()
    data object Login : MwLinkOutcome()
    data class Refused(val reason: String) : MwLinkOutcome()
    data class Failed(val reason: String) : MwLinkOutcome()
}

/**
 * MakerWorld (puro e testado, exceto [run]). Sem mapeamento automatizado (anti-robô): formato do __NEXT_DATA__ e da
 * API são SUPOSIÇÕES lidas com cuidado; tudo que não bater cai no clique do menu e depois no fluxo genérico.
 * Preferência: 3MF do perfil recomendado (Q2/QIDI > autor > nota/downloads) > STL > OBJ > ZIP; STEP = "precisa do PC";
 * `.gcode.3mf` e G-code ignorados; nada pago.
 */
object MakerWorldDownload : SiteDownload {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val HOST = Regex("(^|\\.)makerworld\\.(com|com\\.cn)$", RegexOption.IGNORE_CASE)
    private val MODEL = Regex("^/([a-z]{2}(-[a-z]{2,4})?/)?models/\\d+", RegexOption.IGNORE_CASE)
    private val QIDI = Regex("\\bq2\\b|qidi", RegexOption.IGNORE_CASE)
    private val LOGIN_MSG = Regex("log ?in|sign ?in|token|unauthori|not logged|entrar|login", RegexOption.IGNORE_CASE)
    private val PAID_MSG = Regex("pay|purchase|buy|points|exclusive|compra", RegexOption.IGNORE_CASE)

    const val LIST_WAIT_MS = 6_000L
    const val LINK_WAIT_MS = 8_000L
    const val MENU_WAIT_MS = 700L

    override fun handles(url: String?): Boolean {
        val u = url ?: return false
        val host = CatalogRules.hostOf(u) ?: return false
        val path = "/" + u.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#')
        return HOST.containsMatchIn(host) && MODEL.containsMatchIn(path)
    }

    // ------------------------------------------------------------------ parse

    fun parseState(raw: String?): MwState? {
        val root = parseObj(raw) ?: return null
        if (root.s("site") != "makerworld") return null
        val list = root["list"] as? JsonObject
        val status = list?.s("status") ?: "idle"
        val link = (root["link"] as? JsonObject)?.let { l ->
            MwLink(l.s("status") ?: "idle", l.i("k"), l.i("http"), l.s("code"), l.s("msg") ?: l.s("reason"), l.s("url"), l.s("name"))
        }
        return MwState(
            url = root.s("url").orEmpty(),
            userAgent = root.s("ua")?.take(400),
            loginVisible = root.b("loginVisible") ?: false,
            listStatus = status,
            listing = if (status == "done") list?.let { parseListing(it) } else null,
            link = link,
            clickedOk = (root["clicked"] as? JsonObject)?.b("ok"),
        )
    }

    fun parseListing(o: JsonObject): MwListing? {
        val id = o.s("designId")?.takeIf { it.matches(Regex("\\d{1,15}")) } ?: return null
        val inst = (o["instances"] as? JsonArray).orEmpty().mapNotNull { e ->
            val it = e as? JsonObject ?: return@mapNotNull null
            val estimate = MakerWorldProfileEstimates.read(it)
            MwInstance(
                id = it.s("id")?.takeIf { s -> s.matches(Regex("[A-Za-z0-9_-]{1,40}")) } ?: return@mapNotNull null,
                title = it.s("title").orEmpty().take(100),
                printers = (it["printers"] as? JsonArray).orEmpty().mapNotNull { p -> (p as? JsonPrimitive)?.contentOrNull?.take(40) }.take(8),
                rating = it.d("rating"),
                ratings = it.d("ratings")?.toInt(),
                downloads = it.d("downloads")?.toLong() ?: 0L,
                byAuthor = it.b("byAuthor") ?: false,
                isDefault = it.b("isDefault") ?: false,
                paid = it.b("paid") ?: false,
                estimatedTimeSec = estimate.seconds,
                filamentGrams = estimate.grams,
            )
        }
        val files = (o["files"] as? JsonArray).orEmpty().mapNotNull { e ->
            val f = e as? JsonObject ?: return@mapNotNull null
            MwFile(f.s("name")?.take(120) ?: return@mapNotNull null, f.d("size")?.toLong())
        }
        return MwListing(id, o.s("title"), o.b("paid") ?: false, inst, files)
    }

    // ------------------------------------------------------------------ escolha

    fun extOf(name: String): String {
        val n = name.lowercase()
        return if (n.endsWith(".gcode.3mf")) "gcode.3mf" else n.substringAfterLast('.', "")
    }

    /** Tipo do pacote de arquivos do modelo: o melhor formato fatiável listado. */
    fun packageKind(files: List<MwFile>): DownloadKind? {
        val exts = files.map { extOf(it.name) }.toSet()
        return when {
            "stl" in exts -> DownloadKind.STL
            "obj" in exts -> DownloadKind.OBJ
            "3mf" in exts -> DownloadKind.THREE_MF
            "zip" in exts -> DownloadKind.ZIP
            else -> null
        }
    }

    fun isStep(name: String) = extOf(name) in setOf("step", "stp", "igs", "iges", "f3d", "scad")

    /** Perfis na ordem de recomendação: Q2/QIDI > do autor > padrão da página > nota > downloads. */
    fun rankedProfiles(l: MwListing): List<IndexedValue<MwInstance>> =
        l.instances.withIndex().filter { !it.value.paid }.sortedWith(
            compareByDescending<IndexedValue<MwInstance>> { iv -> QIDI.containsMatchIn(iv.value.title + " " + iv.value.printers.joinToString(" ")) }
                .thenByDescending { it.value.byAuthor }
                .thenByDescending { it.value.isDefault }
                .thenByDescending { it.value.rating ?: 0.0 }
                .thenByDescending { it.value.downloads },
        )

    fun targets(l: MwListing): List<MwTarget> {
        if (l.paid) return emptyList()
        val out = ArrayList<MwTarget>()
        rankedProfiles(l).forEach { (i, p) ->
            val printers = p.printers.take(2).joinToString(", ").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            out += MwTarget(i, AppText.get("Perfil 3MF: {0}{1}", p.title.ifBlank { AppText.get("Perfil {0}", i + 1) }, printers), DownloadKind.THREE_MF, true,
                safe(p.title.ifBlank { "perfil-${i + 1}" }) + ".3mf")
        }
        packageKind(l.files)?.let { k ->
            out += MwTarget(l.instances.size, AppText.get("Arquivos do modelo ({0})", k.label), k, false, safe(l.title ?: AppText.get("modelo")) + if (l.files.size == 1) "." + extOf(l.files[0].name) else ".zip")
        }
        return out.sortedByDescending { it.kind.priority }
    }

    fun plan(l: MwListing, excludeKinds: Set<DownloadKind>, chosenProfile: Int?, allowAsk: Boolean): MwPlan {
        if (l.paid) return MwPlan.Paid
        val all = targets(l)
        chosenProfile?.let { c -> all.firstOrNull { it.profile && it.index == c }?.let { return MwPlan.Fetch(it) } }
        val ok = all.filter { it.kind !in excludeKinds }
        val top = ok.firstOrNull()
        if (top == null) {
            val steps = l.files.filter { isStep(it.name) }.map { it.name }
            if (all.isEmpty() && l.instances.isEmpty() && steps.isNotEmpty()) return MwPlan.OnlyStep(steps)
            if (l.instances.isNotEmpty() && l.instances.all { it.paid } && packageKind(l.files) == null) return MwPlan.Paid
            return MwPlan.Unknown
        }
        val profiles = ok.filter { it.profile }
        if (top.profile && allowAsk && chosenProfile == null && profiles.size > 1) return MwPlan.AskProfile(profiles.take(20), top.index)
        return MwPlan.Fetch(top)
    }

    fun selectedProfile(l: MwListing, id: String): MwTarget? {
        val index = l.instances.indexOfFirst { it.id == id }
        return targets(l).firstOrNull { it.profile && it.index == index }
    }

    fun profileOptions(l: MwListing, targets: List<MwTarget>): List<ProfileOption> = targets.mapNotNull { t ->
        val p = l.instances.getOrNull(t.index) ?: return@mapNotNull null
        val text = listOfNotNull(
            p.printers.take(3).joinToString(", ").ifBlank { null },
            p.rating?.let { "nota ${"%.1f".format(java.util.Locale.ROOT, it)}" },
            p.downloads.takeIf { it > 0 }?.let { "$it downloads" },
            if (p.byAuthor) AppText.get("do autor") else null,
        ).joinToString(" · ")
        ProfileOption(t.index, p.title.ifBlank { AppText.get("Perfil {0}", t.index + 1) }, text, p.rating, p.downloads.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            p.estimatedTimeSec, p.filamentGrams)
    }

    fun linkOutcome(link: MwLink): MwLinkOutcome {
        val msg = link.message.orEmpty()
        return when {
            link.status == "error" -> MwLinkOutcome.Failed(msg.ifBlank { AppText.get("erro ao pedir o link") })
            link.http == 401 || link.http == 403 -> MwLinkOutcome.Login
            link.url != null && CatalogRules.isAllowedDownloadUrl(link.url) && !link.url.lowercase().substringBefore('?').endsWith(".gcode.3mf") ->
                MwLinkOutcome.Url(link.url, link.name?.takeIf { it.isNotBlank() })
            LOGIN_MSG.containsMatchIn(msg) -> MwLinkOutcome.Login
            PAID_MSG.containsMatchIn(msg) -> MwLinkOutcome.Refused(AppText.get("O MakerWorld pediu compra/pontos para este arquivo (o QIWI Maker não compra nada)."))
            else -> MwLinkOutcome.Failed(AppText.get("o MakerWorld respondeu {0} {1}", link.http ?: "?", msg).trim())
        }
    }

    fun dispositionFor(target: MwTarget, apiName: String?): String {
        val name = apiName?.takeIf { n -> Regex("\\.(3mf|stl|obj|zip)$", RegexOption.IGNORE_CASE).containsMatchIn(n) } ?: target.fileName
        return "attachment; filename=\"${safe(name)}\""
    }

    private fun safe(s: String) = s.replace(Regex("[\"\\\\/\\r\\n]"), "_").trim().take(120).ifEmpty { AppText.get("modelo") }

    // ------------------------------------------------------------------ execução

    private fun call(script: String, action: String, index: Int = 0) =
        "window.__qiwiDlAction=${JP(action)};window.__qiwiDlIndex=${JP(index)};\n$script"

    override suspend fun run(ctx: SiteStepContext): StepResult? {
        val script = ctx.siteScript("makerworld") ?: return null
        val d = ctx.driver
        val page = d.currentUrl.orEmpty()
        var st = parseState(d.eval(call(script, "mw-list"))) ?: return null
        val listUntil = minOf(ctx.deadline, ctx.clock() + LIST_WAIT_MS)
        while (st.listStatus == "pending" || st.listStatus == "idle") {
            if (ctx.clock() >= listUntil) return null
            delay(ctx.pollMs)
            st = parseState(d.eval(call(script, if (st.listStatus == "idle") "mw-list" else "mw-poll"))) ?: return null
        }
        val listing = st.listing ?: return null

        val selectedIndex = ctx.chosenProfileId?.let { selectedProfile(listing, it)?.index ?: -1 }
        if (selectedIndex != null && selectedIndex < 0)
            return StepResult.Nothing(AppText.get("O site não entregou um arquivo 3MF ou STL válido."))
        val target = when (val p = plan(listing, ctx.excludeKinds, selectedIndex ?: ctx.chosenProfile, ctx.allowAsk)) {
            MwPlan.Paid -> return StepResult.Nothing(AppText.get("este modelo é pago no MakerWorld (o QIWI Maker não compra nada)"))
            is MwPlan.OnlyStep -> return StepResult.Nothing(AppText.get("este modelo só tem arquivo STEP ({0}): precisa do PC — o fatiador do celular não lê STEP", p.names.first()))
            MwPlan.Unknown -> return null
            is MwPlan.AskProfile -> return StepResult.AskProfile(profileOptions(listing, p.targets), p.recommended)
            is MwPlan.Fetch -> p.target
        }

        // (b) link pela API da própria página (sessão do usuário; o token não sai da página).
        ctx.progress(AppText.get("Pedindo o link do {0} ao {1}…", target.kind.label, ctx.siteLabel))
        st = parseState(d.eval(call(script, "mw-link", target.index))) ?: return null
        val linkUntil = minOf(ctx.deadline, ctx.clock() + LINK_WAIT_MS)
        while (st.link?.index != target.index || st.link?.status == "pending") {
            if (ctx.clock() >= linkUntil) break
            delay(ctx.pollMs)
            st = parseState(d.eval(call(script, "mw-poll"))) ?: break
        }
        val link = st.link?.takeIf { it.index == target.index && it.status != "pending" }
        when (val out = link?.let { linkOutcome(it) }) {
            is MwLinkOutcome.Url -> return StepResult.Got(Capture.File(out.url, st.userAgent, dispositionFor(target, out.name), null, page))
            MwLinkOutcome.Login -> return StepResult.Login(page)
            is MwLinkOutcome.Refused -> return StepResult.Nothing(out.reason)
            is MwLinkOutcome.Failed, null -> Unit
        }

        // (c) menu do botão dividido → "Baixar 3MF" / "Baixar arquivos STL/CAD" (o perfil é o selecionado na página).
        if (ctx.clock() < ctx.deadline) {
            ctx.progress(AppText.get("Abrindo o menu de download…"))
            val opened = parseState(d.eval(call(script, "mw-open-menu")))?.clickedOk == true
            if (opened) {
                delay(MENU_WAIT_MS)
                val pickAction = if (target.profile) "mw-pick-3mf" else "mw-pick-stl"
                if (parseState(d.eval(call(script, pickAction)))?.clickedOk == true) {
                    d.awaitCapture(minOf(5_000L, ctx.deadline - ctx.clock()).coerceAtLeast(0))?.let { return StepResult.Got(it) }
                }
            }
        }
        // (d) fluxo genérico (detecta modal de login, perfis, menu) e, por fim, a página visível.
        return null
    }

    // ------------------------------------------------------------------ JSON

    private fun parseObj(raw: String?): JsonObject? = try {
        val el = json.parseToJsonElement(raw ?: return null)
        (if (el is JsonPrimitive && el.isString) json.parseToJsonElement(el.content) else el) as? JsonObject
    } catch (e: Exception) { null }

    private fun JsonObject.p(k: String): JsonPrimitive? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.s(k: String): String? = p(k)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.b(k: String): Boolean? = p(k)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
    private fun JsonObject.d(k: String): Double? = p(k)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    private fun JsonObject.i(k: String): Int? = d(k)?.toInt()
}
