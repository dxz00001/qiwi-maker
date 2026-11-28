package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Modo do auxiliar de cookies (assets/catalog/consent.js). */
enum class ConsentMode(val js: String) { REJECT_FIRST("reject_first"), ACCEPT("accept"), DETECT("detect") }

sealed class ConsentResult {
    data object Rejected : ConsentResult()
    data object Accepted : ConsentResult()
    /** Há aviso de cookies cobrindo a página, mas nenhum botão visível (a barra "Cookies: aceitar e continuar" resolve). */
    data object OverlayNoButton : ConsentResult()
    /** Só detectou (modo "Eu decido"). */
    data object Overlay : ConsentResult()
    data object None : ConsentResult()

    val blocksPage: Boolean get() = this is OverlayNoButton || this is Overlay
}

/** Política e leitura do auxiliar de consentimento (puro, testado). Nunca toca em desafio anti-robô, CAPTCHA ou login. */
object ConsentHelper {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** "Aceitar cookies sozinho" ligado = rejeita/"somente necessários" se existir, senão aceita; desligado = só detecta. */
    fun modeFor(auto: Boolean): ConsentMode = if (auto) ConsentMode.REJECT_FIRST else ConsentMode.DETECT

    fun script(js: String, mode: ConsentMode): String = "window.__qiwiConsentMode=\"${mode.js}\";\n$js"

    /** Resposta do evaluateJavascript (string JSON, às vezes citada duas vezes). */
    fun parse(raw: String?): ConsentResult {
        if (raw.isNullOrBlank() || raw == "null") return ConsentResult.None
        val obj = try {
            var el = json.parseToJsonElement(raw)
            if (el is JsonPrimitive && el.isString) el = json.parseToJsonElement(el.content)
            el as? JsonObject
        } catch (e: Exception) { null } ?: return ConsentResult.None
        return when ((obj["r"] as? JsonPrimitive)?.contentOrNull) {
            "clicked-reject" -> ConsentResult.Rejected
            "clicked-accept" -> ConsentResult.Accepted
            "overlay-no-button" -> ConsentResult.OverlayNoButton
            "overlay" -> ConsentResult.Overlay
            else -> ConsentResult.None
        }
    }
}

/** Preferência "Ao precisar entrar" (Configurações › Sites). */
enum class LoginPref(val id: String, private val labelSource: String) {
    ASK("ask", "Perguntar"), APP("app", "No app"), BROWSER("browser", "No navegador");
    val label: String get() = AppText.get(labelSource)

    companion object { fun of(id: String?): LoginPref = entries.firstOrNull { it.id == id } ?: ASK }
}

sealed class LoginRoute {
    data object Ask : LoginRoute()
    data object InApp : LoginRoute()
    data object InBrowser : LoginRoute()
}

object LoginChoice {
    fun route(pref: LoginPref): LoginRoute = when (pref) {
        LoginPref.ASK -> LoginRoute.Ask
        LoginPref.APP -> LoginRoute.InApp
        LoginPref.BROWSER -> LoginRoute.InBrowser
    }

    /** Linha curta que explica a diferença (o Android isola os cookies de cada app). */
    val BROWSER_NOTE: String get() = AppText.get("No navegador você já está logado, mas o app não recebe o login: baixe o arquivo lá e escolha-o aqui.")

    /** Endereço (https, do próprio site) a abrir no navegador do celular: a página do modelo, se houver, senão a inicial do site. */
    fun browserUrl(source: CatalogSource, modelUrl: String?): String {
        val ok = modelUrl?.takeIf { it.startsWith("https://", true) && CatalogSites.hostAllowed(source, CatalogRules.hostOf(it)) }
        return ok ?: CatalogSites.siteBase(source) + "/"
    }
}

/**
 * Guarda que o dono abriu uma página no navegador do celular para baixar o arquivo (puro, testado): ao
 * voltar ao app, oferece "Escolher o arquivo baixado" por até [WINDOW_MS].
 */
class ExternalBrowseTracker(private val clock: () -> Long) {
    private var openedAt: Long? = null
    private var dismissed = false

    fun opened() { openedAt = clock(); dismissed = false }
    fun dismiss() { dismissed = true; openedAt = null }
    fun shouldOffer(): Boolean {
        val t = openedAt ?: return false
        if (dismissed) return false
        if (clock() - t > WINDOW_MS) { openedAt = null; return false }
        // Só oferece depois de o app ter ido para segundo plano e voltado (a abertura em si também dispara onResume).
        return clock() - t >= MIN_AWAY_MS
    }

