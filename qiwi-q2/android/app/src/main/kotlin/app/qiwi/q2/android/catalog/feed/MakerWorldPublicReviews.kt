package app.qiwi.q2.android.catalog.feed

import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.SafeDownloader
import app.qiwi.q2.android.catalog.readResponse
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit

/** Anonymous, public MakerWorld records. No session, cookies, token or printer endpoint. */
class MakerWorldPublicReviews(private val client: OkHttpClient = publicClient()) {
    suspend fun page(modelId: String, offset: Int = 0): CatalogCommunity = withContext(Dispatchers.IO) {
        require(modelId.matches(Regex("[0-9]{1,18}")) && offset in 0..100_000)
        val url = ENDPOINT.toHttpUrl().newBuilder().addQueryParameter("designId", modelId)
            .addQueryParameter("offset", offset.toString()).addQueryParameter("limit", "20")
            .addQueryParameter("type", "0").addQueryParameter("sort", "0").build()
        client.newCall(Request.Builder().url(url).header("Accept", "application/json").get().build()).readResponse { r ->
            if (!r.isSuccessful) throw CatalogSourceException(when (r.code) {
                401, 403 -> FailureKind.LOGIN
                429 -> FailureKind.NETWORK
                else -> FailureKind.NETWORK
            }, "MakerWorld HTTP ${r.code}")
            val body = r.body ?: throw CatalogSourceException(FailureKind.PARSE, "MakerWorld: empty response")
            val bytes = body.byteStream().use { CameraSnapshotFetcher.readBounded(it, MAX_BYTES) }
            parse(modelId, bytes.toString(Charsets.UTF_8), offset)
        }
    }

    companion object {
        const val ENDPOINT = "https://api.bambulab.com/v1/comment-service/commentandrating"
        private const val MAX_BYTES = 1024 * 1024
        private fun publicClient() = OkHttpClient.Builder().dns(SafeDownloader.publicDns())
            .connectTimeout(2, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).addNetworkInterceptor(SafeDownloader.guardInterceptor()).build()

        /** Pure adapter, also exercised with hostile local fixtures. Server order is not labelled newest. */
        fun parse(modelId: String, text: String, offset: Int = 0): CatalogCommunity {
            require(modelId.matches(Regex("[0-9]{1,18}")) && offset in 0..100_000)
            if (text.length > MAX_BYTES) throw CatalogSourceException(FailureKind.PARSE, "MakerWorld: response too large")
            val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                ?: throw CatalogSourceException(FailureKind.PARSE, "MakerWorld: invalid response")
            val hits = root["hits"] as? JsonArray ?: throw CatalogSourceException(FailureKind.PARSE, "MakerWorld: records missing")
            val records = hits.take(20).mapNotNull { hit ->
                val item = hit as? JsonObject ?: return@mapNotNull null
                val rating = item["ratingItem"] as? JsonObject
                val comment = item["comment"] as? JsonObject
                if (rating != null) record(modelId, rating, rating = true) else comment?.let { record(modelId, it, rating = false) }
            }.distinctBy { it.id ?: "${it.author}|${it.publishedAt}|${it.text}" }
            val total = root.count("total")
            val next = (offset + hits.size).takeIf { hits.isNotEmpty() && it <= 100_000 && total != null && it < total }
            // Subsequent pages can contain zero summary counts: the caller preserves page zero.
            return CatalogCommunity(ratingCount = root.count("ratingCount"), commentCount = root.count("commentCount"),
                reviews = records, totalRecords = total, nextOffset = next)
        }

        private fun record(modelId: String, o: JsonObject, rating: Boolean, depth: Int = 0): CatalogReview? {
            if (o.str("designId") != modelId || (o["isValid"] as? JsonPrimitive)?.booleanOrNull == false) return null
            val score = if (rating) (o["score"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it in 0.0..5.0 } else null
            val body = CatalogText.plain(o.str("content").orEmpty(), 4000).orEmpty()
            val images = (o["images"] as? JsonArray).orEmpty().take(8).mapNotNull { e ->
                val value = (e as? JsonPrimitive)?.contentOrNull ?: (e as? JsonObject)?.str("url")
                CatalogExtraction.validImage(CatalogSource.MAKERWORLD, value)
            }.distinct()
            val replies = if (depth == 0) ((o[if (rating) "instRatingReply" else "commentReply"] as? JsonArray).orEmpty())
                .take(20).mapNotNull { (it as? JsonObject)?.let { reply -> record(modelId, reply, rating = false, depth = 1) } } else emptyList()
            if (body.isBlank() && images.isEmpty() && score == null && replies.isEmpty()) return null
            val user = (o[if (rating) "creator" else "user"] as? JsonObject)
            val avatar = user?.str("avatar")?.takeIf { CatalogRules.isAllowedDownloadUrl(it) && CatalogSites.hostAllowed(CatalogSource.MAKERWORLD, CatalogRules.hostOf(it)) }
            val time = o.str("createTime")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
                ?.takeIf { it in 0..4_102_444_800_000L }
            return CatalogReview(author = (user?.str("name") ?: user?.str("handle"))?.take(80), text = body, rating = score,
                publishedAt = time, images = images, isComment = !rating, replies = replies,
                id = o.str("id")?.take(80)?.let { (if (rating) "rating:" else "comment:") + it }, avatar = avatar)
        }
        private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
        private fun JsonObject.count(key: String) = str(key)?.toIntOrNull()?.takeIf { it >= 0 }
    }
}
