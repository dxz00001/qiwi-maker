package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource
import java.net.URLEncoder

/** Um modelo listado por uma fonte de catálogo (feed ou busca). Campos ausentes ficam null ("–" na UI). */
data class CatalogItem(
    val source: CatalogSource,
    val id: String,
    val title: String,
    val url: String,
    val imageUrl: String? = null,
    val author: String? = null,
    val likes: Int? = null,
    val downloads: Int? = null,
) {
    /** Chave única entre fontes (a mesma id pode existir em sites diferentes). */
    val key: String get() = "${source.id}:$id"
}

/** Opção de arquivo/perfil visível na página do modelo (o usuário escolhe quando há várias). */
@kotlinx.serialization.Serializable
data class CatalogFileOption(val label: String, val kind: DownloadKind)

@kotlinx.serialization.Serializable
data class CatalogDetail(
    val source: CatalogSource,
    val id: String,
    val url: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val images: List<String> = emptyList(),
    val likes: Int? = null,
    val downloads: Int? = null,
    val license: String? = null,
    val files: List<CatalogFileOption> = emptyList(),
    val community: CatalogCommunity = CatalogCommunity(),
    val variants: List<CatalogVariant> = emptyList(),
)

@kotlinx.serialization.Serializable
data class CatalogVariant(val id: String, val title: String, val image: String? = null, val plates: Int? = null,
    val printer: String? = null, val layerHeight: String? = null,
    val estimatedTimeSec: Long? = null, val filamentGrams: Double? = null)

@kotlinx.serialization.Serializable
data class CatalogReview(
    val author: String?, val text: String, val rating: Double?,
    val publishedAt: Long? = null,
    val images: List<String> = emptyList(),
    val isComment: Boolean = false,
    val replies: List<CatalogReview> = emptyList(),
    val id: String? = null,
    val avatar: String? = null,
)
@kotlinx.serialization.Serializable
data class CatalogCommunity(
    val rating: Double? = null,
    val ratingCount: Int? = null,
    val commentCount: Int? = null,
    val reviews: List<CatalogReview> = emptyList(),
    val totalRecords: Int? = null,
    val nextOffset: Int? = null,
)

data class CatalogPage(val items: List<CatalogItem>, val nextPage: Int?)

/** Seções do feed de uma fonte (página 1 = o que o site mostra na vitrine). */
enum class FeedSection { HOME }

enum class FailureKind { CHALLENGE, LOGIN, NETWORK, TIMEOUT, EMPTY, PARSE, DISABLED }

/** Falha de UMA fonte; as outras seguem funcionando. */
class CatalogSourceException(val kind: FailureKind, message: String, val pageUrl: String? = null) : Exception(message)

/** Como baixar o arquivo de um modelo desta fonte. */
sealed class DownloadPlan {
    /** Abre a página num WebView oculto e aciona o botão de download (mesma sessão do navegador). */
    data class HiddenPage(val pageUrl: String) : DownloadPlan()
    /** API oficial do Thingiverse (token do usuário). */
    data class ThingiverseApi(val thingId: Long) : DownloadPlan()
}

/** Contrato de uma fonte de catálogo nativa (MakerWorld, Printables, Creality, Thingiverse). */
interface CatalogFeedSource {
    val source: CatalogSource
    val id: String get() = source.id
    suspend fun feed(section: FeedSection, page: Int): CatalogPage
    suspend fun search(query: String, page: Int): CatalogPage
    suspend fun detail(url: String): CatalogDetail
    fun download(url: String): DownloadPlan
}

/** Endereços públicos de cada site e regras de URL (puro, testado). */
object CatalogSites {
    const val MAX_PAGES = 5

    fun feedUrl(source: CatalogSource): String = when (source) {
        CatalogSource.MAKERWORLD -> "https://makerworld.com/en"
        CatalogSource.PRINTABLES -> "https://www.printables.com/model"
        CatalogSource.CREALITY -> "https://www.crealitycloud.com/"
        CatalogSource.THINGIVERSE -> "https://www.thingiverse.com/"
    }

    fun searchUrl(source: CatalogSource, query: String): String {
        val q = URLEncoder.encode(query.trim().take(100), "UTF-8")
        return when (source) {
            CatalogSource.MAKERWORLD -> "https://makerworld.com/en/search/models?keyword=$q"
            CatalogSource.PRINTABLES -> "https://www.printables.com/search/models?q=$q"
            CatalogSource.CREALITY -> "https://www.crealitycloud.com/search?keyword=$q"
            CatalogSource.THINGIVERSE -> "https://www.thingiverse.com/search?q=$q&type=things"
        }
    }

    /** Página inicial para "Entrar" (o site leva ao login dele; o QIWI nunca digita senha). */
    fun loginStartUrl(source: CatalogSource): String = source.startUrl

