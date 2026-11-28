package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.model.AppText

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "Capturar mapa de download" (puro e testado): limpa o que o capture-map.js devolveu antes de mostrar ao usuário e
 * copiar. Só sai ESTRUTURA: URL sem query, textos/classes/aria dos clicáveis da área de download (sem e-mails,
 * @nomes, números longos, tokens nem textos de autor/usuário), host+extensão de links de arquivo, nomes de chaves e
 * tipos dos dados da página e caminhos de API (ids viram {id}). Cookies e valores nunca entram.
 */
object DownloadMap {
    private val pretty = Json { prettyPrint = true }
    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val HANDLE = Regex("(^|\\s)@[\\w.-]{2,}")
    private val LONG_TOKEN = Regex("[A-Za-z0-9_\\-+/=]{24,}")
    private val LONG_NUMBER = Regex("\\d{6,}")
    private val PERSONAL_CLASS = Regex("user|author|avatar|nick|creator|profile-?name|username|account|designer|follow", RegexOption.IGNORE_CASE)
    private val TYPES = setOf("string", "number", "boolean", "null", "array", "object", "date", "bigint", "undefined", "more")
    private val HOST = Regex("^[a-z0-9.-]{1,120}(:\\d{1,5})?$", RegexOption.IGNORE_CASE)
    private val EXTS = setOf("3mf", "stl", "obj", "step", "stp", "zip", "gcode", "7z", "rar")

    /** Texto livre: sem e-mail, @nome, token ou número longo; no máximo [max] caracteres. */
    fun scrubText(t: String?, max: Int = 60): String {
        if (t.isNullOrBlank()) return ""
        var s = t.replace(Regex("\\s+"), " ").trim()
        s = EMAIL.replace(s, "<email>")
        s = HANDLE.replace(s) { m -> m.groupValues[1] + "@<nome>" }
        s = LONG_TOKEN.replace(s, "<token>")
        s = LONG_NUMBER.replace(s, "<n>")
        return s.take(max)
    }

    /** Classes CSS: só identificadores (sem números longos, e-mails ou tokens soltos). */
    fun scrubClass(c: String?): String = c.orEmpty().split(Regex("\\s+"))
        .filter { it.matches(Regex("[A-Za-z_-][\\w-]{0,60}")) && !LONG_NUMBER.containsMatchIn(it) }
        .joinToString(" ").take(160)

    /** Caminho sem query/fragmento; segmentos com cara de id (números, hex, uuid, tokens) viram {id}. */
    fun scrubPath(hostAndPath: String): String? {
        val noQuery = hostAndPath.substringBefore('?').substringBefore('#').removePrefix("https://").removePrefix("http://")
        val host = noQuery.substringBefore('/')
        if (!HOST.matches(host)) return null
        val segs = noQuery.substringAfter('/', "").split('/').filter { it.isNotEmpty() }.take(12).map { seg ->
            when {
                seg.matches(Regex("\\d{3,}.*")) -> "{id}"
                seg.matches(Regex("[0-9a-fA-F]{12,}")) -> "{id}"
                seg.matches(Regex("[0-9a-fA-F-]{32,36}")) -> "{id}"
                seg.length > 40 || LONG_TOKEN.matches(seg) -> "{id}"
                EMAIL.containsMatchIn(seg) -> "{id}"
                else -> seg.take(40)
            }
        }
        return (listOf(host) + segs).joinToString("/")
    }

    fun scrubUrl(url: String?): String? = url?.let { u ->
        val scheme = if (u.startsWith("http://")) "http://" else "https://"
        scrubPath(u)?.let { scheme + it }
    }

    /** Nome de chave: ids, e-mails e tokens embutidos viram marcadores (ex.: "3mf-list_<id>"). */
    fun scrubKey(k: String): String {
        var s = EMAIL.replace(k, "<email>")
        s = Regex("[0-9a-fA-F]{12,}").replace(s, "<id>")
        s = Regex("\\d{5,}").replace(s, "<id>")
        s = LONG_TOKEN.replace(s, "<token>")
        return s.take(60)
    }

    /** Esquema: só objetos com chaves limpas, arrays e nomes de tipo; qualquer outro valor some. */
    fun scrubSchema(e: JsonElement?, depth: Int = 0): JsonElement? = when {
        e == null || e is JsonNull -> JsonPrimitive("null")
        depth > 5 -> JsonPrimitive("object")
        e is JsonObject -> buildJsonObject {
            e.entries.take(60).forEach { (k, v) -> scrubSchema(v, depth + 1)?.let { put(scrubKey(k), it) } }
        }
        e is JsonArray -> buildJsonArray { e.take(1).forEach { v -> scrubSchema(v, depth + 1)?.let { add(it) } } }
        e is JsonPrimitive && e.isString && e.content in TYPES -> JsonPrimitive(e.content)
        else -> null
    }

    fun sanitize(raw: String?): JsonObject? {
        val root = try {
            val el = lenient.parseToJsonElement(raw ?: return null)
            (if (el is JsonPrimitive && el.isString) lenient.parseToJsonElement(el.content) else el) as? JsonObject
        } catch (e: Exception) { null } ?: return null
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

        val clickables = (root["clickables"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.take(80).map { c ->
            val cls = c.s("cls").orEmpty()
            val personal = PERSONAL_CLASS.containsMatchIn(cls) || PERSONAL_CLASS.containsMatchIn(c.s("parentCls").orEmpty())
            buildJsonObject {
                put("tag", scrubText(c.s("tag"), 12))
                put("text", if (personal) AppText.get("<texto de usuário omitido>") else scrubText(c.s("text")))
                put("cls", scrubClass(cls))
                put("aria", if (personal) "" else scrubText(c.s("aria")))
                put("role", scrubText(c.s("role"), 20))
                put("haspopup", scrubText(c.s("haspopup"), 10))
                put("why", scrubText(c.s("why"), 10))
                put("parentCls", scrubClass(c.s("parentCls")))
            }
        }
        val links = (root["fileLinks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { l ->
            val host = l.s("host")?.lowercase()?.takeIf { HOST.matches(it) } ?: return@mapNotNull null
            val ext = l.s("ext")?.lowercase()?.takeIf { it in EXTS } ?: return@mapNotNull null
            buildJsonObject { put("host", host); put("ext", ext) }
        }.distinct().take(40)
        val data = (root["data"] as? JsonObject)?.let { d ->
            buildJsonObject {
                d["next"]?.let { n -> scrubSchema(n)?.let { put("__NEXT_DATA__", it) } }
                d["nuxt"]?.let { n -> scrubSchema(n)?.let { put("__NUXT_DATA__", it) } }
            }
        } ?: JsonObject(emptyMap())
        val endpoints = (root["endpoints"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::scrubPath) }.distinct().take(120)

        return buildJsonObject {
            put("qiwiDownloadMap", 1)
            put("url", scrubUrl(root.s("url")) ?: "")
            put("clickables", JsonArray(clickables))
            put("fileLinks", JsonArray(links))
            put("data", data)
            put("endpoints", JsonArray(endpoints.map { JsonPrimitive(it) }))
        }
    }

    /** Texto que o usuário vê e copia. */
    fun render(raw: String?): String? = sanitize(raw)?.let { pretty.encodeToString(JsonObject.serializer(), it) }
}
