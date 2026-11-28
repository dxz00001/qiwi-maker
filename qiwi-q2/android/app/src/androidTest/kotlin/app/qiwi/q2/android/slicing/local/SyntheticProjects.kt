package app.qiwi.q2.android.slicing.local

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Arquivos sintéticos, gerados por código, que imitam a ESTRUTURA dos arquivos de cada produtor
 * (Bambu Studio/MakerWorld, OrcaSlicer, Creality Print, PrusaSlicer/Printables, 3MF puro,
 * .gcode.3mf, STL, OBJ, ZIP). Nenhum conteúdo de terceiros; usados nos testes e no corpus da
 * validação (scripts/local-slicer-check/jvm, tarefa dumpCorpus).
 */
object SyntheticProjects {
    // ------------------------------------------------------------------ malhas

    /** Caixa [x0,x1]×[y0,y1]×[z0,z1] como (vértices, triângulos) com normais para fora. */
    fun box(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): Pair<List<DoubleArray>, List<IntArray>> {
        val v = listOf(
            doubleArrayOf(x0, y0, z0), doubleArrayOf(x1, y0, z0), doubleArrayOf(x1, y1, z0), doubleArrayOf(x0, y1, z0),
            doubleArrayOf(x0, y0, z1), doubleArrayOf(x1, y0, z1), doubleArrayOf(x1, y1, z1), doubleArrayOf(x0, y1, z1),
        )
        val t = listOf(
            intArrayOf(0, 2, 1), intArrayOf(0, 3, 2), intArrayOf(4, 5, 6), intArrayOf(4, 6, 7),
            intArrayOf(0, 1, 5), intArrayOf(0, 5, 4), intArrayOf(1, 2, 6), intArrayOf(1, 6, 5),
            intArrayOf(2, 3, 7), intArrayOf(2, 7, 6), intArrayOf(3, 0, 4), intArrayOf(3, 4, 7),
        )
        return v to t
    }

    private fun f(d: Double) = String.format(Locale.ROOT, "%.6f", d).trimEnd('0').trimEnd('.')

    /** `<mesh>` 3MF; [paintEvery] > 0 marca triângulos com o atributo de pintura dado. */
    fun meshXml(vararg parts: Pair<List<DoubleArray>, List<IntArray>>, paintAttr: String? = null): String {
        val sb = StringBuilder("<mesh><vertices>")
        var base = 0
        val tris = StringBuilder()
        for ((vs, ts) in parts) {
            vs.forEach { sb.append("<vertex x=\"${f(it[0])}\" y=\"${f(it[1])}\" z=\"${f(it[2])}\"/>") }
            ts.forEachIndexed { i, t ->
                val paint = if (paintAttr != null && i % 2 == 0) " $paintAttr=\"4\"" else ""
                tris.append("<triangle v1=\"${t[0] + base}\" v2=\"${t[1] + base}\" v3=\"${t[2] + base}\"$paint/>")
            }
            base += vs.size
        }
        return sb.append("</vertices><triangles>").append(tris).append("</triangles></mesh>").toString()
    }

    /** Matriz 3MF (vetor-linha) de escala uniforme [s], rotação [deg] em Z e translação. */
    fun transform(tx: Double, ty: Double, tz: Double, deg: Double = 0.0, s: Double = 1.0): String {
        val r = Math.toRadians(deg); val c = Math.cos(r) * s; val sn = Math.sin(r) * s
        return listOf(c, sn, 0.0, -sn, c, 0.0, 0.0, 0.0, s, tx, ty, tz).joinToString(" ") { f(it) }
    }

