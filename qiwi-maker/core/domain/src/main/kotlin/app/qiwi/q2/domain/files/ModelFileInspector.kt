package app.qiwi.q2.domain.files

import app.qiwi.q2.model.AppText
import app.qiwi.q2.domain.io.readNBytesCompat

import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

data class InspectionLimits(
    val maxEntries: Int = 5_000,
    val maxTotalUncompressed: Long = 1024L * 1024 * 1024,
    val maxMetadataBytes: Int = 8 * 1024 * 1024,
    val maxCompressionRatio: Double = 150.0,
    val maxTriangles: Long = 30_000_000,
)

class UnsafeFileException(val reason: String) : Exception(reason)

data class BoundingBox(val minX: Float, val minY: Float, val minZ: Float, val maxX: Float, val maxY: Float, val maxZ: Float) {
    val sizeX get() = maxX - minX
    val sizeY get() = maxY - minY
    val sizeZ get() = maxZ - minZ
}

data class StlReport(val binary: Boolean, val triangles: Long, val bbox: BoundingBox?, val fitsTarget: Boolean?, val warnings: List<String>)

data class ThreeMfReport(
    val entryCount: Int,
    val application: String?,
    val sourcePrinterModel: String?,
    val sourceNozzleMm: Double?,
    val isForeignPrinter: Boolean,
    val plateIds: List<Int>,
    val objectCount: Int,
    val filamentColors: List<String>,
    val embeddedGcodePlates: List<Int>,
    /** Parâmetros que serão substituídos/revalidados para a Q2 (Plano §20). */
    val parametersToReplace: List<String>,
    val warnings: List<String>,
)

/**
 * Inspeção defensiva de arquivos importados (Plano §9, §20, §25): limites de tamanho,
 * detecção de zip bomb e path traversal, sem executar nada e sem parser XML (evita XXE).
 */
object ModelFileInspector {

    fun detectFormat(fileName: String, head: ByteArray): ModelFormat {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val isZip = head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()
        return when {
            ext == "3mf" && isZip -> ModelFormat.THREE_MF
            ext == "3mf" -> ModelFormat.UNKNOWN // extensão 3MF mas não é ZIP
            ext == "stl" -> ModelFormat.STL
            ext == "obj" -> ModelFormat.OBJ
            ext == "step" || ext == "stp" -> ModelFormat.STEP
            ext == "gcode" || ext == "gco" || ext == "g" -> ModelFormat.GCODE
            else -> ModelFormat.UNKNOWN
        }
    }

    // ---------------------------------------------------------------- STL

    fun inspectStl(input: InputStream, sizeBytes: Long, target: TargetPrinterProfile?, limits: InspectionLimits = InspectionLimits()): StlReport {
        val bis = input.buffered(256 * 1024)
        bis.mark(84)
        val header = bis.readNBytesCompat(84)
        if (header.size < 15) throw UnsafeFileException(AppText.get("Arquivo STL vazio ou truncado."))
        val count = if (header.size == 84) ByteBuffer.wrap(header, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL else -1
        val isBinary = count >= 0 && sizeBytes == 84 + 50 * count
        return if (isBinary) {
            if (count > limits.maxTriangles) throw UnsafeFileException(AppText.get("STL com triângulos demais ({0}).", count))
            val bb = BBoxAcc()
            val tri = ByteArray(50)
            val buf = ByteBuffer.wrap(tri).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                if (bis.readFully(tri) != 50) throw UnsafeFileException(AppText.get("STL binário truncado."))
                for (v in 0 until 3) {
                    val o = 12 + v * 12
                    bb.add(buf.getFloat(o), buf.getFloat(o + 4), buf.getFloat(o + 8))
                }
            }
            stlReport(true, count, bb.build(), target)
        } else {
            bis.reset()
            val text = String(header, Charsets.US_ASCII).trimStart()
            if (!text.startsWith("solid")) throw UnsafeFileException(AppText.get("Arquivo não parece STL (nem binário consistente, nem ASCII)."))
            val bb = BBoxAcc()
            var vertices = 0L
            val reader = app.qiwi.q2.domain.io.BoundedLineReader(bis, 4096)
            while (true) {
                val line = reader.next() ?: break
                if (line is app.qiwi.q2.domain.io.BoundedLineReader.Line.TooLong) throw UnsafeFileException(AppText.get("STL ASCII com linha longa demais."))
                val t = (line as app.qiwi.q2.domain.io.BoundedLineReader.Line.Text).value.trim()
                if (t.startsWith("vertex")) {
                    val p = t.split(Regex("\\s+"))
                    if (p.size >= 4) {
                        val x = p[1].toFloatOrNull(); val y = p[2].toFloatOrNull(); val z = p[3].toFloatOrNull()
                        if (x != null && y != null && z != null) {
                            bb.add(x, y, z)
                            vertices++
                            if (vertices / 3 > limits.maxTriangles) throw UnsafeFileException(AppText.get("STL com triângulos demais."))
                        }
                    }
                }
            }
            stlReport(false, vertices / 3, bb.build(), target)
        }
    }

