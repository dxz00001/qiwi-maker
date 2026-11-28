package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogSource
import kotlinx.serialization.json.*

/** Public model metadata only. Recommendations, creator scores and likes are never model ratings. */
object CatalogCommunityExtraction {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_REVIEWS = 50

    private fun models(source: CatalogSource, id: String, title: String, documents: List<String>): List<JsonObject> {
        val matches = ArrayList<JsonObject>()
        var nodes = 0
        fun visit(el: JsonElement, depth: Int) {
            if (++nodes > 12_000 || depth > 24 || matches.size >= 30) return
            when (el) {
                is JsonObject -> {
                    val urls = listOf("url", "@id", "canonicalUrl").mapNotNull { el.text(it) }
                    val objectIds = listOf("id", "designId", "modelId", "thingId", "model_id").mapNotNull { el.text(it) }
                    val objectId = objectIds.firstOrNull()
                    val alias = if (source == CatalogSource.CREALITY) el.text("urlAlias") else null
                    val sameName = listOf("name", "title", "designTitle", "modelName", "groupName").firstNotNullOfOrNull { el.text(it) }?.trim()?.equals(title.trim(), true) == true
                    val sameObject = objectId == id && sameName || alias == id
                    val consistentId = objectIds.all { it == id } || alias == id
                    // A foreign/contradictory URL is not an absent URL. A title alone never
                    // establishes identity: recommendations can have identical names.
                    val identityMatches = if (urls.isNotEmpty()) urls.all { CatalogExtraction.idAndUrl(source, it)?.first == id } else sameObject
                    if (consistentId && identityMatches) matches.add(el)
                    el.values.forEach { visit(it, depth + 1) }
                }
                is JsonArray -> el.forEach { visit(it, depth + 1) }
                else -> Unit
            }
        }
        documents.filter { it.length <= CatalogExtraction.MAX_RAW_CHARS }.forEach { text ->
            runCatching { json.parseToJsonElement(text) }.getOrNull()?.let { visit(it, 0) }
        }
        return matches
    }

    data class Metadata(val community: CatalogCommunity, val description: String?)

    fun metadata(source: CatalogSource, id: String, title: String, documents: List<String>): Metadata {
        val matching = models(source, id, title, documents)
        return Metadata(readCommunity(source, id, matching), readDescription(matching))
    }

    fun extract(source: CatalogSource, id: String, title: String, documents: List<String>): CatalogCommunity =
        readCommunity(source, id, models(source, id, title, documents))

    private fun readCommunity(source: CatalogSource, id: String, matching: List<JsonObject>): CatalogCommunity {
        var rating: Double? = null
        var count: Int? = null
        var comments: Int? = null
        val reviews = ArrayList<CatalogReview>()
        matching.forEach { model ->
            val aggregate = model["aggregateRating"] as? JsonObject
            val directCount = listOf("ratingCount", "reviewCount", "ratingsCount").firstNotNullOfOrNull { model.count(it) }
            val n = aggregate?.count("ratingCount") ?: aggregate?.count("reviewCount") ?: directCount
            val value = aggregate?.number("ratingValue") ?: listOf("ratingValue", "averageRating", "ratingAverage").firstNotNullOfOrNull { model.number(it) }
                ?: model.number("rating").takeIf { directCount != null }
            val normalized = normalizeRating(value, aggregate?.number("bestRating"), n)
            if (rating == null && normalized != null) { rating = normalized; count = n }
            else if (count == null) count = n
            if (comments == null) comments = model.count("commentCount") ?: model.count("commentsCount")
            // Arrays belong to this exact model. Never search arbitrary page lists for comment-like objects.
            listOf("review", "reviews", "reviewList", "comments", "commentList").forEach { key ->
                entries(model[key]).take(MAX_REVIEWS).forEach { entry ->
                    review(source, id, entry, comment = key.startsWith("comment"))?.let { reviews += it }
                }
            }
        }
        return CatalogCommunity(rating, count, comments, reviews.distinctBy { listOf(it.author, it.text, it.publishedAt) }.take(MAX_REVIEWS))
    }

    /** Full description of the matching model; social preview descriptions are only a fallback. */
    fun description(source: CatalogSource, id: String, title: String, documents: List<String>): String? =
        readDescription(models(source, id, title, documents))

    private fun readDescription(matching: List<JsonObject>): String? = matching.firstNotNullOfOrNull { model ->
            val ext = model["designExtension"] as? JsonObject
            listOf("description", "descriptionHtml", "designDescription", "introduction", "summary")
                .firstNotNullOfOrNull { key -> (model.text(key) ?: ext?.text(key))?.let { plainText(it, 20_000) } }
        }