    /** Rotação de 90° em X (Y→Z) + translação. */
    fun rotX90(tx: Double, ty: Double, tz: Double) = listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0, tx, ty, tz).joinToString(" ") { f(it) }

    // PNG 1×1 válido (miniatura de placa).
    private val PNG = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82, 0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0, 31, 21, -60, -119,
        0, 0, 0, 13, 73, 68, 65, 84, 120, -38, 99, -8, -49, -64, -16, 31, 0, 5, 0, 1, -1, -119, -103, 61, 29, 0, 0, 0, 0, 73, 69, 78, 68, -82, 66, 96, -126)

    private fun zip(dest: File, entries: List<Pair<String, ByteArray>>) {
        dest.parentFile?.mkdirs()
        ZipOutputStream(dest.outputStream()).use { z ->
            for ((name, body) in entries) { z.putNextEntry(ZipEntry(name)); z.write(body); z.closeEntry() }
        }
    }

    private const val CT = """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="gcode" ContentType="text/x.gcode"/></Types>"""
    private const val RELS = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel-1" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>"""
    private const val NS = """xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" xmlns:BambuStudio="http://schemas.bambulab.com/package/2021" xmlns:p="http://schemas.microsoft.com/3dmanufacturing/production/2015/06" requiredextensions="p""""

    private fun subModel(objects: String) = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" $NS>
 <metadata name="BambuStudio:3mfVersion">1</metadata>
 <resources>$objects</resources>
 <build/>
