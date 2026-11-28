package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText
import app.qiwi.q2.domain.io.readNBytesCompat

import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Papel de um volume/parte no projeto. Só [SOLID] vira peça. */
enum class PartKind(val label: String) {
    SOLID(AppText.get("peça")),
    MODIFIER("modificador"),
    NEGATIVE(AppText.get("volume negativo")),
    SUPPORT_ENFORCER(AppText.get("forçador de suporte")),
    SUPPORT_BLOCKER(AppText.get("bloqueador de suporte")),
    OTHER(AppText.get("objeto auxiliar")),
    ;

    companion object {
        /** Bambu/Orca/Creality: `<part subtype="…">`. */
        fun fromBambuSubtype(s: String?): PartKind = when (s?.lowercase(Locale.ROOT)) {
            null, "", "normal_part", "model_part" -> SOLID
            "modifier_part" -> MODIFIER
            "negative_part" -> NEGATIVE
            "support_enforcer" -> SUPPORT_ENFORCER
            "support_blocker" -> SUPPORT_BLOCKER
            else -> OTHER
        }

        /** PrusaSlicer: `volume_type` (ModelPart, NegativeVolume, ParameterModifier/ModifierVolume, SupportBlocker, SupportEnforcer) ou `modifier=1`. */
        fun fromPrusa(volumeType: String?, modifierFlag: String?): PartKind = when (volumeType?.lowercase(Locale.ROOT)) {
            "modelpart", "model_part" -> SOLID
            "negativevolume", "negative_volume" -> NEGATIVE
            "parametermodifier", "modifiervolume", "modifier" -> MODIFIER
            "supportblocker", "support_blocker" -> SUPPORT_BLOCKER
            "supportenforcer", "support_enforcer" -> SUPPORT_ENFORCER
            null, "" -> if (modifierFlag == "1") MODIFIER else SOLID
            else -> OTHER
        }

        /** Núcleo 3MF: `<object type="model|solidsupport|support|other|surface">`. */
        fun fromCoreType(t: String?): PartKind = when (t?.lowercase(Locale.ROOT)) {
            null, "", "model", "solidsupport" -> SOLID
            "support" -> SUPPORT_ENFORCER
            else -> OTHER
        }
    }
}

/**
 * Leitura de 3MF: núcleo da especificação + extensão de produção (`p:path`) + metadados de
 * Bambu Studio/OrcaSlicer/Creality Print (`Metadata/model_settings.config`, `project_settings.config`,
 * `plate_N.png`) e PrusaSlicer (`Metadata/Slic3r_PE_model.config`, `Slic3r_PE.config`).
 */
internal object ThreeMf {
    const val MAIN_MODEL = "3D/3dmodel.model"
    private val GCODE_ENTRY = Regex("^Metadata/plate_\\d+\\.gcode$", RegexOption.IGNORE_CASE)

    class Obj(val id: String, val kind: PartKind, val name: String?) {
        val vertices = DoubleArrayList()
        val triangles = IntArrayList()
        val components = ArrayList<Component>()
        var paintedColor = 0
        var paintedSupports = 0
    }
    data class Component(val objectId: String, val path: String?, val transform: DoubleArray)
    data class Item(val objectId: String, val path: String?, val transform: DoubleArray, val printable: Boolean)
    class Model(val objects: Map<String, Obj>, val items: List<Item>, val unit: String, val metadata: Map<String, String>,
                /** Usa a extensão de treliça (beam lattice): a geometria real não está só em triângulos. */
                val beamLattice: Boolean = false)

    /** model_settings.config (Bambu/Orca/Creality). */
    class BambuSettings(
        val objectNames: Map<String, String>,
        /** objeto → (id da parte = objectid do componente) → parte. */
        val parts: Map<String, Map<String, BambuPart>>,
        val plates: List<BambuPlate>,
    )
    data class BambuPart(val kind: PartKind, val extruder: String?, val name: String?)
    data class BambuPlate(val id: Int, val name: String?, val thumbnail: String?, val instances: List<Pair<String, Int?>>)

    /** Slic3r_PE_model.config: faixas de triângulos de cada volume de um objeto. */
    data class PrusaVolume(val first: Int, val last: Int, val kind: PartKind, val name: String?)

