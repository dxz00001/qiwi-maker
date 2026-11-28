package app.qiwi.q2.android.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal data class ReleaseOffer(val version: String, val code: Long, val url: String, val size: Long, val sha256: String)

internal object ReleaseOffers {
    const val MAX_APK_BYTES = 100L * 1024 * 1024
    const val MAX_METADATA_BYTES = 256 * 1024

    private val tagFormat = Regex("v([0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5})")
    private val shaFormat = Regex("sha256:([a-f0-9]{64})")

    fun parse(raw: String, repository: String, installedCode: Long): ReleaseOffer? {
        if (raw.length > MAX_METADATA_BYTES) return null
        val release = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        if ((release["draft"] as? JsonPrimitive)?.booleanOrNull != false ||
            (release["prerelease"] as? JsonPrimitive)?.booleanOrNull != false) return null
        val tag = release.string("tag_name") ?: return null
        val version = tagFormat.matchEntire(tag)?.groupValues?.get(1) ?: return null
        val filePattern = Regex("QIWI-${Regex.escape(version)}-([1-9][0-9]{0,9})\\.apk")
        // There must be exactly one update APK. Ambiguous releases are treated as unavailable.
        val candidates = (release["assets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { filePattern.matches(it.string("name").orEmpty()) }
        val asset = candidates.singleOrNull() ?: return null
        val name = requireNotNull(asset.string("name"))
        val code = filePattern.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()
            ?.takeIf { it > installedCode && it <= 2_100_000_000L } ?: return null
        val url = "https://github.com/$repository/releases/download/$tag/$name"
        if (asset.string("browser_download_url") != url || asset.string("state") != "uploaded") return null
        val size = asset.string("size")?.toLongOrNull()?.takeIf { it in 1..MAX_APK_BYTES } ?: return null
        val digest = shaFormat.matchEntire(asset.string("digest").orEmpty())?.groupValues?.get(1) ?: return null
        return ReleaseOffer(version, code, url, size, digest)
    }

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}
