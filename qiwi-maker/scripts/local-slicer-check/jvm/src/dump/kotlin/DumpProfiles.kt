import app.qiwi.q2.android.slicing.local.LocalMaterial
import app.qiwi.q2.android.slicing.local.LocalQuality
import app.qiwi.q2.android.slicing.local.LocalSliceOptions
import app.qiwi.q2.android.slicing.local.Q2LocalProfile
import java.io.File

/** Exporta o JSON que o app manda à ponte, para a validação no Chromium usar o MESMO perfil. */
fun main(args: Array<String>) {
    val out = File(args[0]).apply { mkdirs() }
    for (m in LocalMaterial.entries) for (q in LocalQuality.entries) for (s in listOf(false, true)) {
        File(out, "${m.name}-${q.key}-${if (s) "sup" else "nosup"}.json").writeText(Q2LocalProfile.settingsJson(LocalSliceOptions(m, q, s)))
    }
    println("perfis em $out")
    if (args.size > 1) dumpThreeMfModel(File(args[1]))
}

/**
 * 3MF gerado por código (sem arquivo de terceiros): um "T" feito de duas componentes do mesmo
 * cubo unitário, com o item girado 90° em Z e deslocado. Convertido pelo MeshInput do app.
 */
fun dumpThreeMfModel(outDir: File) {
    val box = """<object id="1" type="model"><mesh><vertices>
        <vertex x="0" y="0" z="0"/><vertex x="1" y="0" z="0"/><vertex x="1" y="1" z="0"/><vertex x="0" y="1" z="0"/>
        <vertex x="0" y="0" z="1"/><vertex x="1" y="0" z="1"/><vertex x="1" y="1" z="1"/><vertex x="0" y="1" z="1"/>
        </vertices><triangles>
        <triangle v1="0" v2="2" v3="1"/><triangle v1="0" v2="3" v3="2"/><triangle v1="4" v2="5" v3="6"/><triangle v1="4" v2="6" v3="7"/>
        <triangle v1="0" v2="1" v3="5"/><triangle v1="0" v2="5" v3="4"/><triangle v1="1" v2="2" v3="6"/><triangle v1="1" v2="6" v3="5"/>
        <triangle v1="2" v2="3" v3="7"/><triangle v1="2" v2="7" v3="6"/><triangle v1="3" v2="0" v3="4"/><triangle v1="3" v2="4" v3="7"/>
        </triangles></mesh></object>"""
    val model = """<?xml version="1.0" encoding="UTF-8"?>
        <model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources>$box
          <object id="2" type="model"><components>
            <component objectid="1" transform="10 0 0 0 10 0 0 0 20 20 0 0"/>
            <component objectid="1" transform="50 0 0 0 10 0 0 0 6 0 0 20"/>
          </components></object>
        </resources><build><item objectid="2" transform="0 1 0 -1 0 0 0 0 1 80 80 10"/></build></model>"""
    outDir.mkdirs()
    val mf = File(outDir, "t-rotated.3mf")
    java.util.zip.ZipOutputStream(mf.outputStream()).use { z ->
        z.putNextEntry(java.util.zip.ZipEntry("3D/3dmodel.model")); z.write(model.toByteArray()); z.closeEntry()
    }
    val stl = File(outDir, "t-rotated-3mf.stl")
    val m = app.qiwi.q2.android.slicing.local.MeshInput.prepare(mf, mf.name, stl)
    println("3MF → STL: ${m.triangles} triângulos, ${"%.1f".format(m.bounds.sizeX)} × ${"%.1f".format(m.bounds.sizeY)} × ${"%.1f".format(m.bounds.sizeZ)} mm")
}