    fun <T> open(input: java.io.File, limits: MeshLimits, block: (SourceProject) -> T): T {
        val zip = try { ZipFile(input) } catch (e: Exception) { throw MeshInputException(AppText.get("3MF inválido (não é um pacote ZIP).")) }
        zip.use {
            var total = 0L
            for (e in zip.entries()) {
                if (e.size > 0) total += e.size
                if (total > limits.maxUncompressedBytes) throw MeshInputException(AppText.get("3MF grande demais depois de descompactado."))
            }
            val triCounter = LongArray(1)
            val models = HashMap<String, Model>()
            fun load(path: String): Model = models.getOrPut(normPath(path)) {
                val entry = zip.getEntry(normPath(path)) ?: throw MeshInputException(AppText.get("3MF sem a parte \"{0}\".", path))
                zip.getInputStream(entry).use { parse(BoundedStream(it, limits.maxUncompressedBytes), limits, triCounter) }
            }
            val gcodeOnly = zip.entries().asSequence().any { GCODE_ENTRY.matches(it.name) }
            val main = try { load(MAIN_MODEL) } catch (e: MeshInputException) {
                if (gcodeOnly) throw gcodeOnlyError() else throw e
            }
            val bambu = zip.getEntry("Metadata/model_settings.config")?.let { e -> zip.getInputStream(e).use { parseBambuSettings(BoundedStream(it, 64L shl 20)) } }
            val prusa = zip.getEntry("Metadata/Slic3r_PE_model.config")?.let { e -> zip.getInputStream(e).use { parsePrusaSettings(BoundedStream(it, 64L shl 20)) } }
            val producer = producerOf(main.metadata, bambu != null, prusa != null)
            val suggestion = suggestion(zip, producer)
            val scale = unitScale(main.unit)

            val warnings = mutableListOf<String>()
            val excluded = linkedSetOf<String>()
            val printableItems = main.items.filter { it.printable }
            if (printableItems.size < main.items.size) warnings += AppText.get("Objetos marcados como não imprimíveis no projeto foram ignorados.")
            if (main.items.isEmpty()) {
                if (gcodeOnly) throw gcodeOnlyError()
                throw MeshInputException(AppText.get("O 3MF não tem itens na placa de montagem."))
            }

            // Instância de cada item: ordem entre os itens do mesmo objeto (0, 1, …), como no Bambu.
            val instanceOf = HashMap<Item, Int>()
            val seen = HashMap<String, Int>()
            for (it in main.items) { instanceOf[it] = seen.getOrDefault(it.objectId, 0); seen[it.objectId] = instanceOf[it]!! + 1 }

            fun sourceFor(item: Item): SourceObject {
                val name = bambu?.objectNames?.get(item.objectId) ?: main.objects[item.objectId]?.name ?: AppText.get("objeto {0}", item.objectId)
                return SourceObject(name) { sink ->
                    emit(item.path ?: MAIN_MODEL, item.objectId, item.transform, 0, true, item.objectId, bambu, prusa, scale, ::load, excluded, sink)
                }
            }

            val plates: List<SourcePlate> = if (bambu != null && bambu.plates.isNotEmpty()) {
                bambu.plates.sortedBy { it.id }.map { p ->
                    val items = printableItems.filter { item ->
                        p.instances.any { (oid, inst) -> oid == item.objectId && (inst == null || inst == instanceOf[item]) }
                    }
                    SourcePlate(p.id, p.name?.takeIf { it.isNotBlank() }, p.thumbnail ?: zip.getEntry("Metadata/plate_${p.id}.png")?.name, items.map(::sourceFor))
                }.filter { it.objects.isNotEmpty() }.ifEmpty { throw MeshInputException(AppText.get("As placas do projeto estão vazias.")) }
            } else {
                val thumb = listOf("Metadata/plate_1.png", "Metadata/thumbnail.png").firstOrNull { zip.getEntry(it) != null }
                listOf(SourcePlate(1, null, thumb, printableItems.map(::sourceFor)))
            }

            // Carrega já todos os modelos referenciados (p:path), para os avisos abaixo valerem para tudo.
            val pending = ArrayDeque(listOf(MAIN_MODEL) + main.items.mapNotNull { it.path })
            val visited = HashSet<String>()
            while (pending.isNotEmpty()) {
                val path = normPath(pending.removeFirst())
                if (!visited.add(path)) continue
                load(path).objects.values.forEach { o -> o.components.forEach { c -> c.path?.let { pending += it } } }
                if (visited.size > 4096) throw MeshInputException(AppText.get("3MF com modelos referenciados demais."))
            }

            if (models.values.any { it.beamLattice }) throw MeshInputException(
                AppText.get("Este 3MF usa treliça (extensão beam lattice), que o fatiador do celular não entende; a peça sairia errada. Use o servidor/QIDI Studio ou um STL da peça."))

            // Sem nenhum triângulo em lugar nenhum: G-code puro ou arquivo vazio.
            val anyMesh = models.values.any { m -> m.objects.values.any { it.triangles.size > 0 } }
            if (!anyMesh) throw if (gcodeOnly) gcodeOnlyError() else MeshInputException(AppText.get("O 3MF não tem malha 3D."))

            // Pintura (cores/suportes): avisos.
            val all = models.values.flatMap { it.objects.values }
            if (all.any { it.paintedColor > 0 }) warnings += AppText.get("O modelo tem pintura multicor; no celular ele sai em UMA cor (a do material escolhido).")
            if (all.any { it.paintedSupports > 0 }) warnings += AppText.get("Suportes pintados foram ignorados; ligue os suportes automáticos se precisar.")
            if (bambu != null && bambu.parts.values.any { parts -> parts.values.filter { it.kind == PartKind.SOLID }.map { it.extruder ?: "1" }.distinct().size > 1 }) {
                warnings += AppText.get("O projeto usa mais de um filamento/cor por objeto; no celular tudo sai em uma cor.")
            }
            suggestion?.sourcePrinter?.let { printer ->
                if (!printer.contains("Q2", ignoreCase = true)) warnings += "Projeto feito para \"$printer\"; convertido para a QIDI Q2 com o perfil do QIWI Maker (temperaturas e G-code da Q2)."
            }
            return block(SourceProject(producer, plates, suggestion, warnings, excluded))
        }
    }

