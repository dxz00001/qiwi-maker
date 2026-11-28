package app.qiwi.q2.domain.files

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Miniaturas para os cards da biblioteca:
 * - 3MF: usa a imagem embutida pelo fatiador (Metadata/plate_N.png, Thumbnails/…, Metadata/thumbnail.png);
 * - STL: renderização sombreada própria (rasterização com z-buffer), sem GPU e sem dependências.
 * Resultado em ARGB (Int por pixel), para o app converter em Bitmap.
 */
object ModelThumbnail {

    data class Palette(val background: Int, val base: Int, val light: Double = 0.85, val ambient: Double = 0.25)

    class Image(val width: Int, val height: Int, val argb: IntArray)

    /** Bytes da melhor imagem embutida no 3MF (PNG/JPG), ou null. Lê no máximo [maxImageBytes]. */
    fun extract3mfThumbnail(input: InputStream, maxEntries: Int = 5_000, maxImageBytes: Int = 4 * 1024 * 1024): ByteArray? {
        var best: Pair<Int, ByteArray>? = null
        ZipInputStream(input).use { zip ->
            var n = 0
            while (true) {
                val e = zip.nextEntry ?: break
                if (++n > maxEntries) break
                val name = e.name.lowercase()
                val rank = when {
                    name == "metadata/plate_1.png" -> 0
                    Regex("""^metadata/plate_\d+\.png$""").matches(name) -> 1
                    name == "metadata/thumbnail.png" || name == "thumbnails/thumbnail.png" -> 2
                    name.startsWith("metadata/top_") || name.startsWith("metadata/pick_") -> 9 // máscaras técnicas
                    (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")) &&
                        (name.startsWith("thumbnails/") || name.startsWith("metadata/")) -> 3
                    else -> -1
                }
                if (rank < 0 || rank >= 9) continue
                if (best != null && best!!.first <= rank) continue
                val out = ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                var total = 0
                var tooBig = false
                while (true) {
                    val r = zip.read(buf); if (r < 0) break
                    total += r
                    if (total > maxImageBytes) { tooBig = true; break }
                    out.write(buf, 0, r)
                }
                if (!tooBig && looksLikeImage(out.toByteArray())) best = rank to out.toByteArray()
            }
        }
        return best?.second
    }

    private fun looksLikeImage(b: ByteArray) = b.size > 8 && (
        (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()) ||
            (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()))

    /**
     * Renderiza um STL (binário ou ASCII) em vista isométrica 3/4, sombreado por normal.
     * Triângulos acima de [maxTriangles] são amostrados para manter o tempo limitado.
     */
    fun renderStl(input: InputStream, sizeBytes: Long, width: Int, height: Int, palette: Palette, maxTriangles: Int = 400_000): Image {
        require(width in 16..2048 && height in 16..2048)
        val tris = readTriangles(input, sizeBytes, maxTriangles)
        return render(tris, width, height, palette)
    }

    /** Triângulos como FloatArray [x1,y1,z1,x2,y2,z2,x3,y3,z3,...]. */
    internal fun readTriangles(input: InputStream, sizeBytes: Long, maxTriangles: Int): FloatArray {
        val bis = input.buffered(256 * 1024)
        bis.mark(84)
        val header = ByteArray(84)
        var off = 0
        while (off < 84) { val r = bis.read(header, off, 84 - off); if (r < 0) break; off += r }
        val count = if (off == 84) ByteBuffer.wrap(header, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL else -1
        if (count >= 0 && sizeBytes == 84 + 50 * count) {
            val step = max(1L, (count + maxTriangles - 1) / maxTriangles)
            val outCount = ((count + step - 1) / step).toInt()
            val out = FloatArray(outCount * 9)
            val rec = ByteArray(50)
            val bb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN)
            var o = 0
            for (i in 0 until count) {
                var got = 0
                while (got < 50) { val r = bis.read(rec, got, 50 - got); if (r < 0) break; got += r }
                if (got < 50) break
                if (i % step != 0L || o + 9 > out.size) continue
                for (k in 0 until 9) out[o++] = bb.getFloat(12 + k * 4)
            }
            return out.copyOf(o)
        }
        bis.reset()
        val list = ArrayList<Float>()
        bis.bufferedReader(Charsets.US_ASCII).useLines { lines ->
            for (line in lines) {
                val t = line.trim()
                if (!t.startsWith("vertex")) continue
                val p = t.split(Regex("\\s+"))
                if (p.size < 4) continue
                list += p[1].toFloatOrNull() ?: 0f; list += p[2].toFloatOrNull() ?: 0f; list += p[3].toFloatOrNull() ?: 0f
                if (list.size >= maxTriangles * 9) break
            }
        }
        val n = list.size - list.size % 9
        return FloatArray(n) { list[it] }
    }

    internal fun render(t: FloatArray, w: Int, h: Int, pal: Palette): Image {
        val px = IntArray(w * h) { pal.background }
        if (t.size < 9) return Image(w, h, px)
        // Rotação: 35° em torno de Z, depois inclinação de 30° (vista 3/4 de cima).
        val az = Math.toRadians(-35.0); val el = Math.toRadians(-60.0)
        val ca = cos(az); val sa = sin(az); val ce = cos(el); val se = sin(el)
        val n = t.size / 3
        val vx = DoubleArray(n); val vy = DoubleArray(n); val vz = DoubleArray(n)
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (i in 0 until n) {
            val x = t[i * 3].toDouble(); val y = t[i * 3 + 1].toDouble(); val z = t[i * 3 + 2].toDouble()
            val x1 = x * ca - y * sa; val y1 = x * sa + y * ca
            val y2 = y1 * ce - z * se; val z2 = y1 * se + z * ce
            vx[i] = x1; vy[i] = -z2; vz[i] = y2 // tela: x à direita, y para baixo, profundidade = y2
            minX = min(minX, vx[i]); maxX = max(maxX, vx[i]); minY = min(minY, vy[i]); maxY = max(maxY, vy[i])
        }
        val spanX = (maxX - minX).coerceAtLeast(1e-6); val spanY = (maxY - minY).coerceAtLeast(1e-6)
        val margin = 0.12
        val scale = min(w * (1 - 2 * margin) / spanX, h * (1 - 2 * margin) / spanY)
        val ox = (w - spanX * scale) / 2 - minX * scale
        val oy = (h - spanY * scale) / 2 - minY * scale
        val zbuf = DoubleArray(w * h) { Double.NEGATIVE_INFINITY }
        val lx = -0.4; val ly = -0.7; val lz = 0.6
        val ll = sqrt(lx * lx + ly * ly + lz * lz)
        val br = (pal.base shr 16) and 0xff; val bg = (pal.base shr 8) and 0xff; val bb = pal.base and 0xff
        var i = 0
        while (i + 2 < n) {
            val ax = vx[i] * scale + ox; val ay = vy[i] * scale + oy; val azz = vz[i]
            val bx = vx[i + 1] * scale + ox; val by = vy[i + 1] * scale + oy; val bzz = vz[i + 1]
            val cx = vx[i + 2] * scale + ox; val cy = vy[i + 2] * scale + oy; val czz = vz[i + 2]
            // Normal no espaço de vista para sombrear (independe da orientação do STL).
            val ux = vx[i + 1] - vx[i]; val uy = vy[i + 1] - vy[i]; val uz = vz[i + 1] - vz[i]
            val wx = vx[i + 2] - vx[i]; val wy = vy[i + 2] - vy[i]; val wz = vz[i + 2] - vz[i]
            var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
            val nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl > 0) { nx /= nl; ny /= nl; nz /= nl }
            val lambert = kotlin.math.abs(nx * lx + ny * ly + nz * lz) / ll
            val k = (pal.ambient + pal.light * lambert).coerceIn(0.0, 1.0)
            val color = (0xff shl 24) or ((br * k).toInt() shl 16) or ((bg * k).toInt() shl 8) or (bb * k).toInt()
            val minPx = max(0, min(ax, min(bx, cx)).toInt()); val maxPx = min(w - 1, max(ax, max(bx, cx)).toInt() + 1)
            val minPy = max(0, min(ay, min(by, cy)).toInt()); val maxPy = min(h - 1, max(ay, max(by, cy)).toInt() + 1)
            val area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            if (kotlin.math.abs(area) > 1e-9) {
                for (py in minPy..maxPy) for (pxx in minPx..maxPx) {
                    val sx = pxx + 0.5; val sy = py + 0.5
                    val w0 = ((bx - sx) * (cy - sy) - (by - sy) * (cx - sx)) / area
                    val w1 = ((cx - sx) * (ay - sy) - (cy - sy) * (ax - sx)) / area
                    val w2 = 1 - w0 - w1
                    if (w0 < 0 || w1 < 0 || w2 < 0) continue
                    val depth = w0 * azz + w1 * bzz + w2 * czz
                    val idx = py * w + pxx
                    if (depth > zbuf[idx]) { zbuf[idx] = depth; px[idx] = color }
                }
            }
            i += 3
        }
        return Image(w, h, px)
    }
}
