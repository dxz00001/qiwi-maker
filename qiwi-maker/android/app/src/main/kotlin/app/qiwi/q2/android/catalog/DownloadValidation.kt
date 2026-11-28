package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.ProfileOption
import app.qiwi.q2.android.catalog.feed.ProfileRules
import app.qiwi.q2.android.ui.models.CleanTitle
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** O que o conteúdo de um arquivo baixado realmente é (por assinatura, não pela extensão). */
enum class SniffKind { THREE_MF_OR_ZIP, STL_BINARY, STL_ASCII, OBJ, GCODE, HTML, EMPTY, UNKNOWN }

/** Reconhecimento por conteúdo (puro, testado): páginas de erro/login nunca viram "modelo". */
object FileSniffer {
    const val MIN_MODEL_BYTES = 84L

    private fun headText(head: ByteArray, max: Int = 2048): String =
        String(head, 0, minOf(head.size, max), Charsets.ISO_8859_1).trimStart('\uFEFF', 'ï', '»', '¿', ' ', '\n', '\r', '\t').lowercase()

    fun sniff(head: ByteArray, totalSize: Long, nameHint: String? = null, contentType: String? = null): SniffKind {
        if (totalSize <= 0 || head.isEmpty()) return SniffKind.EMPTY
        val ct = contentType?.lowercase().orEmpty()
        val text = headText(head)
        if (ct.startsWith("text/html") || ct.contains("xhtml") ||
            text.startsWith("<!doctype html") || text.startsWith("<html") || text.contains("<html") || text.contains("<head>") || text.contains("<body")
        ) return SniffKind.HTML
        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()) {
            return SniffKind.THREE_MF_OR_ZIP
        }
        if (head.size >= 84 && totalSize >= 84) {
            val count = (head[80].toLong() and 0xff) or ((head[81].toLong() and 0xff) shl 8) or ((head[82].toLong() and 0xff) shl 16) or ((head[83].toLong() and 0xff) shl 24)
            if (count > 0 && 84 + 50 * count == totalSize) return SniffKind.STL_BINARY
        }
        if (text.startsWith("solid") && (text.contains("facet") || text.contains("vertex") || text.contains("endsolid"))) return SniffKind.STL_ASCII
        val ext = nameHint?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext in setOf("gcode", "gco", "g") || (text.startsWith(";") && Regex("\\bg[01] ").containsMatchIn(text))) return SniffKind.GCODE
        if (text.startsWith("v ") || text.startsWith("mtllib") || ((ext == "obj") && (text.startsWith("#") || text.startsWith("o ") || text.startsWith("g ")))) return SniffKind.OBJ
        return SniffKind.UNKNOWN
    }

    /** A página HTML recebida parece pedir login/verificação (em vez de ser só um erro)? */
    fun htmlLooksLikeLogin(head: ByteArray): Boolean {
        val t = headText(head, 8192)
        return Regex("log ?in|sign ?in|entrar|conecte-se|password|senha|captcha|just a moment|cf-chl").containsMatchIn(t)
    }
}

class UnsafeArchiveException(message: String) : IOException(message)

data class ZipEntryInfo(val name: String, val size: Long, val compressedSize: Long)

/** Limites para abrir ZIPs de terceiros (zip-slip, bomba de descompressão, quantidade e tamanho). */
data class ZipLimits(
    val maxEntries: Int = 2_000,
    val maxEntryBytes: Long = CatalogRules.MAX_DOWNLOAD_BYTES,
    val maxTotalBytes: Long = 1024L * 1024 * 1024,
    val maxRatio: Double = 150.0,
    val ratioCheckFromBytes: Long = 50L * 1024 * 1024,
)

/** Nomes de entrada seguros (puro): sem "..", caminho absoluto, barra invertida, unidade (C:) ou controle. */
object ZipNames {
    fun isSafe(name: String): Boolean {
        if (name.isBlank() || name.length > 400) return false
        if (name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) return false
        if (name.any { it.code < 32 }) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(name)) return false
        return name.split('/').none { it == ".." }
    }

    /** Lixo de empacotamento (macOS etc.). */
    fun isJunk(name: String): Boolean {
        val base = name.substringAfterLast('/')
        return name.startsWith("__MACOSX/") || base.startsWith("._") || base == ".DS_Store" || base.equals("Thumbs.db", true)
    }
}