    private fun gcodeOnlyError() = MeshInputException(
        AppText.get("Este arquivo é só G-code já fatiado para outra impressora (.gcode.3mf) e não tem a peça 3D. Baixe o modelo (STL/3MF do projeto) para preparar na Q2."))

    private fun normPath(p: String) = p.removePrefix("/")

    private fun emit(
        modelPath: String, objectId: String, m: DoubleArray, depth: Int, isTop: Boolean, topId: String,
        bambu: BambuSettings?, prusa: Map<String, List<PrusaVolume>>?, scale: Double,
        load: (String) -> Model, excluded: MutableSet<String>, sink: (DoubleArray) -> Unit,
    ) {
        if (depth > 16) throw MeshInputException(AppText.get("3MF com componentes aninhados demais."))
        val model = load(modelPath)
        val obj = model.objects[objectId] ?: throw MeshInputException(AppText.get("3MF referencia objeto inexistente ({0}).", objectId))
        if (obj.kind != PartKind.SOLID) { excluded += "${obj.kind.label}: ${obj.name ?: "objeto $objectId"}"; return }
        val vs = obj.vertices
        val ts = obj.triangles
        val nv = vs.size / 3
        val ranges = if (isTop) prusa?.get(objectId) else null
        val v = DoubleArray(9)
        var t = 0
        var k = 0
        while (t < ts.size) {
            val vol = ranges?.firstOrNull { k >= it.first && k <= it.last }
            if (vol != null && vol.kind != PartKind.SOLID) {
                excluded += "${vol.kind.label}: ${vol.name ?: "volume"}"
            } else {
                for (c in 0 until 3) {
                    val vi = ts[t + c]
                    if (vi < 0 || vi >= nv) throw MeshInputException(AppText.get("3MF com índice de vértice inválido."))
                    val x = vs[vi * 3]; val y = vs[vi * 3 + 1]; val z = vs[vi * 3 + 2]
                    v[c * 3] = (m[0] * x + m[3] * y + m[6] * z + m[9]) * scale
                    v[c * 3 + 1] = (m[1] * x + m[4] * y + m[7] * z + m[10]) * scale
                    v[c * 3 + 2] = (m[2] * x + m[5] * y + m[8] * z + m[11]) * scale
                }
                sink(v)
            }
            t += 3; k++
        }
        for (comp in obj.components) {
            if (isTop) {
                val part = bambu?.parts?.get(topId)?.get(comp.objectId)
                if (part != null && part.kind != PartKind.SOLID) {
                    excluded += "${part.kind.label}: ${bambu.objectNames[topId]?.let { "$it / " }.orEmpty()}${part.name ?: "parte ${comp.objectId}"}"
                    continue
                }
            }
            emit(comp.path ?: modelPath, comp.objectId, multiply(comp.transform, m), depth + 1, false, topId, bambu, prusa, scale, load, excluded, sink)
        }
    }