    private fun entries(el: JsonElement?, depth: Int = 0): List<JsonObject> = when {
        depth > 3 -> emptyList()
        el is JsonArray -> el.take(MAX_REVIEWS).mapNotNull { it as? JsonObject }
        el is JsonObject && listOf("reviewBody", "content", "text", "comment", "description").any { el.text(it) != null } -> listOf(el)
        el is JsonObject -> listOf("items", "list", "results", "data").firstNotNullOfOrNull { el[it]?.let { e -> entries(e, depth + 1) } }.orEmpty()
        else -> emptyList()
    }

    private fun review(source: CatalogSource, id: String, r: JsonObject, comment: Boolean, depth: Int = 0): CatalogReview? {
        if (listOf("designId", "modelId", "thingId", "model_id").any { r.text(it)?.let { v -> v != id } == true }) return null
        val reviewed = r["itemReviewed"]
        fun referenceMatches(value: JsonElement?): Boolean = when (value) {
            is JsonPrimitive -> value.contentOrNull?.let { it == id || CatalogExtraction.idAndUrl(source, it)?.first == id } == true
            is JsonObject -> {
                val ids = listOf("id", "designId", "modelId", "thingId", "model_id").mapNotNull { value.text(it) }
                val urls = listOf("url", "@id", "canonicalUrl").mapNotNull { value.text(it) }
                (ids.isNotEmpty() || urls.isNotEmpty()) && ids.all { it == id } && urls.all { CatalogExtraction.idAndUrl(source, it)?.first == id }
            }
            else -> false
        }
        if (reviewed != null && reviewed !is JsonNull && !referenceMatches(reviewed)) return null
        val body = listOf("reviewBody", "content", "text", "comment", "description").firstNotNullOfOrNull { r.text(it) }
            ?.let { plainText(it, 4000) }
        val images = imageUrls(source, JsonArray(listOf("image", "images", "photos", "pictures").mapNotNull { r[it] }))
        val author = listOf("author", "user", "creator").firstNotNullOfOrNull { key ->
            when (val a = r[key]) {
                is JsonObject -> listOf("name", "nickname", "nickName", "username", "userName").firstNotNullOfOrNull { a.text(it) }
                is JsonPrimitive -> a.contentOrNull
                else -> null
            }
        } ?: r.text("userName")
        val score = r["reviewRating"] as? JsonObject
        // Plain comments may have likes or generic scores; only explicit review ratings count as stars.
        val value = score?.number("ratingValue") ?: if (!comment) r.number("rating") ?: r.number("ratingValue") else null
        val stars = normalizeRating(value, score?.number("bestRating"), null)
        if (body == null && images.isEmpty() && stars == null) return null
        val published = listOf("datePublished", "createdAt", "createTime", "created_at").firstNotNullOfOrNull { r.text(it)?.let(::timestamp) }
        val replies = if (depth == 0) entries(r["replies"] ?: r["replyList"]).take(10).mapNotNull { review(source, id, it, true, 1) } else emptyList()
        return CatalogReview(author?.trim()?.take(80), body.orEmpty(), stars, published, images, isComment = comment || stars == null, replies = replies)
    }

    private fun imageUrls(source: CatalogSource, el: JsonElement?): List<String> {
        val images = LinkedHashSet<String>()
        var nodes = 0
        fun visit(value: JsonElement?, depth: Int) {
            if (++nodes > 64 || depth > 4 || images.size >= 8) return
            when (value) {
                is JsonPrimitive -> value.contentOrNull?.let { CatalogExtraction.validImage(source, it) }?.let(images::add)
                is JsonArray -> value.take(8).forEach { visit(it, depth + 1) }
                is JsonObject -> listOf("url", "src", "imageUrl", "original", "contentUrl")
                    .firstNotNullOfOrNull { value.text(it)?.let { u -> CatalogExtraction.validImage(source, u) } }?.let(images::add)
                else -> Unit
            }
        }
        visit(el, 0)
        return images.toList()
    }

    private fun plainText(raw: String, max: Int): String? = CatalogText.plain(raw, max)

    private fun timestamp(text: String): Long? {
        val number = text.toLongOrNull()
        if (number != null && number < 0) return null
        val value = number?.let { if (it < 10_000_000_000L) it * 1000 else it }
            ?: runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDate.parse(text.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
        return value?.takeIf { it in 0..4_102_444_800_000L }
    }
    private fun normalizeRating(value: Double?, best: Double?, count: Int?): Double? {
        val scale = best ?: 5.0
        if (value == null || !value.isFinite() || scale <= 0 || !scale.isFinite() || value < 0 || value > scale || count == 0) return null
        return value / scale * 5
    }
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.number(key: String) = text(key)?.toDoubleOrNull()
    private fun JsonObject.count(key: String) = text(key)?.toIntOrNull()?.takeIf { it >= 0 }
}