    private fun stlReport(binary: Boolean, tris: Long, bb: BoundingBox?, target: TargetPrinterProfile?): StlReport {
        val warnings = mutableListOf<String>()
        if (tris == 0L || bb == null) warnings += AppText.get("STL sem geometria.")
        val fits = if (bb != null && target != null) target.fitsBed(bb.sizeX.toDouble(), bb.sizeY.toDouble(), bb.sizeZ.toDouble()) else null
        if (fits == false && bb != null && target != null) {
            warnings += AppText.get("Objeto de %.1f × %.1f × %.1f mm excede o volume da %s (%.0f × %.0f × %.0f mm). Reduza a escala ou divida a peça.")
                .format(bb.sizeX, bb.sizeY, bb.sizeZ, target.displayName, target.bedXmm, target.bedYmm, target.maxZmm)
        }
        if (bb != null && maxOf(bb.sizeX, bb.sizeY, bb.sizeZ) < 1f) warnings += AppText.get("Objeto menor que 1 mm: pode estar em metros/polegadas. Confira a escala.")
        return StlReport(binary, tris, bb, fits, warnings)
    }

    private class BBoxAcc {
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        var any = false
        fun add(x: Float, y: Float, z: Float) {
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
            any = true
            if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
            if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
        }
        fun build() = if (any) BoundingBox(minX, minY, minZ, maxX, maxY, maxZ) else null
    }

    // ---------------------------------------------------------------- 3MF

