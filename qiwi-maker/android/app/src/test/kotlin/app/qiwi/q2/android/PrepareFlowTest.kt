package app.qiwi.q2.android

import app.qiwi.q2.android.library.InspectionSummary
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.android.ui.models.CleanTitle
import app.qiwi.q2.android.ui.prepare.Fit
import app.qiwi.q2.android.ui.prepare.Phase
import app.qiwi.q2.android.ui.prepare.PrepareFlow
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.SlicingState
import app.qiwi.q2.android.ui.prepare.StepStatus
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrepareFlowTest {

    // ------------------------------------------------------------ CleanTitle

    @Test
    fun cleanTitleRemovesSiteSuffixes() {
        assertEquals("Suporte de fone", CleanTitle.of("Suporte de fone | Download Free 3D model | Printables"))
        assertEquals("Suporte de fone", CleanTitle.of("Suporte de fone - Printables"))
        assertEquals("Gridfinity Bin", CleanTitle.of("Gridfinity Bin by Zack | Download Free 3D model from Printables.com"))
        assertEquals("Vaso Voronoi", CleanTitle.of("Vaso Voronoi | MakerWorld"))
        assertEquals("Chaveiro", CleanTitle.of("Chaveiro - Free 3D Print Model - Thingiverse"))
        assertEquals("Caixa", CleanTitle.of("Caixa by Ana | Creality Cloud"))
    }

    @Test
    fun cleanTitleKeepsLegitimateTitles() {
        assertEquals("Suporte Teste Ci", CleanTitle.of("Suporte Teste Ci"))
        assertEquals("Cable clip - 20mm", CleanTitle.of("Cable clip - 20mm"))
        assertEquals("Torre Eiffel", CleanTitle.of("  Torre   Eiffel  "))
        assertEquals("cubo20", CleanTitle.of("cubo20.stl"))
        assertEquals("Caixa by hand", CleanTitle.of("Caixa by hand"))
    }

    @Test
    fun cleanTitleStripsAuthorWhenKnownAndNeverReturnsBlank() {
        assertEquals("Vaso", CleanTitle.of("Vaso by Maria", author = "Maria"))
        assertEquals("", CleanTitle.of(null))
        assertEquals("Printables", CleanTitle.of("Printables"))
        assertEquals("Download", CleanTitle.of("Download"))
    }

    // ------------------------------------------------------------ cabe na mesa

    private fun insp(x: Double?, y: Double?, z: Double?) = InspectionSummary(
        kind = "stl", targetProfileId = "qidi-q2", sizeXmm = x, sizeYmm = y, sizeZmm = z, inspectedAtMillis = 1,
    )

    @Test
    fun fitAgainstTheBed() {
        assertEquals(Fit.Ok, PrepareFlow.fit(insp(200.0, 230.0, 39.0)))
        assertEquals(Fit.Ok, PrepareFlow.fit(insp(270.0, 270.0, 256.0)))
        assertEquals(Fit.Unknown, PrepareFlow.fit(null))
        assertEquals(Fit.Unknown, PrepareFlow.fit(insp(10.0, null, 5.0)))
        val tall = PrepareFlow.fit(insp(50.0, 50.0, 300.0))
        assertTrue(tall is Fit.TooBig && "altura" in tall.axes)
        val wide = PrepareFlow.fit(insp(400.0, 50.0, 10.0))
        assertTrue(wide is Fit.TooBig && "largura" in wide.axes)
        assertTrue((wide as Fit.TooBig).message.startsWith("Não cabe na mesa"))
    }

    @Test
    fun sizeLabelIsCompact() {
        assertEquals("200 × 230 × 39 mm", PrepareFlow.sizeLabel(200.0, 230.0, 39.2))
        assertEquals("20 × 20 × 5,5 mm", PrepareFlow.sizeLabel(20.0, 20.0, 5.5))
    }

    // ------------------------------------------------------------ opções e passos

    private fun model(format: ModelFormat = ModelFormat.STL, path: String? = "/x.stl") = LibraryModel(
        id = "m1", title = "Cubo", source = ModelSourceType.LOCAL, format = format, canonicalUrl = null, externalId = null, profileId = null,
        author = null, license = null, localPath = path, sha256 = null, sizeBytes = null, inspection = null, isDemo = false, notes = "",
        createdAt = 0, lastAccessedAt = 0,
    )

    @Test
    fun materialAndSummary() {
        assertEquals("PLA", PrepareFlow.materialOf("Generic PLA"))
        assertEquals("PETG", PrepareFlow.materialOf("QIDI PETG-CF Basic"))
        assertNull(PrepareFlow.materialOf(null))
        assertEquals("PLA · Perfil da QIDI Q2", PrepareFlow.summary(PrepareUiState()))
        val s = PrepareUiState(selectedFilament = "Generic PETG", selectedQuality = QualityKey.DETAILED)
        assertEquals("PETG · Perfil da QIDI Q2", PrepareFlow.summary(s))
        assertEquals(listOf(QualityKey.FAST, QualityKey.BALANCED, QualityKey.DETAILED), PrepareFlow.MAIN_QUALITIES)
        assertFalse(QualityKey.STRONG in PrepareFlow.MAIN_QUALITIES)
        assertEquals(listOf("PLA", "PETG", "ABS", "ASA", "TPU"), PrepareFlow.MATERIALS)
    }

    @Test
    fun decisionsOnlyWhenThereIsSomethingToPrepare() {
        assertTrue(PrepareFlow.showsDecisions(PrepareUiState(model = model())))
        assertFalse(PrepareFlow.showsDecisions(PrepareUiState(model = null)))
        assertFalse(PrepareFlow.showsDecisions(PrepareUiState(model = model(ModelFormat.GCODE, "/x.gcode"))))
        assertFalse(PrepareFlow.showsDecisions(PrepareUiState(model = model(ModelFormat.LINK_ONLY, null))))
    }

    @Test
    fun phasesAndSteps() {
        val idle = PrepareUiState(model = model())
        assertEquals(Phase.SETUP, PrepareFlow.phase(idle, started = false))
        val running = idle.copy(slicing = SlicingState.Running(40, "Camadas"))
        assertEquals(Phase.PREPARING, PrepareFlow.phase(running, true))
        assertEquals(listOf(StepStatus.ACTIVE, StepStatus.PENDING, StepStatus.PENDING), PrepareFlow.steps(Phase.PREPARING, running).map { it.status })
        assertEquals(listOf(StepStatus.DONE, StepStatus.ACTIVE, StepStatus.PENDING), PrepareFlow.steps(Phase.VERIFYING, idle).map { it.status })
        assertEquals(listOf("Preparando", "Verificando", "Enviando"), PrepareFlow.steps(Phase.SENT, idle).map { it.label })
        assertTrue(PrepareFlow.steps(Phase.SENT, idle).all { it.status == StepStatus.DONE })
        val failed = idle.copy(slicing = SlicingState.Failed("Sem memória"))
        assertEquals(Phase.FAILED, PrepareFlow.phase(failed, true))
        assertEquals(StepStatus.FAILED, PrepareFlow.steps(Phase.FAILED, failed)[0].status)
        assertEquals("Sem memória", PrepareFlow.failureText(failed))
        assertTrue(PrepareFlow.steps(Phase.FAILED, idle)[1].status == StepStatus.FAILED)
    }

    @Test
    fun primaryButtonLabelsAndEnabling() {
        assertEquals("Imprimir na Q2", PrepareFlow.primaryLabel(Phase.SETUP, PrepareUiState()))
        assertEquals("Imprimir na Q2", PrepareFlow.primaryLabel(Phase.READY, PrepareUiState()))
        assertEquals("Concluir", PrepareFlow.primaryLabel(Phase.SENT, PrepareUiState()))
        // Sem rota/motor: não habilita.
        assertFalse(PrepareFlow.canPrint(PrepareUiState(model = model()), trusted = false))
    }

    @Test
    fun printerPillAndOfflineLine() {
        assertEquals("QIDI Q2 · Pronta", PrepareFlow.printerPill("QIDI Q2", "Pronta"))
        assertEquals("Impressora", PrepareFlow.printerPill(null, null))
        assertNull(PrepareFlow.offlineLine(PrepareUiState()))
    }
}
