package app.qiwi.q2.android.slicing.local

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectProcessFidelityTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun originalLayerWallsAndInfillAreNotRoundedToQualityBuckets() {
        for (height in listOf(0.16, 0.24)) {
            val intent = ProjectProcessIntent.parse(mapOf("layer_height" to height.toString(), "initial_layer_print_height" to "0.2",
                "wall_loops" to "7", "top_shell_layers" to "8", "bottom_shell_layers" to "6",
                "sparse_infill_density" to "22%", "sparse_infill_pattern" to "gyroid"))
            val options = LocalSliceOptions(quality = LocalQuality.FAST, projectProcess = intent)
            val process = Q2LocalProfile.process(options)
            assertEquals(height, process["sliceHeight"])
            assertEquals(0.2, process["firstSliceHeight"])
            assertEquals(7, process["sliceShells"])
            assertEquals(8, process["sliceTopLayers"])
            assertEquals(6, process["sliceBottomLayers"])
            assertEquals(0.22, process["sliceFillSparse"])
            assertEquals("gyroid", process["sliceFillType"])
            assertTrue(Q2LocalProfile.startGcode(options).any { it == "PRINT_START BED=60 HOTEND=215 CHAMBER=0 EXTRUDER=0" })
        }
    }

    @Test fun invalidPortableSettingsAreRejectedRatherThanClamped() {
        for (settings in listOf(mapOf("layer_height" to "NaN"), mapOf("layer_height" to "0.6"),
            mapOf("wall_loops" to "2.5"), mapOf("sparse_infill_density" to "101%"), mapOf("top_shell_thickness" to "21"))) {
            assertThrows(IllegalArgumentException::class.java) { ProjectProcessIntent.parse(settings) }
        }
    }

    @Test fun originalSolidThicknessIsRespectedWhenItNeedsMoreLayers() {
        val intent = ProjectProcessIntent.parse(mapOf("layer_height" to "0.16", "top_shell_layers" to "2", "top_shell_thickness" to "0.8"))
        assertEquals(5, Q2LocalProfile.process(LocalSliceOptions(projectProcess = intent))["sliceTopLayers"])
    }

    @Test fun prusaProjectAlsoRetainsItsExactLayerHeight() {
        val source = File(tmp.root, "prusa.3mf").also { SyntheticProjects.prusaProject(it) }
        val project = MeshInput.inspect(source, source.name)
        val intent = requireNotNull(project.suggestion?.process)
        assertEquals(project.suggestion!!.sourceLayerHeightMm, intent.layerMm)
        assertEquals(intent.layerMm, Q2LocalProfile.process(LocalSliceOptions(projectProcess = intent))["sliceHeight"])
    }

    @Test fun projectWithOnlyWallSettingsDoesNotLoseItsProcess() {
        val source = File(tmp.root, "walls.3mf").also { SyntheticProjects.crealityProject(it) }
        val entries = ZipFile(source).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).use { stream -> stream.readBytes() } } }.toMutableMap()
        entries["Metadata/project_settings.config"] = """{"wall_loops":"7"}""".toByteArray()
        ZipOutputStream(source.outputStream()).use { out -> entries.forEach { (name, bytes) ->
            out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry()
        } }
        val intent = requireNotNull(MeshInput.inspect(source, source.name).suggestion?.process)
        assertEquals(7, intent.walls)
        assertNull(intent.layerMm)
    }
}
