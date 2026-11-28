package app.qiwi.q2.domain.io

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Reads at most [limit] bytes without relying on InputStream.readNBytes (Android API 33). */
fun InputStream.readNBytesCompat(limit: Int): ByteArray {
    require(limit >= 0) { "byte limit must be non-negative" }
    val buffer = ByteArray(minOf(limit, 8192))
    val output = ByteArrayOutputStream(buffer.size)
    while (output.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (read < 0) break
        if (read == 0) {
            val next = read()
            if (next < 0) break
            output.write(next)
        } else output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
