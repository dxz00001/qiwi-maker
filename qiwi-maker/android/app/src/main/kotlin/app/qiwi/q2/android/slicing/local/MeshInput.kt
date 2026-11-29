package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipFile

/** Falha de entrada com mensagem pronta para o usuário (pt-BR). */
class MeshInputException(message: String) : Exception(message)

data class MeshBounds(
    val minX: Double, val minY: Double, val minZ: Double,
    val maxX: Double, val maxY: Double, val maxZ: Double,
) {
    val sizeX get() = maxX - minX
    val sizeY get() = maxY - minY
    val sizeZ get() = maxZ - minZ

    companion object {
        val EMPTY = MeshBounds(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
    }
}

/** Quem gerou o arquivo (pelo `Application` do 3MF e pelos metadados presentes). */
enum class ModelProducer(private val labelSource: String) {
    BAMBU("Bambu Studio / MakerWorld"),
    ORCA("OrcaSlicer"),
    CREALITY("Creality Print / Creality Cloud"),
    PRUSA("PrusaSlicer / Printables"),
    GENERIC_3MF("3MF"),
    STL("STL"),
    OBJ("OBJ"),
    ZIP("ZIP com vários arquivos"),
;
    val label: String get() = AppText.get(labelSource)
}

/** Uma placa do projeto (ou um arquivo de um ZIP), para a UI escolher. */
data class PlateInfo(
    val id: Int,
    val name: String?,
    val objectCount: Int,
    /** Entrada PNG da miniatura dentro do arquivo (`Metadata/plate_N.png`), se houver. */
    val thumbnailEntry: String?,
    /** Tamanho do conjunto já apoiado na mesa (mm); null quando não foi medido (ZIP). */
    val sizeMm: Triple<Double, Double, Double>?,
    /** Cabe na mesa da Q2 com a folga das bordas? null quando não foi medido. */
    val fitsQ2: Boolean?,
)

/** Sugestão vinda do projeto (perfil original), para a UI pré-selecionar. Nada disso vai para o G-code. */
data class ProjectSuggestion(
    val material: LocalMaterial?,
    val quality: LocalQuality?,
    val sourceFilament: String?,
    val sourceLayerHeightMm: Double?,
    val sourcePrinter: String?,
    val process: ProjectProcessIntent? = null,
)

/** Resultado de [MeshInput.inspect]. */
data class ModelInspection(
    val producer: ModelProducer,
    val plates: List<PlateInfo>,
    val suggestion: ProjectSuggestion?,
    val warnings: List<String>,
)

/** STL pronto para a ponte (uma placa), com o que foi excluído e os avisos. */
data class PreparedMesh(
    val stl: File,
    val triangles: Long,
    val bounds: MeshBounds,
    val plateId: Int = 1,
    val plateCount: Int = 1,
    val objectCount: Int = 1,
    /** Partes que NÃO viraram peça sólida (modificador, volume negativo, bloqueador…). */
    val excludedParts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val producer: ModelProducer = ModelProducer.STL,
    val suggestion: ProjectSuggestion? = null,
)

/** Limites de entrada do fatiador local (memória do celular). */
data class MeshLimits(
    val maxInputBytes: Long = 50L * 1024 * 1024,
    val maxTriangles: Long = 2_000_000,
    /** Limite descompactado de um 3MF/ZIP (bomba de zip). */
    val maxUncompressedBytes: Long = 400L * 1024 * 1024,
)

/** Um objeto (item de montagem) que emite triângulos já transformados, em mm. */
internal class SourceObject(val name: String, val emit: (sink: (DoubleArray) -> Unit) -> Unit)

internal class SourcePlate(val id: Int, val name: String?, val thumbnail: String?, val objects: List<SourceObject>)

/** Projeto aberto: placas e metadados; [excluded] e [warnings] crescem durante a emissão. */
internal class SourceProject(
    val producer: ModelProducer,
    val plates: List<SourcePlate>,
    val suggestion: ProjectSuggestion?,
    val warnings: MutableList<String> = mutableListOf(),
    val excluded: MutableSet<String> = linkedSetOf(),
)

/**
 * Converte o arquivo do usuário (STL, OBJ, 3MF de Bambu/Orca/Creality/Prusa/genérico, ZIP) num STL
 * binário de UMA placa, pronto para o Kiri:Moto:
 * - só peças sólidas: modificadores, volumes negativos, forçadores/bloqueadores de suporte e objetos
 *   `type="support|other"` ficam de fora (com aviso);
 * - transformações dos itens/componentes e unidade do 3MF aplicadas; cada objeto é apoiado em Z=0;
 * - o arranjo relativo dos objetos da placa é mantido (o Kiri centraliza o CONJUNTO na mesa);
 * - pintura multicor/suportes pintados são ignorados com aviso; `.gcode.3mf` é recusado.
 * Puro Kotlin/JVM (testável).
 */
object MeshInput {
    /** Lista placas, sugestão de material/qualidade e avisos, sem gravar nada. */
    fun inspect(input: File, fileName: String?, limits: MeshLimits = MeshLimits()): ModelInspection {
        checkInput(input, limits)
        if (kindOf(input, fileName) == Kind.ZIP) return ZipModels.inspect(input, limits)
        return withProject(input, fileName, limits) { p ->
            val plates = p.plates.map { plate ->
                val b = runCatching { BoundsOnly().also { sink -> assemble(plate, sink) }.bounds() }.getOrNull()
                val size = if (b != null && b.sizeX.isFinite()) Triple(b.sizeX, b.sizeY, b.sizeZ) else null
                PlateInfo(plate.id, plate.name, plate.objects.size, plate.thumbnail, size,
                    size?.let { Q2LocalProfile.fits(it.first, it.second, it.third) })
            }
            ModelInspection(p.producer, plates, p.suggestion, (p.warnings + excludedWarnings(p.excluded)).distinct())
        }
    }

    /**
     * Gera o STL da placa [plateId] (null = placa 1, com aviso se houver mais de uma).
     * Lança [MeshInputException] com mensagem pronta para o usuário.
     */
    fun prepare(input: File, fileName: String?, outStl: File, limits: MeshLimits = MeshLimits(), plateId: Int? = null): PreparedMesh {
        checkInput(input, limits)
        if (kindOf(input, fileName) == Kind.ZIP) return ZipModels.prepare(input, outStl, limits, plateId)
        return withProject(input, fileName, limits) { p ->
            val plate = pickPlate(p, plateId)
            val mesh = BinaryStlWriter(outStl, limits.maxTriangles).use { w ->
                assemble(plate, w)
                w.finish()
            }
            val warnings = (p.warnings + excludedWarnings(p.excluded) + sizeWarnings(mesh.bounds)).distinct()
            mesh.copy(
                plateId = plate.id, plateCount = p.plates.size, objectCount = plate.objects.size,
                excludedParts = p.excluded.toList(), warnings = warnings, producer = p.producer, suggestion = p.suggestion,
            )
        }
    }

    /**
     * Passa os triângulos da placa [plateId] (apoiada em Z=0, como no preparo) para [sink], sem gravar nada.
     * ZIP com vários modelos não é analisado (lança [MeshInputException]).
     */
    internal fun <S : TriangleSink> forEachTriangle(input: File, fileName: String?, plateId: Int?, limits: MeshLimits, sink: S): S {
        checkInput(input, limits)
        if (kindOf(input, fileName) == Kind.ZIP) throw MeshInputException("zip")
        return withProject(input, fileName, limits) { p ->
            val plate = if (plateId == null) p.plates.firstOrNull() else p.plates.firstOrNull { it.id == plateId }
            assemble(plate ?: throw MeshInputException("plate"), sink)
            sink
        }
    }

    /** Copia a miniatura PNG da placa para [dest]. false se não houver. */
    fun extractThumbnail(input: File, plate: PlateInfo, dest: File, maxBytes: Long = 5L * 1024 * 1024): Boolean {
        val entryName = plate.thumbnailEntry?.removePrefix("/") ?: return false
        if (!entryName.lowercase().endsWith(".png")) return false
        return runCatching {
            ZipFile(input).use { zip ->
                val e = zip.getEntry(entryName) ?: return false
                if (e.size > maxBytes) return false
                zip.getInputStream(e).use { s -> dest.outputStream().use { o -> copyBounded(s, o, maxBytes) } }
                true
            }
        }.getOrDefault(false)
    }

    // ---------------------------------------------------------------- interno

    internal enum class Kind { STL, OBJ, THREE_MF, ZIP }

    internal fun kindOf(input: File, fileName: String?): Kind {
        val name = (fileName ?: input.name).lowercase(Locale.ROOT)
        val zip = isZip(input)
        return when {
            zip && ZipModels.isThreeMf(input) -> Kind.THREE_MF
            zip -> Kind.ZIP
            name.endsWith(".3mf") -> Kind.THREE_MF // não-zip: falha clara adiante
            name.endsWith(".obj") -> Kind.OBJ
            else -> Kind.STL
        }
    }

    private fun checkInput(input: File, limits: MeshLimits) {
        if (!input.isFile) throw MeshInputException(AppText.get("Arquivo do modelo não encontrado no aparelho."))
        val len = input.length()
        if (len > limits.maxInputBytes) throw MeshInputException(
            AppText.get("Modelo grande demais para fatiar no celular ({0} MB; limite {1} MB).", len / (1024 * 1024), limits.maxInputBytes / (1024 * 1024)))
    }

    private fun <T> withProject(input: File, fileName: String?, limits: MeshLimits, block: (SourceProject) -> T): T =
        when (kindOf(input, fileName)) {
            Kind.THREE_MF -> ThreeMf.open(input, limits, block)
            Kind.OBJ -> block(single(ModelProducer.OBJ, input.name) { sink -> Obj.read(input, sink) })
            else -> block(single(ModelProducer.STL, input.name) { sink -> Stl.read(input, sink) })
        }

    private fun single(producer: ModelProducer, name: String, emit: ((DoubleArray) -> Unit) -> Unit) =
        SourceProject(producer, listOf(SourcePlate(1, null, null, listOf(SourceObject(name, emit)))), null)

    private fun pickPlate(p: SourceProject, plateId: Int?): SourcePlate {
        if (p.plates.isEmpty()) throw MeshInputException(AppText.get("O arquivo não tem nenhuma peça para imprimir."))
        if (plateId == null) {
            if (p.plates.size > 1) p.warnings += AppText.get("O projeto tem {0} placas; foi preparada a placa 1. Escolha outra placa se quiser.", p.plates.size)
            return p.plates.first()
        }
        return p.plates.firstOrNull { it.id == plateId }
            ?: throw MeshInputException(AppText.get("A placa {0} não existe neste projeto (placas: {1}).", plateId, p.plates.joinToString { it.id.toString() }))
    }

    /** Duas passadas por objeto: mede o Z mínimo e grava apoiado na mesa (drop to bed). */
    internal fun assemble(plate: SourcePlate, sink: TriangleSink) {
        if (plate.objects.isEmpty()) throw MeshInputException(AppText.get("A placa {0} está vazia.", plate.id))
        for (o in plate.objects) {
            var minZ = Double.POSITIVE_INFINITY
            o.emit { v -> for (i in 2 until 9 step 3) if (v[i] < minZ) minZ = v[i] }
            if (!minZ.isFinite()) continue // objeto sem malha sólida (ex.: só modificadores)
            val shifted = DoubleArray(9)
            o.emit { v ->
                for (i in 0 until 9) shifted[i] = if (i % 3 == 2) v[i] - minZ else v[i]
                sink.triangle(shifted)
            }
        }
    }

    private fun excludedWarnings(excluded: Set<String>): List<String> = buildList {
        if (excluded.any { it.startsWith(PartKind.NEGATIVE.label) }) add(AppText.get("Este modelo usa volume negativo; o recorte será ignorado (a peça sai sem esse furo/recorte)."))
        if (excluded.any { it.startsWith(PartKind.MODIFIER.label) }) add(AppText.get("Modificadores do projeto foram ignorados (o celular usa as mesmas configurações na peça toda)."))
        if (excluded.any { it.startsWith(PartKind.SUPPORT_ENFORCER.label) || it.startsWith(PartKind.SUPPORT_BLOCKER.label) }) {
            add(AppText.get("Forçadores/bloqueadores de suporte foram ignorados; use os suportes automáticos se precisar."))
        }
    }

    private fun sizeWarnings(b: MeshBounds): List<String> {
        val maxDim = maxOf(b.sizeX, b.sizeY, b.sizeZ)
        return if (maxDim < 5.0) listOf(String.format(AppText.locale(),
            AppText.get("O modelo é muito pequeno (%.2f mm no maior lado). Se ele estiver em polegadas, o tamanho certo seria %.1f mm."), maxDim, maxDim * 25.4))
        else emptyList()
    }

    private fun isZip(f: File): Boolean = f.inputStream().use { s ->
        val b = ByteArray(4); s.read(b) == 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()
    }

    internal fun copyBounded(s: InputStream, o: OutputStream, max: Long) {
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val r = s.read(buf)
            if (r < 0) break
            total += r
            if (total > max) throw MeshInputException(AppText.get("Arquivo grande demais dentro do pacote."))
            o.write(buf, 0, r)
        }
    }
}

