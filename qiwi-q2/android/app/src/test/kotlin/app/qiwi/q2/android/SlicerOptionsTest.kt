package app.qiwi.q2.android

import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.android.slicer.SliceSummary
import app.qiwi.q2.android.slicer.SlicerOptions
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.domain.slicing.SlicedPlate
import app.qiwi.q2.slicer.remote.CapabilitiesDto
import app.qiwi.q2.slicer.remote.EngineCapabilityDto
import app.qiwi.q2.slicer.remote.PresetCapabilityDto
import app.qiwi.q2.slicer.remote.ProfileCapabilityDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlicerOptionsTest {

    private fun preset(kind: String, name: String, type: String? = null, problems: List<String> = emptyList()) =
        PresetCapabilityDto(kind = kind, name = name, filamentType = type, problems = problems)

    private val profile = ProfileCapabilityDto(
        id = "qidi-q2",
        targetPrinter = "QIDI Q2",
        usable = true,
        presets = listOf(
            preset("machine", "Qidi Q2 0.4 nozzle"),
            preset("process", "0.20mm Standard @Qidi Q2"),
            preset("filament", "QIDI PETG Tough", "PETG"),
            preset("filament", "QIDI PLA Rapido", "PLA"),
            preset("filament", "Generic PLA @Qidi Q2", null), // tipo inferido do nome
            preset("filament", "QIDI ABS Rapido", "ABS"),
            preset("filament", "Quebrado PLA", "PLA", problems = listOf("inherits ausente")),
            preset("filament", "Fibra misteriosa", null),
        ),
        qualityPresets = mapOf("balanced" to "0.20mm Standard @Qidi Q2", "fast" to "0.28mm Draft @Qidi Q2", "detailed" to ""),
    )

    private fun caps(validated: List<String> = emptyList(), mock: Boolean = false, available: Boolean = true) = CapabilitiesDto(
        apiVersion = "1",
        serverVersion = "0.3.0",
        engine = EngineCapabilityDto(id = "orca-cli", version = "2.3.0", isMock = mock, available = available, detail = "ok"),
        profiles = listOf(profile),
        validatedProfiles = validated,
    )

    @Test
    fun filamentsGroupedByTypePlaFirstAndProblemsHidden() {
        val groups = SlicerOptions.filamentGroups(profile)
        assertEquals(listOf("PLA", "PETG", "ABS", "Outros"), groups.map { it.type })
        val pla = groups.first().presets
        assertEquals(listOf("Generic PLA @Qidi Q2", "QIDI PLA Rapido"), pla)
        assertFalse(groups.flatMap { it.presets }.contains("Quebrado PLA"))
        assertFalse(groups.flatMap { it.presets }.contains("Qidi Q2 0.4 nozzle"))
    }

    @Test
    fun defaultFilamentPrefersGenericPlaThenQidiPla() {
        assertEquals("Generic PLA @Qidi Q2", SlicerOptions.defaultFilament(SlicerOptions.filamentGroups(profile)))
        val noGeneric = profile.copy(presets = profile.presets.filterNot { it.name.startsWith("Generic") })
        assertEquals("QIDI PLA Rapido", SlicerOptions.defaultFilament(SlicerOptions.filamentGroups(noGeneric)))
        assertNull(SlicerOptions.defaultFilament(emptyList()))
    }

    @Test
    fun qualityOptionsFollowServerMap() {
        val opts = SlicerOptions.qualityOptions(profile)
        assertEquals(QualityKey.entries.size, opts.size)
        assertTrue(opts.first { it.quality == QualityKey.BALANCED }.available)
        assertTrue(opts.first { it.quality == QualityKey.FAST }.available)
        assertFalse("nome vazio não conta", opts.first { it.quality == QualityKey.DETAILED }.available)
        assertFalse(opts.first { it.quality == QualityKey.STRONG }.available)
        assertEquals(QualityKey.BALANCED, SlicerOptions.defaultQuality(opts))
        val onlyFast = SlicerOptions.qualityOptions(profile.copy(qualityPresets = mapOf("fast" to "x")))
        assertEquals(QualityKey.FAST, SlicerOptions.defaultQuality(onlyFast))
        assertNull(SlicerOptions.defaultQuality(SlicerOptions.qualityOptions(null)))
    }

    @Test
    fun summaryShowsExperimentalWhenNotValidated() {
        val s = SlicerOptions.summarize(caps())
        assertTrue(s.experimental)
        assertTrue(s.ready)
        assertEquals(8, s.presetCount)
        assertEquals("2.3.0", s.engineVersion)
        assertFalse(SlicerOptions.summarize(caps(validated = listOf("qidi-q2"))).experimental)
        assertFalse(SlicerOptions.summarize(caps(mock = true)).ready)
        assertFalse(SlicerOptions.summarize(caps(available = false)).ready)
        val noProfile = SlicerOptions.summarize(caps().copy(profiles = emptyList()))
        assertFalse(noProfile.profileFound)
        assertFalse(noProfile.ready)
    }

    @Test
    fun bedAndPlates() {
        assertEquals("Textured PEI Plate", SlicerOptions.defaultBed())
        assertTrue(SlicerOptions.DEFAULT_BED in SlicerOptions.BED_TYPES)
        assertEquals(listOf(1), SlicerOptions.plateOptions(null))
        assertEquals(listOf(1, 2, 4), SlicerOptions.plateOptions(listOf(4, 2, 2, 1, 0)))
    }

    @Test
    fun provenanceHasModelProfilePresetEngineAndSha() {
        val done = SliceProgress.Done(
            gcodePath = "/x/a.gcode", sha256 = "abc", engineId = "orca-cli@192.168.0.20", engineVersion = "2.3.0",
            plates = listOf(SlicedPlate(2, "/x/a.gcode", "abc", estimatedTimeSec = 3720, filamentGrams = 12.34, layerCount = 120)),
            experimental = true,
        )
        val req = SliceRequest(
            jobId = "j", modelSha256 = "0123456789abcdef0123", targetProfileId = "qidi-q2", requiredFeatures = emptySet(),
            plateIds = listOf(2), preset = "balanced", filamentPresets = listOf("Generic PLA @Qidi Q2"), bedType = "Textured PEI Plate",
        )
        val p = SliceSummary.provenance(done, req, 2)
        listOf("motor=orca-cli@192.168.0.20 2.3.0", "perfil=qidi-q2", "qualidade=balanced", "filamento=Generic PLA @Qidi Q2",
            "placa=2", "modelo_sha256=0123456789abcdef", "gcode_sha256=abc", "experimental=true").forEach {
            assertTrue("faltou $it em $p", p.contains(it))
        }
        val stats = SliceSummary.plateStats(done.plates.first()) { s -> s?.let { "${it}s" } }
        assertEquals(listOf("Tempo estimado: 3720s", "Filamento: 12,3 g", "Camadas: 120"), stats)
    }
}