    fun inspect3mf(input: InputStream, compressedSize: Long, target: TargetPrinterProfile, limits: InspectionLimits = InspectionLimits()): ThreeMfReport {
        var entries = 0
        var total = 0L
        val texts = HashMap<String, String>()
        val plates = sortedSetOf<Int>()
        val gcodePlates = sortedSetOf<Int>()
        var objectCount = 0
        var application: String? = null
        val warnings = mutableListOf<String>()

        ZipInputStream(input).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = zip.nextEntry ?: break
                entries++
                if (entries > limits.maxEntries) throw UnsafeFileException(AppText.get("3MF com entradas demais."))
                val name = e.name
                checkSafeName(name)
                val lower = name.lowercase()
                Regex("""^metadata/plate_(\d+)\.(png|json|gcode)$""").find(lower)?.let {
                    val id = it.groupValues[1].toInt()
                    plates += id
                    if (it.groupValues[2] == "gcode") gcodePlates += id
                }
                val wantText = lower in TEXT_ENTRIES
                val isModel = lower.endsWith(".model")
                val out = if (wantText) ByteArrayOutputStream() else null
                val carry = StringBuilder()
                while (true) {
                    val r = zip.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > limits.maxTotalUncompressed) throw UnsafeFileException(AppText.get("3MF expande para mais de {0} MB.", limits.maxTotalUncompressed / (1024 * 1024)))
                    if (compressedSize > 0 && total > 50L * 1024 * 1024 && total.toDouble() / compressedSize > limits.maxCompressionRatio) {
                        throw UnsafeFileException(AppText.get("Taxa de compressão suspeita (possível zip bomb)."))
                    }
                    if (out != null) {
                        if (out.size() + r > limits.maxMetadataBytes) throw UnsafeFileException(AppText.get("Metadado \"{0}\" grande demais.", name))
                        out.write(buf, 0, r)
                    }
                    if (isModel) {
                        carry.append(String(buf, 0, r, Charsets.UTF_8))
                        objectCount += OBJECT_TAG.findAll(carry).count()
                        if (application == null) APPLICATION.find(carry)?.let { application = it.groupValues[1].trim() }
                        val keep = carry.takeLast(256)
                        carry.setLength(0); carry.append(keep)
                    }
                }
                if (out != null) texts[lower] = out.toString(Charsets.UTF_8.name())
            }
        }
        if (entries == 0) throw UnsafeFileException(AppText.get("3MF vazio ou corrompido."))
        if (texts.keys.none { it.endsWith("3dmodel.model") } && objectCount == 0) warnings += "3MF sem modelo 3D principal (3D/3dmodel.model)."

        // project_settings.config (Bambu/Orca/QIDI Studio) é JSON
        var printerModel: String? = null
        var nozzle: Double? = null
        val colors = mutableListOf<String>()
        texts["metadata/project_settings.config"]?.let { raw ->
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            if (obj == null) warnings += AppText.get("project_settings.config ilegível; perfis do arquivo serão ignorados.")
            obj?.let { o ->
                printerModel = o.str("printer_model") ?: o.str("printer_settings_id")
                nozzle = o.firstNumber("nozzle_diameter")
                (o["filament_colour"] as? JsonArray)?.mapNotNullTo(colors) { (it as? JsonPrimitive)?.contentOrNull }
            }
        }
        texts["metadata/model_settings.config"]?.let { xml ->
            PLATER_ID.findAll(xml).forEach { m -> m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { plates += it } }
        }
        texts["metadata/slice_info.config"]?.let { xml ->
            if (printerModel == null) META_PRINTER_MODEL.find(xml)?.let { printerModel = it.groupValues[1] }
            if (plates.isEmpty()) plates += slicePlateIds(xml)
        }
        if (plates.isEmpty()) plates += 1

        val model = printerModel
        val foreign = model != null && !target.matchesPrinterModel(model)
        val replace = if (model == null) emptyList() else listOf(
            AppText.get("Máquina ({0} → {1})", model, target.displayName), AppText.get("Dimensões e limites da mesa"), AppText.get("G-code inicial/final e macros"),
            AppText.get("Temperaturas e fluxo do filamento"), AppText.get("Retração e ventilação"), AppText.get("Trocas de ferramenta/cor"),
        )
        if (foreign) warnings += AppText.get("Este projeto foi configurado para outra impressora. Vamos preparar um novo arquivo para sua {0}.", target.displayName)
        if (gcodePlates.isNotEmpty()) warnings += AppText.get("O 3MF contém G-code pronto de {0} (placas {1}). Ele será ignorado; o QIWI Maker nunca envia esse G-code.", model ?: AppText.get("outra máquina"), gcodePlates.joinToString())
        if (colors.distinct().size > 1) warnings += AppText.get("Projeto com {0} cores. Multicor depende da QIDI Box validada.", colors.distinct().size)

        return ThreeMfReport(entries, application, model, nozzle, foreign, plates.toList(), objectCount,
            colors, gcodePlates.toList(), replace, warnings)
    }

    private fun slicePlateIds(xml: String): Collection<Int> {
        val ids = linkedSetOf<Int>()
        var count = 0
        var start = xml.indexOf("<plate>")
        while (start >= 0) {
            val body = start + "<plate>".length
            val end = xml.indexOf("</plate>", body)
            if (end < 0) break
            SLICE_PLATE_INDEX.find(xml.substring(body, end))?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it > 0 }?.let(ids::add)
            count++
            start = xml.indexOf("<plate>", end + "</plate>".length)
        }
        return ids.ifEmpty { (1..count.coerceAtMost(9_999)).toList() }
    }

    private fun checkSafeName(name: String) {
        val n = name.replace('\\', '/')
        if (n.startsWith("/") || n.contains("../") || n == ".." || n.endsWith("/..") || Regex("^[A-Za-z]:").containsMatchIn(n) || n.contains('\u0000')) {
            throw UnsafeFileException(AppText.get("Caminho inseguro dentro do 3MF: \"{0}\".", name))
        }
    }

    private val TEXT_ENTRIES = setOf("metadata/project_settings.config", "metadata/slice_info.config", "metadata/model_settings.config")
    private val OBJECT_TAG = Regex("""<object\s""")
    private val APPLICATION = Regex("""<metadata\s+name="Application"\s*>([^<]{1,200})</metadata>""")
    private val META_PRINTER_MODEL = Regex("""key="printer_model_id"\s+value="([^"]{1,120})"""")
    private val SLICE_PLATE_INDEX = Regex("""<metadata\s+key="index"\s+value="(\d{1,4})"""")
    private val PLATER_ID = Regex("""key="plater_id"\s+value="(\d{1,4})"""")

    private fun JsonObject.str(key: String): String? = when (val v = this[key]) {
        is JsonPrimitive -> v.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonArray -> (v.firstOrNull() as? JsonPrimitive)?.contentOrNull
        else -> null
    }
    private fun JsonObject.firstNumber(key: String): Double? = str(key)?.toDoubleOrNull()
}

private fun InputStream.readFully(b: ByteArray): Int {
    var off = 0
    while (off < b.size) { val r = read(b, off, b.size - off); if (r < 0) break; off += r }
    return off
}
