import app.qiwi.q2.android.slicing.local.MeshInput
import app.qiwi.q2.android.slicing.local.MeshInputException
import app.qiwi.q2.android.slicing.local.MiniJson
import app.qiwi.q2.android.slicing.local.Q2LocalProfile
import app.qiwi.q2.android.slicing.local.SyntheticProjects
import java.io.File

/**
 * Corpus por site/produtor: gera os sintéticos (SyntheticProjects) em <corpus>/synthetic, junta os
 * arquivos reais que estiverem em <corpus>/real (NÃO versionados) e converte cada placa com o
 * MeshInput do app → <out>/stl/<caso>.stl + <out>/manifest.json (para run-check.mjs --manifest).
 * Uso: dumpCorpus <corpus> <out>
 */
fun main(args: Array<String>) {
    val corpus = File(args[0]); val out = File(args[1])
    val syn = File(corpus, "synthetic").apply { mkdirs() }
    val S = SyntheticProjects
    data class Case(val file: File, val site: String)
    val cases = mutableListOf<Case>()
    fun add(name: String, site: String, gen: (File) -> Unit) { val f = File(syn, name); gen(f); cases += Case(f, site) }
    add("bambu-makerworld-2placas.3mf", "MakerWorld (Bambu Studio)") { S.bambuMultiPlate(it) }
    add("bambu-placa-nao-cabe.3mf", "MakerWorld (Bambu Studio)") { S.bambuPlateTooBig(it) }
    add("orca-3objetos.3mf", "OrcaSlicer") { S.orcaProject(it) }
    add("creality-cloud-k1max.3mf", "Creality Cloud (Creality Print)") { S.crealityProject(it) }
    add("prusa-printables-volumes.3mf", "Printables (PrusaSlicer)") { S.prusaProject(it) }
    add("puro-inch.3mf", "3MF puro (3D Builder)") { S.pureThreeMf(it, "inch", 1.0) }
    add("puro-micron.3mf", "3MF puro (Fusion)") { S.pureThreeMf(it, "micron", 20000.0, "Autodesk Fusion") }
    add("puro-centimeter.3mf", "3MF puro") { S.pureThreeMf(it, "centimeter", 2.0) }
    add("bambu-placa.gcode.3mf", "MakerWorld (G-code pronto)") { S.gcodeOnly(it) }
    add("stl-binario-cabecalho-solid.stl", "Thingiverse/Printables (STL)") { S.binaryStl(it, listOf(S.box(0.0, 0.0, 0.0, 20.0, 20.0, 20.0)), header = "solid exported binary", wrongNormals = true) }
    add("stl-ascii.stl", "Thingiverse (STL ASCII)") { S.asciiStl(it, S.box(-15.0, -5.0, 3.0, 15.0, 5.0, 13.0)) }
    add("stl-polegadas-minusculo.stl", "Thingiverse (STL em polegadas)") { S.asciiStl(it, S.box(0.0, 0.0, 0.0, 0.8, 0.8, 0.8)) }
    add("obj-quads.obj", "Thingiverse (OBJ)") { S.obj(it) }
    add("thingiverse-3pecas.zip", "Thingiverse (ZIP)") { S.zipOfParts(it, File(syn, "zip-src")) }
    File(corpus, "real").takeIf { it.isDirectory }?.walkTopDown()?.filter {
        it.isFile && it.extension.lowercase() in setOf("3mf", "obj", "stl") && !it.path.contains("/.git/")
    }?.sortedBy { it.path }?.forEach { f ->
        val p = f.path
        val site = when {
            "/orca/" in p -> "OrcaSlicer (arquivo real do repositório)"
            "/prusa/" in p -> "PrusaSlicer tests/data (real)"
            "3mf-samples" in p -> "3MF Consortium (real)"
            else -> "real"
        }
        cases += Case(f, site)
    }

    val stlDir = File(out, "stl").apply { mkdirs() }
    val rows = mutableListOf<Map<String, Any?>>()
    for ((idx, c) in cases.withIndex()) {
        val base = "%03d-%s".format(idx, c.file.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        val row = linkedMapOf<String, Any?>("file" to c.file.name, "site" to c.site, "path" to c.file.path)
        try {
            val ins = MeshInput.inspect(c.file, c.file.name)
            row["producer"] = ins.producer.label
            row["plates"] = ins.plates.size
            row["suggestion"] = ins.suggestion?.let { "${it.sourceFilament ?: "?"} ${it.sourceLayerHeightMm ?: "?"} mm → ${it.material?.name ?: "-"}/${it.quality?.key ?: "-"} (${it.sourcePrinter ?: "?"})" }
            val plateRows = mutableListOf<Map<String, Any?>>()
            // Placa 1 sempre; a última também, se houver mais de uma.
            for (plate in listOf(ins.plates.first(), ins.plates.last()).distinct()) {
                val id = "$base-p${plate.id}"
                val stl = File(stlDir, "$id.stl")
                val pr = linkedMapOf<String, Any?>("case" to id, "plate" to plate.id, "plateName" to plate.name)
                try {
                    val m = MeshInput.prepare(c.file, c.file.name, stl, plateId = plate.id)
                    pr["objects"] = m.objectCount; pr["triangles"] = m.triangles
                    pr["excluded"] = m.excludedParts
                    pr["size"] = listOf(m.bounds.sizeX, m.bounds.sizeY, m.bounds.sizeZ).map { Math.round(it * 10) / 10.0 }
                    pr["fits"] = Q2LocalProfile.fits(m.bounds.sizeX, m.bounds.sizeY, m.bounds.sizeZ)
                    pr["warnings"] = m.warnings
                    // Mesmas recusas do LocalSliceEngine antes de abrir o WebView (perfil balanced).
                    val thin = app.qiwi.q2.android.slicing.local.LocalSliceRules.tooThinMessage(m.bounds, app.qiwi.q2.android.slicing.local.LocalQuality.BALANCED)
                    if (thin != null) pr["error"] = thin
                    pr["stl"] = if (pr["fits"] == true && thin == null) stl.absolutePath else null.also { stl.delete() }
                } catch (e: MeshInputException) {
                    pr["error"] = e.message
                }
                plateRows += pr
            }
            row["plateResults"] = plateRows
        } catch (e: MeshInputException) {
            row["error"] = e.message
        }
        rows += row
        println("${c.file.name}: ${row["producer"] ?: "-"} placas=${row["plates"] ?: "-"} ${row["error"] ?: ""}")
    }
    File(out, "manifest.json").writeText(MiniJson.write(rows))
}