</model>"""

    // ------------------------------------------------------------------ Bambu / MakerWorld

    /**
     * Projeto Bambu Studio com DUAS placas (a 2ª deslocada no espaço do mundo, como o Bambu faz),
     * objetos em `3D/Objects/object_N.model` via `p:path`, partes modificador/negativo/bloqueador,
     * pintura `paint_color`, item girado e escalado, e `project_settings.config` de X1 Carbon.
     */
    fun bambuMultiPlate(dest: File, application: String = "BambuStudio-01.10.01.50", extraMeta: String = "",
                        printer: String = "Bambu Lab X1 Carbon", filament: String = "PETG", layer: String = "0.16") {
        val obj1 = subModel(
            """<object id="1" p:UUID="00010000-81cb-4c03-9d28-80fed5dfa1dc" type="model">${meshXml(box(-10.0, -10.0, 0.0, 10.0, 10.0, 20.0), paintAttr = "paint_color")}</object>""" +
                """<object id="3" p:UUID="00010001-81cb-4c03-9d28-80fed5dfa1dc" type="model">${meshXml(box(-5.0, -5.0, 5.0, 5.0, 5.0, 15.0))}</object>""" +
                """<object id="5" p:UUID="00010002-81cb-4c03-9d28-80fed5dfa1dc" type="model">${meshXml(box(-3.0, -3.0, -5.0, 3.0, 3.0, 25.0))}</object>""")
        val obj2 = subModel("""<object id="7" type="model">${meshXml(box(-15.0, -5.0, 0.0, 15.0, 5.0, 10.0))}</object>""")
        val obj3 = subModel(
            """<object id="9" type="model">${meshXml(box(-20.0, -20.0, 0.0, 20.0, 20.0, 5.0))}</object>""" +
                """<object id="11" type="model">${meshXml(box(-5.0, -5.0, 5.0, 5.0, 5.0, 30.0))}</object>""")
        val bed = 256.0 // X1: 256 mm; o Bambu desloca cada placa em 1,2 × a largura
        val main = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" $NS>
 <metadata name="Application">$application</metadata>$extraMeta
 <metadata name="BambuStudio:3mfVersion">1</metadata>
 <metadata name="Title">Projeto sintético QIWI</metadata>
 <metadata name="Thumbnail_Middle">/Metadata/plate_1.png</metadata>
 <resources>
  <object id="2" p:UUID="00000001-61cb-4c03-9d28-80fed5dfa1dc" type="model"><components>
   <component p:path="/3D/Objects/object_1.model" objectid="1" p:UUID="00010000-b206-40ff-9872-83e8017abed1" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
   <component p:path="/3D/Objects/object_1.model" objectid="3" p:UUID="00010001-b206-40ff-9872-83e8017abed1" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
   <component p:path="/3D/Objects/object_1.model" objectid="5" p:UUID="00010002-b206-40ff-9872-83e8017abed1" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
  </components></object>
  <object id="4" p:UUID="00000002-61cb-4c03-9d28-80fed5dfa1dc" type="model"><components>
   <component p:path="/3D/Objects/object_2.model" objectid="7" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
  </components></object>
  <object id="6" p:UUID="00000003-61cb-4c03-9d28-80fed5dfa1dc" type="model"><components>
   <component p:path="/3D/Objects/object_3.model" objectid="9" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
   <component p:path="/3D/Objects/object_3.model" objectid="11" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>
  </components></object>
 </resources>
 <build p:UUID="2c7c17d8-22b5-4d84-8835-1976022ea369">
  <item objectid="2" p:UUID="00000002-b1ec-4553-aec9-835e5b724bb4" transform="1 0 0 0 1 0 0 0 1 110 128 0" printable="1"/>
  <item objectid="4" p:UUID="00000004-b1ec-4553-aec9-835e5b724bb4" transform="${transform(160.0, 100.0, 0.0, 45.0, 1.5)}" printable="1"/>
  <item objectid="6" p:UUID="00000006-b1ec-4553-aec9-835e5b724bb4" transform="1 0 0 0 1 0 0 0 1 ${f(128 + bed * 1.2)} 128 0" printable="1"/>
 </build>
</model>"""
        val settings = """<?xml version="1.0" encoding="UTF-8"?>
<config>
  <object id="2">
    <metadata key="name" value="Cubo com furo"/>
    <metadata key="extruder" value="1"/>
    <part id="1" subtype="normal_part"><metadata key="name" value="Cubo"/><metadata key="matrix" value="1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"/><mesh_stat edges_fixed="0" degenerate_facets="0" facets_removed="0" facets_reversed="0" backwards_edges="0"/></part>
    <part id="3" subtype="modifier_part"><metadata key="name" value="Modificador de preenchimento"/><metadata key="sparse_infill_density" value="80%"/></part>
    <part id="5" subtype="negative_part"><metadata key="name" value="Furo"/></part>
  </object>
  <object id="4">
    <metadata key="name" value="Barra girada"/>
    <metadata key="extruder" value="2"/>
    <part id="7" subtype="normal_part"><metadata key="name" value="Barra"/></part>
  </object>
  <object id="6">
    <metadata key="name" value="Base"/>
    <metadata key="extruder" value="1"/>
    <part id="9" subtype="normal_part"><metadata key="name" value="Base"/></part>
    <part id="11" subtype="support_blocker"><metadata key="name" value="Bloqueador"/></part>
  </object>
  <plate>
    <metadata key="plater_id" value="1"/>
    <metadata key="plater_name" value="Peças principais"/>
    <metadata key="locked" value="false"/>
    <metadata key="thumbnail_file" value="Metadata/plate_1.png"/>
    <metadata key="top_file" value="Metadata/top_1.png"/>
    <model_instance><metadata key="object_id" value="2"/><metadata key="instance_id" value="0"/><metadata key="identify_id" value="171"/></model_instance>
    <model_instance><metadata key="object_id" value="4"/><metadata key="instance_id" value="0"/><metadata key="identify_id" value="172"/></model_instance>
  </plate>
  <plate>
    <metadata key="plater_id" value="2"/>
    <metadata key="plater_name" value=""/>
    <metadata key="thumbnail_file" value="Metadata/plate_2.png"/>
    <model_instance><metadata key="object_id" value="6"/><metadata key="instance_id" value="0"/></model_instance>
  </plate>
  <assemble><assemble_item object_id="2" instance_id="0" transform="1 0 0 0 1 0 0 0 1 0 0 0" offset="0 0 0"/></assemble>
</config>"""
        val project = """{
    "from": "project", "name": "project_settings", "version": "01.10.01.50",
    "printer_model": "$printer", "printer_settings_id": "$printer 0.4 nozzle",
    "layer_height": "$layer", "initial_layer_print_height": "0.2",
    "filament_type": ["$filament", "PLA"], "filament_settings_id": ["Bambu $filament Basic @BBL X1C", "Bambu PLA Basic @BBL X1C"],
    "nozzle_temperature": ["255", "220"], "hot_plate_temp": ["80", "55"],
    "machine_start_gcode": "M620 S[initial_extruder]A\nM104 S[nozzle_temperature_initial_layer]\nG29.1 Z{+0.0}\n",
    "machine_end_gcode": "M621 S255\nM1002 judge_flag timelapse_record_flag\n"
}"""
        zip(dest, listOf(
            "[Content_Types].xml" to CT.toByteArray(), "_rels/.rels" to RELS.toByteArray(),
            "3D/3dmodel.model" to main.toByteArray(),
            "3D/_rels/3dmodel.model.rels" to """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/Objects/object_1.model" Id="rel-1" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>""".toByteArray(),
            "3D/Objects/object_1.model" to obj1.toByteArray(),
            "3D/Objects/object_2.model" to obj2.toByteArray(),
            "3D/Objects/object_3.model" to obj3.toByteArray(),
            "Metadata/model_settings.config" to settings.toByteArray(),
            "Metadata/project_settings.config" to project.toByteArray(),
            "Metadata/slice_info.config" to """<?xml version="1.0" encoding="UTF-8"?><config><header><header_item key="X-BBL-Client-Type" value="slicer"/></header></config>""".toByteArray(),
            "Metadata/plate_1.png" to PNG, "Metadata/plate_2.png" to PNG,
            "Metadata/plate_1.json" to """{"bbox_all":[90,108,180,148],"nozzle_diameter":0.4,"version":2}""".toByteArray(),
            "Metadata/plate_2.json" to """{"bbox_all":[415,108,455,148],"nozzle_diameter":0.4,"version":2}""".toByteArray(),
        ))
    }

    /** OrcaSlicer: mesmo formato (Application continua "BambuStudio-…" + metadado OrcaSlicer), 1 placa, 3 objetos e forçador de suporte. */
    fun orcaProject(dest: File) {
        val objs = (0 until 3).joinToString("") { i ->
            """<object id="${10 + i}" type="model">${meshXml(box(-8.0, -8.0, 0.0, 8.0, 8.0, 16.0 + i * 8))}</object>"""
        } + """<object id="20" type="model">${meshXml(box(-4.0, -4.0, 0.0, 4.0, 4.0, 4.0))}</object>"""
        val tops = (0 until 3).joinToString("") { i ->
            """<object id="${30 + i}" type="model"><components><component objectid="${10 + i}" transform="1 0 0 0 1 0 0 0 1 0 0 0"/>${if (i == 0) """<component objectid="20" transform="1 0 0 0 1 0 0 0 1 0 0 8"/>""" else ""}</components></object>"""
        }
        val main = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" $NS>
 <metadata name="Application">BambuStudio-02.06.00.51</metadata>
 <metadata name="OrcaSlicer">2.3.1</metadata>
 <metadata name="BambuStudio:3mfVersion">1</metadata>
 <resources>$objs$tops</resources>
 <build>
  <item objectid="30" transform="1 0 0 0 1 0 0 0 1 100 100 0" printable="1"/>
  <item objectid="31" transform="1 0 0 0 1 0 0 0 1 130 100 0" printable="1"/>
  <item objectid="32" transform="1 0 0 0 1 0 0 0 1 160 100 0" printable="1"/>
 </build>
</model>"""
        val settings = """<?xml version="1.0" encoding="UTF-8"?><config>
  <object id="30"><metadata key="name" value="A"/><part id="10" subtype="normal_part"><metadata key="name" value="A"/></part><part id="20" subtype="support_enforcer"><metadata key="name" value="Forçar suporte"/></part></object>
  <object id="31"><metadata key="name" value="B"/><part id="11" subtype="normal_part"/></object>
  <object id="32"><metadata key="name" value="C"/><part id="12" subtype="normal_part"/></object>
  <plate><metadata key="plater_id" value="1"/><metadata key="thumbnail_file" value="Metadata/plate_1.png"/>
   <model_instance><metadata key="object_id" value="30"/><metadata key="instance_id" value="0"/></model_instance>
   <model_instance><metadata key="object_id" value="31"/><metadata key="instance_id" value="0"/></model_instance>
   <model_instance><metadata key="object_id" value="32"/><metadata key="instance_id" value="0"/></model_instance>
  </plate></config>"""
        val project = """{"printer_model":"Voron 2.4 350","layer_height":"0.28","filament_type":["ABS"],"machine_start_gcode":"PRINT_START EXTRUDER=[nozzle_temperature_initial_layer]"}"""
        zip(dest, listOf("[Content_Types].xml" to CT.toByteArray(), "_rels/.rels" to RELS.toByteArray(),
            "3D/3dmodel.model" to main.toByteArray(), "Metadata/model_settings.config" to settings.toByteArray(),
            "Metadata/project_settings.config" to project.toByteArray(), "Metadata/plate_1.png" to PNG))
    }

    /** Creality Print (derivado do Orca/Bambu): Application "CrealityPrint", K1 Max, 2 placas. */
    fun crealityProject(dest: File) = bambuMultiPlate(dest, application = "CrealityPrint-5.1.6.10470",
        printer = "Creality K1 Max", filament = "PLA", layer = "0.2")

    // ------------------------------------------------------------------ PrusaSlicer / Printables

    /**
     * PrusaSlicer: objeto com malha única e volumes por faixa de triângulos em
     * `Slic3r_PE_model.config` (ModelPart, ParameterModifier, NegativeVolume, SupportBlocker e um
     * modificador antigo `modifier=1`), item girado 90° em X, pintura `slic3rpe:mmu_segmentation`,
     * e `Slic3r_PE.config` (MK4S, ASA, 0,15 mm).
     */
    fun prusaProject(dest: File) {
        val solid = box(-10.0, -15.0, -5.0, 10.0, 15.0, 5.0)     // 20 × 30 × 10 (vira 20 × 10 × 30 após girar)
        val modifier = box(-5.0, -5.0, -2.0, 5.0, 5.0, 2.0)
        val negative = box(-2.0, -20.0, -2.0, 2.0, 20.0, 2.0)
        val blocker = box(-3.0, -3.0, -8.0, 3.0, 3.0, 8.0)
        val legacy = box(-1.0, -1.0, -1.0, 1.0, 1.0, 1.0)
        val main = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" xmlns:slic3rpe="http://schemas.slic3r.org/3mf/2017/06">
 <metadata name="slic3rpe:Version3mf">1</metadata>
 <metadata name="Application">PrusaSlicer-2.7.1+linux-x64-GTK3</metadata>
 <metadata name="Title">suporte</metadata>
 <resources>
  <object id="1" type="model">${meshXml(solid, modifier, negative, blocker, legacy, paintAttr = "slic3rpe:mmu_segmentation")}</object>
 </resources>
 <build>
  <item objectid="1" transform="${rotX90(125.0, 105.0, 15.0)}" printable="1"/>
 </build>
</model>"""
        val cfg = """<?xml version="1.0" encoding="UTF-8"?>
<config>
 <object id="1" instances_count="1">
  <metadata type="object" key="name" value="suporte.stl"/>
  <volume firstid="0" lastid="11"><metadata type="volume" key="name" value="suporte"/><metadata type="volume" key="volume_type" value="ModelPart"/><metadata type="volume" key="matrix" value="1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"/><mesh edges_fixed="0" degenerate_facets="0" facets_removed="0" facets_reversed="0" backwards_edges="0"/></volume>
  <volume firstid="12" lastid="23"><metadata type="volume" key="name" value="Modificador"/><metadata type="volume" key="volume_type" value="ParameterModifier"/><metadata type="volume" key="modifier" value="1"/></volume>
  <volume firstid="24" lastid="35"><metadata type="volume" key="name" value="Furo"/><metadata type="volume" key="volume_type" value="NegativeVolume"/></volume>
  <volume firstid="36" lastid="47"><metadata type="volume" key="name" value="Bloqueador"/><metadata type="volume" key="volume_type" value="SupportBlocker"/></volume>
  <volume firstid="48" lastid="59"><metadata type="volume" key="name" value="Modificador antigo"/><metadata type="volume" key="modifier" value="1"/></volume>
 </object>
</config>"""
        val ini = """; generated by PrusaSlicer 2.7.1+linux-x64-GTK3 on 2026-10-01 at 12:00:00 UTC
; layer_height = 0.15
; filament_type = ASA
; printer_model = MK4S
; printer_settings_id = Original Prusa MK4S 0.4 nozzle
; temperature = 260
; start_gcode = M862.3 P "MK4S" ; printer model check\nM115 U6.0.0\nG28
"""
        zip(dest, listOf("[Content_Types].xml" to CT.toByteArray(), "_rels/.rels" to RELS.toByteArray(),
            "3D/3dmodel.model" to main.toByteArray(), "Metadata/Slic3r_PE_model.config" to cfg.toByteArray(),
            "Metadata/Slic3r_PE.config" to ini.toByteArray(), "Metadata/thumbnail.png" to PNG))
    }

    // ------------------------------------------------------------------ 3MF puro, unidades, G-code

    /** 3MF "puro" (Fusion/3D Builder): cubo de lado [side] na [unit], com item deslocado em Z. */
    fun pureThreeMf(dest: File, unit: String, side: Double, application: String = "Microsoft 3D Builder") {
        val main = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="$unit" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
 <metadata name="Application">$application</metadata>
 <resources><object id="1" type="model">${meshXml(box(0.0, 0.0, 0.0, side, side, side))}</object>
 <object id="2" type="other">${meshXml(box(0.0, 0.0, 0.0, side, side, side))}</object></resources>
 <build><item objectid="1" transform="1 0 0 0 1 0 0 0 1 ${f(side)} 0 ${f(side * 2)}"/><item objectid="2"/></build>
</model>"""
        zip(dest, listOf("[Content_Types].xml" to CT.toByteArray(), "_rels/.rels" to RELS.toByteArray(), "3D/3dmodel.model" to main.toByteArray()))
    }

    /** `.gcode.3mf` "somente G-code" (exportação de placa fatiada do Bambu): sem malha. */
    fun gcodeOnly(dest: File) {
        val main = """<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" $NS><metadata name="Application">BambuStudio-01.10.01.50</metadata><resources/><build/></model>"""
        zip(dest, listOf("[Content_Types].xml" to CT.toByteArray(), "_rels/.rels" to RELS.toByteArray(),
            "3D/3dmodel.model" to main.toByteArray(),
            "Metadata/plate_1.gcode" to "; HEADER_BLOCK_START\n; BambuStudio 01.10.01.50\nM620 S0A\nG1 X10 Y10\n".toByteArray(),
            "Metadata/plate_1.gcode.md5" to "0".toByteArray(), "Metadata/plate_1.png" to PNG))
    }

    /** Placa Bambu cujos objetos, juntos, não cabem em 270 × 270. */
    fun bambuPlateTooBig(dest: File) {
        val sub = subModel("""<object id="1" type="model">${meshXml(box(-20.0, -20.0, 0.0, 20.0, 20.0, 10.0))}</object>""")
        val main = """<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" $NS><metadata name="Application">BambuStudio-01.10.01.50</metadata>
 <resources><object id="2" type="model"><components><component p:path="/3D/Objects/object_1.model" objectid="1" transform="1 0 0 0 1 0 0 0 1 0 0 0"/></components></object></resources>
 <build><item objectid="2" transform="1 0 0 0 1 0 0 0 1 20 20 0"/><item objectid="2" transform="1 0 0 0 1 0 0 0 1 300 20 0"/></build></model>"""
        val settings = """<config><object id="2"><metadata key="name" value="Cubo"/><part id="1" subtype="normal_part"/></object>
 <plate><metadata key="plater_id" value="1"/><model_instance><metadata key="object_id" value="2"/><metadata key="instance_id" value="0"/></model_instance><model_instance><metadata key="object_id" value="2"/><metadata key="instance_id" value="1"/></model_instance></plate></config>"""
        zip(dest, listOf("3D/3dmodel.model" to main.toByteArray(), "3D/Objects/object_1.model" to sub.toByteArray(), "Metadata/model_settings.config" to settings.toByteArray()))
    }

    // ------------------------------------------------------------------ STL / OBJ / ZIP

    fun binaryStl(dest: File, parts: List<Pair<List<DoubleArray>, List<IntArray>>>, header: String = "QIWI synthetic", wrongNormals: Boolean = false) {
        val tris = parts.flatMap { (v, t) -> t.map { tri -> tri.map { v[it] } } }
        val bb = ByteBuffer.allocate(84 + 50 * tris.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(header.padEnd(80).toByteArray().copyOf(80)); bb.putInt(tris.size)
        for (t in tris) {
            if (wrongNormals) { bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(-1f) } else repeat(3) { bb.putFloat(0f) }
            t.forEach { p -> p.forEach { bb.putFloat(it.toFloat()) } }
            bb.putShort(0)
        }
        dest.parentFile?.mkdirs(); dest.writeBytes(bb.array())
    }

    fun asciiStl(dest: File, part: Pair<List<DoubleArray>, List<IntArray>>) {
        val (v, t) = part
        dest.parentFile?.mkdirs()
        dest.writeText(buildString {
            appendLine("solid qiwi")
            for (tri in t) {
                appendLine("  facet normal 0 0 0\n    outer loop")
                tri.forEach { appendLine("      vertex ${f(v[it][0])} ${f(v[it][1])} ${f(v[it][2])}") }
                appendLine("    endloop\n  endfacet")
            }
            appendLine("endsolid qiwi")
        })
    }

    /** OBJ com quads, índices negativos, `vt`/`vn` e grupos. */
    fun obj(dest: File) {
        dest.parentFile?.mkdirs()
        dest.writeText("""
            # QIWI synthetic OBJ (quads + negative indices)
            mtllib nada.mtl
            o caixa
            v 0 0 0
            v 30 0 0
            v 30 20 0
            v 0 20 0
            v 0 0 10
            v 30 0 10
            v 30 20 10
            v 0 20 10
            vt 0 0
            vn 0 0 1
            g lados
            usemtl x
            f 1/1/1 4/1/1 3/1/1 2/1/1
            f 5//1 6//1 7//1 8//1
            f 1 2 6 5
            f -7 -6 -2 -3
            f 3 4 8 7
            f 4 1 5 8
        """.trimIndent())
    }

    /** ZIP de Thingiverse: 3 peças STL + lixo do macOS + README. */
    fun zipOfParts(dest: File, dir: File) {
        dir.mkdirs()
        val a = File(dir, "parte_a.stl").also { binaryStl(it, listOf(box(0.0, 0.0, 0.0, 20.0, 20.0, 20.0))) }
        val b = File(dir, "parte_b.stl").also { asciiStl(it, box(0.0, 0.0, 0.0, 40.0, 10.0, 5.0)) }
        val c = File(dir, "tampa.obj").also { obj(it) }
        zip(dest, listOf(
            "modelo/README.txt" to "Imprima as 3 partes.".toByteArray(),
            "modelo/files/parte_a.stl" to a.readBytes(), "modelo/files/parte_b.stl" to b.readBytes(),
            "modelo/files/tampa.obj" to c.readBytes(),
            "__MACOSX/modelo/files/._parte_a.stl" to ByteArray(10),
        ))
    }
}
