package app.qiwi.q2.android.catalog.feed.sites

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.feed.ButtonCandidate
import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.DownloadButtons
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.RankedButton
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.JsonPrimitive as JP

/** Arquivo do modelo listado por /api/cxy/v3/model/fileListPage. */
data class CrealityFile(
    val id: String,
    val name: String,
    /** Extensão sem ponto, minúscula ("stl", "3mf", "obj", "step"...). */
    val format: String,
    val sizeBytes: Long?,
    val paid: Boolean,
    val broken: Boolean = false,
)

/** Perfil de impressão (projeto 3MF do Creality Print) listado por /api/cxy/v3/model/3mfList. */
data class CrealityProfile(
    val id: String,
    val title: String,
    val printer: String?,
    val sizeBytes: Long?,
    val byAuthor: Boolean,
    val score: Double,
    val downloads: Long,
)

data class CrealityListing(
    val modelId: String,
    val title: String?,
    /** Modelo vendido (preço > 0) e não comprado: o QIWI não compra nada. */
    val paid: Boolean,
    val files: List<CrealityFile>,
    val profiles: List<CrealityProfile>,
)

/** Resposta do pedido de link (memberDownload / 3mfDownload). */
data class CrealityLink(val status: String, val index: Int?, val code: Int?, val message: String?, val url: String?)

/** Estado devolvido pelo creality.js. */
data class CrealityState(
    val url: String,
    val loggedIn: Boolean,
    val userAgent: String?,
    /** "idle" | "pending" | "done" | "error". */
    val listStatus: String,
    val listing: CrealityListing?,
    val link: CrealityLink?,
    val clicked: Boolean,
)

/** Um arquivo que dá para pedir: [index] é a numeração do creality.js (arquivos, depois perfis). */
data class CrealityTarget(
    val index: Int,
    val label: String,
    val kind: DownloadKind,
    val fileName: String,
    val profile: Boolean,
    val sizeBytes: Long?,
)

sealed class CrealityPlan {
    data class Fetch(val target: CrealityTarget) : CrealityPlan()
    data class Ask(val targets: List<CrealityTarget>) : CrealityPlan()
    data object Paid : CrealityPlan()
    /** Só há STEP/CAD: precisa do PC (o fatiador do celular não lê STEP). */
    data class OnlyStep(val names: List<String>) : CrealityPlan()
    data object Empty : CrealityPlan()
}

sealed class CrealityLinkOutcome {
    data class Url(val url: String) : CrealityLinkOutcome()
    data object Login : CrealityLinkOutcome()
    data class Refused(val reason: String) : CrealityLinkOutcome()
    data class Failed(val reason: String) : CrealityLinkOutcome()
}

/**
 * Creality Cloud (puro e testado, exceto [run]): a página lista os arquivos pela API pública e gera o link
 * só com login. Preferência para fatiar no celular: 3MF > STL > OBJ > ZIP; STEP só avisa "precisa do PC";
 * G-code e arquivos pagos são ignorados. Ver docs/integration/creality-cloud-download-map.md.
 */
object CrealityDownload : SiteDownload {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val HOST = Regex("(^|\\.)crealitycloud\\.(com|cn)$", RegexOption.IGNORE_CASE)
    private val DETAIL = Regex("/model-detail/[^/?#]+", RegexOption.IGNORE_CASE)

    /** Códigos da API (bundle do site): 0 ok, 4 token inválido, 1000005 não comprado, 1000042/1000048 limites. */
    const val CODE_OK = 0
    const val CODE_TOKEN = 4
    const val CODE_NOT_BOUGHT = 1000005
    const val CODE_NO_PERMISSION = 1000042
    const val CODE_VIP_LIMIT = 1000048

    /** Perfis 3MF oferecidos no máximo (os do autor primeiro). */
    const val MAX_PROFILES = 5
    const val LIST_WAIT_MS = 8_000L
    const val LINK_WAIT_MS = 8_000L

    override fun handles(url: String?): Boolean {
        val u = url ?: return false
        val host = CatalogRules.hostOf(u) ?: return false
        return HOST.containsMatchIn(host) && DETAIL.containsMatchIn(u.substringAfter("://").substringAfter('/', "").let { "/$it" })
    }

    // ------------------------------------------------------------------ parse