/** Escolha do melhor arquivo dentro de um ZIP (puro, testado): 3MF > STL; QIDI/Q2 no nome ganha; sem G-code puro. */
object ArchivePicker {
    private fun kindOf(name: String): DownloadKind? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".3mf") -> DownloadKind.THREE_MF
            lower.endsWith(".stl") -> DownloadKind.STL
            lower.endsWith(".obj") -> DownloadKind.OBJ
            else -> null
        }
    }

    /** Candidatos em ordem de preferência (o primeiro é o melhor; o resto serve de plano B). */
    fun rank(entries: List<ZipEntryInfo>, limits: ZipLimits = ZipLimits()): List<ZipEntryInfo> {
        val usable = entries.filter { e ->
            ZipNames.isSafe(e.name) && !ZipNames.isJunk(e.name) && kindOf(e.name) != null &&
                e.size in 1..limits.maxEntryBytes && !e.name.endsWith("/")
        }
        if (usable.isEmpty()) return emptyList()
        fun penalty(e: ZipEntryInfo) = if (e.name.lowercase().endsWith(".gcode.3mf")) 1 else 0
        val byKind = usable.sortedWith(compareByDescending<ZipEntryInfo> { kindOf(it.name)!!.priority }.thenBy { penalty(it) }.thenBy { it.name.lowercase() })
        // Dentro do mesmo tipo, o perfil recomendado (QIDI/Q2) vem primeiro.
        val top = byKind.first().let { kindOf(it.name) }
        val sameKind = byKind.filter { kindOf(it.name) == top && penalty(it) == penalty(byKind.first()) }
        val profiles = sameKind.mapIndexed { i, e -> ProfileOption(i, e.name, e.name, null, null) }
        val rec = ProfileRules.recommended(profiles)
        val best = rec?.let { sameKind.getOrNull(it) }
        return if (best == null) byKind else listOf(best) + byKind.filter { it !== best }
    }
}

/** Abertura segura de ZIPs (java.util.zip.ZipFile; nada é extraído para um caminho vindo do arquivo). */
object SafeZip {
    fun list(file: File, limits: ZipLimits = ZipLimits()): List<ZipEntryInfo> {
        ZipFile(file).use { zf ->
            val out = ArrayList<ZipEntryInfo>()
            var total = 0L
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (out.size >= limits.maxEntries) throw UnsafeArchiveException(AppText.get("ZIP com arquivos demais."))
                val size = e.size.coerceAtLeast(0)
                total += size
                if (total > limits.maxTotalBytes) throw UnsafeArchiveException(AppText.get("ZIP expande para mais de {0} MB.", limits.maxTotalBytes / (1024 * 1024)))
                if (size > limits.ratioCheckFromBytes && e.compressedSize > 0 && size.toDouble() / e.compressedSize > limits.maxRatio) {
                    throw UnsafeArchiveException(AppText.get("Taxa de compressão suspeita (possível zip bomb)."))
                }
                out += ZipEntryInfo(e.name, size, e.compressedSize)
            }
            return out
        }
    }

    /** Copia UMA entrada para [dest], contando os bytes reais (o tamanho declarado pode mentir). */
    fun extract(file: File, entryName: String, dest: File, limits: ZipLimits = ZipLimits()): File {
        if (!ZipNames.isSafe(entryName)) throw UnsafeArchiveException(AppText.get("Nome de arquivo inseguro dentro do ZIP."))
        ZipFile(file).use { zf ->
            val entry = zf.getEntry(entryName) ?: throw UnsafeArchiveException(AppText.get("Arquivo não encontrado dentro do ZIP."))
            var copied = 0L
            zf.getInputStream(entry).use { ins ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > limits.maxEntryBytes) { dest.delete(); throw UnsafeArchiveException(AppText.get("Arquivo dentro do ZIP é grande demais.")) }
                        out.write(buf, 0, n)
                    }
                }
            }
            if (copied == 0L) { dest.delete(); throw UnsafeArchiveException(AppText.get("Arquivo vazio dentro do ZIP.")) }
        }
        return dest
    }
}

/** O que um pacote 3MF contém, sem executar nada. */
data class ThreeMfInfo(val isThreeMf: Boolean, val hasMesh: Boolean, val hasPlateGcode: Boolean)

object ThreeMfProbe {
    private const val SCAN_LIMIT_BYTES = 64L * 1024 * 1024