internal fun interface TriangleSink { fun triangle(v: DoubleArray) }

/** Só mede a caixa envolvente (inspeção de placas). */
internal class BoundsOnly : TriangleSink {
    private var minX = Double.POSITIVE_INFINITY; private var minY = Double.POSITIVE_INFINITY; private var minZ = Double.POSITIVE_INFINITY
    private var maxX = Double.NEGATIVE_INFINITY; private var maxY = Double.NEGATIVE_INFINITY; private var maxZ = Double.NEGATIVE_INFINITY
    override fun triangle(v: DoubleArray) {
        for (i in 0 until 3) {
            val x = v[i * 3]; val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
    }
    fun bounds() = MeshBounds(minX, minY, minZ, maxX, maxY, maxZ)
}

/** Escritor de STL binário em fluxo: o cabeçalho (nº de triângulos) é corrigido no fim. */
internal class BinaryStlWriter(private val file: File, private val maxTriangles: Long) : TriangleSink, AutoCloseable {
    private val out: OutputStream = BufferedOutputStream(file.outputStream(), 1 shl 16)
    private val rec = ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN)
    var count = 0L; private set
    private val box = BoundsOnly()

    init {
        val header = ByteArray(84)
        "QIWI local slicer".toByteArray().copyInto(header)
        out.write(header)
    }

