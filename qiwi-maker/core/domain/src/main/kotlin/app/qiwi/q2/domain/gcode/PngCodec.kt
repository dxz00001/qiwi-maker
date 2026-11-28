package app.qiwi.q2.domain.gcode

import app.qiwi.q2.domain.files.ModelThumbnail
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PNG mínimo e puro (sem ImageIO/Bitmap, que não existem em todo lugar onde o domínio roda):
 * grava RGBA 8 bits e lê PNG 8/16 bits sem entrelaçamento (cinza, RGB, paleta, cinza+alfa, RGBA).
 * Serve só para miniaturas embutidas no G-code.
 */
object PngCodec {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** PNG RGBA 8 bits; [argb] não pré-multiplicado (como `ModelThumbnail.Image`). Filtro Sub, deflate nível 9. */
    fun encode(width: Int, height: Int, argb: IntArray): ByteArray {
        require(width in 1..4096 && height in 1..4096 && argb.size == width * height)
        val stride = width * 4
        val raw = ByteArray((stride + 1) * height)
        var o = 0
        val line = ByteArray(stride)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val p = argb[y * width + x]
                line[x * 4] = (p shr 16).toByte(); line[x * 4 + 1] = (p shr 8).toByte()
                line[x * 4 + 2] = p.toByte(); line[x * 4 + 3] = (p ushr 24).toByte()
            }
            raw[o++] = 1 // filtro Sub
            for (i in 0 until stride) raw[o++] = (line[i] - (if (i >= 4) line[i - 4] else 0)).toByte()
        }
        val deflater = Deflater(9)
        val compressed = ByteArrayOutputStream()
        try {
            deflater.setInput(raw); deflater.finish()
            val buf = ByteArray(64 * 1024)
            while (!deflater.finished()) compressed.write(buf, 0, deflater.deflate(buf))
        } finally {
            deflater.end()
        }
        val out = ByteArrayOutputStream(compressed.size() + 128)
        out.write(SIGNATURE)
        chunk(out, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(8).put(6).put(0).put(0).put(0).array())
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.write(ByteBuffer.allocate(4).putInt(data.size).array())
        val t = type.toByteArray(Charsets.US_ASCII)
        out.write(t); out.write(data)
        val crc = CRC32().apply { update(t); update(data) }
        out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
    }

    /** Largura e altura lidas do IHDR; null se não for PNG. */
    fun size(png: ByteArray): Pair<Int, Int>? {
        if (png.size < 33 || !png.copyOfRange(0, 8).contentEquals(SIGNATURE)) return null
        val bb = ByteBuffer.wrap(png, 16, 8)
        val w = bb.int; val h = bb.int
        return if (w in 1..65535 && h in 1..65535) w to h else null
    }

    /** Decodifica para ARGB (não pré-multiplicado). null se não for um PNG suportado ou passar dos limites. */
    fun decode(png: ByteArray, maxDim: Int = 4096): ModelThumbnail.Image? = runCatching { decodeOrThrow(png, maxDim) }.getOrNull()

    private fun decodeOrThrow(png: ByteArray, maxDim: Int): ModelThumbnail.Image? {
        val (w, h) = size(png) ?: return null
        if (w > maxDim || h > maxDim || w.toLong() * h > 16_000_000L) return null
        var pos = 8
        var depth = 0; var colorType = -1; var interlace = 1
        var palette: ByteArray? = null; var trns: ByteArray? = null
        val idat = ByteArrayOutputStream()
        while (pos + 12 <= png.size) {
            val len = ByteBuffer.wrap(png, pos, 4).int
            if (len < 0 || pos + 12 + len > png.size) return null
            val type = String(png, pos + 4, 4, Charsets.US_ASCII)
            val d = pos + 8
            when (type) {
                "IHDR" -> { depth = png[d + 8].toInt(); colorType = png[d + 9].toInt(); interlace = png[d + 12].toInt() }
                "PLTE" -> palette = png.copyOfRange(d, d + len)
                "tRNS" -> trns = png.copyOfRange(d, d + len)
                "IDAT" -> { idat.write(png, d, len); if (idat.size() > 16 * 1024 * 1024) return null }
                "IEND" -> pos = png.size
            }
            pos += 12 + len
        }
        if (interlace != 0 || depth != 8 && depth != 16) return null
        val channels = when (colorType) { 0 -> 1; 2 -> 3; 3 -> 1; 4 -> 2; 6 -> 4; else -> return null }
        if (colorType == 3 && (depth != 8 || palette == null)) return null
        val bytesPerSample = depth / 8
        val bpp = channels * bytesPerSample
        val stride = w * bpp
        val inflater = Inflater()
        val raw = ByteArray((stride + 1) * h)
        try {
            inflater.setInput(idat.toByteArray())
            var off = 0
            while (off < raw.size) {
                val n = inflater.inflate(raw, off, raw.size - off)
                if (n == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break
                off += n
            }
            if (off < raw.size) return null
        } finally {
            inflater.end()
        }
        val img = ByteArray(stride * h)
        for (y in 0 until h) {
            val f = raw[y * (stride + 1)].toInt()
            val src = y * (stride + 1) + 1
            val dst = y * stride
            for (i in 0 until stride) {
                val x = raw[src + i].toInt() and 0xff
                val a = if (i >= bpp) img[dst + i - bpp].toInt() and 0xff else 0
                val b = if (y > 0) img[dst - stride + i].toInt() and 0xff else 0
                val c = if (y > 0 && i >= bpp) img[dst - stride + i - bpp].toInt() and 0xff else 0
                img[dst + i] = when (f) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + (a + b) / 2
                    4 -> x + paeth(a, b, c)
                    else -> return null
                }.toByte()
            }
        }
        val px = IntArray(w * h)
        fun s(base: Int, ch: Int) = img[base + ch * bytesPerSample].toInt() and 0xff
        for (i in 0 until w * h) {
            val b = i * bpp
            px[i] = when (colorType) {
                0 -> { val g = s(b, 0); (0xff shl 24) or (g shl 16) or (g shl 8) or g }
                2 -> (0xff shl 24) or (s(b, 0) shl 16) or (s(b, 1) shl 8) or s(b, 2)
                3 -> {
                    val idx = img[b].toInt() and 0xff
                    val p = palette!!
                    if (idx * 3 + 2 >= p.size) 0 else {
                        val al = trns?.getOrNull(idx)?.toInt()?.and(0xff) ?: 0xff
                        (al shl 24) or ((p[idx * 3].toInt() and 0xff) shl 16) or ((p[idx * 3 + 1].toInt() and 0xff) shl 8) or (p[idx * 3 + 2].toInt() and 0xff)
                    }
                }
                4 -> { val g = s(b, 0); (s(b, 1) shl 24) or (g shl 16) or (g shl 8) or g }
                else -> (s(b, 3) shl 24) or (s(b, 0) shl 16) or (s(b, 1) shl 8) or s(b, 2)
            }
        }
        return ModelThumbnail.Image(w, h, px)
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a); val pb = kotlin.math.abs(p - b); val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    /**
     * Reduz/ajusta [src] para caber em um quadrado [size]×[size] (mantém a proporção, centraliza, fundo transparente),
     * com média por área em espaço pré-multiplicado (sem halo escuro nas bordas).
     */
    fun fitSquare(src: ModelThumbnail.Image, size: Int): ModelThumbnail.Image {
        val scale = min(size.toDouble() / src.width, size.toDouble() / src.height)
        val dw = max(1, (src.width * scale).roundToInt()).coerceAtMost(size)
        val dh = max(1, (src.height * scale).roundToInt()).coerceAtMost(size)
        val out = IntArray(size * size)
        val ox = (size - dw) / 2; val oy = (size - dh) / 2
        val fx = src.width.toDouble() / dw; val fy = src.height.toDouble() / dh
        for (y in 0 until dh) {
            val y0 = y * fy; val y1 = (y + 1) * fy
            for (x in 0 until dw) {
                val x0 = x * fx; val x1 = (x + 1) * fx
                var wsum = 0.0; var a = 0.0; var r = 0.0; var g = 0.0; var b = 0.0
                var sy = y0.toInt()
                while (sy < y1 && sy < src.height) {
                    val wy = min(y1, sy + 1.0) - max(y0, sy.toDouble())
                    var sx = x0.toInt()
                    while (sx < x1 && sx < src.width) {
                        val wx = min(x1, sx + 1.0) - max(x0, sx.toDouble())
                        val wgt = wx * wy
                        val p = src.argb[sy * src.width + sx]
                        val pa = (p ushr 24) / 255.0
                        wsum += wgt; a += wgt * pa
                        r += wgt * pa * ((p shr 16) and 0xff); g += wgt * pa * ((p shr 8) and 0xff); b += wgt * pa * (p and 0xff)
                        sx++
                    }
                    sy++
                }
                if (wsum <= 0.0 || a <= 0.0) continue
                val alpha = a / wsum
                out[(y + oy) * size + (x + ox)] =
                    ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or
                        ((r / a).roundToInt().coerceIn(0, 255) shl 16) or ((g / a).roundToInt().coerceIn(0, 255) shl 8) or (b / a).roundToInt().coerceIn(0, 255)
            }
        }
        return ModelThumbnail.Image(size, size, out)
    }
}