    fun probe(file: File, limits: ZipLimits = ZipLimits()): ThreeMfInfo {
        val entries = SafeZip.list(file, limits)
        val names = entries.map { it.name.lowercase() }
        val isThreeMf = names.any { it == "[content_types].xml" } && names.any { it.endsWith("3dmodel.model") }
        if (!isThreeMf) return ThreeMfInfo(false, false, false)
        val plateGcode = names.any { Regex("""^metadata/plate_\d+\.gcode$""").matches(it) }
        var scanned = 0L
        var mesh = false
        ZipFile(file).use { zf ->
            for (e in entries) {
                if (mesh) break
                val lower = e.name.lowercase()
                if (!lower.endsWith(".model") || !ZipNames.isSafe(e.name)) continue
                val entry = zf.getEntry(e.name) ?: continue
                val carry = StringBuilder()
                zf.getInputStream(entry).use { ins ->
                    val buf = ByteArray(64 * 1024)
                    while (!mesh) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        scanned += n
                        if (scanned > SCAN_LIMIT_BYTES) break
                        carry.append(String(buf, 0, n, Charsets.ISO_8859_1))
                        if (carry.contains("<mesh") || carry.contains("<triangles") || carry.contains("<vertices")) mesh = true
                        val keep = carry.takeLast(16)
                        carry.setLength(0); carry.append(keep)
                    }
                }
                if (scanned > SCAN_LIMIT_BYTES) break
            }
        }
        return ThreeMfInfo(true, mesh, plateGcode)
    }
}

/** Resultado da validação de um arquivo recém-baixado. */
sealed class DownloadVerdict {
    /** Serve para importar como [fileName] (extensão correta; pode ser um arquivo extraído do ZIP em [file]). */
    data class Ok(val file: File, val fileName: String, val extractedFromZip: Boolean = false) : DownloadVerdict()
    /** Não serve; [needsLogin] = a resposta parece uma página de login; [reason] é curto e sem jargão. */
    data class Rejected(val reason: String, val needsLogin: Boolean = false) : DownloadVerdict()
}

object DownloadValidator {
    /**
     * Confere o conteúdo ANTES de importar. [workDir] recebe um arquivo extraído quando o download é um ZIP.
     * Nunca lança: qualquer problema vira [DownloadVerdict.Rejected].
     */
    fun validate(file: File, nameHint: String?, contentType: String?, workDir: File, limits: ZipLimits = ZipLimits()): DownloadVerdict {
        return try {
            val size = file.length()
            val head = file.inputStream().use { ins -> ByteArray(minOf(8192L, size).toInt()).let { b -> val n = ins.read(b); if (n <= 0) ByteArray(0) else b.copyOf(n) } }
            when (FileSniffer.sniff(head, size, nameHint, contentType)) {
                SniffKind.EMPTY -> DownloadVerdict.Rejected(AppText.get("O arquivo veio vazio."))
                SniffKind.HTML -> DownloadVerdict.Rejected(AppText.get("O site devolveu uma página em vez do arquivo."), needsLogin = FileSniffer.htmlLooksLikeLogin(head))
                SniffKind.STL_BINARY, SniffKind.STL_ASCII ->
                    if (size < FileSniffer.MIN_MODEL_BYTES) DownloadVerdict.Rejected(AppText.get("O arquivo STL veio incompleto.")) else DownloadVerdict.Ok(file, FileNames.withExtension(nameHint, "stl"))
                SniffKind.OBJ -> DownloadVerdict.Ok(file, FileNames.withExtension(nameHint, "obj"))
                SniffKind.GCODE -> DownloadVerdict.Rejected(AppText.get("O arquivo é só G-code (sem modelo 3D); procurando outro formato."))
                SniffKind.UNKNOWN -> DownloadVerdict.Rejected(AppText.get("O arquivo baixado não é um modelo 3D reconhecido."))
                SniffKind.THREE_MF_OR_ZIP -> validateZip(file, nameHint, workDir, limits)
            }
        } catch (e: UnsafeArchiveException) {
            DownloadVerdict.Rejected(e.message ?: AppText.get("Arquivo compactado inseguro."))
        } catch (e: java.util.zip.ZipException) {
            DownloadVerdict.Rejected(AppText.get("O arquivo está corrompido."))
        } catch (e: IOException) {
            DownloadVerdict.Rejected(AppText.get("Não foi possível ler o arquivo baixado."))
        }
    }