    override fun triangle(v: DoubleArray) {
        require(v.size == 9)
        for (d in v) if (!d.isFinite()) throw MeshInputException(AppText.get("O modelo tem coordenadas inválidas (NaN/infinito)."))
        if (++count > maxTriangles) throw MeshInputException(AppText.get("Modelo com triângulos demais para o celular (limite {0}).", maxTriangles))
        rec.clear()
        // Normal recalculada pela ordem dos vértices (normais erradas do arquivo são ignoradas).
        val ux = v[3] - v[0]; val uy = v[4] - v[1]; val uz = v[5] - v[2]
        val wx = v[6] - v[0]; val wy = v[7] - v[1]; val wz = v[8] - v[2]
        var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
        val l = Math.sqrt(nx * nx + ny * ny + nz * nz)
        if (l > 0) { nx /= l; ny /= l; nz /= l }
        rec.putFloat(nx.toFloat()); rec.putFloat(ny.toFloat()); rec.putFloat(nz.toFloat())
        for (i in 0 until 9) rec.putFloat(v[i].toFloat())
        rec.putShort(0)
        out.write(rec.array(), 0, 50)
        box.triangle(v)
    }

    fun finish(): PreparedMesh {
        out.flush(); out.close()
        if (count == 0L) throw MeshInputException(AppText.get("O modelo não tem triângulos de peça sólida."))
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(80)
            raf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(count.toInt()).array())
        }
        return PreparedMesh(file, count, box.bounds())
    }

    override fun close() = runCatching { out.close() }.let { }
}

