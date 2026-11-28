package app.qiwi.q2.android.catalog

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only transform the public image CDNs we observed. Preserve signatures and watermark operations. */
object CatalogImageUrls {
    private fun supported(host: String) = listOf("bblmw.com", "creality.com").any { host == it || host.endsWith(".$it") }
    private fun signed(names: Set<String>) = names.any { it.matches(Regex("(?i)(.*signature.*|.*token.*|key|exp|expires|x-amz-.*|x-oss-signature)")) }
    private fun operations(value: String?) = value.orEmpty().split('/').filter {
        it.isNotBlank() && it != "image" && !it.startsWith("resize,") && !it.startsWith("format,") && !it.startsWith("crop,")
    }

    fun sized(url: String, pixels: Int): String {
        val u = url.toHttpUrlOrNull() ?: return url
        if (u.scheme != "https" || !supported(u.host) || signed(u.queryParameterNames)) return url
        val ops = operations(u.queryParameter("x-oss-process"))
        val side = pixels.coerceIn(120, 2048)
        val process = (listOf("image", "resize,m_lfit,w_$side,h_$side,limit_1", "format,webp") + ops).joinToString("/")
        return u.newBuilder().setQueryParameter("x-oss-process", process).build().toString()
    }

    fun identity(url: String): String {
        val u = url.toHttpUrlOrNull() ?: return url
        if (!supported(u.host) || signed(u.queryParameterNames)) return url
        val b = u.newBuilder().removeAllQueryParameters("x-oss-process")
        val ops = operations(u.queryParameter("x-oss-process")).filterNot { it.startsWith("ignore-error,") }
        if (ops.isNotEmpty()) b.addQueryParameter("x-oss-process", (listOf("image") + ops).joinToString("/"))
        return b.build().toString()
    }

    /**
     * Identity of reusable pixels, rather than of a gallery page. A crop/fill thumbnail and the
     * complete photo share a gallery page, but must never share a decoded bitmap. Only remove a
     * known aspect-preserving resize; keep crops, padding, format, quality and unknown operations.
     */
    fun bitmapIdentity(url: String): String {
        val u = url.toHttpUrlOrNull() ?: return url
        if (!supported(u.host) || signed(u.queryParameterNames)) return url
        val processes = u.queryParameterValues("x-oss-process")
        // Ambiguous/unsupported processing must not be normalised into a different request.
        if (processes.size != 1) return url
        val pipeline = processes.single().orEmpty().split('/').filter { it.isNotBlank() && it != "image" }
        // A crop's coordinates or a watermark's position may depend on an earlier resize. Keep
        // that whole pipeline intact instead of treating resize+crop as an alias of crop alone.
        val independent = pipeline.all {
            isAspectPreservingResize(it) || it.startsWith("format,") || it.startsWith("quality,") || it.startsWith("ignore-error,")
        }
        val ops = if (independent) pipeline.filterNot(::isAspectPreservingResize) else pipeline
        val b = u.newBuilder().removeAllQueryParameters("x-oss-process")
        if (ops.isNotEmpty()) b.addQueryParameter("x-oss-process", (listOf("image") + ops).joinToString("/"))
        return b.build().toString()
    }

    private fun isAspectPreservingResize(operation: String): Boolean {
        val parts = operation.split(',')
        return parts.first() == "resize" && parts.size > 1 && parts.drop(1).all {
            it == "m_lfit" || it == "limit_0" || it == "limit_1" || it.matches(Regex("[whp]_[0-9]+"))
        }
    }

    /** A CDN thumbnail and its full-size photo occupy one page, in the source's order. */
    fun gallery(preferred: List<String>, fallback: String?): List<String> =
        (preferred + listOfNotNull(fallback)).distinctBy(::identity).take(40)
}
