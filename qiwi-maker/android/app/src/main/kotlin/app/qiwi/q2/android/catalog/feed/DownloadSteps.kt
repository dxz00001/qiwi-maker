package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Gatilho de menu (ex.: a seta do botão dividido do MakerWorld). */
data class MenuTrigger(val index: Int, val label: String)

/** Perfil de impressão listado na página (MakerWorld "Arquivos de Impressão"). */
data class ProfileOption(val index: Int, val title: String, val text: String, val rating: Double?, val count: Int?,
    val estimatedTimeSec: Long? = null, val filamentGrams: Double? = null)

/** Tudo o que o download.js devolve em 'list'. */
data class DownloadPage(
    val page: RawPage?,
    val buttons: List<ButtonCandidate>,
    val menus: List<MenuTrigger>,
    val profiles: List<ProfileOption>,
    val loginVisible: Boolean,
    val loginHref: String?,
) {
    val loginModal: Boolean get() = page?.markers?.contains("login-modal") == true
}

/** Textos limpos dos perfis (puro, testado): nome curto, especificações, nota e contagem. */
object ProfileText {
    private val SPEC_START = Regex("""(?i)\s*[-–|,(]?\s*(\d+([.,]\d+)?\s?mm\b|\d+\s*(paredes|walls?|wall loops)\b|\d+\s?%)""")
    private val PT = app.qiwi.q2.model.AppText.locale()

    /** "Clicker Coração 0.2mm camada, 2 paredes, 15% de preenchimento" → "Clicker Coração". */
    fun shortTitle(title: String): String {
        val t = title.replace(Regex("\\s+"), " ").trim()
        val cut = SPEC_START.find(t)?.range?.first?.takeIf { it > 0 } ?: t.length
        val base = t.substring(0, cut).trim().trimEnd('-', '–', '|', ',', '(', ':', ' ').ifBlank { t }
        return if (base.length > 40) base.take(38).trimEnd() + "…" else base
    }

    /** "0,2 mm · 2 paredes · 15%" (só o que o título/texto disser). */
    fun specs(text: String): String? {
        val layer = Regex("""(?i)(\d+(?:[.,]\d+)?)\s?mm""").find(text)?.groupValues?.get(1)?.replace('.', ',')
        val walls = Regex("""(?i)(\d+)\s*(?:paredes|walls?|wall loops)""").find(text)?.groupValues?.get(1)
        val infill = Regex("""(\d+)\s?%""").find(text)?.groupValues?.get(1)
        return listOfNotNull(layer?.let { "$it mm" }, walls?.let { "$it paredes" }, infill?.let { "$it%" }).joinToString(" · ").ifBlank { null }
    }

    /** Nota 0..1 (MakerWorld) ou 0..5 → "★ 4,9"; fora disso, null. */
    fun rating(r: Double?): String? {
        if (r == null || r.isNaN() || r < 0) return null
        val five = if (r <= 1.0001) r * 5 else r
        if (five > 5.0001) return null
        return "★ " + String.format(PT, "%.1f", five)
    }

    /** 2806 → "2,8 mil"; 1_250_000 → "1,3 mi". */
    fun compactCount(n: Int?): String? = when {
        n == null || n < 0 -> null
        n >= 1_000_000 -> String.format(PT, "%.1f mi", n / 1_000_000.0)
        n >= 1_000 -> String.format(PT, "%.1f mil", n / 1_000.0)
        else -> n.toString()
    }

    fun detail(p: ProfileOption): String? = listOfNotNull(
        specs(p.title + " " + p.text),
        rating(p.rating),
        compactCount(p.count)?.let { AppText.get("{0} avaliações", it) },
    ).joinToString(" · ").ifBlank { null }
}

/** Escolha do perfil recomendado (puro, testado): Q2/QIDI no título; senão melhor nota e mais avaliações. */
object ProfileRules {
    private val QIDI = Regex("\\bq2\\b|qidi", RegexOption.IGNORE_CASE)

    fun recommended(profiles: List<ProfileOption>): Int? {
        if (profiles.isEmpty()) return null
        profiles.firstOrNull { QIDI.containsMatchIn(it.text) }?.let { return it.index }
        return profiles.maxWithOrNull(compareBy<ProfileOption>({ it.rating ?: 0.0 }, { it.count ?: 0 }))?.index
    }
}

object DownloadPageParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String?): DownloadPage {
        val (page, buttons) = DownloadButtons.parse(raw)
        val root = try {
            val el = json.parseToJsonElement(raw ?: "")
            if (el is JsonPrimitive && el.isString) json.parseToJsonElement(el.content) else el
        } catch (e: Exception) { null } as? JsonObject
        fun arr(k: String) = (root?.get(k) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        val menus = arr("menus").mapNotNull { o -> o.s("i")?.toIntOrNull()?.let { MenuTrigger(it, o.s("label").orEmpty().take(80)) } }
        val profiles = arr("profiles").mapNotNull { o ->
            val i = o.s("i")?.toIntOrNull() ?: return@mapNotNull null
            ProfileOption(
                index = i,
                title = o.s("title").orEmpty().take(120),
                text = o.s("text").orEmpty().take(240),
                rating = o.s("rating")?.replace(',', '.')?.toDoubleOrNull(),
                count = CatalogExtraction.parseCount(o.s("count")),
            )
        }
        return DownloadPage(
            page = page, buttons = buttons, menus = menus.take(12), profiles = profiles.take(20),
            loginVisible = (root?.get("loginVisible") as? JsonPrimitive)?.booleanOrNull ?: false,
            loginHref = root?.s("loginHref")?.takeIf { it.startsWith("https://") },
        )
    }
}

/** Página onde o download acontece: a oculta (AutoPrint) ou a visível (navegador). */
interface PageDriver {
    val currentUrl: String?
    suspend fun eval(script: String): String?
    /** Captura já recebida (download começou), sem esperar. */
    fun pollCapture(): Capture?
    suspend fun awaitCapture(timeoutMs: Long): Capture?
}

sealed class StepResult {
    data class Got(val capture: Capture) : StepResult()
    data class Login(val url: String) : StepResult()
    data class Verify(val url: String) : StepResult()
    data class AskProfile(val profiles: List<ProfileOption>, val recommended: Int?) : StepResult()
    data class AskFile(val options: List<RankedButton>) : StepResult()
    data class Nothing(val reason: String) : StepResult()
}

/**
 * Passos do download automático, iguais na página oculta e na visível (testados com uma página falsa):
 * perfil (se houver) → botão 3MF; sem 3MF à vista, abre o menu do botão dividido e procura de novo;
 * clique sintético → espera a captura; login/verificação → devolve para o usuário resolver.
 */