internal object Stl {
    /** Lê STL binário ou ASCII e emite os triângulos. */
    fun read(f: File, sink: (DoubleArray) -> Unit) {
        if (f.length() < 15) throw MeshInputException(AppText.get("Arquivo STL vazio ou corrompido."))
        if (isBinary(f)) readBinary(f, sink) else readAscii(f, sink)
    }

    /** Binário quando 84 + 50·n bate com o tamanho (mesmo que o cabeçalho comece com "solid"). */
    fun isBinary(f: File): Boolean {
        if (f.length() < 84) return false
        val head = ByteArray(84)
        f.inputStream().use { DataInputStream(it).readFully(head) }
        val n = ByteBuffer.wrap(head, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
        if (84 + 50 * n == f.length()) return true
        val start = String(head, 0, 80, Charsets.ISO_8859_1).trimStart()
        return !start.startsWith("solid")
    }

    private fun readBinary(f: File, sink: (DoubleArray) -> Unit) {
        DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { s ->
            val head = ByteArray(84); s.readFully(head)
            val n = ByteBuffer.wrap(head, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
            if (84 + 50 * n > f.length()) throw MeshInputException(AppText.get("STL binário truncado (declara {0} triângulos).", n))
            val rec = ByteArray(50)
            val bb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN)
            val v = DoubleArray(9)
            for (t in 0 until n) {
                s.readFully(rec)
                for (i in 0 until 9) v[i] = bb.getFloat(12 + i * 4).toDouble()
                sink(v)
            }
        }
    }

    private fun readAscii(f: File, sink: (DoubleArray) -> Unit) {
        val v = DoubleArray(9)
        var k = 0
        f.bufferedReader(Charsets.ISO_8859_1).useLines { lines ->
            for (raw in lines) {
                if (raw.length > 4096) throw MeshInputException(AppText.get("STL ASCII com linha longa demais."))
                val line = raw.trim()
                if (!line.startsWith("vertex")) continue
                val p = line.split(WS)
                if (p.size != 4) throw MeshInputException(AppText.get("STL ASCII malformado: \"{0}\".", line.take(60)))
                for (i in 1..3) v[k++] = p[i].toDoubleOrNull() ?: throw MeshInputException(AppText.get("STL ASCII com número inválido."))
                if (k == 9) { sink(v); k = 0 }
            }
        }
        if (k != 0) throw MeshInputException(AppText.get("STL ASCII com triângulo incompleto."))
    }

    private val WS = Regex("\\s+")
}

/**
 * OBJ (Wavefront) simples: `v x y z [w]` e `f a b c …` (com `a/t/n`, índices negativos e polígonos
 * triangulados em leque). `vt`, `vn`, materiais e grupos são ignorados; unidade assumida: mm.
 */
internal object Obj {
    fun read(f: File, sink: (DoubleArray) -> Unit) {
        val vs = DoubleArrayList()
        val faces = IntArrayList() // [n, i1..in]* (resolvidos no fim: faces podem vir antes de todos os v)
        var faceCount = 0L
        f.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for ((ln, raw) in lines.withIndex()) {
                if (raw.length > 65536) throw MeshInputException(AppText.get("OBJ com linha longa demais (linha {0}).", ln + 1))
                val line = raw.substringBefore('#').trim()
                if (line.length < 2) continue
                when {
                    line.startsWith("v ") || line.startsWith("v\t") -> {
                        val p = line.split(WS)
                        if (p.size < 4) throw MeshInputException(AppText.get("OBJ com vértice malformado (linha {0}).", ln + 1))
                        for (i in 1..3) vs.add(p[i].toDoubleOrNull()?.takeIf { it.isFinite() }
                            ?: throw MeshInputException(AppText.get("OBJ com número inválido (linha {0}).", ln + 1)))
                    }
                    line.startsWith("f ") || line.startsWith("f\t") -> {
                        val p = line.split(WS).drop(1)
                        if (p.size < 3) throw MeshInputException(AppText.get("OBJ com face de menos de 3 vértices (linha {0}).", ln + 1))
                        val nv = vs.size / 3
                        faces.add(p.size)
                        for (tok in p) {
                            val idx = tok.substringBefore('/').toIntOrNull() ?: throw MeshInputException(AppText.get("OBJ com índice inválido (linha {0}).", ln + 1))
                            val abs = when {
                                idx > 0 -> idx - 1
                                idx < 0 -> nv + idx // relativo ao último vértice lido
                                else -> throw MeshInputException(AppText.get("OBJ com índice 0 (linha {0}).", ln + 1))
                            }
                            faces.add(abs)
                        }
                        faceCount += p.size - 2
                    }
                }
            }
        }
        if (faceCount == 0L) throw MeshInputException(AppText.get("O OBJ não tem faces."))
        val nv = vs.size / 3
        val v = DoubleArray(9)
        var i = 0
        while (i < faces.size) {
            val n = faces[i]
            val base = i + 1
            for (k in 1 until n - 1) {
                for ((slot, fi) in intArrayOf(faces[base], faces[base + k], faces[base + k + 1]).withIndex()) {
                    if (fi < 0 || fi >= nv) throw MeshInputException(AppText.get("OBJ com índice de vértice fora do intervalo."))
                    v[slot * 3] = vs[fi * 3]; v[slot * 3 + 1] = vs[fi * 3 + 1]; v[slot * 3 + 2] = vs[fi * 3 + 2]
                }
                sink(v)
            }
            i = base + n
        }
    }

