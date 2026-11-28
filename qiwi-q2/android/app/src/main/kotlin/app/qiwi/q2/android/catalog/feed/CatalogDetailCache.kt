package app.qiwi.q2.android.catalog.feed

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Compact public metadata only; no bootstrap session, cookies or expiring download links. */
object CatalogDetailCache {
    @Serializable private data class Entry(val at: Long, val detail: CatalogDetail)
    private val json = Json { ignoreUnknownKeys = true }
    fun encode(detail: CatalogDetail, at: Long): String = json.encodeToString(Entry.serializer(), Entry(at, detail))
    fun decode(text: String, now: Long, maxAge: Long = CatalogCacheCodec.STALE_MAX_MS): Pair<Long, CatalogDetail>? {
        if (text.length > 512_000) return null
        val e = runCatching { json.decodeFromString(Entry.serializer(), text) }.getOrNull() ?: return null
        if (e.at > now + 60_000 || now - e.at > maxAge) return null
        return e.at to e.detail
    }
}