    private fun unitScale(unit: String) = when (unit.lowercase(Locale.ROOT)) {
        "micron" -> 0.001; "millimeter", "" -> 1.0; "centimeter" -> 10.0
        "inch" -> 25.4; "foot" -> 304.8; "meter" -> 1000.0
        else -> throw MeshInputException(AppText.get("3MF com unidade desconhecida \"{0}\".", unit))
    }

    internal fun producerOf(meta: Map<String, String>, hasBambu: Boolean, hasPrusa: Boolean): ModelProducer {
        val app = (meta["Application"] ?: "").lowercase(Locale.ROOT)
        return when {
            app.contains("creality") -> ModelProducer.CREALITY
            meta.containsKey("OrcaSlicer") || app.contains("orca") -> ModelProducer.ORCA
            app.contains("bambu") -> ModelProducer.BAMBU
            app.contains("prusa") || app.contains("slic3r") || hasPrusa -> ModelProducer.PRUSA
            hasBambu -> ModelProducer.BAMBU
            else -> ModelProducer.GENERIC_3MF
        }
    }

    /** Material/altura de camada/impressora do projeto (Bambu/Orca/Creality: JSON; Prusa: "; chave = valor"). */
    private fun suggestion(zip: ZipFile, producer: ModelProducer): ProjectSuggestion? {
        var filament: String? = null
        var layer: Double? = null
        var printer: String? = null
        var process: ProjectProcessIntent? = null
        zip.getEntry("Metadata/project_settings.config")?.let { e ->
            val text = zip.getInputStream(e).use { String(it.readNBytesCompat(8 shl 20), Charsets.UTF_8) }
            val json = runCatching { MiniJson.parse(text) as? Map<*, *> }.getOrNull()
            if (json != null) {
                process = try { ProjectProcessIntent.parse(json) } catch (e: IllegalArgumentException) {
                    throw MeshInputException(e.message ?: AppText.get("Opções inválidas."))
                }
                filament = first(json["filament_type"])
                layer = first(json["layer_height"])?.toDoubleOrNull()
                printer = first(json["printer_model"]) ?: first(json["printer_settings_id"])
            }
        }
        zip.getEntry("Metadata/Slic3r_PE.config")?.let { e ->
            val text = zip.getInputStream(e).use { String(it.readNBytesCompat(8 shl 20), Charsets.UTF_8) }
            val kv = text.lineSequence().mapNotNull { l ->
                val s = l.trim().removePrefix(";").trim()
                val i = s.indexOf('=')
                if (i <= 0) null else s.substring(0, i).trim() to s.substring(i + 1).trim()
            }.toMap()
            filament = filament ?: kv["filament_type"]?.split(';')?.firstOrNull()?.trim()
            layer = layer ?: kv["layer_height"]?.toDoubleOrNull()
            printer = printer ?: kv["printer_model"]?.takeIf { it.isNotBlank() } ?: kv["printer_settings_id"]
            if (process == null) {
                val aliases = mapOf("layer_height" to kv["layer_height"], "initial_layer_print_height" to kv["first_layer_height"]?.let { raw ->
                    if (raw.endsWith("%")) raw.removeSuffix("%").toDoubleOrNull()?.let { percent -> layer?.times(percent / 100)?.toString() } else raw
                }, "wall_loops" to kv["perimeters"], "top_shell_layers" to kv["top_solid_layers"],
                    "bottom_shell_layers" to kv["bottom_solid_layers"], "sparse_infill_density" to kv["fill_density"],
                    "sparse_infill_pattern" to kv["fill_pattern"], "enable_support" to kv["support_material"])
                process = try { ProjectProcessIntent.parse(aliases) } catch (e: IllegalArgumentException) {
                    throw MeshInputException(e.message ?: AppText.get("Opções inválidas."))
                }
            }
        }
        if (filament == null && layer == null && printer == null && (process == null || process == ProjectProcessIntent())) return null
        val quality = layer?.let { h -> when { h <= 0.14 -> LocalQuality.DETAILED; h <= 0.24 -> LocalQuality.BALANCED; else -> LocalQuality.FAST } }
        return ProjectSuggestion(LocalMaterial.fromName(filament), quality, filament, layer, printer?.takeIf { it.isNotBlank() }, process)
    }

