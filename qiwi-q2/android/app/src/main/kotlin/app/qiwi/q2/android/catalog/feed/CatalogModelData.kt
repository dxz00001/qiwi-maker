package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource
import kotlinx.serialization.json.*

/** Source-owned model data, never a recursive search through recommendations/other creators. */
object CatalogModelData {
    data class Model(val images: List<String>, val variants: List<CatalogVariant>, val matched: Boolean = false)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonObject.matchesGroup(id: String) = s("id") == id || s("urlAlias") == id
    private fun pictures(source: CatalogSource, el: JsonElement?): List<String> {
        val result = LinkedHashSet<String>()
        var nodes = 0
        fun visit(value: JsonElement?, depth: Int) {
            if (++nodes > 512 || depth > 8 || result.size >= 40) return
            when (value) {
                is JsonArray -> value.take(40).forEach { visit(it, depth + 1) }
                is JsonObject -> listOf("url", "src", "imageUrl", "thumbnail")
                    .firstNotNullOfOrNull { value.s(it)?.let { url -> CatalogExtraction.validImage(source, url) } }?.let(result::add)
                is JsonPrimitive -> value.contentOrNull?.let { CatalogExtraction.validImage(source, it) }?.let(result::add)
                else -> Unit
            }
        }
        visit(el, 0)
        return result.toList()
    }

    fun extract(source: CatalogSource, id: String, embedded: List<String>): Model {
        for (text in embedded) {
            if (text.length > CatalogExtraction.MAX_RAW_CHARS) continue
            val raw = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
            val root = when (raw) { is JsonObject -> raw; is JsonArray -> NuxtBootstrap.expand(raw); else -> null } ?: continue
            val props = root["props"].obj()?.get("pageProps").obj()
            val design = props?.get("design").obj()
            if (source == CatalogSource.MAKERWORLD && design?.s("id") == id) {
                val extension = design["designExtension"].obj()
                val images = pictures(source, extension?.get("design_pictures")) + pictures(source, extension?.get("real_pictures"))
                val variants = (design["instances"] as? JsonArray).orEmpty().take(200).mapNotNull { el ->
                    val p = el.obj() ?: return@mapNotNull null
                    if (p.s("designId")?.let { it != id } == true) return@mapNotNull null
                    val pid = p.s("id") ?: return@mapNotNull null
                    val name = p.s("title")?.take(200) ?: return@mapNotNull null
                    val info = p["extention"].obj()?.get("modelInfo").obj()
                    val estimate = MakerWorldProfileEstimates.read(p)
                    CatalogVariant(pid, name, pictures(source, p["cover"] ?: p["coverUrl"]).firstOrNull(),
                        (info?.get("plates") as? JsonArray)?.size, info?.get("compatibility").obj()?.s("devProductName"),
                        info?.get("projectSettings").obj()?.s("layerHeight"), estimate.seconds, estimate.grams)
                }
                return Model(images.ifEmpty { pictures(source, design["coverUrl"]) }, variants, matched = true)
            }
            if (source == CatalogSource.CREALITY) {
                val data = root["data"].obj()
                val group = data?.get("model-info_$id").obj()?.get("result").obj()?.get("groupItem").obj()?.takeIf { it.matchesGroup(id) }
                    ?: data?.filterKeys { it.startsWith("model-info_") }?.values?.firstNotNullOfOrNull { info ->
                        info.obj()?.get("result").obj()?.get("groupItem").obj()?.takeIf { it.matchesGroup(id) }
                    }
                    ?: root["qiwiModel"].obj()?.takeIf { it.matchesGroup(id) }
                    ?: continue
                // Mobile SSR stores this list beside model-info rather than inside groupItem.
                val profiles = (group["model3mfList"] as? JsonArray).orEmpty().ifEmpty {
                    (data?.get("3mf-list_${group.s("id")}").obj()?.get("list") as? JsonArray).orEmpty()
                }
                val variants = profiles.take(200).mapNotNull { el ->
                    val p = el.obj() ?: return@mapNotNull null
                    if (p.s("modelGroupId")?.let { it != group.s("id") } == true) return@mapNotNull null
                    CatalogVariant(p.s("id") ?: return@mapNotNull null, p.s("name")?.take(200) ?: return@mapNotNull null,
                        pictures(source, p["thumbnail"]).firstOrNull(), p.s("plateCount")?.toIntOrNull(), p.s("printerName"), p.s("layerHeight"))
                }
                val lead = pictures(source, group["pcCovers"])
                val photos = pictures(source, group["covers"])
                // A small animated cover cannot become a sharp still by decoding at a larger size.
                val images = if (photos.isNotEmpty() && lead.firstOrNull()?.substringBefore('?')?.endsWith(".gif", true) == true)
                    photos + lead else lead + photos
                return Model(images, variants, matched = true)
            }
        }
        return Model(emptyList(), emptyList())
    }
}
