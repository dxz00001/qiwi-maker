package app.qiwi.q2.domain.gcode

import app.qiwi.q2.domain.files.ModelThumbnail
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

/**
 * Miniatura embutida no G-code, no formato que o Moonraker lê (`parse_thumbnails` do fork QIDI Q2-MR, igual ao
 * do Moonraker padrão e ao que PrusaSlicer/OrcaSlicer/QIDI Studio gravam para PNG):
 *
 * ```
 * ; THUMBNAIL_BLOCK_START
 * ;
 * ; thumbnail begin 380x380 12345      <- largura x altura e nº de caracteres base64 (soma das linhas)
 * ; iVBORw0KGgo…                       <- PNG em base64, 78 caracteres por linha
 * ; thumbnail end
 * ;
 * ; THUMBNAIL_BLOCK_END
 * ```
 *
 * O Moonraker grava cada bloco em `.thumbs/<arquivo>-<L>x<A>.png` e devolve `thumbnails` em
 * `/server/files/metadata`; sem um bloco válido (o tamanho declarado tem de bater com o base64) não há miniatura.
 * Tamanhos: os de `thumbnails` do perfil "Qidi Q2 0.4" do Orca 2.4.2 (`380x380, 210x210, 110x110`), todos em PNG.
 *
 * Tudo aqui é comentário para o Klipper e para o pré-voo. A injeção reescreve o arquivo: o chamador DEVE calcular
 * o SHA-256 e criar o `VerifiedGCode` DEPOIS (arquivo final).
 */
object GCodeThumbnail {
    /** Lados (px) das miniaturas quadradas: `thumbnails = 380x380/COLPIC, 210x210/COLPIC, 110x110/PNG` do perfil Q2 do Orca. */
    val SIZES = listOf(380, 210, 110)
    const val ROW_LENGTH = 78
    /** O Moonraker lê só o 1 MiB inicial para achar o bloco (READ_SIZE de metadata.py). */
    const val MOONRAKER_READ_SIZE = 1024 * 1024
    /** Teto do bloco inteiro (base64), bem abaixo do READ_SIZE. */
    const val MAX_BLOCK_BASE64 = 600 * 1024

    class Thumb(val width: Int, val height: Int, val png: ByteArray) {
        val base64: String by lazy { Base64.getEncoder().encodeToString(png) }
    }

    enum class Injection { INJECTED, ALREADY_HAS_THUMBNAIL, NO_PLACE }

    private val EXISTING = Regex("""(?m)^;\s*(?:thumbnail begin\s+\d+x\d+\s+\d+|png begin|jpg begin|gimage:|simage:)""")

    /** O arquivo já tem miniatura (PNG do Moonraker, ou os formatos ColPic/Creality do QIDI Studio) nos primeiros 1 MiB? */
    fun hasThumbnail(file: File): Boolean = EXISTING.containsMatchIn(head(file, MOONRAKER_READ_SIZE))

    private fun head(file: File, n: Int): String = file.inputStream().use { s ->
        val buf = ByteArray(n); var off = 0
        while (off < n) { val r = s.read(buf, off, n - off); if (r < 0) break; off += r }
        String(buf, 0, off, Charsets.ISO_8859_1)
    }

    /** O bloco, linha por linha, com o fim de linha [eol]. */
    fun block(thumbs: List<Thumb>, eol: String = "\n"): String = buildString {
        append("; THUMBNAIL_BLOCK_START").append(eol).append(";").append(eol)
        for (t in thumbs) {
            val b64 = t.base64
            append("; thumbnail begin ${t.width}x${t.height} ${b64.length}").append(eol)
            var i = 0
            while (i < b64.length) { append("; ").append(b64, i, minOf(i + ROW_LENGTH, b64.length)).append(eol); i += ROW_LENGTH }
            append("; thumbnail end").append(eol).append(";").append(eol)
        }
        append("; THUMBNAIL_BLOCK_END").append(eol).append(eol)
    }

    /** Miniaturas quadradas (transparentes nas bordas) a partir de uma imagem; não amplia além do tamanho da origem. */
    fun fromImage(img: ModelThumbnail.Image, sizes: List<Int> = SIZES): List<Thumb> {
        val maxDim = maxOf(img.width, img.height)
        val use = sizes.filter { it <= maxDim }.ifEmpty { listOf(sizes.min()) }
        return capped(use.map { s -> PngCodec.fitSquare(img, s).let { Thumb(s, s, PngCodec.encode(s, s, it.argb)) } })
    }

    /** Do PNG da placa de um 3MF (`Metadata/plate_N.png`); null se não for um PNG que dê para ler. */
    fun fromPlatePng(png: ByteArray, sizes: List<Int> = SIZES): List<Thumb>? =
        PngCodec.decode(png)?.let { fromImage(it, sizes) }