    companion object {
        const val WINDOW_MS = 30 * 60_000L
        const val MIN_AWAY_MS = 4_000L
        val MIME_TYPES = arrayOf(
            "model/3mf", "model/stl", "application/vnd.ms-package.3dmanufacturing-3dmodel+xml", "application/sla", "model/obj",
            "application/zip", "application/x-zip-compressed", "text/x.gcode", "application/octet-stream", "text/plain",
        )
    }
}

/** Estado de uma fonte para o dono (chip compacto; nunca bloqueia as outras). */
enum class SourceHealth { LOADING, OK, LOGIN, VERIFY, COOKIES, ERROR, OFFLINE }

enum class SourceAction(private val labelSource: String) {
    LOGIN_HERE("Entrar aqui"),
    VERIFY_HERE("Verificar aqui"),
    OPEN_BROWSER("Abrir no meu navegador"),
    RETRY("Tentar de novo"),
    HIDE_TODAY("Ocultar por hoje"),
;
    val label: String get() = AppText.get(labelSource)
}

object SourceHealthRules {
    /** [kind]/[message] da última falha; [hasItems] = ainda há lista (antiga ou parcial) na tela. */
    fun health(kind: FailureKind?, message: String?, loading: Boolean, offline: Boolean): SourceHealth = when {
        kind == null -> if (loading) SourceHealth.LOADING else SourceHealth.OK
        kind == FailureKind.LOGIN -> SourceHealth.LOGIN
        kind == FailureKind.CHALLENGE -> SourceHealth.VERIFY
        message?.startsWith(COOKIES_PREFIX) == true -> SourceHealth.COOKIES
        kind == FailureKind.NETWORK && offline -> SourceHealth.OFFLINE
        else -> SourceHealth.ERROR
    }

    const val COOKIES_PREFIX = "cookies:"

    /** Frase curta e verdadeira (sem jargão): diferencia "precisa entrar", "verificação anti-robô" e "o site mudou". */
    fun text(source: CatalogSource, health: SourceHealth, kind: FailureKind? = null): String {
        val n = if (source == CatalogSource.CREALITY) "Creality" else source.label
        return when (health) {
            SourceHealth.LOADING -> "$n: carregando"
            SourceHealth.OK -> n
            SourceHealth.LOGIN -> AppText.get("{0}: precisa entrar", n)
            SourceHealth.VERIFY -> AppText.get("{0}: verificação anti-robô", n)
            SourceHealth.COOKIES -> AppText.get("{0}: aviso de cookies", n)
            SourceHealth.OFFLINE -> AppText.get("{0}: sem internet", n)
            SourceHealth.ERROR -> when (kind) {
                FailureKind.PARSE, FailureKind.EMPTY -> AppText.get("{0}: o site mudou, não consegui ler", n)
                FailureKind.TIMEOUT -> AppText.get("{0}: demorou demais", n)
                else -> AppText.get("{0}: não respondeu", n)
            }
        }
    }

    fun actions(health: SourceHealth, loginPref: LoginPref): List<SourceAction> = when (health) {
        SourceHealth.LOGIN -> loginActions(SourceAction.LOGIN_HERE, loginPref) + SourceAction.RETRY + SourceAction.HIDE_TODAY
        SourceHealth.VERIFY -> loginActions(SourceAction.VERIFY_HERE, loginPref) + SourceAction.RETRY + SourceAction.HIDE_TODAY
        SourceHealth.COOKIES -> listOf(SourceAction.LOGIN_HERE, SourceAction.RETRY, SourceAction.HIDE_TODAY)
        SourceHealth.OFFLINE, SourceHealth.ERROR -> listOf(SourceAction.RETRY, SourceAction.HIDE_TODAY)
        SourceHealth.LOADING, SourceHealth.OK -> emptyList()
    }

    private fun loginActions(inApp: SourceAction, pref: LoginPref): List<SourceAction> = when (pref) {
        LoginPref.APP -> listOf(inApp)
        LoginPref.BROWSER -> listOf(SourceAction.OPEN_BROWSER)
        LoginPref.ASK -> listOf(inApp, SourceAction.OPEN_BROWSER)
    }

    fun hiddenToday(hiddenUntil: Map<String, Long>, now: Long): Set<String> = hiddenUntil.filterValues { it > now }.keys

    /** Fim do dia local, para "Ocultar por hoje". */
    fun endOfToday(now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        val c = java.util.Calendar.getInstance(zone).apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59); set(java.util.Calendar.SECOND, 59); set(java.util.Calendar.MILLISECOND, 999) }
        return c.timeInMillis
    }
}