    fun modelUrl(source: CatalogSource, id: String): String = when (source) {
        CatalogSource.MAKERWORLD -> "https://makerworld.com/en/models/$id"
        CatalogSource.PRINTABLES -> "https://www.printables.com/model/$id"
        CatalogSource.CREALITY -> "https://www.crealitycloud.com/model-detail/$id"
        CatalogSource.THINGIVERSE -> "https://www.thingiverse.com/thing:$id"
    }

    fun isValidId(source: CatalogSource, id: String): Boolean = when (source) {
        CatalogSource.CREALITY -> id.matches(Regex("[A-Za-z0-9_-]{4,128}"))
        else -> id.matches(Regex("\\d{1,15}"))
    }

    /** Domínios do site e das CDNs de imagem aceitos para cada fonte (sufixo de host). */
    fun allowedHostSuffixes(source: CatalogSource): List<String> = when (source) {
        CatalogSource.MAKERWORLD -> listOf("makerworld.com", "makerworld.com.cn", "bblmw.com", "bblmw.cn", "bambulab.com", "bambulab.cn")
        CatalogSource.PRINTABLES -> listOf("printables.com", "prusa3d.com")
        CatalogSource.CREALITY -> listOf("crealitycloud.com", "creality.com", "crealitycloud.cn")
        CatalogSource.THINGIVERSE -> listOf("thingiverse.com", "makerbot.com")
    }

    fun siteBase(source: CatalogSource): String = when (source) {
        CatalogSource.MAKERWORLD -> "https://makerworld.com"
        CatalogSource.PRINTABLES -> "https://www.printables.com"
        CatalogSource.CREALITY -> "https://www.crealitycloud.com"
        CatalogSource.THINGIVERSE -> "https://www.thingiverse.com"
    }

    /** Base para caminhos de imagem relativos vindos do JSON da página (ex.: Printables "media/prints/…"). */
    fun mediaBase(source: CatalogSource): String = when (source) {
        CatalogSource.PRINTABLES -> "https://media.printables.com/"
        else -> siteBase(source) + "/"
    }

    fun hostAllowed(source: CatalogSource, host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return allowedHostSuffixes(source).any { h == it || h.endsWith(".$it") }
    }

    private val LOGIN_PATH = Regex("(^|/)(login|log-in|signin|sign-in|sign_in|signup|sign-up|auth|oauth|sso|passport|account/login|user/login)(/|$|\\?)", RegexOption.IGNORE_CASE)
    private val LOGIN_HOST = Regex("^(account|accounts|auth|login|passport|sso|id)\\.", RegexOption.IGNORE_CASE)

    /** A URL é uma página de login/cadastro (do site ou do provedor de conta dele). */
    fun isLoginUrl(url: String?): Boolean {
        if (url == null) return false
        val afterScheme = url.substringAfter("://", "")
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        val path = "/" + afterScheme.substringAfter('/', "").substringBefore('#')
        return LOGIN_HOST.containsMatchIn(host) || LOGIN_PATH.containsMatchIn(path)
    }
}

/** Mistura e paginação do feed (puro, testado). */
object FeedMix {
    /** A partial DOM response must not erase a cover already learned from HTTP or a prior page. */
    fun withKnownImages(
        incoming: List<CatalogItem>,
        previous: List<CatalogItem>,
        cached: (CatalogItem) -> String? = { null },
    ): List<CatalogItem> {
        val known = previous.associate { it.key to it.imageUrl }
        return incoming.map { item ->
            if (item.imageUrl != null) item
            else (cached(item) ?: known[item.key])?.let { item.copy(imageUrl = it) } ?: item
        }
    }

    /** "Para você": intercala as fontes (1 de cada por vez), sem repetir. */
    fun interleave(lists: List<List<CatalogItem>>): List<CatalogItem> {
        val out = ArrayList<CatalogItem>()
        val seen = HashSet<String>()
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) lists.forEach { l -> l.getOrNull(i)?.let { if (seen.add(it.key)) out += it } }
        return out
    }

    /** Acrescenta uma página nova sem repetir itens; devolve a lista e quantos eram novos. */
    fun append(existing: List<CatalogItem>, page: List<CatalogItem>): Pair<List<CatalogItem>, Int> {
        val seen = existing.mapTo(HashSet()) { it.key }
        val fresh = page.filter { seen.add(it.key) }
        return (existing + fresh) to fresh.size
    }

    /** "1,2 mil", "850", null → null (UI mostra só o que existe). */
    fun compact(n: Int?): String? = when {
        n == null -> null
        n >= 1_000_000 -> String.format(app.qiwi.q2.android.util.Formatters.locale, "%.1f mi", n / 1_000_000.0).replace(",0 ", " ")
        n >= 1_000 -> String.format(app.qiwi.q2.android.util.Formatters.locale, "%.1f mil", n / 1_000.0).replace(",0 ", " ")
        else -> n.toString()
    }
}