    /**
     * Renderiza a malha (STL binário/ASCII) em vista 3/4 sombreada, fundo transparente, com superamostragem 2x.
     * null se a malha estiver vazia ou ilegível.
     */
    fun fromStl(stl: File, sizes: List<Int> = SIZES): List<Thumb>? = runCatching {
        val side = sizes.max() * 2
        val img = stl.inputStream().use { ModelThumbnail.renderStl(it, stl.length(), side, side, PALETTE, maxTriangles = 200_000) }
        if (img.argb.none { it ushr 24 != 0 }) null else fromImage(img, sizes)
    }.getOrNull()

    private val PALETTE = ModelThumbnail.Palette(background = 0x00000000, base = 0x6F9FD8)
    private val PLACEHOLDER_PALETTE = ModelThumbnail.Palette(background = 0x00000000, base = 0x9AA0A6)

    /**
     * Ícone neutro (cubo cinza) para G-code sem imagem do modelo disponível (ex.: G-code importado sem modelo ao lado):
     * melhor que o quadro vazio com "!" da tela da Q2. Não representa o objeto.
     */
    fun placeholder(sizes: List<Int> = SIZES): List<Thumb> {
        val s = 20f
        val v = listOf(0f, s).flatMap { x -> listOf(0f, s).flatMap { y -> listOf(0f, s).map { z -> floatArrayOf(x, y, z) } } }
        val faces = listOf(intArrayOf(0, 1, 3, 2), intArrayOf(4, 6, 7, 5), intArrayOf(0, 4, 5, 1), intArrayOf(2, 3, 7, 6), intArrayOf(0, 2, 6, 4), intArrayOf(1, 5, 7, 3))
        val tris = faces.flatMap { f -> listOf(intArrayOf(f[0], f[1], f[2]), intArrayOf(f[0], f[2], f[3])) }
        val bb = java.nio.ByteBuffer.allocate(84 + 50 * tris.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.position(80); bb.putInt(tris.size)
        for (t in tris) { repeat(3) { bb.putFloat(0f) }; t.forEach { i -> v[i].forEach { bb.putFloat(it) } }; bb.putShort(0) }
        val side = sizes.max() * 2
        val img = ModelThumbnail.renderStl(bb.array().inputStream(), bb.array().size.toLong(), side, side, PLACEHOLDER_PALETTE)
        return fromImage(img, sizes)
    }

    private fun capped(all: List<Thumb>): List<Thumb> {
        var list = all.sortedByDescending { it.width }
        while (list.size > 1 && list.sumOf { it.base64.length } > MAX_BLOCK_BASE64) list = list.drop(1)
        return list
    }

    /**
     * Injeta o bloco logo depois dos comentários do cabeçalho e antes do primeiro comando
     * (depois de `; HEADER_BLOCK_END` quando existe, como o Orca). Não faz nada se já houver miniatura.
     * Reescreve o arquivo de forma atômica (arquivo temporário na mesma pasta).
     */
    fun inject(file: File, thumbs: List<Thumb>): Injection {
        require(thumbs.isNotEmpty())
        val headText = head(file, MOONRAKER_READ_SIZE)
        if (EXISTING.containsMatchIn(headText)) return Injection.ALREADY_HAS_THUMBNAIL
        val firstNl = headText.indexOf('\n')
        val eol = if (firstNl > 0 && headText[firstNl - 1] == '\r') "\r\n" else "\n"
        val offset = insertionOffset(headText) ?: return Injection.NO_PLACE
        val tmp = File(file.parentFile, file.name + ".thumb.tmp")
        try {
            tmp.outputStream().buffered(256 * 1024).use { out ->
                file.inputStream().use { src ->
                    var left = offset.toLong()
                    val buf = ByteArray(64 * 1024)
                    while (left > 0) { val r = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (r < 0) break; out.write(buf, 0, r); left -= r }
                    out.write(block(thumbs, eol).toByteArray(Charsets.ISO_8859_1))
                    while (true) { val r = src.read(buf); if (r < 0) break; out.write(buf, 0, r) }
                }
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
        return Injection.INJECTED
    }

    /** Offset (em bytes; o texto é ISO-8859-1, 1 char = 1 byte) onde o bloco entra; null se não achar lugar no início. */
    internal fun insertionOffset(head: String): Int? {
        var pos = 0
        while (pos < head.length) {
            val nl = head.indexOf('\n', pos)
            val end = if (nl < 0) head.length else nl + 1
            val line = head.substring(pos, end).trim()
            if (line == "; HEADER_BLOCK_END") return if (nl < 0) null else end
            if (line.isNotEmpty() && !line.startsWith(";")) return pos
            if (nl < 0) return null
            pos = end
        }
        return null
    }
}