    fun parseState(raw: String?): CrealityState? {
        val root = parseObj(raw) ?: return null
        if (root.s("site") != "creality") return null
        val list = root["list"] as? JsonObject
        val status = list?.s("status") ?: "idle"
        val listing = if (status == "done") list?.let { parseListing(it) } else null
        val link = (root["link"] as? JsonObject)?.let { l ->
            CrealityLink(
                status = l.s("status") ?: "idle",
                index = l.s("k")?.toDoubleOrNull()?.toInt(),
                code = l.s("code")?.toDoubleOrNull()?.toInt(),
                message = l.s("msg") ?: l.s("reason"),
                url = l.s("url"),
            )
        }
        return CrealityState(
            url = root.s("url").orEmpty(),
            loggedIn = root.b("loggedIn") ?: false,
            userAgent = root.s("ua")?.takeIf { it.isNotBlank() }?.take(400),
            listStatus = status,
            listing = listing,
            link = link,
            clicked = (root["clicked"] as? JsonObject)?.b("ok") ?: false,
        )
    }

    /** Lista no formato do creality.js (ou da API: as chaves são as mesmas de fileListPage/3mfList). */
    fun parseListing(o: JsonObject): CrealityListing? {
        val modelId = o.s("modelId")?.takeIf { it.matches(Regex("[0-9a-f]{24}")) } ?: return null
        val group = o["group"] as? JsonObject
        val price = group?.n("totalPrice") ?: 0.0
        val groupPaid = group?.b("isPay") == true && price > 0 && group.b("isPurchased") != true
        val files = (o["files"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseFile) }
        val profiles = (o["profiles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseProfile) }
        return CrealityListing(modelId, group?.s("groupName"), groupPaid, files, profiles)
    }

    fun parseFile(f: JsonObject): CrealityFile? {
        val id = f.s("id") ?: return null
        val fmt = (f.s("fileFormat") ?: "").trim().removePrefix(".").lowercase()
            .ifEmpty { f.s("fileName")?.substringAfterLast('.', "")?.lowercase().orEmpty() }
        val price = f.n("price") ?: 0.0
        return CrealityFile(
            id = id,
            name = f.s("fileName").orEmpty().take(120),
            format = fmt,
            sizeBytes = f.n("fileSize")?.toLong(),
            paid = f.b("isPay") == true && price > 0 && f.b("isPurchased") != true,
            broken = f.b("isBroken") == true,
        )
    }

    fun parseProfile(p: JsonObject): CrealityProfile? {
        val id = p.s("id") ?: return null
        return CrealityProfile(
            id = id,
            title = (p.s("secondName") ?: p.s("name")).orEmpty().take(100),
            printer = p.s("printerName"),
            sizeBytes = p.n("size")?.toLong(),
            byAuthor = p.b("isAuth") == true,
            score = p.n("score") ?: 0.0,
            downloads = p.n("downloadCount")?.toLong() ?: 0L,
        )
    }

    // ------------------------------------------------------------------ escolha

    fun kindOfFormat(format: String): DownloadKind? = when (format.lowercase().removePrefix(".")) {
        "3mf" -> DownloadKind.THREE_MF
        "stl" -> DownloadKind.STL
        "obj" -> DownloadKind.OBJ
        "zip" -> DownloadKind.ZIP
        else -> null // step/stp/iges/gcode/imagens: o celular não fatia
    }

    fun isStep(format: String) = format.lowercase().removePrefix(".") in setOf("step", "stp", "igs", "iges", "f3d", "scad")

    /** Nome do arquivo com a extensão certa (a API às vezes manda "vanta_275" + ".stl"). */
    fun fileName(f: CrealityFile): String {
        val ext = f.format.ifEmpty { "bin" }
        val base = f.name.ifBlank { AppText.get("modelo") }
        return if (base.lowercase().endsWith(".$ext")) base else "$base.$ext"
    }

    /** Todos os alvos aceitáveis, na ordem de preferência (o primeiro é o recomendado). */
    fun targets(l: CrealityListing): List<CrealityTarget> {
        if (l.paid) return emptyList()
        val out = ArrayList<CrealityTarget>()
        l.files.forEachIndexed { i, f ->
            val kind = kindOfFormat(f.format) ?: return@forEachIndexed
            if (f.paid || f.broken) return@forEachIndexed
            out += CrealityTarget(i, "${fileName(f)}${sizeText(f.sizeBytes)}", kind, fileName(f), profile = false, sizeBytes = f.sizeBytes)
        }
        val profs = l.profiles.withIndex()
            .sortedWith(compareByDescending<IndexedValue<CrealityProfile>> { it.value.byAuthor }
                .thenByDescending { it.value.score }.thenByDescending { it.value.downloads })
            .take(MAX_PROFILES)
        profs.forEach { (j, p) ->
            val title = p.title.ifBlank { AppText.get("Perfil {0}", j + 1) }
            val printer = p.printer?.let { " ($it)" }.orEmpty()
            val author = if (p.byAuthor) AppText.get(" · do autor") else ""
            out += CrealityTarget(l.files.size + j, AppText.get("Perfil 3MF: {0}{1}{2}{3}", title, printer, author, sizeText(p.sizeBytes)), DownloadKind.THREE_MF,
                safeName(title) + ".3mf", profile = true, sizeBytes = p.sizeBytes)
        }
        // 3MF > STL > OBJ > ZIP; dentro do 3MF, os arquivos do autor vêm antes dos perfis (ordem estável).
        val sorted = out.sortedByDescending { it.kind.priority }
        // Rótulos únicos (o usuário escolhe pelo rótulo).
        val seen = HashMap<String, Int>()
        return sorted.map { t ->
            val n = (seen[DownloadButtons.norm(t.label)] ?: 0) + 1
            seen[DownloadButtons.norm(t.label)] = n
            if (n == 1) t else t.copy(label = "${t.label} #$n")
        }
    }

    fun plan(l: CrealityListing, excludeKinds: Set<DownloadKind>, chosenLabel: String?, allowAsk: Boolean): CrealityPlan {
        if (l.paid) return CrealityPlan.Paid
        val all = targets(l)
        chosenLabel?.let { lbl -> all.firstOrNull { DownloadButtons.norm(it.label) == lbl }?.let { return CrealityPlan.Fetch(it) } }
        val ok = all.filter { it.kind !in excludeKinds }
        val top = ok.firstOrNull()
        if (top == null) {
            val steps = l.files.filter { isStep(it.format) && !it.paid }.map { fileName(it) }
            if (steps.isNotEmpty() && all.isEmpty()) return CrealityPlan.OnlyStep(steps)
            if (l.files.isNotEmpty() && l.files.all { it.paid } && l.profiles.isEmpty()) return CrealityPlan.Paid
            return CrealityPlan.Empty
        }
        val same = ok.filter { it.kind == top.kind }
        return if (allowAsk && chosenLabel == null && same.size > 1) CrealityPlan.Ask(same.take(10)) else CrealityPlan.Fetch(top)
    }

    fun selectedProfile(l: CrealityListing, id: String): CrealityTarget? {
        val index = l.profiles.indexOfFirst { it.id == id }
        return if (index < 0) null else targets(l).firstOrNull { it.profile && it.index == l.files.size + index }
    }

    fun linkOutcome(link: CrealityLink): CrealityLinkOutcome = when {
        link.status == "error" -> CrealityLinkOutcome.Failed(link.message ?: AppText.get("erro ao pedir o link"))
        link.code == CODE_TOKEN -> CrealityLinkOutcome.Login
        link.code == CODE_NOT_BOUGHT -> CrealityLinkOutcome.Refused(AppText.get("Este arquivo é pago na Creality Cloud (o QIWI Maker não compra nada)."))
        link.code == CODE_NO_PERMISSION || link.code == CODE_VIP_LIMIT ->
            CrealityLinkOutcome.Refused(AppText.get("A Creality Cloud recusou o download: {0}.", link.message ?: AppText.get("limite da conta")))
        link.code == CODE_OK && link.url != null && CatalogRules.isAllowedDownloadUrl(link.url) -> CrealityLinkOutcome.Url(link.url)
        link.code == CODE_OK -> CrealityLinkOutcome.Failed(AppText.get("a Creality Cloud não devolveu um link https"))
        else -> CrealityLinkOutcome.Failed(AppText.get("a Creality Cloud respondeu {0}: {1}", link.code, link.message.orEmpty()).trim())
    }

    /** Content-Disposition sintético (nome e extensão da lista), usado até a resposta trazer o dela. */
    fun dispositionFor(t: CrealityTarget) = "attachment; filename=\"${safeName(t.fileName)}\""

    fun asButtons(targets: List<CrealityTarget>): List<RankedButton> =
        targets.map { RankedButton(ButtonCandidate(it.index, it.label, null, false), it.kind) }

    private fun safeName(s: String) = s.replace(Regex("[\"\\\\/\\r\\n]"), "_").trim().take(120).ifEmpty { AppText.get("modelo") }

    private fun sizeText(b: Long?) = b?.takeIf { it > 0 }?.let { " · " + String.format(app.qiwi.q2.model.AppText.locale(), "%.1f MB", it / 1_048_576.0) }.orEmpty()

    // ------------------------------------------------------------------ execução na página

    private fun call(script: String, action: String, index: Int = 0) =
        "window.__qiwiDlAction=${JP(action)};window.__qiwiDlIndex=${JP(index)};\n$script"

    override suspend fun run(ctx: SiteStepContext): StepResult? {
        val script = ctx.siteScript("creality") ?: return null
        val d = ctx.driver
        val page = d.currentUrl.orEmpty()
        ctx.progress(AppText.get("Lendo a lista de arquivos da Creality…"))
        var st = parseState(d.eval(call(script, "cr-list"))) ?: return null
        val listUntil = minOf(ctx.deadline, ctx.clock() + LIST_WAIT_MS)
        while (st.listStatus == "pending" || st.listStatus == "idle") {
            if (ctx.clock() >= listUntil) return null
            delay(ctx.pollMs)
            st = parseState(d.eval(call(script, if (st.listStatus == "idle") "cr-list" else "cr-poll"))) ?: return null
        }
        val listing = st.listing ?: return null // erro/sem id: o fluxo genérico tenta

        val selected = ctx.chosenProfileId?.let { selectedProfile(listing, it) }
        if (ctx.chosenProfileId != null && selected == null) return StepResult.Nothing(AppText.get("O site não entregou um arquivo 3MF ou STL válido."))
        val target = when (val p = selected?.let { CrealityPlan.Fetch(it) } ?: plan(listing, ctx.excludeKinds, ctx.chosenLabel, ctx.allowAsk)) {
            CrealityPlan.Paid -> return StepResult.Nothing(AppText.get("este modelo é pago na Creality Cloud (o QIWI Maker não compra nada)"))
            is CrealityPlan.OnlyStep -> return StepResult.Nothing(
                AppText.get("este modelo só tem arquivo STEP ({0}): precisa do PC — o fatiador do celular não lê STEP", p.names.first()))
            CrealityPlan.Empty -> return StepResult.Nothing(AppText.get("a Creality Cloud não listou arquivos 3MF/STL/OBJ para este modelo"))
            is CrealityPlan.Ask -> if (!st.loggedIn) return StepResult.Login(page) else return StepResult.AskFile(asButtons(p.targets))
            is CrealityPlan.Fetch -> p.target
        }
        // Gerar o link exige conta: sem o cookie de sessão nem tenta (a API responde "Invalid Token").
        if (!st.loggedIn) return StepResult.Login(page)

        ctx.progress(AppText.get("Pedindo o link do {0} à {1}…", target.kind.label, ctx.siteLabel))
        st = parseState(d.eval(call(script, "cr-link", target.index))) ?: return null
        val linkUntil = minOf(ctx.deadline, ctx.clock() + LINK_WAIT_MS)
        while (st.link?.index != target.index || st.link?.status == "pending") {
            if (ctx.clock() >= linkUntil) break
            delay(ctx.pollMs)
            st = parseState(d.eval(call(script, "cr-poll"))) ?: break
        }
        val link = st.link?.takeIf { it.index == target.index && it.status != "pending" }
        when (val out = link?.let { linkOutcome(it) }) {
            is CrealityLinkOutcome.Url -> return StepResult.Got(Capture.File(out.url, st.userAgent, dispositionFor(target), null, page))
            CrealityLinkOutcome.Login -> return StepResult.Login(page)
            is CrealityLinkOutcome.Refused -> return StepResult.Nothing(out.reason)
            is CrealityLinkOutcome.Failed, null -> Unit
        }
        // Plano B: o botão "Download 3MF" (o site abre o link do 3MF; arquivos soltos viram blob: e não servem).
        if (target.profile) {
            d.eval(call(script, "cr-click"))
            d.awaitCapture(minOf(5_000L, ctx.deadline - ctx.clock()).coerceAtLeast(0))?.let { return StepResult.Got(it) }
        }
        return StepResult.Nothing(AppText.get("a Creality Cloud não entregou o link do arquivo a tempo"))
    }

    // ------------------------------------------------------------------ JSON

    private fun parseObj(raw: String?): JsonObject? = try {
        val el = json.parseToJsonElement(raw ?: return null)
        (if (el is JsonPrimitive && el.isString) json.parseToJsonElement(el.content) else el) as? JsonObject
    } catch (e: Exception) { null }

    private fun JsonObject.p(k: String): JsonPrimitive? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.s(k: String): String? = p(k)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.b(k: String): Boolean? = p(k)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
    private fun JsonObject.n(k: String): Double? = p(k)?.let { it.doubleOrNull ?: it.longOrNull?.toDouble() }
}
