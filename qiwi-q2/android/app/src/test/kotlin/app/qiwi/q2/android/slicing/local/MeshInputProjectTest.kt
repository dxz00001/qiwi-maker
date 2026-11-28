package app.qiwi.q2.android.slicing.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MeshInputProjectTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun out() = File(tmp.newFolder(), "o.stl")

    @Test fun `bambu project lists plates with names thumbnails and suggestion`() {
        val f = File(tmp.newFolder(), "makerworld.3mf").also { SyntheticProjects.bambuMultiPlate(it) }
        val i = MeshInput.inspect(f, f.name)
        assertEquals(ModelProducer.BAMBU, i.producer)
        assertEquals(listOf(1, 2), i.plates.map { it.id })
        assertEquals("Peças principais", i.plates[0].name)
        assertNull(i.plates[1].name)
        assertEquals(2, i.plates[0].objectCount)
        assertEquals("Metadata/plate_2.png", i.plates[1].thumbnailEntry)
        assertTrue(i.plates.all { it.fitsQ2 == true })
        val s = i.suggestion!!
        assertEquals(LocalMaterial.PETG, s.material)
        assertEquals(LocalQuality.BALANCED, s.quality) // 0,16 mm → equilibrada
        assertEquals("Bambu Lab X1 Carbon", s.sourcePrinter)
        val png = File(tmp.root, "p2.png")
        assertTrue(MeshInput.extractThumbnail(f, i.plates[1], png))
        assertTrue(png.length() > 8)
    }

    @Test fun `bambu plate 1 excludes modifier and negative parts and keeps arrangement`() {
        val f = File(tmp.newFolder(), "makerworld.3mf").also { SyntheticProjects.bambuMultiPlate(it) }
        val m = MeshInput.prepare(f, f.name, out(), plateId = 1)
        assertEquals(1, m.plateId); assertEquals(2, m.plateCount); assertEquals(2, m.objectCount)
        // cubo (12) + barra (12); modificador e furo de fora
        assertEquals(24L, m.triangles)
        assertTrue(m.excludedParts.toString(), m.excludedParts.any { it.startsWith("modificador") })
        assertTrue(m.excludedParts.any { it.startsWith("volume negativo") && it.contains("Furo") })
        assertTrue(m.warnings.any { it.contains("volume negativo; o recorte será ignorado") })
        assertTrue(m.warnings.any { it.contains("UMA cor") }) // paint_color
        assertTrue(m.warnings.any { it.contains("Bambu Lab X1 Carbon") && it.contains("QIDI Q2") })
        // Cubo de 20 em x 100..120; barra 30×10 girada 45° e ×1,5 em (160,100): conjunto relativo mantido.
        assertEquals(0.0, m.bounds.minZ, 1e-6)
        assertEquals(20.0, m.bounds.maxZ, 1e-6) // cubo 20; barra 10×1,5 = 15
        assertTrue(m.bounds.toString(), m.bounds.sizeX > 60 && m.bounds.sizeX < 100)
    }

    @Test fun `bambu plate 2 only has its objects, brought from the shifted plate`() {
        val f = File(tmp.newFolder(), "makerworld.3mf").also { SyntheticProjects.bambuMultiPlate(it) }
        val m = MeshInput.prepare(f, f.name, out(), plateId = 2)
        assertEquals(12L, m.triangles) // só a base; bloqueador fora
        assertEquals(40.0, m.bounds.sizeX, 1e-6); assertEquals(5.0, m.bounds.sizeZ, 1e-6)
        assertTrue(m.bounds.minX > 300) // ainda nas coordenadas do mundo; o Kiri centraliza o conjunto
        assertTrue(m.excludedParts.any { it.startsWith("bloqueador de suporte") })
        assertTrue(Q2LocalProfile.fits(m.bounds.sizeX, m.bounds.sizeY, m.bounds.sizeZ))
    }

    @Test fun `no plate requested uses plate 1 and warns, unknown plate fails`() {
        val f = File(tmp.newFolder(), "makerworld.3mf").also { SyntheticProjects.bambuMultiPlate(it) }
        val m = MeshInput.prepare(f, f.name, out(), plateId = null)
        assertEquals(1, m.plateId)
        assertTrue(m.warnings.any { it.contains("2 placas") })
        expectFailure("não existe") { MeshInput.prepare(f, f.name, out(), plateId = 7) }
    }

    @Test fun `orca and creality are recognised and support enforcer excluded`() {
        val o = File(tmp.newFolder(), "orca.3mf").also { SyntheticProjects.orcaProject(it) }
        val m = MeshInput.prepare(o, o.name, out())
        assertEquals(ModelProducer.ORCA, m.producer)
        assertEquals(3, m.objectCount); assertEquals(36L, m.triangles)
        assertTrue(m.excludedParts.any { it.startsWith("forçador de suporte") })
        assertEquals(LocalMaterial.ABS, m.suggestion!!.material); assertEquals(LocalQuality.FAST, m.suggestion!!.quality)
        val c = File(tmp.newFolder(), "creality.3mf").also { SyntheticProjects.crealityProject(it) }
        val i = MeshInput.inspect(c, c.name)
        assertEquals(ModelProducer.CREALITY, i.producer)
        assertEquals("Creality K1 Max", i.suggestion!!.sourcePrinter)
        assertEquals(LocalMaterial.PLA, i.suggestion!!.material)
    }

    @Test fun `plate whose objects do not fit together is reported`() {
        val f = File(tmp.newFolder(), "grande.3mf").also { SyntheticProjects.bambuPlateTooBig(it) }
        val i = MeshInput.inspect(f, f.name)
        assertEquals(false, i.plates.single().fitsQ2)
        val m = MeshInput.prepare(f, f.name, out())
        assertEquals(2, m.objectCount)
        assertFalse(Q2LocalProfile.fits(m.bounds.sizeX, m.bounds.sizeY, m.bounds.sizeZ))
        assertTrue(LocalSliceRules.tooBigMessage(m.bounds, m.objectCount, m.plateId, m.plateCount).startsWith("A placa (2 objetos)"))
    }

    @Test fun `prusa volumes by triangle range, rotation and suggestion`() {
        val f = File(tmp.newFolder(), "printables.3mf").also { SyntheticProjects.prusaProject(it) }
        val m = MeshInput.prepare(f, f.name, out())
        assertEquals(ModelProducer.PRUSA, m.producer)
        assertEquals(12L, m.triangles) // só o ModelPart
        assertEquals(setOf("modificador", "volume negativo", "bloqueador de suporte"), m.excludedParts.map { it.substringBefore(':') }.toSet())
        assertTrue(m.excludedParts.any { it.contains("Modificador antigo") }) // modifier=1 sem volume_type
        // 20 × 30 × 10 girado 90° em X → 20 × 10 × 30, apoiado em Z=0
        assertEquals(20.0, m.bounds.sizeX, 1e-6); assertEquals(10.0, m.bounds.sizeY, 1e-6); assertEquals(30.0, m.bounds.sizeZ, 1e-6)
        assertEquals(0.0, m.bounds.minZ, 1e-6)
        assertEquals(LocalMaterial.ASA, m.suggestion!!.material); assertEquals(LocalQuality.BALANCED, m.suggestion!!.quality)
        assertEquals("MK4S", m.suggestion!!.sourcePrinter)
        assertTrue(m.warnings.any { it.contains("UMA cor") })
    }

    @Test fun `pure 3mf units, drop to bed, and type other excluded`() {
        for ((unit, side, mm) in listOf(Triple("inch", 1.0, 25.4), Triple("micron", 20000.0, 20.0), Triple("centimeter", 2.0, 20.0))) {
            val f = File(tmp.newFolder(), "puro.3mf").also { SyntheticProjects.pureThreeMf(it, unit, side) }
            val m = MeshInput.prepare(f, f.name, out())
            assertEquals(unit, mm, m.bounds.sizeX, 1e-6)
            assertEquals(unit, 0.0, m.bounds.minZ, 1e-6)
            assertEquals(ModelProducer.GENERIC_3MF, m.producer)
            assertTrue(m.excludedParts.any { it.startsWith("objeto auxiliar") })
        }
    }

    @Test fun `gcode only 3mf is refused with a clear message`() {
        val f = File(tmp.newFolder(), "placa.gcode.3mf").also { SyntheticProjects.gcodeOnly(it) }
        expectFailure(".gcode.3mf") { MeshInput.prepare(f, f.name, out()) }
        expectFailure(".gcode.3mf") { MeshInput.inspect(f, f.name) }
    }

    @Test fun `obj with quads and negative indices`() {
        val f = File(tmp.newFolder(), "caixa.obj").also { SyntheticProjects.obj(it) }
        val m = MeshInput.prepare(f, f.name, out())
        assertEquals(ModelProducer.OBJ, m.producer)
        assertEquals(12L, m.triangles)
        assertEquals(30.0, m.bounds.sizeX, 1e-9); assertEquals(20.0, m.bounds.sizeY, 1e-9); assertEquals(10.0, m.bounds.sizeZ, 1e-9)
        val bad = File(tmp.root, "bad.obj").apply { writeText("v 0 0 0\nv 1 0 0\nf 1 2 9\n") }
        expectFailure("fora do intervalo") { MeshInput.prepare(bad, bad.name, out()) }
        val noFaces = File(tmp.root, "nf.obj").apply { writeText("v 0 0 0\n") }
        expectFailure("não tem faces") { MeshInput.prepare(noFaces, noFaces.name, out()) }
    }

    @Test fun `zip of parts becomes plates, macOS junk ignored`() {
        val f = File(tmp.newFolder(), "thing.zip").also { SyntheticProjects.zipOfParts(it, tmp.newFolder()) }
        val i = MeshInput.inspect(f, f.name)
        assertEquals(ModelProducer.ZIP, i.producer)
        assertEquals(listOf("parte_a.stl", "parte_b.stl", "tampa.obj"), i.plates.map { it.name })
        val b = MeshInput.prepare(f, f.name, out(), plateId = 2)
        assertEquals(40.0, b.bounds.sizeX, 1e-6); assertEquals(2, b.plateId); assertEquals(3, b.plateCount)
        val d = MeshInput.prepare(f, f.name, out())
        assertTrue(d.warnings.any { it.contains("3 modelos") })
    }

    @Test fun `stl variants and tiny model warning`() {
        val dir = tmp.newFolder()
        val solidHeader = File(dir, "a.stl").also { SyntheticProjects.binaryStl(it, listOf(SyntheticProjects.box(0.0, 0.0, 5.0, 10.0, 10.0, 15.0)), header = "solid ascii-looking header", wrongNormals = true) }
        val m = MeshInput.prepare(solidHeader, solidHeader.name, out())
        assertEquals(12L, m.triangles); assertEquals(0.0, m.bounds.minZ, 1e-6) // apoiado na mesa
        val tiny = File(dir, "inch.stl").also { SyntheticProjects.asciiStl(it, SyntheticProjects.box(0.0, 0.0, 0.0, 0.8, 0.8, 0.8)) }
        assertTrue(MeshInput.prepare(tiny, tiny.name, out()).warnings.any { it.contains("polegadas") && it.contains("20,3") })
    }

    @Test fun `real-world orca structure (components without p path, part ids) works`() {
        // Mesmo formato do OrcaSliced.3mf do repositório do OrcaSlicer: malhas no modelo principal,
        // componentes sem p:path, part id = objectid do componente.
        val main = """<?xml version="1.0"?><model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
            <metadata name="Application">BambuStudio-02.06.00.51</metadata><metadata name="OrcaSlicer">2.4.0-dev</metadata>
            <resources><object id="1" type="model">${SyntheticProjects.meshXml(SyntheticProjects.box(0.0, 0.0, -16.0, 10.0, 10.0, -6.0))}</object>
            <object id="2" type="model">${SyntheticProjects.meshXml(SyntheticProjects.box(0.0, 0.0, 0.0, 2.0, 2.0, 2.0))}</object>
            <object id="7" type="model"><components><component objectid="1" transform="1 0 0 0 1 0 0 0 1 0 0 0"/><component objectid="2" transform="1 0 0 0 1 0 0 0 1 11.86 27.39 -13.44"/></components></object></resources>
            <build><item objectid="7" transform="1 0 0 0 1 0 0 0 1 128 128 20"/></build></model>"""
        val settings = """<config><object id="7"><metadata key="name" value="Orca Belly"/><part id="1" subtype="normal_part"/><part id="2" subtype="modifier_part"/></object></config>"""
        val f = File(tmp.newFolder(), "orca.3mf")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("3D/3dmodel.model")); z.write(main.toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("Metadata/model_settings.config")); z.write(settings.toByteArray()); z.closeEntry()
        }
        val m = MeshInput.prepare(f, f.name, out())
        assertEquals(12L, m.triangles); assertEquals(0.0, m.bounds.minZ, 1e-6); assertEquals(10.0, m.bounds.sizeZ, 1e-6)
        assertEquals(ModelProducer.ORCA, m.producer)
    }

    @Test fun `beam lattice 3mf is refused clearly`() {
        val main = """<model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" xmlns:b="http://schemas.microsoft.com/3dmanufacturing/beamlattice/2017/02" requiredextensions="b">
            <resources><object id="1" type="model"><mesh><vertices><vertex x="0" y="0" z="0"/><vertex x="0" y="0" z="10"/></vertices><triangles/>
            <b:beamlattice radius="1"><b:beams><b:beam v1="0" v2="1"/></b:beams></b:beamlattice></mesh></object></resources>
            <build><item objectid="1"/></build></model>"""
        val f = File(tmp.newFolder(), "trelica.3mf")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("3D/3dmodel.model")); z.write(main.toByteArray()); z.closeEntry() }
        expectFailure("beam lattice") { MeshInput.prepare(f, f.name, out()) }
    }

    private fun expectFailure(contains: String, block: () -> Unit) {
        try { block(); fail("esperava MeshInputException") } catch (e: MeshInputException) {
            assertTrue("\"${e.message}\" deveria conter \"$contains\"", e.message!!.contains(contains))
        }
    }
}