class DownloadSteps(
    private val script: String,
    private val clock: () -> Long,
    private val progress: (String) -> Unit = {},
    private val waitAfterClickMs: Long = 5_000,
    private val pollMs: Long = 400,
    /** Scripts por site (assets/catalog/sites/<nome>.js); ver [app.qiwi.q2.android.catalog.feed.sites.SiteDownloads]. */
    private val siteScript: (String) -> String? = { null },
    /** Perfis vistos e o escolhido automaticamente (para a folha mostrar "Versão: … · trocar"). */
    private val onProfiles: ((List<ProfileOption>, Int?) -> Unit)? = null,
) {
    private fun call(action: String, index: Int? = null) =
        "window.__qiwiDlAction=${JsonPrimitive(action)};window.__qiwiDlIndex=${JsonPrimitive(index ?: 0)};\n$script"

    suspend fun run(
        d: PageDriver,
        siteLabel: String,
        deadline: Long,
        chosenProfile: Int? = null,
        chosenLabel: String? = null,
        allowAsk: Boolean = true,
        /** Tipos de botão que já falharam (plano B: 3MF inválido → tenta o STL). */
        excludeKinds: Set<DownloadKind> = emptySet(),
        chosenProfileId: String? = null,
    ): StepResult {
        // Estratégia específica do site (lista/API da própria página), se houver; null = fluxo genérico abaixo.
        app.qiwi.q2.android.catalog.feed.sites.SiteDownloads.forUrl(d.currentUrl)?.let { site ->
            site.run(app.qiwi.q2.android.catalog.feed.sites.SiteStepContext(d, siteLabel, deadline, clock, chosenLabel, allowAsk, excludeKinds, progress, pollMs, siteScript, chosenProfile, chosenProfileId))
                ?.let { return it }
        }
        // Never silently print another version if a chosen public profile no longer exists.
        if (chosenProfileId != null) return StepResult.Nothing(AppText.get("O site não entregou um arquivo 3MF ou STL válido."))
        val clicked = HashSet<String>()
        val menusTried = HashSet<Int>()
        var profileDone = false
        var last: DownloadPage? = null
        var round = 0
        while (clock() < deadline && round < 10) {
            round++
            d.pollCapture()?.let { return StepResult.Got(it) }
            val dp = DownloadPageParser.parse(d.eval(call("list")))
            last = dp
            dp.page?.let { p ->
                when (CatalogExtraction.classify(p, hasItems = dp.buttons.isNotEmpty())) {
                    PageKind.CHALLENGE -> return StepResult.Verify(p.url.ifBlank { d.currentUrl.orEmpty() })
                    PageKind.LOGIN -> return StepResult.Login(p.url.ifBlank { d.currentUrl.orEmpty() })
                    PageKind.OK -> Unit
                }
            }
            if (dp.loginModal) return StepResult.Login(dp.loginHref ?: d.currentUrl.orEmpty())

            // Perfis de impressão: o usuário escolhe (com um recomendado) ou já escolheu.
            if (!profileDone && dp.profiles.size >= 2) {
                if (chosenProfile == null && allowAsk) return StepResult.AskProfile(dp.profiles, ProfileRules.recommended(dp.profiles))
                val target = chosenProfile ?: ProfileRules.recommended(dp.profiles)
                onProfiles?.invoke(dp.profiles, target)
                profileDone = true
                if (target != null) {
                    progress(AppText.get("Escolhendo o perfil…"))
                    d.eval(call("profile", target))
                    delay(1_500)
                    continue
                }
            }

            val ranked = DownloadButtons.rank(dp.buttons, clicked, excludeKinds)
            val has3mf = ranked.any { it.kind == DownloadKind.THREE_MF }
            // 3MF escondido no menu do botão principal: abre o menu e procura de novo (até 2 s).
            if (!has3mf && DownloadKind.THREE_MF !in excludeKinds) {
                val menu = dp.menus.firstOrNull { it.index !in menusTried }
                if (menu != null) {
                    menusTried += menu.index
                    d.eval(call("menu", menu.index))
                    val until = minOf(deadline, clock() + 2_000)
                    while (clock() < until) {
                        delay(pollMs)
                        d.pollCapture()?.let { return StepResult.Got(it) }
                        val again = DownloadPageParser.parse(d.eval(call("list")))
                        if (DownloadButtons.rank(again.buttons, clicked, excludeKinds).any { it.kind == DownloadKind.THREE_MF }) break
                    }
                    continue
                }
            }

            val preferred = chosenLabel?.let { lbl -> ranked.firstOrNull { DownloadButtons.norm(it.candidate.label) == lbl } }
            when (val choice = if (preferred != null) DownloadChoice.Click(preferred) else DownloadButtons.choose(dp.buttons, clicked, excludeKinds)) {
                DownloadChoice.None -> {
                    if (round >= 3) break
                    delay(1_500)
                }
                is DownloadChoice.Ask -> {
                    if (allowAsk && chosenLabel == null) return StepResult.AskFile(choice.options)
                    clicked += DownloadButtons.norm(choice.options.first().candidate.label)
                    d.eval(call("click", choice.options.first().candidate.index))
                    d.awaitCapture(minOf(waitAfterClickMs, deadline - clock()).coerceAtLeast(0))?.let { return StepResult.Got(it) }
                }
                is DownloadChoice.Direct -> return StepResult.Got(Capture.File(choice.url, null, null, null, d.currentUrl))
                is DownloadChoice.Click -> {
                    clicked += DownloadButtons.norm(choice.button.candidate.label)
                    progress(AppText.get("Baixando do {0}…", siteLabel))
                    d.eval(call("click", choice.button.candidate.index))
                    d.awaitCapture(minOf(waitAfterClickMs, deadline - clock()).coerceAtLeast(0))?.let { return StepResult.Got(it) }
                    // Nada chegou: talvez o site tenha aberto o login.
                    val after = DownloadPageParser.parse(d.eval(call("list")))
                    if (after.loginModal || after.page?.loginForm == true) return StepResult.Login(after.loginHref ?: d.currentUrl.orEmpty())
                }
            }
        }
        val l = last
        return if (l != null && l.loginVisible) StepResult.Login(l.loginHref ?: d.currentUrl.orEmpty())
        else StepResult.Nothing(AppText.get("o site não entregou o arquivo a tempo"))
    }
}