    private fun first(v: Any?): String? = when (v) {
        is String -> v.takeIf { it.isNotBlank() }
        is List<*> -> (v.firstOrNull() as? String)?.takeIf { it.isNotBlank() }
        is Double -> v.toString()
        else -> null
    }

    /** Matriz 3MF "m00 m01 m02 m10 m11 m12 m20 m21 m22 m30 m31 m32" (vetor-linha: p' = p·M). */
    fun parseTransform(s: String?): DoubleArray {
        if (s.isNullOrBlank()) return IDENTITY.copyOf()
        val p = s.trim().split(Regex("\\s+")).map { it.toDoubleOrNull() ?: throw MeshInputException(AppText.get("3MF com transformação inválida.")) }
        if (p.size != 12 || p.any { !it.isFinite() }) throw MeshInputException(AppText.get("3MF com transformação inválida."))
        return p.toDoubleArray()
    }

    /** Composição: primeiro [a] (componente), depois [b] (pai). */
    fun multiply(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(12)
        for (row in 0 until 4) {
            val x = a[row * 3]; val y = a[row * 3 + 1]; val z = a[row * 3 + 2]
            for (col in 0 until 3) {
                r[row * 3 + col] = x * b[col] + y * b[3 + col] + z * b[6 + col] + (if (row == 3) b[9 + col] else 0.0)
            }
        }
        return r
    }

