package app.qiwi.q2.android

import app.qiwi.q2.android.ui.prepare.Default3mfInspector
import app.qiwi.q2.android.ui.prepare.FilamentAdvice
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.ProjectFilament
import app.qiwi.q2.android.ui.prepare.ProjectFilamentDisplay
import app.qiwi.q2.android.ui.prepare.ProjectPrintMetadata
import app.qiwi.q2.domain.files.ModelFileInspector
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectPrintMetadataTest {
    @Test fun readsSeparatePlatesAndPaletteFromAProjectWithoutThumbnails() = runBlocking<Unit> {
        val file = File.createTempFile("qiwi-project", ".3mf")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                val entries = mapOf(
                    "Metadata/project_settings.config" to """{"filament_colour":["#FFFFFF","#0011FF","#000000"],"filament_type":["PLA","PLA","PLA"]}""",
                    "Metadata/slice_info.config" to """
                        <config>
                          <plate>
                            <metadata key="index" value="2"/>
                            <metadata key="prediction" value="19080"/>
                            <metadata key="weight" value="266"/>
                            <filament id="1" used_g="266"/>
                          </plate>
                          <plate>
                            <metadata key="index" value="5"/>
                            <metadata key="prediction" value="1440"/>
                            <metadata key="weight" value="6"/>
                            <filament id="2" used_g="6"/>
                          </plate>
                        </config>
                    """.trimIndent(),
                )
                entries.forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
            val inspection = file.inputStream().use { ModelFileInspector.inspect3mf(it, file.length(), TargetPrinterProfile.QIDI_Q2) }
            assertEquals(listOf(2, 5), inspection.plateIds)
            val plates = Default3mfInspector.plates(file)
            assertEquals(listOf(2, 5), plates.map { it.id })
            assertEquals(listOf(19_080L, 1_440L), plates.map { it.seconds })
            assertEquals(listOf(266.0, 6.0), plates.map { it.grams })
            val state = PrepareUiState(plateInfos = plates, selectedPlate = 5, projectHints = Default3mfInspector.hints(file))
            val channels = ProjectFilamentDisplay.forProject(state)
            assertEquals(listOf("#FFFFFF", "#0011FF", "#000000"), channels.map { it.color })
            assertEquals(listOf(null, 6.0, null), channels.map { it.grams })
        } finally {
            file.delete()
        }
    }

    @Test fun externalSpoolMatchesAtMostOneReportedColorAndMaterial() {
        val white = ProjectFilament(1, "PLA", "#FFFFFF")
        val blue = ProjectFilament(2, "PLA", "#0011FF")
        val black = ProjectFilament(3, "PLA", "#000000")
        val external = FilamentAdvice.Target("External", "PLA", "ffffff")
        assertEquals(1, ProjectFilamentDisplay.identified(listOf(white, blue, black), external))
        assertNull(ProjectFilamentDisplay.identified(listOf(white, blue, black), external.copy(colorHex = null)))
        assertNull(ProjectFilamentDisplay.identified(listOf(white, blue, black), external.copy(type = "ABS")))
        assertNull(ProjectFilamentDisplay.identified(listOf(white, white.copy(id = 2)), external))
    }

    @Test fun rejectsDocumentTypesAndDoesNotGuessMissingOrAmbiguousPlates() {
        assertEquals(emptyMap<Int, Any>(), ProjectPrintMetadata.plates("""<!DOCTYPE config [<!ENTITY value "9">]><config/>"""))
        val estimates = ProjectPrintMetadata.plates("""
            <config>
              <plate><metadata key="prediction" value="10"/></plate>
              <plate><metadata key="index" value="2"/></plate>
              <plate><metadata key="index" value="2"/></plate>
              <plate>
                <metadata key="index" value="4"/>
                <metadata key="prediction" value="-10"/>
                <metadata key="weight" value="NaN"/>
                <filament id="3" color="invalid" used_g="-1"/>
              </plate>
            </config>
        """.trimIndent())
        assertEquals(setOf(4), estimates.keys)
        assertNull(estimates.getValue(4).seconds)
        assertNull(estimates.getValue(4).grams)
        assertEquals(ProjectFilament(3, null, null), estimates.getValue(4).filaments.single())
    }
}
