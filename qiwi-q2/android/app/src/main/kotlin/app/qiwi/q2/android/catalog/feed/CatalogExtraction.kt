package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.domain.catalog.CatalogLinkParser
import app.qiwi.q2.domain.catalog.LinkParseResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Estado da página carregada (o QIWI NUNCA tenta contornar verificação anti-robô). */
enum class PageKind { OK, CHALLENGE, LOGIN }

/** Imagem candidata com a largura conhecida (srcset/naturalWidth; 0 = desconhecida). */
data class RawImage(val src: String, val width: Int)

data class RawNumber(val text: String, val hint: String)

data class RawAnchor(
    val href: String,
    val title: String?,
    val images: List<RawImage>,
    val author: String?,
    val numbers: List<RawNumber>,
)

/** O que o extract.js devolve: candidatos BRUTOS; filtragem e validação ficam em Kotlin. */
data class RawPage(
    val url: String,
    val title: String,
    val markers: Set<String>,
    val loginForm: Boolean,
    val embedded: List<String>,
    val anchors: List<RawAnchor>,
    val meta: Map<String, String>,
    val gallery: List<RawImage>,
    val files: List<String>,
    val license: String?,
)

sealed class ExtractResult {
    data class Items(val items: List<CatalogItem>, val pageUrl: String) : ExtractResult()
    data class Challenge(val pageUrl: String) : ExtractResult()
    data class Login(val pageUrl: String) : ExtractResult()
    data class Empty(val reason: String, val pageUrl: String?) : ExtractResult()
    data class Invalid(val reason: String) : ExtractResult()
}

/**
 * Normalização pura das páginas dos catálogos (testada em CatalogExtractionTest):
 * filtra, deduplica por id, valida URLs (https, mesmo site/CDN) e escolhe a melhor imagem.
 */
object CatalogExtraction {
    const val MAX_RAW_CHARS = 2_000_000
    const val MAX_ITEMS = 60
    private const val MAX_NODES = 200_000
    private const val MAX_DEPTH = 40

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val CHALLENGE_TITLE = Regex(
        "just a moment|verify you are human|attention required|are you a robot|checking your browser|um momento|verifique se você é humano|security check|captcha",
        RegexOption.IGNORE_CASE,
    )

    // ------------------------------------------------------------------ entrada bruta