    val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0)

    private fun saxFactory() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        // Sem DTD/entidades externas (XXE).
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }

    private fun runSax(input: InputStream, handler: DefaultHandler, what: String) {
        try {
            saxFactory().newSAXParser().parse(input, handler)
        } catch (e: MeshInputException) {
            throw e
        } catch (e: Exception) {
            throw MeshInputException(AppText.get("{0} inválido: {1}", what, e.message ?: e.javaClass.simpleName))
        }
    }

    fun parse(input: InputStream, limits: MeshLimits, triCounter: LongArray = LongArray(1)): Model {
        val objects = LinkedHashMap<String, Obj>()
        val items = ArrayList<Item>()
        val meta = LinkedHashMap<String, String>()
        var unit = "millimeter"
        var current: Obj? = null
        var metaName: String? = null
        var beams = false
        val text = StringBuilder()
        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                when (local(qName)) {
                    "model" -> unit = a.getValue("unit") ?: "millimeter"
                    "beamlattice", "beam" -> beams = true
                    "metadata" -> if (current == null) { metaName = a.getValue("name"); text.setLength(0) }
                    "object" -> current = Obj(
                        a.getValue("id") ?: throw MeshInputException(AppText.get("3MF com objeto sem id.")),
                        PartKind.fromCoreType(a.getValue("type")), a.getValue("name"),
                    ).also { objects[it.id] = it }
                    "vertex" -> current?.vertices?.let { vs -> vs.add(num(a, "x")); vs.add(num(a, "y")); vs.add(num(a, "z")) }
                    "triangle" -> current?.let { o ->
                        if (++triCounter[0] > limits.maxTriangles) throw MeshInputException(AppText.get("Modelo com triângulos demais para o celular (limite {0}).", limits.maxTriangles))
                        o.triangles.add(int(a, "v1")); o.triangles.add(int(a, "v2")); o.triangles.add(int(a, "v3"))
                        if (!a.getValue("paint_color").isNullOrEmpty() || !a.getValue("slic3rpe:mmu_segmentation").isNullOrEmpty()) o.paintedColor++
                        if (!a.getValue("paint_supports").isNullOrEmpty() || !a.getValue("slic3rpe:custom_supports").isNullOrEmpty()) o.paintedSupports++
                    }
                    "component" -> current?.components?.add(Component(
                        a.getValue("objectid") ?: throw MeshInputException(AppText.get("3MF com componente sem objectid.")),
                        pathAttr(a), parseTransform(a.getValue("transform"))))
                    "item" -> items += Item(
                        a.getValue("objectid") ?: throw MeshInputException(AppText.get("3MF com item sem objectid.")),
                        pathAttr(a), parseTransform(a.getValue("transform")), a.getValue("printable") != "0")
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (metaName != null && text.length < 4096) text.append(ch, start, length) }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (local(qName)) {
                    "object" -> current = null
                    "metadata" -> metaName?.let { meta.putIfAbsent(it, text.toString().trim()); metaName = null }
                }
            }
        }
        runSax(input, handler, "3MF")
        return Model(objects, items, unit, meta, beams)
    }

    fun parseBambuSettings(input: InputStream): BambuSettings {
        val names = HashMap<String, String>()
        val parts = HashMap<String, MutableMap<String, BambuPart>>()
        val plates = ArrayList<BambuPlate>()
        var obj: String? = null
        var part: String? = null
        var partKind = PartKind.SOLID
        var partExtruder: String? = null
        var partName: String? = null
        var inPlate = false
        var plateId: Int? = null; var plateName: String? = null; var thumb: String? = null
        var instances = ArrayList<Pair<String, Int?>>()
        var inInstance = false
        var instObj: String? = null; var instId: Int? = null
        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                when (local(qName)) {
                    "object" -> if (!inPlate) obj = a.getValue("id")
                    "part" -> { part = a.getValue("id"); partKind = PartKind.fromBambuSubtype(a.getValue("subtype")); partExtruder = null; partName = null }
                    "plate" -> { inPlate = true; plateId = null; plateName = null; thumb = null; instances = ArrayList() }
                    "model_instance" -> { inInstance = true; instObj = null; instId = null }
                    "metadata" -> {
                        val k = a.getValue("key"); val v = a.getValue("value")
                        when {
                            inInstance && k == "object_id" -> instObj = v
                            inInstance && k == "instance_id" -> instId = v?.toIntOrNull()
                            inPlate && k == "plater_id" -> plateId = v?.toIntOrNull()
                            inPlate && k == "plater_name" -> plateName = v
                            inPlate && k == "thumbnail_file" -> thumb = v?.removePrefix("/")
                            part != null && k == "name" -> partName = v
                            part != null && k == "extruder" -> partExtruder = v
                            obj != null && part == null && k == "name" -> v?.let { names[obj!!] = it }
                        }
                    }
                }
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (local(qName)) {
                    "part" -> { val o = obj; val p = part; if (o != null && p != null) parts.getOrPut(o) { LinkedHashMap() }[p] = BambuPart(partKind, partExtruder, partName); part = null }
                    "object" -> if (!inPlate) obj = null
                    "model_instance" -> { inInstance = false; instObj?.let { instances += it to instId } }
                    "plate" -> { inPlate = false; plateId?.let { plates += BambuPlate(it, plateName, thumb, instances) } }
                }
            }
        }
        runSax(input, handler, "model_settings.config")
        return BambuSettings(names, parts, plates)
    }

    fun parsePrusaSettings(input: InputStream): Map<String, List<PrusaVolume>> {
        val out = HashMap<String, MutableList<PrusaVolume>>()
        var obj: String? = null
        var first = 0; var last = -1; var type: String? = null; var modifier: String? = null; var name: String? = null
        var inVolume = false
        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                when (local(qName)) {
                    "object" -> obj = a.getValue("id")
                    "volume" -> {
                        inVolume = true
                        first = a.getValue("firstid")?.toIntOrNull() ?: 0
                        last = a.getValue("lastid")?.toIntOrNull() ?: -1
                        type = null; modifier = null; name = null
                    }
                    "metadata" -> if (inVolume) when (a.getValue("key")) {
                        "volume_type" -> type = a.getValue("value")
                        "modifier" -> modifier = a.getValue("value")
                        "name" -> name = a.getValue("value")
                    }
                }
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (local(qName)) {
                    "volume" -> { inVolume = false; obj?.let { out.getOrPut(it) { ArrayList() } += PrusaVolume(first, last, PartKind.fromPrusa(type, modifier), name) } }
                    "object" -> obj = null
                }
            }
        }
        runSax(input, handler, "Slic3r_PE_model.config")
        return out
    }

    private fun local(q: String) = q.substringAfter(':')
    /** `p:path` (extensão de produção) aponta para outro modelo dentro do 3MF. */
    private fun pathAttr(a: Attributes): String? {
        for (i in 0 until a.length) if (local(a.getQName(i)) == "path") return a.getValue(i)
        return null
    }
    private fun num(a: Attributes, k: String) = a.getValue(k)?.toDoubleOrNull()?.takeIf { it.isFinite() }
        ?: throw MeshInputException(AppText.get("3MF com vértice inválido."))
    private fun int(a: Attributes, k: String) = a.getValue(k)?.toIntOrNull() ?: throw MeshInputException(AppText.get("3MF com triângulo inválido."))
}
