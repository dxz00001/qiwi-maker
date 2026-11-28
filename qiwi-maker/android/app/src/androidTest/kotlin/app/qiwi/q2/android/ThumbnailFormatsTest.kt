package app.qiwi.q2.android

import android.graphics.Bitmap
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class ThumbnailFormatsTest {
    @Test fun negotiatedImageFormatsDecodeOnEverySupportedAndroid() {
        val original = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        try {
            @Suppress("DEPRECATION")
            val formats = listOf(Bitmap.CompressFormat.WEBP, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG)
            for (format in formats) {
                val bytes = ByteArrayOutputStream().use { out -> original.compress(format, 90, out); out.toByteArray() }
                val decoded = CameraSnapshotFetcher.decodeSampled(bytes, 80)
                assertEquals(format.name, 64, decoded.width)
                assertEquals(format.name, 32, decoded.height)
                decoded.recycle()
            }
        } finally { original.recycle() }
    }
}