    private fun validateZip(file: File, nameHint: String?, workDir: File, limits: ZipLimits): DownloadVerdict {
        val info = ThreeMfProbe.probe(file, limits)
        if (info.isThreeMf) {
            return if (info.hasMesh) DownloadVerdict.Ok(file, FileNames.withExtension(nameHint, "3mf"))
            else DownloadVerdict.Rejected(if (info.hasPlateGcode) AppText.get("Este 3MF só traz G-code (sem modelo 3D); procurando outro arquivo.") else AppText.get("Este 3MF não tem modelo 3D; procurando outro arquivo."))
        }
        // ZIP com vários arquivos: escolhe o melhor 3MF/STL e confere o escolhido (cai para o próximo se não servir).
        val ranked = ArchivePicker.rank(SafeZip.list(file, limits), limits)
        if (ranked.isEmpty()) return DownloadVerdict.Rejected(AppText.get("O ZIP não tem arquivos 3MF, STL nem OBJ."))
        workDir.mkdirs()
        for (cand in ranked.take(4)) {
            val ext = cand.name.substringAfterLast('.', "").lowercase()
            val out = File(workDir, "zip-${System.nanoTime()}.$ext")
            try {
                SafeZip.extract(file, cand.name, out, limits)
                val sub = validate(out, cand.name.substringAfterLast('/'), null, workDir, limits)
                if (sub is DownloadVerdict.Ok) return DownloadVerdict.Ok(out, sub.fileName, extractedFromZip = true)
                out.delete()
            } catch (e: UnsafeArchiveException) {
                out.delete()
            }
        }
        return DownloadVerdict.Rejected(AppText.get("Nenhum arquivo do ZIP serviu para imprimir."))
    }
}

/** Nomes de arquivo seguros e legíveis (puro, testado). */
object FileNames {
    /** "Suporte de fone" + 3mf → "Suporte de fone.3mf" (ASCII, sem caracteres perigosos, até 80). */
    fun forModel(title: String?, author: String?, ext: String): String {
        val clean = CleanTitle.of(title, author).ifBlank { AppText.get("modelo") }
        val safe = CatalogRules.safeFileName(clean + "." + ext, "https://x/modelo.$ext")
        val base = safe.substringBeforeLast('.').trim().trim('_', '.', ' ', '-').take(80).ifBlank { AppText.get("modelo") }
        return "$base.${ext.lowercase()}"
    }

    /** Garante a extensão [ext] (troca a errada; mantém o resto do nome). */
    fun withExtension(name: String?, ext: String): String {
        val raw = (name?.substringAfterLast('/')?.substringAfterLast('\\') ?: AppText.get("modelo")).removeSuffix(".gcode.3mf")
        val base = raw.substringBeforeLast('.', raw).ifBlank { AppText.get("modelo") }
        return CatalogRules.safeFileName("$base.$ext", "https://x/modelo.$ext")
    }
}

/** Cadeia de plano B (puro, testado): 3MF → STL → qualquer arquivo; "Abrir no fatiador" cai junto com o 3MF. */
object FallbackChain {
    val ORDER = listOf(DownloadKind.THREE_MF, DownloadKind.STL, DownloadKind.OBJ, DownloadKind.ZIP, DownloadKind.GENERIC)

    /** Tipos de botão a EXCLUIR dado o que já falhou (cada tipo que falhou arrasta os equivalentes). */
    fun excluded(failed: Set<DownloadKind>): Set<DownloadKind> = buildSet {
        addAll(failed)
        if (DownloadKind.THREE_MF in failed) add(DownloadKind.SLICER_APP)
    }

    /** Próximo tipo a tentar, ou null quando acabaram as opções. */
    fun next(failed: Set<DownloadKind>): DownloadKind? = ORDER.firstOrNull { it !in excluded(failed) }

    /** Tipo provável de um arquivo capturado (pela URL/nome/mime), para saber o que excluir se falhar. */
    fun kindOfCapture(url: String?, mime: String?, disposition: String?): DownloadKind {
        val t = "${url.orEmpty()} ${mime.orEmpty()} ${disposition.orEmpty()}".lowercase()
        return when {
            "3mf" in t -> DownloadKind.THREE_MF
            Regex("\\.stl|\\bstl\\b|model/stl|sla").containsMatchIn(t) -> DownloadKind.STL
            Regex("\\.obj\\b|model/obj").containsMatchIn(t) -> DownloadKind.OBJ
            Regex("\\.zip\\b|application/zip|x-zip").containsMatchIn(t) -> DownloadKind.ZIP
            else -> DownloadKind.THREE_MF // o botão mais provável de ter entregue algo inválido
        }
    }
}

/** Textos curtos de progresso (puro, testado). */
object DownloadText {
    fun megabytes(bytes: Long): String = String.format(app.qiwi.q2.model.AppText.locale(), "%.1f MB", bytes / 1_048_576.0)
}