    private val WS = Regex("\\s+")
}

/**
 * ZIP comum (Thingiverse/Printables): cada modelo dentro dele (STL, OBJ, 3MF) vira uma "placa",
 * com o nome do arquivo. Pastas ocultas e `__MACOSX` são ignoradas.
 */
internal object ZipModels {
    private val MODEL_EXT = setOf("stl", "obj", "3mf")

    fun isThreeMf(f: File): Boolean = runCatching { ZipFile(f).use { it.getEntry("3D/3dmodel.model") != null || hasModelRel(it) } }.getOrDefault(false)

    private fun hasModelRel(z: ZipFile): Boolean = z.entries().asSequence().any { it.name.lowercase().endsWith(".model") && it.name.startsWith("3D/") }

    fun entries(f: File, limits: MeshLimits): List<java.util.zip.ZipEntry> = ZipFile(f).use { zip ->
        var total = 0L
        zip.entries().asSequence().filter { e ->
            !e.isDirectory && e.name.substringAfterLast('.', "").lowercase() in MODEL_EXT &&
                !e.name.startsWith("__MACOSX") && e.name.split('/').none { it.startsWith(".") }
        }.onEach { e ->
            if (e.size > 0) total += e.size
            if (total > limits.maxUncompressedBytes) throw MeshInputException(AppText.get("ZIP grande demais depois de descompactado."))
        }.sortedBy { it.name.lowercase() }.toList()
    }