    /** Lê o JSON devolvido pelo evaluateJavascript (pode vir como string JSON citada). */
    fun parseRaw(text: String?): RawPage? {
        if (text.isNullOrBlank() || text.length > MAX_RAW_CHARS) return null
        val root = try { json.parseToJsonElement(text) } catch (e: Exception) { return null }
        val obj = when (root) {
            is JsonObject -> root
            is JsonPrimitive -> if (root.isString) {
                val inner = root.content
                if (inner.length > MAX_RAW_CHARS) return null
                try { json.parseToJsonElement(inner) as? JsonObject } catch (e: Exception) { null }
            } else null
            else -> null
        } ?: return null
        return RawPage(
            url = obj.str("url").orEmpty(),
            title = obj.str("title").orEmpty(),
            markers = (obj["markers"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty(),
            loginForm = (obj["loginForm"] as? JsonPrimitive)?.booleanOrNull ?: false,
            embedded = (obj["embedded"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            anchors = (obj["anchors"] as? JsonArray)?.mapNotNull { a ->
                val o = a as? JsonObject ?: return@mapNotNull null
                RawAnchor(
                    href = o.str("href") ?: return@mapNotNull null,
                    title = o.str("title"),
                    images = images(o["imgs"]),
                    author = o.str("author"),
                    numbers = (o["nums"] as? JsonArray)?.mapNotNull { n ->
                        val no = n as? JsonObject ?: return@mapNotNull null
                        RawNumber(no.str("n") ?: return@mapNotNull null, no.str("hint").orEmpty())
                    }.orEmpty(),
                )
            }.orEmpty(),
            meta = (obj["meta"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty(),
            gallery = images(obj["gallery"]),
            files = (obj["files"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            license = obj.str("license"),
        )
    }

    private fun images(el: JsonElement?): List<RawImage> = (el as? JsonArray)?.mapNotNull { i ->
        when (i) {
            is JsonObject -> i.str("src")?.let { RawImage(it, i.num("w")?.toInt() ?: 0) }
            is JsonPrimitive -> i.contentOrNull?.let { RawImage(it, 0) }
            else -> null
        }
    }.orEmpty()

    fun isChallengeTitle(title: String?): Boolean = title != null && CHALLENGE_TITLE.containsMatchIn(title)

    fun classify(page: RawPage, hasItems: Boolean): PageKind = when {
        CHALLENGE_TITLE.containsMatchIn(page.title) -> PageKind.CHALLENGE
        "captcha-visible" in page.markers -> PageKind.CHALLENGE
        "cf-chl" in page.markers && !hasItems -> PageKind.CHALLENGE
        CatalogSites.isLoginUrl(page.url) -> PageKind.LOGIN
        page.loginForm && !hasItems -> PageKind.LOGIN
        else -> PageKind.OK
    }

    // ------------------------------------------------------------------ feed / busca

    fun normalize(source: CatalogSource, rawJson: String?): ExtractResult {
        val page = parseRaw(rawJson) ?: return ExtractResult.Invalid(AppText.get("resposta da página inválida ou grande demais"))
        return normalize(source, page)
    }

    fun normalize(source: CatalogSource, page: RawPage): ExtractResult {
        val fromAnchors = page.anchors.mapNotNull { anchorItem(source, it) }
        val anchorIds = fromAnchors.mapTo(HashSet()) { it.id }
        val fromEmbedded = page.embedded.flatMap { embeddedItems(source, it) }
            // Com âncoras na tela, o JSON só enriquece/acrescenta itens com cara de modelo (autor/números).
            .filter { anchorIds.isEmpty() || it.id in anchorIds || it.author != null || it.likes != null || it.downloads != null }
        val merged = LinkedHashMap<String, CatalogItem>()
        (fromAnchors + fromEmbedded).forEach { item ->
            val prev = merged[item.id]
            merged[item.id] = if (prev == null) item else merge(prev, item)
        }
        // A imagem do JSON embutido vale mais que a do DOM (que costuma ser um "espera" do lazy-load).
        val embeddedImage = fromEmbedded.filter { it.imageUrl != null }.associate { it.id to it.imageUrl }
        val items = merged.values.filter { it.title.isNotBlank() }
            .map { it.copy(imageUrl = embeddedImage[it.id] ?: it.imageUrl) }
            .take(MAX_ITEMS)
        return when (classify(page, items.isNotEmpty())) {
            PageKind.CHALLENGE -> ExtractResult.Challenge(page.url)
            PageKind.LOGIN -> ExtractResult.Login(page.url)
            PageKind.OK -> if (items.isEmpty()) ExtractResult.Empty(AppText.get("nenhum modelo reconhecido na página"), page.url)
            else ExtractResult.Items(items, page.url)
        }
    }

    private fun merge(a: CatalogItem, b: CatalogItem): CatalogItem = a.copy(
        title = if (a.title.any { it.isLetter() } || !b.title.any { it.isLetter() }) a.title else b.title,
        imageUrl = a.imageUrl ?: b.imageUrl,
        author = a.author ?: b.author,
        likes = a.likes ?: b.likes,
        downloads = a.downloads ?: b.downloads,
    )

    private fun anchorItem(source: CatalogSource, a: RawAnchor): CatalogItem? {
        val (id, url) = idAndUrl(source, a.href) ?: return null
        val title = cleanTitle(a.title, source) ?: return CatalogItem(source, id, "", url)
        var likes: Int? = null
        var downloads: Int? = null
        a.numbers.forEach { n ->
            val v = parseCount(n.text) ?: return@forEach
            val h = n.hint.lowercase()
            when {
                downloads == null && (h.contains("download") || h.contains("baixa")) -> downloads = v
                likes == null && (h.contains("like") || h.contains("heart") || h.contains("curt") || h.contains("boost")) -> likes = v
            }
        }
        return CatalogItem(
            source = source, id = id, title = title, url = url,
            imageUrl = bestImage(source, a.images),
            author = a.author?.trim()?.removePrefix("@")?.take(80)?.ifBlank { null },
            likes = likes, downloads = downloads,
        )
    }

    /** Id e URL canônica a partir de um link da página (só links de modelo do próprio site). */
    fun idAndUrl(source: CatalogSource, href: String): Pair<String, String>? {
        val abs = absolutize(source, href) ?: return null
        val link = (CatalogLinkParser.parse(abs) as? LinkParseResult.Recognized)?.link ?: return null
        if (link.source != source.modelSource) return null
        val id = link.externalId ?: return null
        if (!CatalogSites.isValidId(source, id)) return null
        return id to CatalogSites.modelUrl(source, id)
    }

    private fun absolutize(source: CatalogSource, href: String): String? {
        val h = href.trim()
        if (h.isEmpty() || h.startsWith("javascript:", true) || h.startsWith("#")) return null
        val abs = when {
            h.startsWith("//") -> "https:$h"
            h.startsWith("/") -> CatalogSites.siteBase(source) + h
            h.startsWith("https://", true) -> h
            else -> return null
        }
        return abs.takeIf { CatalogSites.hostAllowed(source, CatalogRules.hostOf(it)) }
    }

    private val BAD_IMAGE = Regex("avatar|/icon|icons?/|logo|emoji|sprite|badge|placeholder|\\.svg(\\?|$)|data:", RegexOption.IGNORE_CASE)

    /** Maior imagem válida: https, host do site/CDN, sem avatares/ícones e com largura mínima quando conhecida. */
    fun bestImage(source: CatalogSource, images: List<RawImage>): String? =
        images.mapNotNull { img -> validImage(source, img.src)?.let { it to img.width } }
            .filter { (_, w) -> w == 0 || w >= 120 }
            .maxByOrNull { (_, w) -> if (w == 0) 300 else w }
            ?.first

    fun validImage(source: CatalogSource, src: String?): String? {
        val s = src?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val abs = when {
            s.startsWith("//") -> "https:$s"
            s.startsWith("https://", true) -> s
            s.startsWith("/") -> CatalogSites.siteBase(source) + s
            !s.contains("://") && !s.startsWith("data:", true) && s.matches(Regex("[A-Za-z0-9_./%-]+\\.(jpe?g|png|webp|gif)(\\?.*)?", RegexOption.IGNORE_CASE)) ->
                CatalogSites.mediaBase(source) + s.trimStart('/')
            else -> return null
        }
        if (BAD_IMAGE.containsMatchIn(abs)) return null
        if (!CatalogRules.isAllowedDownloadUrl(abs)) return null
        return abs.takeIf { CatalogSites.hostAllowed(source, CatalogRules.hostOf(it)) }
    }

    private val TITLE_SUFFIX = Regex("\\s*[|·–—-]\\s*(MakerWorld|Printables(\\.com)?|Creality Cloud|Thingiverse)[^|]*$", RegexOption.IGNORE_CASE)

    fun cleanTitle(raw: String?, source: CatalogSource? = null): String? {
        val t = raw?.replace(Regex("\\s+"), " ")?.trim()?.replace(TITLE_SUFFIX, "")?.trim() ?: return null
        if (t.length < 2 || t.length > 300) return null
        if (source != null && t.equals(source.label, ignoreCase = true)) return null
        return t.take(160)
    }

    /** "1.2k" → 1200, "3,4 mil" → 3400, "12K" → 12000, "1 234" → 1234, "2M" → 2000000. */
    fun parseCount(text: String?): Int? {
        val t = text?.trim()?.lowercase()?.replace("\u00a0", " ") ?: return null
        val m = Regex("^([0-9]+(?:[.,][0-9]+)?|[0-9]{1,3}(?:[ .,][0-9]{3})+)\\s*(k|mil|m|mi)?\\+?$").find(t) ?: return null
        val num = m.groupValues[1]
        val suffix = m.groupValues[2]
        val value: Double = if (suffix.isEmpty()) {
            num.replace(Regex("[ .,]"), "").toDoubleOrNull() ?: return null
        } else {
            num.replace(',', '.').toDoubleOrNull() ?: return null
        }
        val mult = when (suffix) { "k", "mil" -> 1_000.0; "m", "mi" -> 1_000_000.0; else -> 1.0 }
        val r = value * mult
        return if (r < 0 || r > Int.MAX_VALUE) null else r.toInt()
    }

    // ------------------------------------------------------------------ JSON embutido (__NEXT_DATA__, __NUXT__, JSON-LD)

    private val ID_KEYS = listOf("id", "designId", "modelId", "thingId", "model_id")
    private val TITLE_KEYS = listOf("title", "name", "designTitle", "modelName", "groupName")
    private val IMAGE_KEYS = listOf(
        "cover", "coverUrl", "coverImage", "thumbnail", "thumbnailUrl", "image", "imageUrl", "img", "picture",
        "preview_image", "previewImage", "firstImage", "mainImage", "cover_url", "coverImg", "cover_image",
        "coverPicture", "previewImg", "imgUrl", "pic", "images", "thumbnails", "pictures", "gallery", "covers",
    )
    private val URL_KEYS = listOf("url", "link", "public_url", "href")
    private val AUTHOR_KEYS = listOf("author", "creator", "designCreator", "user", "owner", "uploader")
    private val NAME_KEYS = listOf("name", "nickname", "nickName", "publicUsername", "username", "displayName")
    private val LIKE_KEYS = listOf("likeCount", "likesCount", "like_count", "likes")
    private val DOWNLOAD_KEYS = listOf("downloadCount", "downloadsCount", "download_count", "downloads")

    fun embeddedItems(source: CatalogSource, text: String): List<CatalogItem> {
        if (text.length > MAX_RAW_CHARS) return emptyList()
        val root = try { json.parseToJsonElement(text) } catch (e: Exception) { return emptyList() }
        val out = ArrayList<CatalogItem>()
        var nodes = 0
        fun walk(el: JsonElement, depth: Int) {
            if (++nodes > MAX_NODES || depth > MAX_DEPTH || out.size >= MAX_ITEMS * 2) return
            when (el) {
                is JsonObject -> {
                    objectItem(source, el)?.let { out += it }
                    el.filterKeys { it !in setOf("instances", "model3mfList", "profiles", "plates", "model_files", "modelFiles", "files") }
                        .values.forEach { walk(it, depth + 1) }
                }
                is JsonArray -> el.forEach { walk(it, depth + 1) }
                else -> Unit
            }
        }
        walk(root, 0)
        return out
    }

    private fun objectItem(source: CatalogSource, o: JsonObject): CatalogItem? {
        val title = TITLE_KEYS.firstNotNullOfOrNull { o.str(it) }?.let { cleanTitle(it, source) } ?: return null
        val image = IMAGE_KEYS.firstNotNullOfOrNull { k -> imageOf(source, o[k]) } ?: return null
        val urlId = URL_KEYS.firstNotNullOfOrNull { k -> o.str(k)?.let { idAndUrl(source, it) } }
        val alias = if (source == CatalogSource.CREALITY) o.str("urlAlias")?.takeIf { CatalogSites.isValidId(source, it) } else null
        val idUrl = urlId ?: alias?.let { it to CatalogSites.modelUrl(source, it) } ?: ID_KEYS.firstNotNullOfOrNull { k ->
            o.str(k)?.takeIf { CatalogSites.isValidId(source, it) }?.let { it to CatalogSites.modelUrl(source, it) }
        } ?: return null
        return CatalogItem(
            source = source, id = idUrl.first, title = title, url = idUrl.second, imageUrl = image,
            author = AUTHOR_KEYS.firstNotNullOfOrNull { k -> nameOf(o[k]) },
            likes = LIKE_KEYS.firstNotNullOfOrNull { k -> o.num(k)?.toInt() ?: o.str(k)?.let(::parseCount) },
            downloads = DOWNLOAD_KEYS.firstNotNullOfOrNull { k -> o.num(k)?.toInt() ?: o.str(k)?.let(::parseCount) },
        )
    }

    private fun imageOf(source: CatalogSource, el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> el.contentOrNull?.let { validImage(source, it) }
        is JsonObject -> listOf("url", "filePath", "src", "original", "large", "contentUrl", "path", "imageUrl", "coverUrl", "uri")
            .firstNotNullOfOrNull { k -> el.str(k)?.let { validImage(source, it) } }
        is JsonArray -> el.take(5).firstNotNullOfOrNull { imageOf(source, it) }
        else -> null
    }

    private fun nameOf(el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> el.contentOrNull?.takeIf { el.isString }
        is JsonObject -> NAME_KEYS.firstNotNullOfOrNull { el.str(it) }
        is JsonArray -> el.firstOrNull()?.let(::nameOf)
        else -> null
    }?.trim()?.take(80)?.ifBlank { null }

    // ------------------------------------------------------------------ detalhe

    sealed class DetailResult {
        data class Ok(val detail: CatalogDetail) : DetailResult()
        data class Challenge(val pageUrl: String) : DetailResult()
        data class Login(val pageUrl: String) : DetailResult()
        data class Invalid(val reason: String) : DetailResult()
    }

    /**
     * A reused browser can still expose the previous model while navigation starts. Accept model
     * data only for the requested identity, but recognize completed login/challenge redirects
     * before requiring a model ID: those documents intentionally do not contain one.
     */
    fun normalizeLoadedDetail(source: CatalogSource, rawJson: String?, requestedUrl: String, documentFinished: Boolean): DetailResult? {
        val page = parseRaw(rawJson) ?: return null
        if (!CatalogSites.hostAllowed(source, CatalogRules.hostOf(page.url))) return null
        val expected = idAndUrl(source, requestedUrl)?.first ?: return null
        val matches = idAndUrl(source, page.url)?.first == expected ||
            CatalogModelData.extract(source, expected, page.embedded).matched
        if (matches) {
            val normalized = normalizeDetail(source, rawJson, requestedUrl)
            // Embedded state may also contain a previously visited/recommended model. Its mere
            // presence must not turn the current unrelated document into the requested detail.
            return normalized.takeUnless { it is DetailResult.Ok && it.detail.id != expected }
        }
        if (!documentFinished) return null
        return when (classify(page, false)) {
            PageKind.CHALLENGE -> DetailResult.Challenge(page.url)
            PageKind.LOGIN -> DetailResult.Login(page.url)
            PageKind.OK -> null
        }
    }

    fun normalizeDetail(source: CatalogSource, rawJson: String?, requestedUrl: String): DetailResult {
        val page = parseRaw(rawJson) ?: return DetailResult.Invalid(AppText.get("resposta da página inválida ou grande demais"))
        val idUrl = idAndUrl(source, page.url.ifBlank { requestedUrl }) ?: idAndUrl(source, requestedUrl)
            ?: return DetailResult.Invalid(AppText.get("endereço não é de um modelo de {0}", source.label))
        val (id, url) = idUrl
        val embedded = page.embedded.flatMap { embeddedItems(source, it) }.firstOrNull { it.id == id }
        val ldAuthor = page.embedded.firstNotNullOfOrNull { ldField(it, "author") }
        val ldLicense = page.embedded.firstNotNullOfOrNull { ldField(it, "license") }
        val title = embedded?.title ?: cleanTitle(page.meta["og:title"], source) ?: cleanTitle(page.title, source)
        val model = CatalogModelData.extract(source, id, page.embedded)
        val images = model.images.ifEmpty { (listOfNotNull(page.meta["og:image"]?.let { RawImage(it, 1200) }) + page.gallery)
            .mapNotNull { img -> validImage(source, img.src)?.let { it to img.width } }
            .filter { (_, w) -> w == 0 || w >= 300 }
            .map { it.first }
            .distinct()
            .take(12)
            .ifEmpty { listOfNotNull(embedded?.imageUrl) }
        }.distinctBy(app.qiwi.q2.android.catalog.CatalogImageUrls::identity)
        val hasContent = title != null || images.isNotEmpty()
        when (classify(page, hasContent)) {
            PageKind.CHALLENGE -> return DetailResult.Challenge(page.url)
            PageKind.LOGIN -> return DetailResult.Login(page.url)
            PageKind.OK -> Unit
        }
        if (title == null) return DetailResult.Invalid(AppText.get("a página não mostrou o título do modelo"))
        val publicMetadata = CatalogCommunityExtraction.metadata(source, id, title, page.embedded)
        return DetailResult.Ok(
            CatalogDetail(
                source = source, id = id, url = url, title = title,
                author = page.meta["author"]?.trim()?.take(80)?.ifBlank { null } ?: embedded?.author ?: ldAuthor,
                description = publicMetadata.description
                    ?: page.meta["og:description"]?.let { CatalogText.plain(it, 1000) },
                images = images,
                likes = embedded?.likes,
                downloads = embedded?.downloads,
                license = page.license?.trim()?.take(80)?.ifBlank { null } ?: ldLicense,
                files = DownloadButtons.fileOptions(page.files),
                community = publicMetadata.community,
                variants = model.variants,
            ),
        )
    }

    /** Campo simples (string ou {name}) de um JSON-LD. */
    private fun ldField(text: String, key: String): String? {
        val root = try { json.parseToJsonElement(text) } catch (e: Exception) { return null }
        val objs = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(root) + ((root["@graph"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty())
            else -> emptyList()
        }
        return objs.filter { it.containsKey("@type") }.firstNotNullOfOrNull { o ->
            when (val v = o[key]) {
                is JsonPrimitive -> v.contentOrNull
                is JsonObject -> v.str("name")
                is JsonArray -> (v.firstOrNull() as? JsonObject)?.str("name")
                else -> null
            }
        }?.trim()?.take(80)?.ifBlank { null }
    }

    // ------------------------------------------------------------------ utilidades

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(key: String): Double? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.doubleOrNull
}

/** Tipo de arquivo que um botão de download entrega. */
@kotlinx.serialization.Serializable
enum class DownloadKind(val priority: Int, val label: String) {
    // "Abrir no Bambu Studio" fica por último: só serve quando o site não oferece nenhum arquivo.
    THREE_MF(6, "3MF"), STL(5, "STL"), OBJ(4, "OBJ"), ZIP(3, "ZIP"), GENERIC(2, "Arquivo"), SLICER_APP(1, "Abrir no fatiador"), UNSUPPORTED(0, "Não suportado")
}

data class ButtonCandidate(val index: Int, val label: String, val href: String?, val disabled: Boolean)

data class RankedButton(val candidate: ButtonCandidate, val kind: DownloadKind)

sealed class DownloadChoice {
    data object None : DownloadChoice()
    data class Click(val button: RankedButton) : DownloadChoice()
    /** Link direto https para .3mf/.stl: baixa sem clicar. */
    data class Direct(val url: String, val button: RankedButton) : DownloadChoice()
    /** Vários arquivos/perfis do melhor tipo: o usuário escolhe. */
    data class Ask(val options: List<RankedButton>) : DownloadChoice()
}

/** Escolha do botão de download (puro, testado). Nunca aciona compra/assinatura. */
object DownloadButtons {
    private val PAID = Regex("buy|purchase|comprar|pagar|premium|subscribe|assinar|unlock|desbloquear|\\$|r\\$|€|points|pontos|exclusive|exclusivo", RegexOption.IGNORE_CASE)
    private val HANDY = Regex("bambu handy|\\bhandy\\b", RegexOption.IGNORE_CASE)
    private val ZIP = Regex("\\.zip|download all|baixar tudo|all files|todos os arquivos|zip", RegexOption.IGNORE_CASE)
    private val DOWNLOADISH = Regex("download|baixar|descargar|open in bambu|abrir no bambu|open in orca|\\.3mf|\\.stl", RegexOption.IGNORE_CASE)

    fun kindOf(label: String, href: String?): DownloadKind {
        val t = "$label ${href.orEmpty()}"
        return when {
            // "Aberto em Bambu Handy" abre OUTRO app (celular); não entrega arquivo ao QIWI.
            HANDY.containsMatchIn(label) -> DownloadKind.UNSUPPORTED
            PAID.containsMatchIn(label) -> DownloadKind.UNSUPPORTED
            Regex("3mf", RegexOption.IGNORE_CASE).containsMatchIn(t) && !ZIP.containsMatchIn(t) -> DownloadKind.THREE_MF
            // "Download all files" (Printables/Thingiverse): ZIP aberto com segurança e o melhor arquivo escolhido.
            ZIP.containsMatchIn(t) -> DownloadKind.ZIP
            Regex("bambu studio|orca ?slicer|open in|abrir no|abrir en|aberto em", RegexOption.IGNORE_CASE).containsMatchIn(label) -> DownloadKind.SLICER_APP
            Regex("\\bstl\\b|\\.stl", RegexOption.IGNORE_CASE).containsMatchIn(t) -> DownloadKind.STL
            Regex("\\bobj\\b|\\.obj(\\?|$|\\s)", RegexOption.IGNORE_CASE).containsMatchIn(t) -> DownloadKind.OBJ
            DOWNLOADISH.containsMatchIn(t) -> DownloadKind.GENERIC
            else -> DownloadKind.UNSUPPORTED
        }
    }

    fun rank(cands: List<ButtonCandidate>, exclude: Set<String> = emptySet(), excludeKinds: Set<DownloadKind> = emptySet()): List<RankedButton> =
        cands.asSequence()
            .filter { !it.disabled && it.label.isNotBlank() && norm(it.label) !in exclude }
            .map { RankedButton(it, kindOf(it.label, it.href)) }
            .filter { it.kind != DownloadKind.UNSUPPORTED && it.kind !in excludeKinds }
            .sortedByDescending { it.kind.priority }
            .toList()

    fun choose(cands: List<ButtonCandidate>, exclude: Set<String> = emptySet(), excludeKinds: Set<DownloadKind> = emptySet()): DownloadChoice {
        val ranked = rank(cands, exclude, excludeKinds)
        val top = ranked.firstOrNull() ?: return DownloadChoice.None
        val sameKind = ranked.filter { it.kind == top.kind }.distinctBy { norm(it.candidate.label) }
        if (sameKind.size > 1 && top.kind != DownloadKind.GENERIC) return DownloadChoice.Ask(sameKind.take(10))
        val direct = top.candidate.href?.takeIf { h ->
            CatalogRules.isAllowedDownloadUrl(h) && Regex("\\.(3mf|stl|obj|zip)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(h)
        }
        return if (direct != null) DownloadChoice.Direct(direct, top) else DownloadChoice.Click(top)
    }

    /** Arquivos/perfis visíveis no detalhe (rótulos limpos, sem duplicatas, sem pagos). */
    fun fileOptions(labels: List<String>): List<CatalogFileOption> =
        labels.map { it.replace(Regex("\\s+"), " ").trim().take(80) }
            .filter { it.isNotEmpty() }
            .distinctBy { norm(it) }
            .map { CatalogFileOption(it, kindOf(it, null)) }
            .filter { it.kind != DownloadKind.UNSUPPORTED }
            .take(20)

    fun norm(label: String) = label.lowercase().replace(Regex("\\s+"), " ").trim()

    fun parse(rawJson: String?): Pair<RawPage?, List<ButtonCandidate>> {
        val page = CatalogExtraction.parseRaw(rawJson)
        val text = rawJson ?: return null to emptyList()
        val root = try {
            val el = Json.parseToJsonElement(text)
            if (el is JsonPrimitive && el.isString) Json.parseToJsonElement(el.content) else el
        } catch (e: Exception) { return page to emptyList() }
        val arr = (root as? JsonObject)?.get("buttons") as? JsonArray ?: return page to emptyList()
        return page to arr.mapNotNull { b ->
            val o = b as? JsonObject ?: return@mapNotNull null
            val idx = (o["i"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
            ButtonCandidate(
                index = idx,
                label = (o["label"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(160),
                href = (o["href"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                disabled = (o["disabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        }.take(200)
    }
}

/** Ponte entre HTML e o formato bruto do extract.js — usada nos testes e como contrato documentado. */
object HtmlRaw {
    private val SCRIPT = Regex("<script([^>]*)>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    private val ANCHOR = Regex("<a\\s[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
    private val IMG = Regex("<img\\s[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR = { name: String -> Regex("\\s$name=\"([^\"]*)\"", RegexOption.IGNORE_CASE) }
    private val META = Regex("<meta\\s[^>]*(?:property|name)=\"([^\"]+)\"[^>]*content=\"([^\"]*)\"[^>]*>", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("<[^>]+>")

    fun toRaw(html: String, pageUrl: String): String {
        val embedded = SCRIPT.findAll(html).mapNotNull { m ->
            val attrs = m.groupValues[1]
            if (attrs.contains("__NEXT_DATA__") || attrs.contains("application/ld+json", true)) m.groupValues[2].trim() else null
        }.toList()
        val anchors = ANCHOR.findAll(html).map { m ->
            val inner = m.groupValues[2]
            val imgs = IMG.findAll(inner).flatMap { img ->
                val t = img.value
                val out = ArrayList<RawImage>()
                listOf("srcset", "data-srcset").forEach { a ->
                    ATTR(a).find(t)?.groupValues?.get(1)?.split(',')?.forEach { part ->
                        val p = part.trim().split(Regex("\\s+"))
                        p.getOrNull(0)?.let { out += RawImage(it, p.getOrNull(1)?.removeSuffix("w")?.toIntOrNull() ?: 0) }
                    }
                }
                listOf("data-src", "data-original", "src").forEach { a ->
                    ATTR(a).find(t)?.groupValues?.get(1)?.takeIf { !it.startsWith("data:") }?.let {
                        out += RawImage(it, ATTR("width").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
                    }
                }
                out.asSequence()
            }.toList()
            val text = TAGS.replace(inner, " ").replace(Regex("\\s+"), " ").trim()
            val title = ATTR("title").find(m.value.substringBefore('>'))?.groupValues?.get(1) ?: text.takeIf { it.isNotEmpty() }
            buildMap<String, Any?> {
                put("href", m.groupValues[1]); put("title", title); put("imgs", imgs)
            }
        }.toList()
        val meta = META.findAll(html).associate { it.groupValues[1] to it.groupValues[2] }
        val o = JsonObject(
            mapOf(
                "url" to JsonPrimitive(pageUrl),
                "title" to JsonPrimitive(TITLE.find(html)?.groupValues?.get(1)?.trim().orEmpty()),
                "markers" to JsonArray(
                    listOfNotNull(
                        "cf-chl".takeIf { html.contains("challenge-platform") || html.contains("cf-chl") },
                        "captcha-visible".takeIf { html.contains("class=\"g-recaptcha\"") || html.contains("class=\"h-captcha\"") },
                    ).map(::JsonPrimitive),
                ),
                "loginForm" to JsonPrimitive(html.contains("type=\"password\"", true)),
                "embedded" to JsonArray(embedded.map(::JsonPrimitive)),
                "anchors" to JsonArray(anchors.map { a ->
                    JsonObject(
                        mapOf(
                            "href" to JsonPrimitive(a["href"] as String),
                            "title" to ((a["title"] as String?)?.let(::JsonPrimitive) ?: JsonNull),
                            "imgs" to JsonArray((a["imgs"] as List<*>).map { i ->
                                i as RawImage
                                JsonObject(mapOf("src" to JsonPrimitive(i.src), "w" to JsonPrimitive(i.width)))
                            }),
                        ),
                    )
                }),
                "meta" to JsonObject(meta.mapValues { JsonPrimitive(it.value) }),
            ),
        )
        return o.toString()
    }
}

/** og:image (ou twitter:image) do HTML da página do modelo — plano C das fotos (puro, testado). */
object OgImage {
    private val META = Regex("<meta\\s[^>]*>", RegexOption.IGNORE_CASE)
    private val PROP = Regex("(?:property|name)\\s*=\\s*[\"'](og:image(?::secure_url)?|twitter:image)[\"']", RegexOption.IGNORE_CASE)
    private val CONTENT = Regex("content\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    fun parse(html: String, source: CatalogSource): String? =
        META.findAll(html.take(400_000)).mapNotNull { m ->
            if (!PROP.containsMatchIn(m.value)) return@mapNotNull null
            CONTENT.find(m.value)?.groupValues?.get(1)?.replace("&amp;", "&")
        }.firstNotNullOfOrNull { CatalogExtraction.validImage(source, it) }
}