    fun inspect(f: File, limits: MeshLimits): ModelInspection {
        val es = entries(f, limits)
        if (es.isEmpty()) throw MeshInputException(AppText.get("O ZIP não tem nenhum STL, OBJ ou 3MF."))
        val plates = es.mapIndexed { i, e -> PlateInfo(i + 1, e.name.substringAfterLast('/'), 1, null, null, null) }
        val warnings = if (es.size > 1) listOf(AppText.get("O ZIP tem {0} modelos; cada um aparece como uma placa.", es.size)) else emptyList()
        return ModelInspection(ModelProducer.ZIP, plates, null, warnings)
    }

    fun prepare(f: File, outStl: File, limits: MeshLimits, plateId: Int?): PreparedMesh {
        val es = entries(f, limits)
        if (es.isEmpty()) throw MeshInputException(AppText.get("O ZIP não tem nenhum STL, OBJ ou 3MF."))
        val idx = (plateId ?: 1) - 1
        val e = es.getOrNull(idx) ?: throw MeshInputException(AppText.get("O ZIP não tem o modelo nº {0} (tem {1}).", plateId, es.size))
        val name = e.name.substringAfterLast('/')
        val tmp = File(outStl.parentFile, outStl.name + ".zip-entry." + name.substringAfterLast('.', "bin").lowercase())
        try {
            ZipFile(f).use { zip -> zip.getInputStream(zip.getEntry(e.name)).use { s -> tmp.outputStream().use { MeshInput.copyBounded(s, it, limits.maxInputBytes) } } }
            val inner = MeshInput.prepare(tmp, name, outStl, limits, null)
            val warnings = buildList {
                if (plateId == null && es.size > 1) add(AppText.get("O ZIP tem {0} modelos; foi preparado \"{1}\". Escolha outro se quiser.", es.size, name))
                addAll(inner.warnings)
            }
            return inner.copy(plateId = idx + 1, plateCount = es.size, warnings = warnings,
                producer = if (es.size > 1) ModelProducer.ZIP else inner.producer)
        } finally {
            tmp.delete()
        }
    }
}

/** Interrompe a leitura além de [max] bytes (bomba de zip com tamanho declarado falso). */
internal class BoundedStream(private val inner: InputStream, private val max: Long) : InputStream() {
    private var n = 0L
    private fun count(k: Int): Int { if (k > 0) { n += k; if (n > max) throw MeshInputException(AppText.get("3MF grande demais depois de descompactado.")) }; return k }
    override fun read(): Int = inner.read().also { if (it >= 0) count(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = count(inner.read(b, off, len))
    override fun close() = inner.close()
}

internal class DoubleArrayList {
    private var a = DoubleArray(1024)
    var size = 0; private set
    fun add(d: Double) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = d }
    operator fun get(i: Int) = a[i]
}

internal class IntArrayList {
    private var a = IntArray(1024)
    var size = 0; private set
    fun add(d: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = d }
    operator fun get(i: Int) = a[i]
}
